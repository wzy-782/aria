package com.aria.companion.providers;

import static com.aria.companion.providers.CloudTextSanitizer.sanitizeSingleLine;

import com.aria.companion.protocol.CloudErrorCategory;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * Stateless translator between Aria's canonical OpenAI Chat Completions wire JSON and OpenAI's
 * {@code POST /v1/responses} endpoint ({@code store: false} + {@code reasoning.encrypted_content}).
 *
 * <p>Reusing {@link CloudPromptAssembler} on the request side and {@link CloudReplyParser} on the
 * response side keeps all prompt budgets, redaction, and safety invariants in one place.
 */
final class OpenAiResponsesCodec {

    static final int MAX_CACHED_OUTPUT_ROUNDS = 24;
    static final int MAX_CACHED_OUTPUT_BYTES = 131_072;
    private static final int[] OUTPUT_SHRINK_CAPS = {2_000, 600};
    private static final Set<String> REPLAYABLE_ITEM_TYPES = Set.of("reasoning", "message", "function_call");

    private OpenAiResponsesCodec() {}

    record TranslatedResponse(String chatCompletionJson, List<String> callIds, JsonArray replayableOutput) {}

    private record ToolRoundGroup(List<JsonObject> outputItems, List<JsonObject> toolOutputs) {}

    /**
     * Converts a Chat Completions request payload into a stateless {@code /v1/responses} payload,
     * preserving atomic {@code (reasoning, message, function_call, function_call_output)} pairing
     * and shrinking/dropping oldest tool-round groups only if the payload exceeds {@code maxBytes}.
     */
    static JsonObject toResponsesRequest(
            JsonObject chatPayload,
            Function<List<String>, JsonArray> rawOutputLookup,
            int maxBytes) {
        JsonObject root = new JsonObject();
        if (chatPayload.has("model")) {
            root.add("model", chatPayload.get("model"));
        }
        root.addProperty("store", false);

        JsonElement maxTokensEl = chatPayload.has(CloudPromptAssembler.PARAM_MAX_COMPLETION_TOKENS)
                ? chatPayload.get(CloudPromptAssembler.PARAM_MAX_COMPLETION_TOKENS)
                : chatPayload.get(CloudPromptAssembler.PARAM_MAX_TOKENS);
        if (maxTokensEl != null && !maxTokensEl.isJsonNull()) {
            root.add("max_output_tokens", maxTokensEl);
        }

        String effort = readString(chatPayload.get(CloudPromptAssembler.PARAM_REASONING_EFFORT)).trim();
        if (!effort.isEmpty()) {
            JsonObject reasoning = new JsonObject();
            reasoning.addProperty("effort", effort);
            root.add("reasoning", reasoning);
        }

        boolean hasTools = false;
        JsonElement toolsEl = chatPayload.get(CloudPromptAssembler.PARAM_TOOLS);
        if (toolsEl != null && toolsEl.isJsonArray()) {
            JsonArray flatTools = flattenTools(toolsEl.getAsJsonArray());
            if (!flatTools.isEmpty()) {
                root.add(CloudPromptAssembler.PARAM_TOOLS, flatTools);
                hasTools = true;
            }
        }
        String toolChoice = "";
        if (hasTools && chatPayload.has(CloudPromptAssembler.PARAM_TOOL_CHOICE)) {
            JsonElement tcEl = chatPayload.get(CloudPromptAssembler.PARAM_TOOL_CHOICE);
            root.add(CloudPromptAssembler.PARAM_TOOL_CHOICE, tcEl);
            toolChoice = readString(tcEl).trim().toLowerCase(Locale.ROOT);
        }
        if (hasTools && !"none".equals(toolChoice) && !"none".equalsIgnoreCase(effort)) {
            JsonArray include = new JsonArray();
            include.add("reasoning.encrypted_content");
            root.add("include", include);
        }

        StringBuilder instructions = new StringBuilder();
        List<JsonObject> prefixItems = new ArrayList<>();
        List<ToolRoundGroup> roundGroups = new ArrayList<>();
        List<JsonObject> suffixItems = new ArrayList<>();

        JsonElement messagesEl = chatPayload.get("messages");
        if (messagesEl != null && messagesEl.isJsonArray()) {
            JsonArray messages = messagesEl.getAsJsonArray();
            int i = 0;
            while (i < messages.size()) {
                JsonElement el = messages.get(i);
                if (el == null || !el.isJsonObject()) {
                    i++;
                    continue;
                }
                JsonObject msg = el.getAsJsonObject();
                String role = readString(msg.get("role")).trim();
                if ("system".equals(role)) {
                    String text = readString(msg.get("content"));
                    if (!text.isEmpty()) {
                        if (!instructions.isEmpty()) {
                            instructions.append('\n');
                        }
                        instructions.append(text);
                    }
                    i++;
                } else if ("assistant".equals(role) && hasNonEmptyArray(msg.get("tool_calls"))) {
                    List<JsonObject> outputItems = buildAssistantToolItems(msg, rawOutputLookup);
                    List<JsonObject> toolOutputs = new ArrayList<>();
                    i++;
                    while (i < messages.size() && messages.get(i).isJsonObject()) {
                        JsonObject next = messages.get(i).getAsJsonObject();
                        if (!"tool".equals(readString(next.get("role")).trim())) {
                            break;
                        }
                        toolOutputs.add(toFunctionCallOutput(next));
                        i++;
                    }
                    roundGroups.add(new ToolRoundGroup(outputItems, toolOutputs));
                } else if ("tool".equals(role)) {
                    (roundGroups.isEmpty() ? prefixItems : suffixItems).add(toFunctionCallOutput(msg));
                    i++;
                } else if ("user".equals(role) || "assistant".equals(role)) {
                    JsonObject item = new JsonObject();
                    item.addProperty("role", role);
                    item.addProperty("content", readString(msg.get("content")));
                    (roundGroups.isEmpty() ? prefixItems : suffixItems).add(item);
                    i++;
                } else {
                    i++;
                }
            }
        }

        if (!instructions.isEmpty()) {
            root.addProperty("instructions", instructions.toString());
        }
        root.add("input", assembleInput(prefixItems, roundGroups, suffixItems));

        if (maxBytes > 0 && !roundGroups.isEmpty() && utf8Length(root) > maxBytes) {
            for (int cap : OUTPUT_SHRINK_CAPS) {
                for (ToolRoundGroup group : roundGroups) {
                    for (JsonObject outItem : group.toolOutputs()) {
                        String cur = readString(outItem.get("output"));
                        if (cur.length() > cap) {
                            outItem.addProperty("output", truncateSafe(cur, cap) + "\n[已截断]");
                        }
                    }
                }
                root.add("input", assembleInput(prefixItems, roundGroups, suffixItems));
                if (utf8Length(root) <= maxBytes) {
                    return root;
                }
            }
            while (!roundGroups.isEmpty() && utf8Length(root) > maxBytes) {
                roundGroups.remove(0);
                root.add("input", assembleInput(prefixItems, roundGroups, suffixItems));
            }
        }
        return root;
    }

