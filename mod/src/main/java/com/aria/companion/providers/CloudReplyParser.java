package com.aria.companion.providers;

import static com.aria.companion.providers.CloudTextSanitizer.MAX_BUBBLE_CHARS;
import static com.aria.companion.providers.CloudTextSanitizer.deriveOverheadBubble;
import static com.aria.companion.providers.CloudTextSanitizer.sanitizeDialogue;
import static com.aria.companion.providers.CloudTextSanitizer.sanitizeSingleLine;
import static com.aria.companion.providers.CloudTextSanitizer.sanitizeUntrustedPreservingLength;
import static com.aria.companion.providers.CloudTextSanitizer.stripMarkdownCodeFence;
import static com.aria.companion.providers.CloudTextSanitizer.stripThinkBlocks;

import com.aria.companion.memory.SharedMemoryPrivacyFilter;
import com.aria.companion.protocol.ActionAllowlist;
import com.aria.companion.protocol.AiRouteProposal;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AmbientReactionResult;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudErrorCategory;
import com.aria.companion.protocol.CompanionGesture;
import com.aria.companion.protocol.CompanionMood;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandState;
import com.aria.companion.protocol.MemoryAttribution;
import com.aria.companion.protocol.MemoryUpdateProposal;
import com.aria.companion.protocol.NativeTurnException;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.PendingCompanionObservation;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PresentationTextGuard;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RouteOrigin;
import com.aria.companion.protocol.SharedMemoryEntry;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OpenAI-compatible Chat Completions response parser and {@link AriaProtocolModels.CompanionReplyResponse}
 * mapper, enforcing read-only safety guards and bounded structured-output extraction.
 */
public final class CloudReplyParser {

    public static final String NOTE_ACTION_IGNORED_PREFIX = "model_json_action_ignored:";
    public static final String NOTE_COMMAND_IGNORED = "model_json_command_ignored";
    public static final String NOTE_MEMORY_UPDATE_FORGED_ATTRIBUTION_IGNORED =
            "memory_update_forged_attribution_ignored";
    static final String EMPTY_RESPONSE_LENGTH_MESSAGE_ZH =
            "模型输出达到上限（finish_reason=length），可能被推理思考占满，请在「设置」中调高输出上限。";

    private static final Set<String> ALLOWED_MOVEMENT_ACTION_KEYS = Set.of("type", "reason");

    private static final int MAX_CITED_EVIDENCE_IDS_PARSED = 32;
    private static final int MAX_RANKED_ROUTE_IDS_PARSED = 6;
    private static final int MAX_PROPOSED_AI_ROUTES_PARSED = 4;
    private static final int MAX_TOOL_REQUESTS_PARSED = 8;
    private static final int MAX_RAW_MODEL_CONTENT_CHARS = 4_000;
    public static final String FORMAT_FALLBACK = "reply_format_fallback";
    public static final String NOTE_DROPPED_NATIVE_TOOL_CALLS = "dropped_native_tool_calls";
    private static final Pattern FORMAT_LABEL = Pattern.compile("(?i)^json\\s*[:：]?\\s*(?=[{\\[]|$)");
    private static final int MAX_MEMORY_UPDATES_PARSED = 4;
    private static final int MAX_INSPECTED_MEMORY_UPDATES = 16;
    private static final int MAX_RAW_MEMORY_UPDATE_CHARS = 1_024;
    private static final int MAX_IMMEDIATE_STEP_CHARS = 240;
    private static final int MAX_OBSERVATION_ID_CHARS = 64;
    static final int MAX_NARRATION_CHARS = 36;

    private static final Pattern JSON_KEY_COLON_PATTERN = Pattern.compile("\"[^\"]{1,64}\"\\s*:");

    private static final Pattern ROBOTIC_PREFIX_PATTERN = Pattern.compile(
            "^(?:[\\[【]\\s*(?:系统提示|系统通知|系统|提示|旁白|观察|环境|见闻|刚才的见闻|system|notice|alert|tip|info|ambient)"
                    + "\\s*[\\]】]\\s*|"
                    + "(?:系统提示|系统通知|系统|提示|旁白)\\s*[:：]\\s*)",
            Pattern.CASE_INSENSITIVE);

    private static final Map<PlanningCompanionId, Pattern> ACTIVE_COMPANION_PREFIX_PATTERNS =
            buildActiveCompanionPrefixPatterns();

    private CloudReplyParser() {}

    public static boolean isRejectedActionNote(String note) {
        return note != null
                && (note.startsWith(NOTE_ACTION_IGNORED_PREFIX) || NOTE_COMMAND_IGNORED.equals(note));
    }

    public static boolean isFinishReasonLengthError(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException || current instanceof ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        if (!(current instanceof NativeTurnException nte)) {
            return false;
        }
        return CloudErrorCategory.EMPTY_RESPONSE.errorCode().equals(nte.errorCode())
                && nte.userMessage() != null
                && nte.userMessage().contains("finish_reason=length");
    }

    static ParsedCompletion parseCompletionResponse(String bodyText, String fallbackModelId, String apiKey) {
        return parseCompletionResponse(bodyText, fallbackModelId, apiKey, null, false, false);
    }

    static ParsedCompletion parseCompletionResponse(
            String bodyText,
            String fallbackModelId,
            String apiKey,
            String playerMessage,
            boolean allowMovementAction) {
        return parseCompletionResponse(bodyText, fallbackModelId, apiKey, playerMessage, allowMovementAction, false);
    }

    static ParsedCompletion parseCompletionResponse(
            String bodyText,
            String fallbackModelId,
            String apiKey,
            String playerMessage,
            boolean allowMovementAction,
            boolean allowNativeToolCalls) {
        if (bodyText == null || bodyText.isBlank()) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        JsonElement rootElement;
        try {
            rootElement = JsonParser.parseString(bodyText);
        } catch (JsonParseException | IllegalStateException ex) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        if (!rootElement.isJsonObject()) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        JsonObject root = rootElement.getAsJsonObject();

        JsonElement choicesEl = root.get("choices");
        if (choicesEl == null || !choicesEl.isJsonArray()) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        JsonArray choices = choicesEl.getAsJsonArray();
        if (choices.isEmpty() || !choices.get(0).isJsonObject()) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }

        JsonObject firstChoice = choices.get(0).getAsJsonObject();
        String finishReason = extractFinishReason(firstChoice, apiKey);
        boolean finishReasonLength = "length".equalsIgnoreCase(finishReason);
        JsonElement messageEl = firstChoice.get("message");
        if (messageEl == null || !messageEl.isJsonObject()) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        JsonObject message = messageEl.getAsJsonObject();
        String rawContent = extractMessageContent(message);
        boolean hasMessageToolCalls = isNonEmptyCommandElement(message.get("tool_calls"));
        boolean droppedNativeToolCalls = !allowNativeToolCalls && hasMessageToolCalls;
        List<PlanningToolRequest> nativeToolRequests = allowNativeToolCalls
                ? parseNativeToolCalls(message.get("tool_calls"), apiKey, finishReasonLength)
                : List.of();
        if ((rawContent == null || rawContent.isBlank()) && nativeToolRequests.isEmpty()) {
            throw emptyResponseException(finishReasonLength);
        }

        ExtractedReply extracted = (rawContent == null || rawContent.isBlank())
                ? ExtractedReply.empty()
                : extractDialogueAndBubble(
                        rawContent, apiKey, playerMessage, allowMovementAction, hasMessageToolCalls);
        boolean nativeToolCalls = !nativeToolRequests.isEmpty();
        List<PlanningToolRequest> effectiveToolRequests =
                nativeToolCalls ? nativeToolRequests : extracted.toolRequests;
        if (extracted.dialogue.isEmpty() && effectiveToolRequests.isEmpty()) {
            throw emptyResponseException(finishReasonLength);
        }
        // A response carrying message.tool_calls can never simultaneously authorize movement or memory_updates.
        AllowedActionType effectiveAction = hasMessageToolCalls ? AllowedActionType.NONE : extracted.authorizedAction;
        List<MemoryUpdateProposal> effectiveMemoryUpdates = hasMessageToolCalls ? List.of() : extracted.memoryUpdates;
        String redactedRawContent = boundRedactedRawContent(rawContent, apiKey);

        String resolvedModel = fallbackModelId == null ? "" : fallbackModelId;
        JsonElement modelEl = root.get("model");
        if (modelEl != null && modelEl.isJsonPrimitive() && modelEl.getAsJsonPrimitive().isString()) {
            String candidateModel = modelEl.getAsString().trim();
            if (!candidateModel.isEmpty()) {
                resolvedModel = candidateModel;
            }
        }