    /**
     * Converts a {@code /v1/responses} JSON response into a Chat Completions JSON string so
     * {@link CloudReplyParser} performs all validation, redaction, and structured extraction.
     */
    static TranslatedResponse toChatCompletionJson(String responsesBody, String apiKey) {
        if (responsesBody == null || responsesBody.isBlank()) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        JsonElement rootEl;
        try {
            rootEl = JsonParser.parseString(responsesBody);
        } catch (JsonParseException | IllegalStateException ex) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        if (!rootEl.isJsonObject()) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        JsonObject root = rootEl.getAsJsonObject();

        String rawStatus = readString(root.get("status")).trim();
        String status = rawStatus.toLowerCase(Locale.ROOT);
        JsonElement outputEl = root.get("output");
        boolean hasOutputItems = outputEl != null && outputEl.isJsonArray() && !outputEl.getAsJsonArray().isEmpty();
        JsonElement errEl = root.get("error");
        if ("failed".equals(status) || (errEl != null && errEl.isJsonObject() && !hasOutputItems)) {
            String rawMsg = (errEl != null && errEl.isJsonObject())
                    ? readString(errEl.getAsJsonObject().get("message"))
                    : "";
            String clean = sanitizeSingleLine(SecretRedactor.redact(rawMsg, apiKey), 240);
            String msg = clean.isEmpty()
                    ? "云端服务返回异常（status=failed），已安全中止。"
                    : "云端服务返回异常：" + clean;
            throw CloudErrorCategory.PROVIDER_ERROR.toException(msg, null);
        }

        if (outputEl == null || !outputEl.isJsonArray()) {
            throw CloudErrorCategory.MALFORMED_RESPONSE.toException();
        }
        JsonArray output = outputEl.getAsJsonArray();

        String rawIncompleteReason = "";
        JsonElement incEl = root.get("incomplete_details");
        if (incEl != null && incEl.isJsonObject()) {
            rawIncompleteReason = readString(incEl.getAsJsonObject().get("reason")).trim();
        }
        boolean isIncomplete = "incomplete".equals(status);
        boolean finishReasonLength = isIncomplete
                && (rawIncompleteReason.isEmpty() || "max_output_tokens".equalsIgnoreCase(rawIncompleteReason));

        StringBuilder textBuf = new StringBuilder();
        JsonArray toolCalls = new JsonArray();
        List<String> callIds = new ArrayList<>();
        Set<String> seenCallIds = new LinkedHashSet<>();
        boolean canReplayRaw = !isIncomplete;
        String lastType = "";

        for (JsonElement itemEl : output) {
            if (itemEl == null || !itemEl.isJsonObject()) {
                canReplayRaw = false;
                continue;
            }
            JsonObject item = itemEl.getAsJsonObject();
            String type = readString(item.get("type")).trim();
            String itemStatus = readString(item.get("status")).trim().toLowerCase(Locale.ROOT);
            lastType = type;
            if (!REPLAYABLE_ITEM_TYPES.contains(type) || "incomplete".equals(itemStatus)) {
                canReplayRaw = false;
            }
            if ("reasoning".equals(type)) {
                JsonElement summaryEl = item.get("summary");
                if (readString(item.get("id")).isBlank()
                        || readString(item.get("encrypted_content")).isBlank()
                        || summaryEl == null
                        || !summaryEl.isJsonArray()) {
                    canReplayRaw = false;
                }
            } else if ("message".equals(type)) {
                JsonElement contentEl = item.get("content");
                if (readString(item.get("id")).isBlank()
                        || itemStatus.isEmpty()
                        || contentEl == null
                        || !contentEl.isJsonArray()) {
                    canReplayRaw = false;
                }
                String msgText = extractMessageText(contentEl);
                if (!msgText.isEmpty()) {
                    if (!textBuf.isEmpty()) {
                        textBuf.append('\n');
                    }
                    textBuf.append(msgText);
                }
            } else if ("function_call".equals(type)) {
                if (finishReasonLength && "incomplete".equals(itemStatus)) {
                    canReplayRaw = false;
                    continue;
                }
                String rawCallId = readString(item.get("call_id")).trim();
                if (rawCallId.isEmpty() || !seenCallIds.add(rawCallId)) {
                    canReplayRaw = false;
                } else {
                    callIds.add(rawCallId);
                }
                String effectiveId = rawCallId.isEmpty() ? readString(item.get("id")).trim() : rawCallId;
                String name = readString(item.get("name")).trim();
                JsonElement argsEl = item.get("arguments");
                String argsStr;
                if (argsEl != null && argsEl.isJsonPrimitive() && argsEl.getAsJsonPrimitive().isString()) {
                    argsStr = argsEl.getAsString();
                } else if (argsEl != null && argsEl.isJsonObject()) {
                    argsStr = CloudPromptAssembler.CONTEXT_GSON.toJson(argsEl);
                } else {
                    argsStr = finishReasonLength ? "" : "{}";
                }
                if (finishReasonLength && argsStr.isBlank()) {
                    canReplayRaw = false;
                    continue;
                }
                JsonObject tc = new JsonObject();
                tc.addProperty("id", effectiveId);
                tc.addProperty("type", "function");
                JsonObject fn = new JsonObject();
                fn.addProperty("name", name);
                fn.addProperty("arguments", argsStr);
                tc.add("function", fn);
                toolCalls.add(tc);
            }
        }

        String finishReason;
        if (isIncomplete) {
            finishReason = finishReasonLength ? "length" : rawIncompleteReason;
        } else if (!toolCalls.isEmpty()) {
            finishReason = "tool_calls";
        } else if ("completed".equals(status)) {
            finishReason = "stop";
        } else {
            finishReason = rawStatus;
        }

        JsonObject chatRoot = new JsonObject();
        if (root.has("id")) {
            chatRoot.add("id", root.get("id"));
        }
        if (root.has("model")) {
            chatRoot.add("model", root.get("model"));
        }
        JsonObject message = new JsonObject();
        message.addProperty("role", "assistant");
        if (textBuf.isEmpty()) {
            message.add("content", JsonNull.INSTANCE);
        } else {
            message.addProperty("content", textBuf.toString());
        }
        if (!toolCalls.isEmpty()) {
            message.add("tool_calls", toolCalls);
        }
        JsonObject choice = new JsonObject();
        choice.addProperty("index", 0);
        choice.addProperty("finish_reason", finishReason);
        choice.add("message", message);
        JsonArray choices = new JsonArray();
        choices.add(choice);
        chatRoot.add("choices", choices);

        JsonObject mappedUsage = mapUsage(root.get("usage"));
        if (mappedUsage != null) {
            chatRoot.add("usage", mappedUsage);
        }

        JsonArray replayable = null;
        if (canReplayRaw
                && !callIds.isEmpty()
                && !"reasoning".equals(lastType)
                && utf8Length(output) <= MAX_CACHED_OUTPUT_BYTES) {
            replayable = output.deepCopy();
        }
        return new TranslatedResponse(
                CloudPromptAssembler.CONTEXT_GSON.toJson(chatRoot),
                replayable == null ? List.of() : List.copyOf(callIds),
                replayable);
    }