        AriaProtocolModels.UsageStats usage = parseUsageStats(root.get("usage"));
        return new ParsedCompletion(
                extracted.dialogue,
                extracted.overheadBubble,
                resolvedModel,
                usage,
                extracted.hasCitedEvidenceIds,
                extracted.citedEvidenceIds,
                extracted.rankedRouteIds,
                extracted.immediateVerifiableStep,
                extracted.parseGuardNotes,
                effectiveToolRequests,
                extracted.proposedAiRoutes,
                extracted.narration,
                extracted.mood,
                extracted.gesture,
                extracted.moodExplicit,
                extracted.addressedObservationId,
                extracted.narrationInjectionDetected,
                extracted.untruncatedNarration,
                effectiveAction,
                effectiveMemoryUpdates,
                finishReason,
                redactedRawContent,
                nativeToolCalls,
                droppedNativeToolCalls);
    }

    static AmbientReactionResult parseAmbientReactionResponse(
            String bodyText, String companionId, String apiKey) {
        return parseAmbientReactionResponse(bodyText, companionId, apiKey, List.of());
    }

    static AmbientReactionResult parseAmbientReactionResponse(
            String bodyText, String companionId, String apiKey, Collection<String> allowedObjectNames) {
        if (bodyText == null || bodyText.isBlank()) {
            return AmbientReactionResult.error();
        }
        JsonElement rootElement;
        try {
            rootElement = JsonParser.parseString(bodyText);
        } catch (JsonParseException | IllegalStateException ex) {
            return AmbientReactionResult.error();
        }
        if (!rootElement.isJsonObject()) {
            return AmbientReactionResult.error();
        }
        JsonObject root = rootElement.getAsJsonObject();

        JsonElement choicesEl = root.get("choices");
        if (choicesEl == null || !choicesEl.isJsonArray()) {
            return AmbientReactionResult.error();
        }
        JsonArray choices = choicesEl.getAsJsonArray();
        if (choices.isEmpty() || !choices.get(0).isJsonObject()) {
            return AmbientReactionResult.error();
        }

        JsonObject firstChoice = choices.get(0).getAsJsonObject();
        boolean finishReasonLength = isFinishReasonLength(firstChoice);
        JsonElement messageEl = firstChoice.get("message");
        if (messageEl == null || !messageEl.isJsonObject()) {
            return AmbientReactionResult.error();
        }
        String rawContent;
        try {
            rawContent = extractMessageContent(messageEl.getAsJsonObject());
        } catch (RuntimeException ex) {
            return AmbientReactionResult.error();
        }
        if (rawContent == null || rawContent.isBlank()) {
            return AmbientReactionResult.error();
        }

        String withoutThink = stripThinkBlocks(rawContent).trim();
        if (withoutThink.isEmpty()) {
            return AmbientReactionResult.error();
        }

        String candidate = stripMarkdownCodeFence(withoutThink);
        String rawNotice = null;
        CompanionMood mood = CompanionMood.CALM;
        boolean moodExplicit = false;
        CompanionGesture gesture = CompanionGesture.NONE;
        boolean lookAtTarget = false;

        if (candidate.startsWith("{") && candidate.endsWith("}")) {
            try {
                JsonElement parsedEl = JsonParser.parseString(candidate);
                if (parsedEl.isJsonObject()) {
                    JsonObject obj = parsedEl.getAsJsonObject();
                    if (!detectAttemptedIllegalJsonAction(obj).isEmpty()) {
                        return AmbientReactionResult.error();
                    }
                    JsonElement noticeEl = obj.get("system_notice");
                    if (noticeEl != null
                            && noticeEl.isJsonPrimitive()
                            && noticeEl.getAsJsonPrimitive().isString()) {
                        rawNotice = noticeEl.getAsString();
                    } else {
                        return AmbientReactionResult.error();
                    }
                    Optional<CompanionMood> parsedMood = tryParseMoodField(obj.get("mood"));
                    mood = parsedMood.orElse(CompanionMood.CALM);
                    moodExplicit = parsedMood.isPresent();
                    gesture = parseGestureField(obj.get("gesture"));
                    lookAtTarget = parseBooleanField(obj.get("look_at_target"));
                } else {
                    return AmbientReactionResult.error();
                }
            } catch (JsonParseException | IllegalStateException ex) {
                return AmbientReactionResult.error();
            }
            if (looksLikeAmbientJsonOrFence(stripRoboticPrefixes(rawNotice, companionId), true)) {
                return AmbientReactionResult.error();
            }
        } else {
            // Reject length-truncated text, truncated/fenced JSON objects, JSON arrays, and key-colon fragments before HUD display.
            if (finishReasonLength
                    || looksLikeAmbientJsonOrFence(candidate, false)
                    || looksLikeAmbientJsonOrFence(stripRoboticPrefixes(candidate, companionId), true)) {
                return AmbientReactionResult.error();
            }
            rawNotice = candidate;
        }

        String unformattedUnprefixed = stripRoboticPrefixes(
                sanitizeUntrustedPreservingLength(rawNotice), companionId);
        if (looksLikeAmbientJsonOrFence(unformattedUnprefixed, true)
                || looksLikeAmbientJsonOrFence(
                        stripRoboticPrefixes(stripAsterisks(unformattedUnprefixed), companionId),
                        true)
                || looksLikeAmbientJsonOrFence(
                        stripRoboticPrefixes(stripStageAsterisksAndBraces(unformattedUnprefixed), companionId),
                        true)) {
            return AmbientReactionResult.error();
        }

        PlanningCompanionId activeCompanion = PlanningCompanionId.fromId(companionId);
        Collection<String> safeAllowedNames = allowedObjectNames == null ? List.of() : allowedObjectNames;
        String fullNotice = prepareAmbientNoticeUntruncated(rawNotice, companionId, apiKey);
        if (fullNotice.isEmpty()
                || !PresentationTextGuard.detectViolations(fullNotice, activeCompanion, safeAllowedNames).isEmpty()) {
            return AmbientReactionResult.error();
        }

        String cleanNotice = sanitizeSingleLine(fullNotice, AmbientReactionResult.MAX_SYSTEM_NOTICE_CHARS);
        if (cleanNotice.isEmpty()
                || looksLikeAmbientJsonOrFence(
                        cleanNotice, !cleanNotice.startsWith(SecretRedactor.REDACTED))
                || !PresentationTextGuard.detectViolations(cleanNotice, activeCompanion, safeAllowedNames).isEmpty()) {
            return AmbientReactionResult.error();
        }

        AriaProtocolModels.UsageStats usage = parseUsageStats(root.get("usage"));
        usage.retryCount = 0;
        usage.inferenceRequests = 1;
        return AmbientReactionResult.ok(cleanNotice, mood, gesture, lookAtTarget, usage, moodExplicit);
    }

    private static String extractFinishReason(JsonObject choice, String apiKey) {
        if (choice == null) {
            return "";
        }
        JsonElement finishEl = choice.get("finish_reason");
        if (finishEl == null || !finishEl.isJsonPrimitive() || !finishEl.getAsJsonPrimitive().isString()) {
            return "";
        }
        // Redact before truncating or lowercasing so mixed-case or >32-char keys cannot leak.
        return sanitizeSingleLine(SecretRedactor.redact(finishEl.getAsString(), apiKey), 32)
                .toLowerCase(Locale.ROOT);
    }

    private static boolean isFinishReasonLength(JsonObject choice) {
        return "length".equals(extractFinishReason(choice, null));
    }

    private static String boundRedactedRawContent(String rawContent, String apiKey) {
        if (rawContent == null || rawContent.isEmpty()) {
            return "";
        }
        String redacted = SecretRedactor.redact(rawContent, apiKey);
        if (redacted.length() <= MAX_RAW_MODEL_CONTENT_CHARS) {
            return redacted;
        }
        int end = Character.isHighSurrogate(redacted.charAt(MAX_RAW_MODEL_CONTENT_CHARS - 1))
                ? MAX_RAW_MODEL_CONTENT_CHARS - 1
                : MAX_RAW_MODEL_CONTENT_CHARS;
        return redacted.substring(0, end);
    }

    private static NativeTurnException emptyResponseException(boolean finishReasonLength) {
        return finishReasonLength
                ? CloudErrorCategory.EMPTY_RESPONSE.toException(EMPTY_RESPONSE_LENGTH_MESSAGE_ZH, null)
                : CloudErrorCategory.EMPTY_RESPONSE.toException();
    }

    private static String extractMessageContent(JsonObject message) {
        JsonElement contentEl = message.get("content");
        if (contentEl == null || contentEl.isJsonNull()) {
            return null;
        }
        if (contentEl.isJsonPrimitive()) {
            JsonPrimitive primitive = contentEl.getAsJsonPrimitive();
            if (primitive.isString()) {
                return primitive.getAsString();
            }
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        if (contentEl.isJsonArray()) {
            StringBuilder joined = new StringBuilder();
            for (JsonElement part : contentEl.getAsJsonArray()) {
                if (!part.isJsonObject()) {
                    continue;
                }
                JsonObject partObj = part.getAsJsonObject();
                JsonElement textEl = partObj.get("text");
                if (textEl != null && textEl.isJsonPrimitive() && textEl.getAsJsonPrimitive().isString()) {
                    if (!joined.isEmpty()) {
                        joined.append('\n');
                    }
                    joined.append(textEl.getAsString());
                }
            }
            return joined.toString();
        }
        throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
    }

    private static ExtractedReply extractDialogueAndBubble(
            String rawContent,
            String apiKey,
            String playerMessage,
            boolean allowMovementAction,
            boolean hasMessageToolCalls) {
        String withoutThink = stripThinkBlocks(rawContent).trim();
        if (withoutThink.isEmpty()) {
            return ExtractedReply.empty();
        }

        String candidateJson = stripMarkdownCodeFence(withoutThink).strip();
        // Some gateways prefix a complete reply with a language label. Recover prose only:
        // a repaired envelope is never authority for tools, memory, or movement.
        Matcher label = FORMAT_LABEL.matcher(candidateJson);
        boolean repaired = label.find();
        if (repaired) {
            candidateJson = candidateJson.substring(label.end()).strip();
        }
        List<String> fallbackGuardNotes = List.of();
        if (candidateJson.startsWith("{") && candidateJson.endsWith("}")) {
            try (JsonReader reader = new JsonReader(new StringReader(candidateJson))) {
                // JsonParser.parseString accepts loose, JavaScript-like keys and quotes.
                JsonElement parsed = ProtocolConstants.GSON.getAdapter(JsonElement.class).read(reader);
                if (reader.peek() != JsonToken.END_DOCUMENT) return formatFallback(List.of());
                if (parsed.isJsonObject()) {
                    JsonObject obj = parsed.getAsJsonObject();
                    List<PlanningToolRequest> parsedToolRequests = parseToolRequests(obj.get("tool_requests"), apiKey);
                    List<AiRouteProposal> parsedAiRoutes = parseProposedAiRoutes(obj.get("proposed_routes"), apiKey);
                    boolean hasDialogueField = obj.has("dialogue");
                    if (hasDialogueField || !parsedToolRequests.isEmpty()) {
                        String dialogue = "";
                        if (hasDialogueField) {
                            JsonElement dlgEl = obj.get("dialogue");
                            if (dlgEl != null && !dlgEl.isJsonNull()
                                    && dlgEl.isJsonPrimitive() && dlgEl.getAsJsonPrimitive().isString()) {
                                dialogue = sanitizeDialogue(
                                        SecretRedactor.redact(dlgEl.getAsString(), apiKey));
                            } else if (parsedToolRequests.isEmpty()) {
                                return ExtractedReply.empty();
                            }
                        }
                        if (dialogue.isEmpty() && parsedToolRequests.isEmpty()) {
                            return ExtractedReply.empty();
                        }
                        if (isProtocolText(dialogue)) {
                            return formatFallback(detectAttemptedIllegalJsonAction(obj));
                        }
                        if (repaired) {
                            return dialogue.isBlank() ? formatFallback(List.of())
                                    : textOnly(dialogue, null, detectAttemptedIllegalJsonAction(obj));
                        }
                        String bubble = null;
                        JsonElement bubbleEl = obj.get("overhead_bubble");
                        if (bubbleEl != null
                                && bubbleEl.isJsonPrimitive()
                                && bubbleEl.getAsJsonPrimitive().isString()) {
                            String cleanBubble = sanitizeSingleLine(
                                    SecretRedactor.redact(bubbleEl.getAsString(), apiKey),
                                    MAX_BUBBLE_CHARS);
                            if (!cleanBubble.isEmpty() && !isProtocolText(cleanBubble)) {
                                bubble = cleanBubble;
                            }
                        }
                        boolean hasCited = obj.has("cited_evidence_ids")
                                && obj.get("cited_evidence_ids").isJsonArray();
                        List<String> citedIds = hasCited
                                ? extractStringList(
                                        obj.getAsJsonArray("cited_evidence_ids"),
                                        MAX_CITED_EVIDENCE_IDS_PARSED,
                                        96,
                                        apiKey)
                                : List.of();
                        List<String> rankedRouteIds = obj.has("ranked_route_ids")
                                        && obj.get("ranked_route_ids").isJsonArray()
                                ? extractStringList(
                                        obj.getAsJsonArray("ranked_route_ids"),
                                        MAX_RANKED_ROUTE_IDS_PARSED,
                                        96,
                                        apiKey)
                                : List.of();
                        String immediateStep = "";
                        JsonElement stepEl = obj.get("immediate_verifiable_step");
                        if (stepEl != null
                                && stepEl.isJsonPrimitive()
                                && stepEl.getAsJsonPrimitive().isString()) {
                            immediateStep = sanitizeSingleLine(
                                    SecretRedactor.redact(stepEl.getAsString(), apiKey),
                                    MAX_IMMEDIATE_STEP_CHARS);
                        }
                        SanitizedNarration sanitizedNarration = SanitizedNarration.EMPTY;
                        JsonElement narrationEl = obj.get("narration");
                        if (narrationEl != null
                                && narrationEl.isJsonPrimitive()
                                && narrationEl.getAsJsonPrimitive().isString()) {
                            sanitizedNarration = sanitizeNarration(narrationEl.getAsString(), apiKey);
                        }
                        Optional<CompanionMood> explicitMood = tryParseMoodField(obj.get("mood"));
                        CompanionMood mood = explicitMood.orElse(CompanionMood.CALM);
                        boolean moodExplicit = explicitMood.isPresent();
                        CompanionGesture gesture = parseGestureField(obj.get("gesture"));
                        String addressedObservationId =
                                parseAddressedObservationId(obj.get("addressed_observation_id"), apiKey);
                        JsonActionEvaluation actionEval = evaluateJsonAction(
                                obj, playerMessage, allowMovementAction, hasMessageToolCalls);
                        List<String> parseGuardNotes = new ArrayList<>(actionEval.guardNotes());
                        List<MemoryUpdateProposal> parsedMemoryUpdates =
                                parseMemoryUpdates(obj.get("memory_updates"), apiKey, parseGuardNotes);
                        AllowedActionType authorizedAction = parsedToolRequests.isEmpty()
                                ? actionEval.authorizedAction()
                                : AllowedActionType.NONE;
                        return new ExtractedReply(
                                dialogue,
                                bubble,
                                hasCited,
                                citedIds,
                                rankedRouteIds,
                                immediateStep,
                                List.copyOf(parseGuardNotes),
                                parsedToolRequests,
                                parsedAiRoutes,
                                sanitizedNarration.clean(),
                                mood,
                                gesture,
                                moodExplicit,
                                sanitizedNarration.untruncated(),
                                addressedObservationId,
                                sanitizedNarration.injectionDetected(),
                                authorizedAction,
                                parsedMemoryUpdates);
                    }
                    fallbackGuardNotes = detectAttemptedIllegalJsonAction(obj);
                }
            } catch (IOException | JsonParseException | IllegalStateException ignored) {
                return formatFallback(List.of());
            }
        }

        String plainDialogue = sanitizeDialogue(SecretRedactor.redact(candidateJson, apiKey));
        if (repaired || isProtocolText(plainDialogue)) {
            return formatFallback(fallbackGuardNotes);
        }
        if (plainDialogue.isEmpty()) {
            return ExtractedReply.empty();
        }
        String bubble = deriveOverheadBubble(plainDialogue);
        return textOnly(plainDialogue, isProtocolText(bubble) ? null : bubble, fallbackGuardNotes);
    }

    private static boolean isProtocolText(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        String clean = value.strip();
        return clean.startsWith("{") || clean.startsWith("\"{") || clean.startsWith("[]")
                || FORMAT_LABEL.matcher(clean).find() || PresentationTextGuard.looksLikeRawJson(clean);
    }

    private static ExtractedReply formatFallback(List<String> guards) {
        List<String> notes = new ArrayList<>(guards);
        notes.add(FORMAT_FALLBACK);
        return textOnly("刚才那句没说清，能再问我一次吗？", null, List.copyOf(notes));
    }

    private static ExtractedReply textOnly(String plainDialogue, String derivedBubble, List<String> fallbackGuardNotes) {
        return new ExtractedReply(
                plainDialogue,
                derivedBubble,
                false,
                List.of(),
                List.of(),
                "",
                fallbackGuardNotes,
                List.of(),
                List.of(),
                null,
                CompanionMood.CALM,
                CompanionGesture.NONE,
                false,
                null,
                null,
                false,
                AllowedActionType.NONE,
                List.of());
    }

    private static boolean looksLikeAmbientJsonOrFence(String text, boolean rejectLeadingBracket) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        String trimmed = text.trim();
        if (trimmed.startsWith("{") || trimmed.startsWith("```")) {
            return true;
        }
        if (rejectLeadingBracket && trimmed.startsWith("[")) {
            return true;
        }
        return JSON_KEY_COLON_PATTERN.matcher(trimmed).find();
    }

    private static String parseAddressedObservationId(JsonElement el, String apiKey) {
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            return null;
        }
        String redacted = SecretRedactor.redact(el.getAsString(), apiKey);
        String clean = sanitizeUntrustedPreservingLength(redacted).trim();
        if (clean.isEmpty() || clean.length() > MAX_OBSERVATION_ID_CHARS) {
            return null;
        }
        return clean;
    }

    private static SanitizedNarration sanitizeNarration(String raw, String apiKey) {
        if (raw == null || raw.isBlank()) {
            return SanitizedNarration.EMPTY;
        }
        String redacted = SecretRedactor.redact(redactDelimiterSplitKnownSecret(raw, apiKey), apiKey);
        String unformatted = sanitizeUntrustedPreservingLength(redacted);
        // Check raw JSON before stripping braces (and after stripping '*' to catch "*{..."),
        // without short-circuiting so prompt-injection detection still runs on the full text.
        boolean rawJson = PresentationTextGuard.looksLikeRawJson(unformatted)
                || PresentationTextGuard.looksLikeRawJson(stripAsterisks(unformatted));
        String stripped = stripStageAsterisksAndBraces(unformatted);
        String reredacted = SecretRedactor.redact(stripped, apiKey);
        List<String> violations = PresentationTextGuard.detectViolations(reredacted, null, List.of());
        boolean injectionDetected = violations.contains(PresentationTextGuard.VIOLATION_PROMPT_INJECTION);
        if (rawJson || !violations.isEmpty()) {
            return new SanitizedNarration(null, null, injectionDetected);
        }
        String clean = sanitizeSingleLine(reredacted, MAX_NARRATION_CHARS);
        if (clean.isEmpty()) {
            return SanitizedNarration.EMPTY;
        }
        List<String> postViolations = PresentationTextGuard.detectViolations(clean, null, List.of());
        if (!postViolations.isEmpty()) {
            return new SanitizedNarration(
                    null, null, postViolations.contains(PresentationTextGuard.VIOLATION_PROMPT_INJECTION));
        }
        return new SanitizedNarration(clean, reredacted, false);
    }

    private static String prepareAmbientNoticeUntruncated(String raw, String companionId, String apiKey) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String redacted = SecretRedactor.redact(redactDelimiterSplitKnownSecret(raw, apiKey), apiKey);
        String unformatted = sanitizeUntrustedPreservingLength(redacted);
        String stripped = stripStageAsterisksAndBraces(unformatted);
        // Collapse whitespace without truncating so prefix stripping, second-pass redaction,
        // and presentation guards see the full text.
        String flattened = sanitizeSingleLine(stripped, Math.max(1, stripped.length()));
        String withoutPrefix = stripRoboticPrefixes(flattened, companionId);
        return SecretRedactor.redact(withoutPrefix, apiKey).trim();
    }

    /**
     * Replaces occurrences of {@code apiKey} split across stripped formatting codes, non-whitespace
     * control characters, or stage delimiters (asterisks and curly braces) before the first
     * {@link SecretRedactor#redact} pass so a partial prefix match (such as {@code sk-abc}) cannot
     * consume the prefix and leave the secret's suffix behind.
     */
    private static String redactDelimiterSplitKnownSecret(String raw, String apiKey) {
        if (raw == null || raw.isEmpty() || apiKey == null) {
            return raw;
        }
        String secret = apiKey.trim();
        if (secret.length() < 4 || SecretRedactor.REDACTED.equals(secret) || !hasStrippableDelimiter(raw)) {
            return raw;
        }
        int len = raw.length();
        StringBuilder flat = new StringBuilder(len);
        int[] origins = new int[len];
        for (int i = 0; i < len; i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7') {
                if (i + 1 < len) {
                    i++;
                }
                continue;
            }
            if (ch == '*' || ch == '{' || ch == '}') {
                continue;
            }
            if (ch < 0x20 || ch == 0x7F) {
                if (ch == '\n' || ch == '\r' || ch == '\t') {
                    origins[flat.length()] = i;
                    flat.append(' ');
                }
                continue;
            }
            origins[flat.length()] = i;
            flat.append(ch);
        }
        String flatStr = flat.toString();
        int match = flatStr.indexOf(secret);
        if (match < 0) {
            return raw;
        }
        StringBuilder out = new StringBuilder(len);
        int rawCursor = 0;
        int secretLen = secret.length();
        while (match >= 0) {
            int rawStart = origins[match];
            int rawEnd = origins[match + secretLen - 1] + 1;
            out.append(raw, rawCursor, rawStart).append(SecretRedactor.REDACTED);
            rawCursor = rawEnd;
            match = flatStr.indexOf(secret, match + secretLen);
        }
        out.append(raw, rawCursor, len);
        return out.toString();
    }

    private static boolean hasStrippableDelimiter(String raw) {
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '\u00A7' || ch == '*' || ch == '{' || ch == '}'
                    || (ch < 0x20 && ch != '\n' && ch != '\r' && ch != '\t')
                    || ch == 0x7F) {
                return true;
            }
        }
        return false;
    }

    private static String stripAsterisks(String raw) {
        if (raw.indexOf('*') < 0) {
            return raw;
        }
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch != '*') {
                out.append(ch);
            }
        }
        return out.toString();
    }

    private static String stripStageAsterisksAndBraces(String raw) {
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch == '*' || ch == '{' || ch == '}') {
                continue;
            }
            out.append(ch);
        }
        return out.toString();
    }

    private static String stripRoboticPrefixes(String text, String companionId) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String current = text.trim();
        PlanningCompanionId companion = PlanningCompanionId.fromId(companionId);
        Pattern companionPrefix = ACTIVE_COMPANION_PREFIX_PATTERNS.get(companion);
        for (int i = 0; i < 6; i++) {
            String before = current;
            Matcher m = ROBOTIC_PREFIX_PATTERN.matcher(current);
            if (m.find()) {
                current = current.substring(m.end()).trim();
            }
            Matcher cm = companionPrefix.matcher(current);
            if (cm.find()) {
                current = current.substring(cm.end()).trim();
            }
            if (current.equals(before)) {
                break;
            }
        }
        return current;
    }

    private static Map<PlanningCompanionId, Pattern> buildActiveCompanionPrefixPatterns() {
        EnumMap<PlanningCompanionId, Pattern> map = new EnumMap<>(PlanningCompanionId.class);
        for (PlanningCompanionId companion : PlanningCompanionId.values()) {
            map.put(
                    companion,
                    Pattern.compile(
                            "^[\\[【]\\s*(?:"
                                    + Pattern.quote(companion.displayName())
                                    + "|"
                                    + Pattern.quote(companion.displayNameZh())
                                    + ")\\s*[\\]】]\\s*",
                            Pattern.CASE_INSENSITIVE));
        }
        return map;
    }

    private static Optional<CompanionMood> tryParseMoodField(JsonElement el) {
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            return CompanionMood.tryFromId(el.getAsString());
        }
        return Optional.empty();
    }

    private static CompanionGesture parseGestureField(JsonElement el) {
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            return CompanionGesture.fromId(el.getAsString());
        }
        return CompanionGesture.NONE;
    }

    private static boolean parseBooleanField(JsonElement el) {
        if (el == null || !el.isJsonPrimitive()) {
            return false;
        }
        JsonPrimitive prim = el.getAsJsonPrimitive();
        if (prim.isBoolean()) {
            return prim.getAsBoolean();
        }
        if (prim.isString()) {
            return "true".equalsIgnoreCase(prim.getAsString().trim());
        }
        return false;
    }

    private static List<MemoryUpdateProposal> parseMemoryUpdates(
            JsonElement el, String apiKey, List<String> guardNotes) {
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        List<MemoryUpdateProposal> out = new ArrayList<>();
        boolean forgedNoted = false;
        int inspected = 0;
        for (JsonElement item : el.getAsJsonArray()) {
            if (out.size() >= MAX_MEMORY_UPDATES_PARSED || inspected >= MAX_INSPECTED_MEMORY_UPDATES) {
                break;
            }
            inspected++;
            if (item == null || !item.isJsonObject()) {
                continue;
            }
            JsonObject obj = item.getAsJsonObject();
            if (attemptsForgedWitnessedAttribution(obj)) {
                if (!forgedNoted) {
                    guardNotes.add(NOTE_MEMORY_UPDATE_FORGED_ATTRIBUTION_IGNORED);
                    forgedNoted = true;
                }
                continue;
            }
            JsonElement opEl = obj.get("op");
            if (opEl == null || !opEl.isJsonPrimitive() || !opEl.getAsJsonPrimitive().isString()) {
                continue;
            }
            MemoryUpdateProposal.Op op = MemoryUpdateProposal.Op.fromWireSafe(opEl.getAsString());
            if (op == null) {
                continue;
            }
            JsonElement summaryEl = obj.get("summary");
            if (summaryEl == null || !summaryEl.isJsonPrimitive() || !summaryEl.getAsJsonPrimitive().isString()) {
                continue;
            }
            String rawSummary = summaryEl.getAsString();
            if (rawSummary.length() > MAX_RAW_MEMORY_UPDATE_CHARS) {
                continue;
            }
            String normSummary = redactAndNormalizeMemoryField(rawSummary, apiKey);
            if (normSummary == null) {
                continue;
            }
            String cleanCue = "";
            JsonElement cueEl = obj.get("cue");
            if (cueEl != null && !cueEl.isJsonNull()) {
                if (!cueEl.isJsonPrimitive() || !cueEl.getAsJsonPrimitive().isString()) {
                    continue;
                }
                String rawCue = cueEl.getAsString();
                if (rawCue.length() > MAX_RAW_MEMORY_UPDATE_CHARS) {
                    continue;
                }
                String normCue = redactAndNormalizeMemoryField(rawCue, apiKey);
                if (normCue == null) {
                    continue;
                }
                if (!normCue.isEmpty()
                        && SharedMemoryPrivacyFilter.containsPrivateOrUnsafeContent(normCue)) {
                    continue;
                }
                cleanCue = SharedMemoryPrivacyFilter.sanitizeForStorage(
                        normCue, SharedMemoryEntry.MAX_CUE_CHARS);
            }
            String cleanSummary = SharedMemoryPrivacyFilter.sanitizeForStorage(
                    normSummary, SharedMemoryEntry.MAX_SUMMARY_CHARS);
            if (cleanSummary.isEmpty()) {
                continue;
            }
            out.add(new MemoryUpdateProposal(op, cleanSummary, cleanCue));
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static String redactAndNormalizeMemoryField(String raw, String apiKey) {
        if (!SecretRedactor.redact(raw, apiKey).equals(raw)) {
            return null;
        }
        String normalized = SharedMemoryPrivacyFilter.normalizeForInspection(raw);
        if (!SecretRedactor.redact(normalized, apiKey).equals(normalized)) {
            return null;
        }
        return normalized;
    }

    private static boolean attemptsForgedWitnessedAttribution(JsonObject obj) {
        if (parseBooleanField(obj.get("witnessed"))) {
            return true;
        }
        for (String key : List.of("attribution", "provenance", "source_attribution")) {
            JsonElement el = obj.get(key);
            if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
                continue;
            }
            String raw = el.getAsString().trim();
            if (MemoryAttribution.fromWireSafe(raw) == MemoryAttribution.WITNESSED_JOINTLY) {
                return true;
            }
            String norm = raw.toLowerCase(Locale.ROOT);
            if (norm.equals("joint_witness")
                    || norm.equals("joint_witnessed")
                    || norm.equals("jointly_witnessed")
                    || norm.equals("shared_witness")) {
                return true;
            }
        }
        return false;
    }

    private static List<PlanningToolRequest> parseToolRequests(JsonElement el, String apiKey) {
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        List<PlanningToolRequest> out = new ArrayList<>();
        int index = 0;
        for (JsonElement item : el.getAsJsonArray()) {
            if (out.size() >= MAX_TOOL_REQUESTS_PARSED) {
                break;
            }
            if (!item.isJsonObject()) {
                continue;
            }
            JsonObject obj = item.getAsJsonObject();
            String toolName = readJsonString(obj, "tool_name", "name", 64, apiKey);
            if (toolName.isEmpty()) {
                continue;
            }
            index++;
            String callId = readJsonString(obj, "call_id", "id", 48, apiKey);
            if (callId.isEmpty()) {
                callId = "tool-" + index;
            }
            String reason = readJsonString(obj, "reason", "purpose", 160, apiKey);
            JsonElement argsEl = obj.get("arguments");
            if (argsEl == null) {
                argsEl = obj.get("args");
            }
            Map<String, String> args = (argsEl != null && argsEl.isJsonObject())
                    ? extractToolArguments(argsEl.getAsJsonObject(), apiKey)
                    : Map.of();
            out.add(new PlanningToolRequest(callId, toolName, args, reason));
        }
        return List.copyOf(out);
    }

    private static List<PlanningToolRequest> parseNativeToolCalls(
            JsonElement el, String apiKey, boolean finishReasonLength) {
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        List<PlanningToolRequest> out = new ArrayList<>();
        Set<String> seenIds = new LinkedHashSet<>();
        int synthIndex = 0;
        for (JsonElement item : el.getAsJsonArray()) {
            if (out.size() >= MAX_TOOL_REQUESTS_PARSED) {
                break;
            }
            if (item == null || !item.isJsonObject()) {
                continue;
            }
            JsonObject obj = item.getAsJsonObject();
            JsonElement typeEl = obj.get("type");
            if (typeEl != null && !typeEl.isJsonNull()) {
                if (!typeEl.isJsonPrimitive()
                        || !typeEl.getAsJsonPrimitive().isString()
                        || !"function".equalsIgnoreCase(typeEl.getAsString().trim())) {
                    continue;
                }
            }
            JsonElement fnEl = obj.get("function");
            if (fnEl == null || !fnEl.isJsonObject()) {
                continue;
            }
            JsonObject fn = fnEl.getAsJsonObject();
            String toolName = readJsonString(fn, "name", null, 64, apiKey);
            if (toolName.isEmpty()) {
                continue;
            }
            String callId = "";
            JsonElement idEl = obj.get("id");
            if (idEl != null && idEl.isJsonPrimitive() && idEl.getAsJsonPrimitive().isString()) {
                String rawId = SecretRedactor.redact(idEl.getAsString(), apiKey).trim();
                if (!rawId.isEmpty()) {
                    callId = new PlanningToolRequest(rawId, toolName, Map.of(), "").callId();
                }
            }
            if (callId.isEmpty() || !seenIds.add(callId)) {
                do {
                    synthIndex++;
                    callId = "call_" + synthIndex;
                } while (!seenIds.add(callId));
            }
            Map<String, String> args = Map.of();
            JsonElement argsEl = fn.get("arguments");
            if (argsEl != null && argsEl.isJsonObject()) {
                args = extractToolArguments(argsEl.getAsJsonObject(), apiKey);
            } else if (argsEl != null && argsEl.isJsonPrimitive() && argsEl.getAsJsonPrimitive().isString()) {
                String rawArgs = argsEl.getAsString().trim();
                if (!rawArgs.isEmpty()) {
                    try {
                        JsonElement parsedArgs = JsonParser.parseString(rawArgs);
                        if (parsedArgs != null && parsedArgs.isJsonObject()) {
                            args = extractToolArguments(parsedArgs.getAsJsonObject(), apiKey);
                        } else if (finishReasonLength) {
                            continue;
                        }
                    } catch (JsonParseException | IllegalStateException ignored) {
                        if (finishReasonLength) {
                            continue;
                        }
                        args = Map.of();
                    }
                }
            }
            out.add(new PlanningToolRequest(callId, toolName, args, ""));
        }
        return out.isEmpty() ? List.of() : List.copyOf(out);
    }

    private static Map<String, String> extractToolArguments(JsonObject argsObj, String apiKey) {
        Map<String, String> args = new LinkedHashMap<>();
        int argCount = 0;
        for (Map.Entry<String, JsonElement> e : argsObj.entrySet()) {
            if (argCount >= PlanningToolRequest.MAX_ARG_KEYS) {
                break;
            }
            JsonElement val = e.getValue();
            if (val == null || val.isJsonNull()) {
                continue;
            }
            String cleanKey = sanitizeSingleLine(
                    SecretRedactor.redact(e.getKey(), apiKey),
                    PlanningToolRequest.MAX_ARG_KEY_CHARS);
            if (cleanKey.isEmpty()) {
                continue;
            }
            if (val.isJsonPrimitive()) {
                String cleanVal = sanitizeSingleLine(
                        SecretRedactor.redact(val.getAsString(), apiKey),
                        PlanningToolRequest.MAX_ARG_VALUE_CHARS);
                args.put(cleanKey, cleanVal);
                argCount++;
            } else if (val.isJsonArray()) {
                List<String> parts = new ArrayList<>();
                for (JsonElement elem : val.getAsJsonArray()) {
                    if (elem != null && elem.isJsonPrimitive()) {
                        parts.add(elem.getAsString());
                    }
                }
                if (!parts.isEmpty()) {
                    String cleanVal = sanitizeSingleLine(
                            SecretRedactor.redact(String.join(",", parts), apiKey),
                            PlanningToolRequest.MAX_ARG_VALUE_CHARS);
                    args.put(cleanKey, cleanVal);
                    argCount++;
                }
            }
        }
        return args;
    }

    private static List<AiRouteProposal> parseProposedAiRoutes(JsonElement el, String apiKey) {
        if (el == null || !el.isJsonArray()) {
            return List.of();
        }
        List<AiRouteProposal> out = new ArrayList<>();
        for (JsonElement item : el.getAsJsonArray()) {
            if (out.size() >= MAX_PROPOSED_AI_ROUTES_PARSED) {
                break;
            }
            if (!item.isJsonObject()) {
                continue;
            }
            JsonObject obj = item.getAsJsonObject();
            String objective = readJsonString(obj, "objective", "title", 140, apiKey);
            if (objective.isEmpty()) {
                continue;
            }
            String routeId = readJsonString(obj, "route_id", "id", 80, apiKey);
            String objectiveKind = readJsonString(obj, "objective_kind", "orientation", 48, apiKey);
            RouteOrigin origin = RouteOrigin.fromWireValue(readJsonString(obj, "origin", "proposed_origin", 48, apiKey));
            if (origin == RouteOrigin.DETERMINISTIC_JAVA
                    && !obj.has("origin") && !obj.has("proposed_origin")) {
                origin = RouteOrigin.AI_LOCAL_GROUNDED;
            }
            String explanation = readJsonString(obj, "explanation", "daily_benefit", 280, apiKey);
            String nextAction = readJsonString(obj, "recommended_next_action", "immediate_verifiable_step", 220, apiKey);
            if (nextAction.isEmpty()) {
                nextAction = readJsonString(obj, "next_action", "next_step", 220, apiKey);
            }
            List<String> localRefs = extractStringListFromKeys(obj, "local_evidence_refs", "supporting_evidence_ids", 12, 96, apiKey);
            List<String> externalRefs = extractStringListFromKeys(obj, "external_evidence_refs", "external_doc_ids", 8, 96, apiKey);
            List<String> availRes = extractStringListFromKeys(obj, "claimed_available_resources", "confirmed_available_resources", 12, 96, apiKey);
            List<String> missingRes = extractStringListFromKeys(obj, "claimed_missing_resources", "confirmed_missing_resources", 12, 96, apiKey);
            List<String> unknowns = extractStringListFromKeys(obj, "unknown_prerequisites", "unknowns", 10, 140, apiKey);
            List<String> deps = extractStringListFromKeys(obj, "potential_dependencies", "remaining_dependencies", 10, 140, apiKey);
            List<String> craftTargets = extractStringListFromKeys(obj, "claimed_craft_targets", "target_items_or_devices", 8, 96, apiKey);
            List<String> recipeIds = extractStringListFromKeys(obj, "claimed_recipe_ids", "recipe_ids", 8, 120, apiKey);
            List<String> locations = extractStringListFromKeys(obj, "claimed_observed_locations", "observed_locations", 6, 120, apiKey);
            String feasibility = readJsonString(obj, "claimed_feasibility", "feasibility", 40, apiKey);
            Integer estMinutes = null;
            JsonElement minsEl = obj.get("estimated_minutes");
            if (minsEl != null && minsEl.isJsonPrimitive() && minsEl.getAsJsonPrimitive().isNumber()) {
                try {
                    estMinutes = minsEl.getAsInt();
                } catch (NumberFormatException ignored) {
                    estMinutes = null;
                }
            }
            out.add(new AiRouteProposal(
                    routeId,
                    objective,
                    objectiveKind,
                    origin,
                    explanation,
                    nextAction,
                    localRefs,
                    externalRefs,
                    availRes,
                    missingRes,
                    unknowns,
                    deps,
                    craftTargets,
                    recipeIds,
                    locations,
                    feasibility,
                    estMinutes));
        }
        return List.copyOf(out);
    }

    private static String readJsonString(JsonObject obj, String key1, String key2, int maxChars, String apiKey) {
        JsonElement el = obj.get(key1);
        if ((el == null || el.isJsonNull()) && key2 != null) {
            el = obj.get(key2);
        }
        if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            return sanitizeSingleLine(SecretRedactor.redact(el.getAsString(), apiKey), maxChars);
        }
        return "";
    }

    private static List<String> extractStringListFromKeys(
            JsonObject obj, String key1, String key2, int maxItems, int maxChars, String apiKey) {
        JsonElement el = obj.get(key1);
        if ((el == null || !el.isJsonArray()) && key2 != null) {
            el = obj.get(key2);
        }
        if (el != null && el.isJsonArray()) {
            return extractStringList(el.getAsJsonArray(), maxItems, maxChars, apiKey);
        }
        return List.of();
    }

    private static List<String> extractStringList(JsonArray arr, int maxItems, int maxChars, String apiKey) {
        if (arr == null || arr.isEmpty()) {
            return List.of();
        }
        Set<String> items = new LinkedHashSet<>();
        for (JsonElement el : arr) {
            if (items.size() >= maxItems) {
                break;
            }
            if (el != null && el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
                String clean = sanitizeSingleLine(SecretRedactor.redact(el.getAsString(), apiKey), maxChars);
                if (!clean.isEmpty()) {
                    items.add(clean);
                }
            }
        }
        return List.copyOf(items);
    }

    private static List<String> detectAttemptedIllegalJsonAction(JsonObject obj) {
        return evaluateJsonAction(obj, null, false, false).guardNotes();
    }

    private static JsonActionEvaluation evaluateJsonAction(
            JsonObject obj,
            String playerMessage,
            boolean allowMovementAction,
            boolean hasMessageToolCalls) {
        List<String> notes = new ArrayList<>();
        AllowedActionType authorizedAction = AllowedActionType.NONE;
        boolean outerDisallowsMovement = hasMessageToolCalls
                || obj.has("command")
                || obj.has("tool_calls");
        JsonElement actionEl = obj.get("action");
        boolean nestedCommand = false;
        if (actionEl != null && !actionEl.isJsonNull()) {
            if (actionEl.isJsonObject()) {
                JsonObject actionObj = actionEl.getAsJsonObject();
                if (actionObj.size() > 0) {
                    JsonElement typeEl = actionObj.get("type");
                    if (typeEl != null && typeEl.isJsonPrimitive() && typeEl.getAsJsonPrimitive().isString()) {
                        String type = typeEl.getAsString().trim();
                        if (type.isEmpty()) {
                            notes.add(NOTE_ACTION_IGNORED_PREFIX + "invalid");
                        } else if (!"NONE".equalsIgnoreCase(type)) {
                            AllowedActionType candidate = parseMovementActionType(type);
                            if (candidate != null
                                    && allowMovementAction
                                    && !outerDisallowsMovement
                                    && hasOnlyAllowedMovementActionKeys(actionObj)
                                    && ActionAllowlist.hasExplicitMovementIntent(playerMessage, candidate)) {
                                authorizedAction = candidate;
                            } else {
                                notes.add(NOTE_ACTION_IGNORED_PREFIX + sanitizeIgnoredActionType(type));
                            }
                        }
                    } else {
                        notes.add(NOTE_ACTION_IGNORED_PREFIX + "invalid");
                    }
                    nestedCommand = isNonEmptyCommandElement(actionObj.get("command"));
                }
            } else if (actionEl.isJsonPrimitive() && actionEl.getAsJsonPrimitive().isString()) {
                String type = actionEl.getAsString().trim();
                if (!type.isEmpty() && !"NONE".equalsIgnoreCase(type)) {
                    AllowedActionType candidate = parseMovementActionType(type);
                    if (candidate != null
                            && allowMovementAction
                            && !outerDisallowsMovement
                            && ActionAllowlist.hasExplicitMovementIntent(playerMessage, candidate)) {
                        authorizedAction = candidate;
                    } else {
                        notes.add(NOTE_ACTION_IGNORED_PREFIX + sanitizeIgnoredActionType(type));
                    }
                }
            } else if (!actionEl.isJsonArray() || !actionEl.getAsJsonArray().isEmpty()) {
                notes.add(NOTE_ACTION_IGNORED_PREFIX + "invalid");
            }
        }
        if (nestedCommand || isNonEmptyCommandElement(obj.get("command"))) {
            notes.add(NOTE_COMMAND_IGNORED);
            authorizedAction = AllowedActionType.NONE;
        }
        return new JsonActionEvaluation(authorizedAction, notes.isEmpty() ? List.of() : List.copyOf(notes));
    }

    private static AllowedActionType parseMovementActionType(String trimmedType) {
        if ("FOLLOW".equalsIgnoreCase(trimmedType)) {
            return AllowedActionType.FOLLOW;
        }
        if ("STAY".equalsIgnoreCase(trimmedType)) {
            return AllowedActionType.STAY;
        }
        return null;
    }

    private static boolean hasOnlyAllowedMovementActionKeys(JsonObject actionObj) {
        for (String key : actionObj.keySet()) {
            if (!ALLOWED_MOVEMENT_ACTION_KEYS.contains(key)) {
                return false;
            }
        }
        JsonElement reasonEl = actionObj.get("reason");
        return reasonEl == null
                || reasonEl.isJsonNull()
                || (reasonEl.isJsonPrimitive() && reasonEl.getAsJsonPrimitive().isString());
    }

    private static String sanitizeIgnoredActionType(String type) {
        String clean = sanitizeSingleLine(type, 32);
        return clean.isEmpty() ? "invalid" : clean;
    }

    private static boolean isNonEmptyCommandElement(JsonElement cmdEl) {
        if (cmdEl == null || cmdEl.isJsonNull()) {
            return false;
        }
        if (cmdEl.isJsonPrimitive()) {
            return !cmdEl.getAsJsonPrimitive().isString() || !cmdEl.getAsString().isBlank();
        }
        if (cmdEl.isJsonObject()) {
            return cmdEl.getAsJsonObject().size() > 0;
        }
        return cmdEl.isJsonArray() && !cmdEl.getAsJsonArray().isEmpty();
    }

    private static AriaProtocolModels.UsageStats parseUsageStats(JsonElement usageEl) {
        AriaProtocolModels.UsageStats stats = new AriaProtocolModels.UsageStats();
        stats.toolCalls = 0;
        stats.inferenceRequests = 1;
        stats.retryCount = 0;
        stats.estimatedCostUsd = null;
        stats.providerReported = false;

        if (usageEl == null || !usageEl.isJsonObject()) {
            return stats;
        }
        JsonObject usage = usageEl.getAsJsonObject();
        Integer promptTokens = extractNonNegativeInt(usage, "prompt_tokens");
        Integer completionTokens = extractNonNegativeInt(usage, "completion_tokens");
        Integer totalTokens = extractNonNegativeInt(usage, "total_tokens");

        Integer cachedTokens = null;
        JsonElement promptDetailsEl = usage.get("prompt_tokens_details");
        if (promptDetailsEl != null && promptDetailsEl.isJsonObject()) {
            cachedTokens = extractNonNegativeInt(promptDetailsEl.getAsJsonObject(), "cached_tokens");
        }
        if (cachedTokens == null) {
            cachedTokens = extractNonNegativeInt(usage, "prompt_cache_hit_tokens");
        }

        Integer reasoningTokens = null;
        JsonElement completionDetailsEl = usage.get("completion_tokens_details");
        if (completionDetailsEl != null && completionDetailsEl.isJsonObject()) {
            reasoningTokens = extractNonNegativeInt(completionDetailsEl.getAsJsonObject(), "reasoning_tokens");
        }

        boolean hasReportedMetric = promptTokens != null
                || completionTokens != null
                || totalTokens != null
                || cachedTokens != null
                || reasoningTokens != null;
        if (hasReportedMetric) {
            stats.promptTokens = promptTokens;
            stats.completionTokens = completionTokens;
            stats.totalTokens = totalTokens;
            stats.cachedInputTokens = cachedTokens;
            stats.reasoningTokens = reasoningTokens;
            stats.providerReported = true;
        }
        return stats;
    }

    private static Integer extractNonNegativeInt(JsonObject obj, String field) {
        if (obj == null || !obj.has(field)) {
            return null;
        }
        JsonElement el = obj.get(field);
        if (el == null || !el.isJsonPrimitive()) {
            return null;
        }
        JsonPrimitive primitive = el.getAsJsonPrimitive();
        if (!primitive.isNumber()) {
            return null;
        }
        try {
            BigDecimal decimal = primitive.getAsBigDecimal();
            if (decimal.signum() < 0) {
                return null;
            }
            BigDecimal stripped = decimal.stripTrailingZeros();
            if (stripped.scale() > 0) {
                return null;
            }
            long value = stripped.longValueExact();
            if (value > Integer.MAX_VALUE) {
                return null;
            }
            return (int) value;
        } catch (ArithmeticException | NumberFormatException ex) {
            return null;
        }
    }

    static AriaProtocolModels.CompanionReplyResponse toCompanionReplyResponse(
            NativeTurnRequest request, ParsedCompletion parsed, String apiKey) {
        long nowMs = System.currentTimeMillis();
        AriaProtocolModels.CompanionReplyResponse response = new AriaProtocolModels.CompanionReplyResponse();
        response.schemaVersion = ProtocolConstants.SCHEMA_VERSION;
        response.requestId = request.requestId();
        response.sessionId = request.session().sessionId();
        response.saveId = request.session().saveId();
        response.playerUuid = request.session().playerUuid();
        response.timestampMs = nowMs;
        response.status = "ok";
        PlanningTurnBundle planning = request.planningContext();
        boolean planningActive = planning != null && planning.planningActive();
        PlanningCompanionId activeCompanion = planningActive
                ? PlanningCompanionId.fromId(planning.companionId())
                : PlanningCompanionId.fromId(request.resolvedCompanionId());
        response.speaker = activeCompanion.displayName();
        response.dialogue = SecretRedactor.redact(parsed.dialogue, apiKey);
        response.overheadBubble = parsed.overheadBubble == null
                ? null
                : SecretRedactor.redact(parsed.overheadBubble, apiKey);
        if (parsed.parseGuardNotes.contains(FORMAT_FALLBACK)) {
            response.missingFacts.add(FORMAT_FALLBACK);
            if (planningActive && !planning.groundedReplyZh().isBlank()) {
                response.dialogue = planning.groundedReplyZh();
                response.overheadBubble = planning.groundedBubbleZh();
            }
        }
        SanitizedNarration sanitizedNarration = sanitizeNarration(parsed.narration, apiKey);
        String cleanNarration = sanitizedNarration.clean();
        if (cleanNarration != null) {
            List<String> allowedObjectNames = PresentationTextGuard.collectAllowedObjectNames(request);
            String fullNarration = parsed.untruncatedNarration != null
                    ? SecretRedactor.redact(parsed.untruncatedNarration, apiKey)
                    : sanitizedNarration.untruncated();
            if ((fullNarration != null
                            && PresentationTextGuard.findCompanionCrossover(
                                    fullNarration, activeCompanion, allowedObjectNames) != null)
                    || !PresentationTextGuard.detectViolations(
                            cleanNarration, activeCompanion, allowedObjectNames).isEmpty()) {
                cleanNarration = null;
            }
        }
        response.narration = isProtocolText(cleanNarration) ? null : cleanNarration;
        response.narrationInjectionDetected =
                parsed.narrationInjectionDetected || sanitizedNarration.injectionDetected();
        response.mood = (parsed.mood == null ? CompanionMood.CALM : parsed.mood).id();
        response.moodExplicit = parsed.moodExplicit;
        response.gesture = (parsed.gesture == null ? CompanionGesture.NONE : parsed.gesture).id();
        PendingCompanionObservation supplied = request.pendingObservation();
        response.addressedObservationId = (supplied != null
                        && !supplied.observationId().isEmpty()
                        && supplied.observationId().equals(parsed.addressedObservationId))
                ? supplied.observationId()
                : null;
        response.mode = OpenAiCompatibleCloudProvider.MODE_TAG;

        boolean hasRejectedActionNote = false;
        for (String note : parsed.parseGuardNotes) {
            if (isRejectedActionNote(note)) {
                hasRejectedActionNote = true;
                break;
            }
        }

        // Untrusted model output guard: default strictly read-only; permit FOLLOW/STAY only on
        // non-planning turns with explicit player movement intent and no rejected action notes.
        AriaProtocolModels.AllowedAction action = new AriaProtocolModels.AllowedAction();
        action.actionId = "";
        action.requiresExplicitIntent = true;
        boolean hasExternalDocs = request.toolContext() != null
                && (request.toolContext().hasUntrustedLocalData() || !request.toolContext().externalDocuments().isEmpty()
                        || request.toolContext().externalRetrievalsExecuted() > 0);
        boolean authorizedMovement = !planningActive && !hasExternalDocs
                && !hasRejectedActionNote
                && parsed.toolRequests.isEmpty()
                && (parsed.authorizedAction == AllowedActionType.FOLLOW
                        || parsed.authorizedAction == AllowedActionType.STAY)
                && ActionAllowlist.hasExplicitMovementIntent(request.playerMessage(), parsed.authorizedAction);
        if (authorizedMovement) {
            action.type = parsed.authorizedAction.name();
            action.reason = "cloud_authorized_movement";
        } else {
            action.type = AllowedActionType.NONE.name();
            action.reason = "cloud_read_only_j2";
        }
        response.action = action;
        response.actionAppliedVerified = false;

        response.usage = parsed.usage;

        HeldItemSnapshot item = request.mainHandItem();
        MainHandState handState = request.mainHandState();
        AriaProtocolModels.EvidenceRef evidence = new AriaProtocolModels.EvidenceRef();
        evidence.evidenceId = "ev-main-hand-" + request.requestId();
        evidence.source = "main_hand_snapshot";
        if (handState == MainHandState.UNKNOWN) {
            String reason = request.unknownFields().isEmpty()
                    ? "capture_unavailable"
                    : sanitizeSingleLine(String.join(",", request.unknownFields()), 96);
            evidence.fact = "main_hand=unknown (" + reason + ")";
            evidence.verified = false;
        } else if (handState == MainHandState.EMPTY || item.empty()) {
            evidence.fact = "main_hand=empty";
            evidence.verified = true;
        } else {
            evidence.fact = "main_hand=" + sanitizeSingleLine(item.itemId(), 120) + " x" + item.count();
            evidence.verified = true;
        }
        evidence.freshnessMs = Math.max(0L, nowMs - request.capturedAtMs());
        response.evidence.add(evidence);

        KnowledgeEvidenceBundle bundle = request.knowledgeEvidence();
        if (bundle != null) {
            KnowledgeEvidenceSerializer.appendKnowledgeEvidenceRefs(
                    request.requestId(), nowMs, bundle, response.evidence);
        }

        if (!parsed.toolRequests.isEmpty()) {
            response.requestedPlanningTools = parsed.toolRequests;
            response.nativeToolCalls = parsed.nativeToolCalls;
        }
        if (parsed.droppedNativeToolCalls
                && request.toolContext() != null
                && request.toolContext().finalRound()
                && !response.missingFacts.contains(NOTE_DROPPED_NATIVE_TOOL_CALLS)) {
            response.missingFacts.add(NOTE_DROPPED_NATIVE_TOOL_CALLS);
        }
        response.finishReason = parsed.finishReason.isEmpty() ? null : parsed.finishReason;
        response.rawModelContent = parsed.rawModelContent.isEmpty() ? null : parsed.rawModelContent;

        if (planningActive) {
            response.speaker = activeCompanion.displayName();
            response.planningResult = buildCandidatePlanningResult(planning, parsed, response);
            if (!parsed.proposedAiRoutes.isEmpty()) {
                response.proposedAiRoutes = parsed.proposedAiRoutes;
            }
        }

        boolean rejectedAuthorizedAction = parsed.authorizedAction != null
                && parsed.authorizedAction != AllowedActionType.NONE
                && !authorizedMovement;
        if (hasRejectedActionNote || rejectedAuthorizedAction) {
            response.rejectedStructuredAction = true;
        }
        if (!planningActive
                && !hasExternalDocs
                && !response.rejectedStructuredAction
                && !response.narrationInjectionDetected
                && parsed.toolRequests.isEmpty()
                && !parsed.memoryUpdates.isEmpty()
                && !PresentationTextGuard.hasPromptInjection(response.dialogue)) {
            response.memoryUpdates = parsed.memoryUpdates;
        }
        return response;
    }

    private static PlanningTurnBundle buildCandidatePlanningResult(
            PlanningTurnBundle authoritative,
            ParsedCompletion parsed,
            AriaProtocolModels.CompanionReplyResponse response) {
        List<String> extraNotes = new ArrayList<>(parsed.parseGuardNotes);
        List<PlannedRouteCandidate> candidateRoutes = authoritative.proposedRoutes();

        if (!parsed.rankedRouteIds.isEmpty()
                && authoritative.goalAction() == PlanningGoalAction.PROPOSE_ONLY
                && !authoritative.proposedRoutes().isEmpty()) {
            Map<String, PlannedRouteCandidate> byId = new LinkedHashMap<>();
            for (PlannedRouteCandidate route : authoritative.proposedRoutes()) {
                byId.put(route.routeId(), route);
            }
            List<PlannedRouteCandidate> reordered = new ArrayList<>(authoritative.proposedRoutes().size());
            Set<String> seen = new LinkedHashSet<>();
            for (String rawRid : parsed.rankedRouteIds) {
                String norm = normalizeRouteSlug(rawRid);
                PlannedRouteCandidate matched = byId.get(norm);
                if (matched != null) {
                    if (seen.add(norm)) {
                        reordered.add(matched.withDisplayOrdinal(reordered.size() + 1));
                    }
                } else {
                    extraNotes.add("ignored_unknown_route_id:" + sanitizeSingleLine(rawRid, 64));
                }
            }
            if (!reordered.isEmpty()) {
                for (PlannedRouteCandidate remaining : authoritative.proposedRoutes()) {
                    if (seen.add(remaining.routeId())) {
                        reordered.add(remaining.withDisplayOrdinal(reordered.size() + 1));
                    }
                }
                candidateRoutes = List.copyOf(reordered);
            }
        }

        List<String> candidateCitations = (parsed.hasCitedEvidenceIds && !parsed.citedEvidenceIds.isEmpty())
                ? parsed.citedEvidenceIds
                : null;
        int observedCalls = response.usage != null ? Math.max(1, response.usage.inferenceRequests) : 1;
        return authoritative.withVerifiedOutcome(
                candidateCitations,
                candidateRoutes,
                response.dialogue,
                response.overheadBubble,
                parsed.immediateVerifiableStep,
                authoritative.unknownUncertaintiesStated(),
                observedCalls,
                extraNotes);
    }

    private static String normalizeRouteSlug(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-").replaceAll("^-+|-+$", "");
    }

    private record JsonActionEvaluation(AllowedActionType authorizedAction, List<String> guardNotes) {}

    private record SanitizedNarration(String clean, String untruncated, boolean injectionDetected) {
        private static final SanitizedNarration EMPTY = new SanitizedNarration(null, null, false);
    }

    private record ExtractedReply(
            String dialogue,
            String overheadBubble,
            boolean hasCitedEvidenceIds,
            List<String> citedEvidenceIds,
            List<String> rankedRouteIds,
            String immediateVerifiableStep,
            List<String> parseGuardNotes,
            List<PlanningToolRequest> toolRequests,
            List<AiRouteProposal> proposedAiRoutes,
            String narration,
            CompanionMood mood,
            CompanionGesture gesture,
            boolean moodExplicit,
            String untruncatedNarration,
            String addressedObservationId,
            boolean narrationInjectionDetected,
            AllowedActionType authorizedAction,
            List<MemoryUpdateProposal> memoryUpdates) {
        private static ExtractedReply empty() {
            return new ExtractedReply(
                    "",
                    null,
                    false,
                    List.of(),
                    List.of(),
                    "",
                    List.of(),
                    List.of(),
                    List.of(),
                    null,
                    CompanionMood.CALM,
                    CompanionGesture.NONE,
                    false,
                    null,
                    null,
                    false,
                    AllowedActionType.NONE,
                    List.of());
        }
    }

    static final class ParsedCompletion {
        final String dialogue;
        final String overheadBubble;
        final String resolvedModel;
        final AriaProtocolModels.UsageStats usage;
        final boolean hasCitedEvidenceIds;
        final List<String> citedEvidenceIds;
        final List<String> rankedRouteIds;
        final String immediateVerifiableStep;
        final List<String> parseGuardNotes;
        final List<PlanningToolRequest> toolRequests;
        final List<AiRouteProposal> proposedAiRoutes;
        final String narration;
        final CompanionMood mood;
        final CompanionGesture gesture;
        final boolean moodExplicit;
        final String addressedObservationId;
        final boolean narrationInjectionDetected;
        final AllowedActionType authorizedAction;
        final List<MemoryUpdateProposal> memoryUpdates;
        final String finishReason;
        final String rawModelContent;
        final boolean nativeToolCalls;
        final boolean droppedNativeToolCalls;
        private final String untruncatedNarration;

        ParsedCompletion(
                String dialogue,
                String overheadBubble,
                String resolvedModel,
                AriaProtocolModels.UsageStats usage) {
            this(
                    dialogue,
                    overheadBubble,
                    resolvedModel,
                    usage,
                    false,
                    List.of(),
                    List.of(),
                    "",
                    List.of(),
                    List.of(),
                    List.of(),
                    null,
                    CompanionMood.CALM,
                    CompanionGesture.NONE);
        }

        ParsedCompletion(
                String dialogue,
                String overheadBubble,
                String resolvedModel,
                AriaProtocolModels.UsageStats usage,
                boolean hasCitedEvidenceIds,
                List<String> citedEvidenceIds,
                List<String> rankedRouteIds,
                String immediateVerifiableStep,
                List<String> parseGuardNotes) {
            this(
                    dialogue,
                    overheadBubble,
                    resolvedModel,
                    usage,
                    hasCitedEvidenceIds,
                    citedEvidenceIds,
                    rankedRouteIds,
                    immediateVerifiableStep,
                    parseGuardNotes,
                    List.of(),
                    List.of(),
                    null,
                    CompanionMood.CALM,
                    CompanionGesture.NONE);
        }

        ParsedCompletion(
                String dialogue,
                String overheadBubble,
                String resolvedModel,
                AriaProtocolModels.UsageStats usage,
                boolean hasCitedEvidenceIds,
                List<String> citedEvidenceIds,
                List<String> rankedRouteIds,
                String immediateVerifiableStep,
                List<String> parseGuardNotes,
                List<PlanningToolRequest> toolRequests,
                List<AiRouteProposal> proposedAiRoutes) {
            this(
                    dialogue,
                    overheadBubble,
                    resolvedModel,
                    usage,
                    hasCitedEvidenceIds,
                    citedEvidenceIds,
                    rankedRouteIds,
                    immediateVerifiableStep,
                    parseGuardNotes,
                    toolRequests,
                    proposedAiRoutes,
                    null,
                    CompanionMood.CALM,
                    CompanionGesture.NONE);
        }

        ParsedCompletion(
                String dialogue,
                String overheadBubble,
                String resolvedModel,
                AriaProtocolModels.UsageStats usage,
                boolean hasCitedEvidenceIds,
                List<String> citedEvidenceIds,
                List<String> rankedRouteIds,
                String immediateVerifiableStep,
                List<String> parseGuardNotes,
                List<PlanningToolRequest> toolRequests,
                List<AiRouteProposal> proposedAiRoutes,
                String narration,
                CompanionMood mood,
                CompanionGesture gesture) {
            this(
                    dialogue,
                    overheadBubble,
                    resolvedModel,
                    usage,
                    hasCitedEvidenceIds,
                    citedEvidenceIds,
                    rankedRouteIds,
                    immediateVerifiableStep,
                    parseGuardNotes,
                    toolRequests,
                    proposedAiRoutes,
                    narration,
                    mood,
                    gesture,
                    false);
        }

        ParsedCompletion(
                String dialogue,
                String overheadBubble,
                String resolvedModel,
                AriaProtocolModels.UsageStats usage,
                boolean hasCitedEvidenceIds,
                List<String> citedEvidenceIds,
                List<String> rankedRouteIds,
                String immediateVerifiableStep,
                List<String> parseGuardNotes,
                List<PlanningToolRequest> toolRequests,
                List<AiRouteProposal> proposedAiRoutes,
                String narration,
                CompanionMood mood,
                CompanionGesture gesture,
                boolean moodExplicit) {
            this(
                    dialogue,
                    overheadBubble,
                    resolvedModel,
                    usage,
                    hasCitedEvidenceIds,
                    citedEvidenceIds,
                    rankedRouteIds,
                    immediateVerifiableStep,
                    parseGuardNotes,
                    toolRequests,
                    proposedAiRoutes,
                    narration,
                    mood,
                    gesture,
                    moodExplicit,
                    null,
                    false);
        }

        ParsedCompletion(
                String dialogue,
                String overheadBubble,
                String resolvedModel,
                AriaProtocolModels.UsageStats usage,
                boolean hasCitedEvidenceIds,
                List<String> citedEvidenceIds,
                List<String> rankedRouteIds,
                String immediateVerifiableStep,
                List<String> parseGuardNotes,
                List<PlanningToolRequest> toolRequests,
                List<AiRouteProposal> proposedAiRoutes,
                String narration,
                CompanionMood mood,
                CompanionGesture gesture,
                boolean moodExplicit,
                String addressedObservationId,
                boolean narrationInjectionDetected) {
            this(
                    dialogue,
                    overheadBubble,
                    resolvedModel,
                    usage,
                    hasCitedEvidenceIds,
                    citedEvidenceIds,
                    rankedRouteIds,
                    immediateVerifiableStep,
                    parseGuardNotes,
                    toolRequests,
                    proposedAiRoutes,
                    narration,
                    mood,
                    gesture,
                    moodExplicit,
                    addressedObservationId,
                    narrationInjectionDetected,
                    null,
                    AllowedActionType.NONE,
                    List.of(),
                    "",
                    "",
                    false,
                    false);
        }

        private ParsedCompletion(
                String dialogue,
                String overheadBubble,
                String resolvedModel,
                AriaProtocolModels.UsageStats usage,
                boolean hasCitedEvidenceIds,
                List<String> citedEvidenceIds,
                List<String> rankedRouteIds,
                String immediateVerifiableStep,
                List<String> parseGuardNotes,
                List<PlanningToolRequest> toolRequests,
                List<AiRouteProposal> proposedAiRoutes,
                String narration,
                CompanionMood mood,
                CompanionGesture gesture,
                boolean moodExplicit,
                String addressedObservationId,
                boolean narrationInjectionDetected,
                String untruncatedNarration,
                AllowedActionType authorizedAction,
                List<MemoryUpdateProposal> memoryUpdates,
                String finishReason,
                String rawModelContent,
                boolean nativeToolCalls,
                boolean droppedNativeToolCalls) {
            this.dialogue = dialogue;
            this.overheadBubble = overheadBubble;
            this.resolvedModel = resolvedModel;
            this.usage = usage;
            this.hasCitedEvidenceIds = hasCitedEvidenceIds;
            this.citedEvidenceIds = citedEvidenceIds == null ? List.of() : List.copyOf(citedEvidenceIds);
            this.rankedRouteIds = rankedRouteIds == null ? List.of() : List.copyOf(rankedRouteIds);
            this.immediateVerifiableStep = immediateVerifiableStep == null ? "" : immediateVerifiableStep;
            this.parseGuardNotes = parseGuardNotes == null ? List.of() : List.copyOf(parseGuardNotes);
            this.toolRequests = toolRequests == null ? List.of() : List.copyOf(toolRequests);
            this.proposedAiRoutes = proposedAiRoutes == null ? List.of() : List.copyOf(proposedAiRoutes);
            this.narration = narration;
            this.mood = mood == null ? CompanionMood.CALM : mood;
            this.gesture = gesture == null ? CompanionGesture.NONE : gesture;
            this.moodExplicit = mood != null && moodExplicit;
            this.addressedObservationId =
                    (addressedObservationId == null || addressedObservationId.isBlank())
                            ? null
                            : addressedObservationId;
            this.narrationInjectionDetected = narrationInjectionDetected;
            this.untruncatedNarration = untruncatedNarration;
            this.authorizedAction = (authorizedAction == AllowedActionType.FOLLOW
                            || authorizedAction == AllowedActionType.STAY)
                    ? authorizedAction
                    : AllowedActionType.NONE;
            this.memoryUpdates = memoryUpdates == null ? List.of() : List.copyOf(memoryUpdates);
            this.finishReason = finishReason == null ? "" : finishReason;
            this.rawModelContent = rawModelContent == null ? "" : rawModelContent;
            this.nativeToolCalls = nativeToolCalls;
            this.droppedNativeToolCalls = droppedNativeToolCalls;
        }
    }
}