    /** Builds a bounded, secret-free cache key binding encrypted reasoning items to one key/turn/round. */
    static String outputCacheKey(
            String capabilityKey, String apiKey, String requestId, List<String> callIds) {
        return capabilityKey + "|" + keyFingerprint(apiKey) + "|"
                + (requestId == null ? "" : requestId) + "|" + String.join("\u0000", callIds);
    }

    private static String keyFingerprint(String apiKey) {
        if (apiKey == null || apiKey.isEmpty()) {
            return "";
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(apiKey.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 8);
        } catch (NoSuchAlgorithmException ex) {
            return "";
        }
    }

    private static JsonArray flattenTools(JsonArray chatTools) {
        JsonArray flat = new JsonArray();
        for (JsonElement el : chatTools) {
            if (el == null || !el.isJsonObject()) {
                continue;
            }
            JsonObject wrapper = el.getAsJsonObject();
            JsonElement fnEl = wrapper.get("function");
            if (fnEl == null || !fnEl.isJsonObject()) {
                continue;
            }
            JsonObject fn = fnEl.getAsJsonObject();
            JsonObject tool = new JsonObject();
            tool.addProperty("type", "function");
            if (fn.has("name")) {
                tool.add("name", fn.get("name"));
            }
            if (fn.has("description")) {
                tool.add("description", fn.get("description"));
            }
            if (fn.has("parameters")) {
                tool.add("parameters", fn.get("parameters").deepCopy());
            }
            // Explicit false: Aria's tool schemas have optional parameters omitted from `required`.
            tool.addProperty("strict", false);
            flat.add(tool);
        }
        return flat;
    }

    private static List<JsonObject> buildAssistantToolItems(
            JsonObject assistantMsg, Function<List<String>, JsonArray> rawOutputLookup) {
        JsonArray toolCalls = assistantMsg.getAsJsonArray("tool_calls");
        List<String> callIds = new ArrayList<>(toolCalls.size());
        for (JsonElement tcEl : toolCalls) {
            if (tcEl != null && tcEl.isJsonObject()) {
                callIds.add(readString(tcEl.getAsJsonObject().get("id")));
            }
        }
        if (rawOutputLookup != null && !callIds.isEmpty()) {
            JsonArray cached = rawOutputLookup.apply(callIds);
            if (cached != null && !cached.isEmpty()) {
                List<JsonObject> verbatim = new ArrayList<>(cached.size());
                for (JsonElement itemEl : cached) {
                    if (itemEl != null && itemEl.isJsonObject()) {
                        verbatim.add(itemEl.getAsJsonObject().deepCopy());
                    }
                }
                if (!verbatim.isEmpty()) {
                    return verbatim;
                }
            }
        }
        // Fallback without server-assigned `id` (fc_*) or `reasoning` (rs_*) so no orphan pairing occurs.
        List<JsonObject> synthetic = new ArrayList<>(toolCalls.size() + 1);
        String content = readString(assistantMsg.get("content"));
        if (!content.isBlank()) {
            JsonObject textItem = new JsonObject();
            textItem.addProperty("role", "assistant");
            textItem.addProperty("content", content);
            synthetic.add(textItem);
        }
        for (JsonElement tcEl : toolCalls) {
            if (tcEl == null || !tcEl.isJsonObject()) {
                continue;
            }
            JsonObject tc = tcEl.getAsJsonObject();
            JsonElement fnEl = tc.get("function");
            if (fnEl == null || !fnEl.isJsonObject()) {
                continue;
            }
            JsonObject fn = fnEl.getAsJsonObject();
            JsonObject fc = new JsonObject();
            fc.addProperty("type", "function_call");
            fc.addProperty("call_id", readString(tc.get("id")));
            fc.addProperty("name", readString(fn.get("name")));
            fc.addProperty("arguments", readString(fn.get("arguments")));
            synthetic.add(fc);
        }
        return synthetic;
    }

    private static JsonObject toFunctionCallOutput(JsonObject toolMsg) {
        JsonObject out = new JsonObject();
        out.addProperty("type", "function_call_output");
        out.addProperty("call_id", readString(toolMsg.get("tool_call_id")));
        out.addProperty("output", readString(toolMsg.get("content")));
        return out;
    }

    private static JsonArray assembleInput(
            List<JsonObject> prefix, List<ToolRoundGroup> groups, List<JsonObject> suffix) {
        JsonArray input = new JsonArray();
        for (JsonObject item : prefix) {
            input.add(item);
        }
        for (ToolRoundGroup group : groups) {
            for (JsonObject item : group.outputItems()) {
                input.add(item);
            }
            for (JsonObject item : group.toolOutputs()) {
                input.add(item);
            }
        }
        for (JsonObject item : suffix) {
            input.add(item);
        }
        return input;
    }

    private static String extractMessageText(JsonElement contentEl) {
        if (contentEl == null || !contentEl.isJsonArray()) {
            return readString(contentEl);
        }
        StringBuilder sb = new StringBuilder();
        for (JsonElement partEl : contentEl.getAsJsonArray()) {
            if (partEl == null || !partEl.isJsonObject()) {
                continue;
            }
            JsonObject part = partEl.getAsJsonObject();
            String partType = readString(part.get("type")).trim();
            String text = "";
            if ("output_text".equals(partType)) {
                text = readString(part.get("text"));
            } else if ("refusal".equals(partType)) {
                text = readString(part.get("refusal"));
            }
            if (!text.isEmpty()) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                sb.append(text);
            }
        }
        return sb.toString();
    }

    private static JsonObject mapUsage(JsonElement usageEl) {
        if (usageEl == null || !usageEl.isJsonObject()) {
            return null;
        }
        JsonObject src = usageEl.getAsJsonObject();
        JsonObject dst = new JsonObject();
        copyIfPresent(src, "input_tokens", dst, "prompt_tokens");
        copyIfPresent(src, "output_tokens", dst, "completion_tokens");
        copyIfPresent(src, "total_tokens", dst, "total_tokens");
        JsonElement inDetails = src.get("input_tokens_details");
        if (inDetails != null && inDetails.isJsonObject()) {
            JsonObject pd = new JsonObject();
            copyIfPresent(inDetails.getAsJsonObject(), "cached_tokens", pd, "cached_tokens");
            if (!pd.isEmpty()) {
                dst.add("prompt_tokens_details", pd);
            }
        }
        JsonElement outDetails = src.get("output_tokens_details");
        if (outDetails != null && outDetails.isJsonObject()) {
            JsonObject cd = new JsonObject();
            copyIfPresent(outDetails.getAsJsonObject(), "reasoning_tokens", cd, "reasoning_tokens");
            if (!cd.isEmpty()) {
                dst.add("completion_tokens_details", cd);
            }
        }
        return dst.isEmpty() ? null : dst;
    }

    private static void copyIfPresent(JsonObject src, String srcKey, JsonObject dst, String dstKey) {
        JsonElement el = src.get(srcKey);
        if (el != null && !el.isJsonNull()) {
            dst.add(dstKey, el);
        }
    }

    private static boolean hasNonEmptyArray(JsonElement el) {
        return el != null && el.isJsonArray() && !el.getAsJsonArray().isEmpty();
    }

    private static String readString(JsonElement el) {
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            return "";
        }
        return el.getAsString();
    }

    private static String truncateSafe(String raw, int maxChars) {
        if (raw.length() <= maxChars) {
            return raw;
        }
        int end = Character.isHighSurrogate(raw.charAt(maxChars - 1)) ? maxChars - 1 : maxChars;
        return raw.substring(0, end);
    }

    private static int utf8Length(JsonElement el) {
        return CloudPromptAssembler.CONTEXT_GSON.toJson(el).getBytes(StandardCharsets.UTF_8).length;
    }
}
