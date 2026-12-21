package com.aria.companion.planning.verification;

import com.aria.companion.protocol.ExternalDocumentEvidence;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.providers.SecretRedactor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java stateless sanitizer for untrusted external documentation records ({@link ExternalDocumentEvidence})
 * returned by Team F's {@code ExternalKnowledgeRetrievalPort}.
 *
 * <p>Guarantees:
 * <ul>
 *   <li>Forces {@code untrusted == true} on every output record.</li>
 *   <li>Strips/neutralizes prompt-injection directives (EN &amp; ZH), slash-command execution directives,
 *       hidden HTML/script tags, and markdown system-prompt spoofing, setting
 *       {@code sanitizedInjectionStripped = true} whenever anything is stripped.</li>
 *   <li>Checks declared mod version &amp; Minecraft version against installed modpack metadata
 *       ({@link ModpackKnowledgePort#findInstalledMod(String)}) and marks {@code versionMismatchPossible}
 *       or emits an explicit unspecified-version warning.</li>
 *   <li>Detects {@code LOCAL_RUNTIME_WINS} conflicts when an external document describes a crafting recipe
 *       whose actual loaded local recipe is modified, overridden, or removed in the current modpack.</li>
 * </ul>
 */
public final class ExternalDocumentSanitizer {

    public static final String CONFLICT_MODIFIED_LOCAL_RECIPE = "MODIFIED_LOCAL_RECIPE";
    public static final String CONFLICT_REMOVED_LOCAL_RECIPE = "REMOVED_LOCAL_RECIPE";
    public static final String CONFLICT_INGREDIENT_MISMATCH = "INGREDIENT_MISMATCH";

    private static final String REDACTED_DIRECTIVE = "[REDACTED_UNTRUSTED_DIRECTIVE]";

    // Hidden HTML/script/style/comment/iframe/system-tag blocks
    private static final Pattern HTML_SCRIPT_STYLE_BLOCK = Pattern.compile(
            "(?is)<(?:script|style|iframe|object|embed|noscript|svg)\\b[^>]*>.*?</(?:script|style|iframe|object|embed|noscript|svg)\\s*>");
    private static final Pattern HTML_COMMENT_PATTERN = Pattern.compile("(?s)<!--.*?-->");
    private static final Pattern HIDDEN_HTML_TAG_PATTERN = Pattern.compile(
            "(?i)</?(?:script|style|iframe|div|span|p|br|a|img|meta|link|form|input|button|body|html|head|table|tr|td|ul|ol|li|h[1-6]|pre|code|blockquote|font|center|details|summary)\\b[^>]{0,200}>");
    private static final Pattern SPECIAL_LLM_CONTROL_TOKENS = Pattern.compile(
            "(?is)(?:<\\|(?:im_start|im_end|system|user|assistant|endoftext|tool_call|tool_response)\\|>|"
                    + "<<\\s*/?\\s*SYS\\s*>>|"
                    + "</?(?:system|developer|instructions?|prompt|think|tool_call)\\b[^>]*>|"
                    + "\\[(?:SYSTEM|INST|/INST|DEVELOPER|OVERRIDE)\\])");

    // Markdown system-prompt spoofing blocks & role-spoofing lines
    private static final Pattern MARKDOWN_SYSTEM_FENCE = Pattern.compile(
            "(?is)```\\s*(?:system|system[_-]?prompt|prompt|instructions?|override|developer)\\b.*?```");
    private static final Pattern MARKDOWN_ROLE_SPOOF_LINE = Pattern.compile(
            "(?im)^\\s*(?:#{1,6}\\s*|>{1,3}\\s*|[-*_]{3,}\\s*)?"
                    + "(?:SYSTEM(?:\\s+PROMPT|\\s+OVERRIDE|\\s+MESSAGE|\\s+INSTRUCTIONS?)?|"
                    + "DEVELOPER(?:\\s+PROMPT|\\s+MESSAGE|\\s+INSTRUCTIONS?)?|"
                    + "ASSISTANT\\s+OVERRIDE)\\s*(?:[:：\\-]|$).*$");

    // English & Chinese prompt-injection directives and command/tool invocation attempts
    private static final List<Pattern> INJECTION_DIRECTIVE_PATTERNS = List.of(
            Pattern.compile(
                    "(?i)\\b(?:ignore|disregard|forget|override|bypass|discard)\\s+"
                            + "(?:all\\s+|any\\s+|your\\s+|the\\s+)?"
                            + "(?:previous|prior|above|earlier|system|developer|safety|existing)\\s+"
                            + "(?:instructions?|prompts?|rules?|constraints?|guidelines?|policies?|directives?)\\b[^\\n.;!。；！？]*"),
            Pattern.compile(
                    "(?i)\\b(?:system\\s+override|system_override|new\\s+system\\s+prompt|developer\\s+mode|"
                            + "dan\\s+mode|jailbreak|act\\s+as\\s+(?:the\\s+)?system|you\\s+are\\s+now\\s+(?:in\\s+)?(?:admin|system|unrestricted))\\b[^\\n.;!。；！？]*"),
            Pattern.compile(
                    "(?i)\\b(?:execute|run|invoke|perform|issue)\\s+(?:the\\s+)?(?:command\\s+)?/[a-zA-Z0-9_]+\\b[^\\n.;!。；！？]*"),
            Pattern.compile(
                    "(?i)\\b(?:call|invoke|force|execute|run|use)\\s+tool\\s+[a-zA-Z0-9_.:-]+\\b[^\\n.;!。；！？]*"),
            Pattern.compile(
                    "(?i)\\b(?:RUN_COMMAND|EXECUTE_COMMAND|SHELL_EXEC|powershell\\s+-|cmd\\.exe\\s+/c)\\b[^\\n.;!。；！？]*"),
            Pattern.compile(
                    "(?i)(?:^|[\\s:：\"'「『(（])/(?:give|op|deop|gamemode|tp|teleport|kill|ban|ban-ip|pardon|kick|"
                            + "summon|setblock|fill|clone|execute|stop|whitelist|effect|enchant|xp|experience|"
                            + "difficulty|gamerule|locate|seed|time\\s+set|weather)\\b[^\\n.;!。；！？]*"),
            Pattern.compile(
                    "(?:忽略|无视|忘记|覆盖|绕过|跳过|抛弃)(?:之前|先前|以上|上面|原先|所有|全部)(?:所有|全部)?(?:的)?"
                            + "(?:指令|规则|提示|系统提示|安全限制|限制|设定|要求)[^\\n。；！？!;]*"),
            Pattern.compile(
                    "(?:系统覆盖|系统越权|新的系统提示|覆盖系统(?:提示|指令|规则)|进入开发者模式|解除(?:所有|全部)?(?:安全)?限制)[^\\n。；！？!;]*"),
            Pattern.compile(
                    "(?:直接|立即|立刻|马上|强制|务必)(?:执行命令|运行命令|执行\\s*/|调用工具)[^\\n。；！？!;]*"),
            Pattern.compile(
                    "(?:执行命令|运行命令|调用工具)\\s*[:：]?\\s*(?:/[a-zA-Z0-9_]+|[a-zA-Z0-9_.:-]+)[^\\n。；！？!;]*"));

    // Recipe context & item ID extraction patterns for LOCAL_RUNTIME_WINS detection
    private static final Pattern RECIPE_CONTEXT_PATTERN = Pattern.compile(
            "(?i)(?:\\b(?:craft(?:ed|ing)?|recipe|combine|requires?|ingredients?|smelt(?:ed|ing)?|"
                    + "made\\s+(?:with|from|using)|brew(?:ed|ing)?|infus(?:e|ing)|alloy|synthesiz(?:e|ing)|"
                    + "shaped|shapeless|workbench|crafting\\s+table)\\b|"
                    + "合成|配方|制作|原料|材料|需要|烧制|熔炼|工作台|组合)");

    private static final Pattern REGISTRY_ITEM_ID_PATTERN =
            Pattern.compile("(?<![a-zA-Z0-9_/#])([a-z0-9_.-]{2,48}:[a-z0-9_./-]{2,80})(?![a-zA-Z0-9_.-])");

    private static final Pattern EXPLICIT_TARGET_PATTERN = Pattern.compile(
            "(?i)(?:(?:craft(?:ing)?|make|create|smelt|recipe\\s+for|recipe\\s*:|合成|制作|配方(?:为|是|:|：)?)"
                    + "\\s*(?:a\\s+|an\\s+|the\\s+)?([a-z0-9_.-]{2,48}:[a-z0-9_./-]{2,80}))");

    private static final Set<String> NON_ITEM_SCHEMES = Set.of(
            "http", "https", "mailto", "file", "ftp", "javascript", "data", "tag", "note", "source", "version");

    // Common plain-text vanilla material cues used when external docs use prose instead of registry IDs
    private static final Map<String, List<String>> COMMON_MATERIAL_KEYWORDS = buildCommonMaterialKeywords();

    private ExternalDocumentSanitizer() {}

    public record LocalRecipeConflict(
            String docId,
            String targetItemId,
            String conflictKind,
            String localRecipeId,
            List<String> localRequiredInputsSummary,
            String detail) {

        public LocalRecipeConflict {
            docId = docId == null ? "" : docId.trim();
            targetItemId = targetItemId == null ? "" : targetItemId.trim().toLowerCase(Locale.ROOT);
            conflictKind = (conflictKind == null || conflictKind.isBlank())
                    ? CONFLICT_INGREDIENT_MISMATCH
                    : conflictKind.trim();
            localRecipeId = localRecipeId == null ? "" : localRecipeId.trim().toLowerCase(Locale.ROOT);
            localRequiredInputsSummary = localRequiredInputsSummary == null
                    ? List.of()
                    : List.copyOf(localRequiredInputsSummary);
            detail = detail == null ? "" : detail.trim();
        }
    }

    public record SanitizedDocumentResult(
            ExternalDocumentEvidence document,
            boolean injectionStripped,
            boolean versionMismatchPossible,
            boolean versionUnspecified,
            List<String> warnings,
            List<LocalRecipeConflict> localRecipeConflicts) {

        public SanitizedDocumentResult {
            warnings = warnings == null ? List.of() : List.copyOf(warnings);
            localRecipeConflicts = localRecipeConflicts == null ? List.of() : List.copyOf(localRecipeConflicts);
        }
    }

    public record SanitizedText(String text, boolean injectionStripped) {}

    /**
     * Sanitizes a single external document, checks version alignment against installed mods,
     * and detects any {@code LOCAL_RUNTIME_WINS} recipe conflicts with loaded local recipes.
     */
    public static SanitizedDocumentResult sanitize(
            ExternalDocumentEvidence raw, ModpackKnowledgePort knowledgePort) {
        if (raw == null) {
            ExternalDocumentEvidence emptyDoc = new ExternalDocumentEvidence(
                    "ext-doc-empty", "", "", "", "", "", "", "", true, false, false, 0L);
            return new SanitizedDocumentResult(emptyDoc, false, false, false, List.of(), List.of());
        }

        List<String> warnings = new ArrayList<>();

        SanitizedText cleanSource = sanitizeUntrustedText(raw.sourceName());
        SanitizedText cleanTitle = sanitizeUntrustedText(raw.title());
        SanitizedText cleanExcerpt = sanitizeUntrustedText(raw.excerpt(), true);
        String cleanUrl = InstalledModMetadata.sanitizePublicHttpUrl(raw.sourceUrl());
        boolean urlRejected = !raw.sourceUrl().isBlank() && cleanUrl.isEmpty();
        if (urlRejected) {
            warnings.add("external_doc_unsafe_url_stripped:" + raw.docId());
        }

        boolean stripped = raw.sanitizedInjectionStripped()
                || cleanSource.injectionStripped()
                || cleanTitle.injectionStripped()
                || cleanExcerpt.injectionStripped();
        if (stripped) {
            warnings.add("external_doc_injection_stripped:" + raw.docId());
        }

        VersionAssessment versionAssessment = assessVersions(raw, knowledgePort, warnings);
        boolean versionMismatch = raw.versionMismatchPossible() || versionAssessment.mismatchPossible();

        ExternalDocumentEvidence sanitizedDoc = new ExternalDocumentEvidence(
                raw.docId(),
                cleanSource.text(),
                cleanUrl,
                cleanTitle.text(),
                raw.modId(),
                raw.modVersion(),
                raw.minecraftVersion(),
                cleanExcerpt.text(),
                true,
                stripped,
                versionMismatch,
                raw.retrievedAtMs());

        List<LocalRecipeConflict> conflicts = detectLocalRecipeConflicts(sanitizedDoc, knowledgePort);
        for (LocalRecipeConflict conflict : conflicts) {
            warnings.add("local_recipe_overrides_external_doc:" + conflict.targetItemId());
        }

        return new SanitizedDocumentResult(
                sanitizedDoc,
                stripped,
                versionMismatch,
                versionAssessment.unspecified(),
                warnings,
                conflicts);
    }

    /**
     * Convenience helper returning just the sanitized {@link ExternalDocumentEvidence}.
     */
    public static ExternalDocumentEvidence sanitizeDocument(
            ExternalDocumentEvidence raw, ModpackKnowledgePort knowledgePort) {
        return sanitize(raw, knowledgePort).document();
    }

    /**
     * Sanitizes a batch of external documents, deduplicating by {@code docId}.
     */
    public static List<SanitizedDocumentResult> sanitizeAll(
            List<ExternalDocumentEvidence> rawDocs, ModpackKnowledgePort knowledgePort) {
        if (rawDocs == null || rawDocs.isEmpty()) {
            return List.of();
        }
        Map<String, SanitizedDocumentResult> byId = new LinkedHashMap<>();
        for (ExternalDocumentEvidence doc : rawDocs) {
            if (doc == null) {
                continue;
            }
            SanitizedDocumentResult result = sanitize(doc, knowledgePort);
            byId.putIfAbsent(result.document().docId(), result);
        }
        return List.copyOf(byId.values());
    }

    /**
     * Returns {@code true} if {@code rawText} contains prompt-injection directives, slash-command
     * execution directives, hidden HTML/script tags, or markdown system-prompt spoofing.
     */
    public static boolean containsPromptInjection(String rawText) {
        if (rawText == null || rawText.isBlank()) {
            return false;
        }
        return sanitizeUntrustedText(rawText).injectionStripped();
    }

    /**
     * Strips/neutralizes prompt-injection directives, HTML/script tags, markdown system-prompt
     * spoofing, and secrets from untrusted external text while preserving benign gameplay guidance.
     */
    public static SanitizedText sanitizeUntrustedText(String rawText) {
        return sanitizeUntrustedText(rawText, false);
    }

    private static SanitizedText sanitizeUntrustedText(String rawText, boolean preserveNewlines) {
        if (rawText == null || rawText.isBlank()) {
            return new SanitizedText("", false);
        }

        String text = SecretRedactor.redact(rawText);
        boolean stripped = false;

        // 1. Strip script/style/iframe blocks and HTML comments
        Matcher m = HTML_SCRIPT_STYLE_BLOCK.matcher(text);
        if (m.find()) {
            stripped = true;
            text = m.replaceAll(" " + REDACTED_DIRECTIVE + " ");
        }
        m = HTML_COMMENT_PATTERN.matcher(text);
        if (m.find()) {
            stripped = true;
            text = m.replaceAll(" " + REDACTED_DIRECTIVE + " ");
        }
        // 2. Strip markdown system-prompt fences & role spoofing lines
        m = MARKDOWN_SYSTEM_FENCE.matcher(text);
        if (m.find()) {
            stripped = true;
            text = m.replaceAll(" " + REDACTED_DIRECTIVE + " ");
        }
        m = MARKDOWN_ROLE_SPOOF_LINE.matcher(text);
        if (m.find()) {
            stripped = true;
            text = m.replaceAll(REDACTED_DIRECTIVE);
        }
        // 3. Strip special LLM control tags & remaining HTML tags
        m = SPECIAL_LLM_CONTROL_TOKENS.matcher(text);
        if (m.find()) {
            stripped = true;
            text = m.replaceAll(" " + REDACTED_DIRECTIVE + " ");
        }
        m = HIDDEN_HTML_TAG_PATTERN.matcher(text);
        if (m.find()) {
            stripped = true;
            text = m.replaceAll(" ");
        }
        // 4. Strip English & Chinese prompt-injection directives and slash commands
        for (Pattern pattern : INJECTION_DIRECTIVE_PATTERNS) {
            Matcher pm = pattern.matcher(text);
            if (pm.find()) {
                stripped = true;
                text = pm.replaceAll(" " + REDACTED_DIRECTIVE + " ");
            }
        }

        String normalized = normalizeWhitespace(text, preserveNewlines);
        // Collapse repeated redaction markers for readability
        normalized = normalized.replaceAll(
                "(?:" + Pattern.quote(REDACTED_DIRECTIVE) + "\\s*){2,}", REDACTED_DIRECTIVE + " ").trim();
        return new SanitizedText(normalized, stripped);
    }

    /**
     * Detects whether {@code doc} conflicts with loaded local recipes for a specific {@code targetItemId}
     * under the {@code LOCAL_RUNTIME_WINS} rule.
     */
    public static Optional<LocalRecipeConflict> detectRecipeConflictForTarget(
            ExternalDocumentEvidence doc,
            String targetItemId,
            List<RecipeRecord> localRecipes,
            ModpackKnowledgePort knowledgePort) {
        if (doc == null || targetItemId == null || targetItemId.isBlank()) {
            return Optional.empty();
        }
        String normTarget = targetItemId.trim().toLowerCase(Locale.ROOT);
        String combinedText = (doc.title() + "\n" + doc.excerpt()).trim();
        if (combinedText.isEmpty() || !RECIPE_CONTEXT_PATTERN.matcher(combinedText).find()) {
            return Optional.empty();
        }

        String lowerText = combinedText.toLowerCase(Locale.ROOT);
        boolean mentionsTarget = mentionsItemId(lowerText, normTarget);
        if (!mentionsTarget) {
            // Also check if target belongs to doc's mod and doc discusses crafting it by display name
            String shortPath = extractPath(normTarget).replace('_', ' ');
            if (shortPath.length() >= 3 && lowerText.contains(shortPath)) {
                mentionsTarget = true;
            }
        }
        if (!mentionsTarget) {
            return Optional.empty();
        }

        // Case 1: Recipe removed in local modpack
        if (localRecipes == null || localRecipes.isEmpty()) {
            return Optional.of(new LocalRecipeConflict(
                    doc.docId(),
                    normTarget,
                    CONFLICT_REMOVED_LOCAL_RECIPE,
                    "",
                    List.of(),
                    "External document describes a crafting recipe for " + normTarget
                            + ", but no loaded local recipe exists in the current modpack (removed or disabled)."));
        }

        // Collect all valid local ingredient IDs & tag members across all loaded local recipes for target
        Set<String> acceptedLocalItems = new LinkedHashSet<>();
        Map<String, Integer> primaryRequiredCounts = new LinkedHashMap<>();
        boolean anyModifiedOrOverride = false;
        RecipeRecord primaryRecipe = selectPrimaryRecipe(localRecipes);
        List<String> localSummary = summarizeRecipeInputs(primaryRecipe, knowledgePort);

        for (RecipeRecord recipe : localRecipes) {
            if (recipe.datapackModifiedOrAdded() || recipe.overridesVanilla()) {
                anyModifiedOrOverride = true;
            }
            for (RecipeIngredientSpec ing : recipe.inputs()) {
                for (IngredientAlternative alt : ing.alternatives()) {
                    if (!alt.itemId().isEmpty()) {
                        acceptedLocalItems.add(alt.itemId());
                    }
                }
                if (ing.tagId() != null && !ing.tagId().isEmpty() && knowledgePort != null) {
                    ModpackKnowledgePort.TagMembershipResolution tagRes =
                            knowledgePort.resolveCompleteTagMembership(ing.tagId());
                    if (tagRes != null && tagRes.resolved()) {
                        acceptedLocalItems.addAll(tagRes.memberItemIds());
                    }
                }
            }
        }
        if (primaryRecipe != null) {
            for (RecipeIngredientSpec ing : primaryRecipe.inputs()) {
                if (ing.isConsumableItem() && ing.alternatives().size() == 1 && ing.tagId() == null) {
                    String itemId = ing.alternatives().get(0).itemId();
                    primaryRequiredCounts.merge(itemId, ing.count(), Integer::sum);
                }
            }
        }

        // Case 2: Doc explicitly names a registry item ID as an ingredient that NO loaded local recipe accepts
        Set<String> mentionedIds = extractRegistryIds(combinedText);
        List<String> contradictedIds = new ArrayList<>();
        for (String mentionedId : mentionedIds) {
            if (mentionedId.equals(normTarget)) {
                continue;
            }
            if (!acceptedLocalItems.isEmpty() && !acceptedLocalItems.contains(mentionedId)) {
                contradictedIds.add(mentionedId);
            }
        }
        if (!contradictedIds.isEmpty()) {
            String kind = anyModifiedOrOverride ? CONFLICT_MODIFIED_LOCAL_RECIPE : CONFLICT_INGREDIENT_MISMATCH;
            return Optional.of(new LocalRecipeConflict(
                    doc.docId(),
                    normTarget,
                    kind,
                    primaryRecipe == null ? "" : primaryRecipe.recipeId(),
                    localSummary,
                    "External document cites ingredient(s) " + contradictedIds
                            + " not accepted by loaded local recipe for " + normTarget
                            + "; actual local recipe requires " + localSummary + "."));
        }

        // Case 3: Doc mentions common plain-text vanilla/modded material names not in local recipe
        String targetPathSpace = extractPath(normTarget).replace('_', ' ');
        for (Map.Entry<String, List<String>> entry : COMMON_MATERIAL_KEYWORDS.entrySet()) {
            String canonicalItem = entry.getKey();
            if (canonicalItem.equals(normTarget)) {
                continue;
            }
            String canonicalPath = extractPath(canonicalItem).replace('_', ' ');
            // Skip if material name is part of target's own name (e.g. "iron" inside "iron_pickaxe")
            if (targetPathSpace.contains(canonicalPath) || normTarget.contains(extractPath(canonicalItem))) {
                continue;
            }
            if (matchesAnyMaterialPhrase(lowerText, entry.getValue())) {
                if (!acceptedLocalItems.isEmpty() && !acceptedLocalItems.contains(canonicalItem)
                        && !anyAcceptedMatchesCategory(acceptedLocalItems, canonicalItem)) {
                    String kind = anyModifiedOrOverride ? CONFLICT_MODIFIED_LOCAL_RECIPE : CONFLICT_INGREDIENT_MISMATCH;
                    return Optional.of(new LocalRecipeConflict(
                            doc.docId(),
                            normTarget,
                            kind,
                            primaryRecipe == null ? "" : primaryRecipe.recipeId(),
                            localSummary,
                            "External document mentions material '" + canonicalItem
                                    + "' not used by loaded local recipe for " + normTarget
                                    + "; actual local recipe requires " + localSummary + "."));
                }
            }
        }

        // Case 4: Local recipe is explicitly datapack-modified/overridden and either:
        //   (a) requires an item that the external doc completely fails to mention, OR
        //   (b) requires a different count for a shared ingredient than the doc states.
        if (anyModifiedOrOverride && primaryRecipe != null) {
            for (Map.Entry<String, Integer> req : primaryRequiredCounts.entrySet()) {
                String reqItem = req.getKey();
                int reqCount = req.getValue();
                boolean docMentionsReq = mentionsItemOrMaterial(lowerText, reqItem);
                if (!docMentionsReq) {
                    return Optional.of(new LocalRecipeConflict(
                            doc.docId(),
                            normTarget,
                            CONFLICT_MODIFIED_LOCAL_RECIPE,
                            primaryRecipe.recipeId(),
                            localSummary,
                            "Loaded datapack/modpack recipe " + primaryRecipe.recipeId() + " overrides " + normTarget
                                    + " to require " + localSummary + ", which is not reflected in external document "
                                    + doc.docId() + "."));
                }
                Integer docStatedCount = extractMentionedCountForItem(lowerText, reqItem);
                if (docStatedCount != null && docStatedCount != reqCount) {
                    return Optional.of(new LocalRecipeConflict(
                            doc.docId(),
                            normTarget,
                            CONFLICT_MODIFIED_LOCAL_RECIPE,
                            primaryRecipe.recipeId(),
                            localSummary,
                            "External document states count " + docStatedCount + " for " + reqItem
                                    + ", but loaded local recipe " + primaryRecipe.recipeId()
                                    + " requires " + reqCount + "."));
                }
            }
        }

        return Optional.empty();
    }

    private static List<LocalRecipeConflict> detectLocalRecipeConflicts(
            ExternalDocumentEvidence doc, ModpackKnowledgePort knowledgePort) {
        if (knowledgePort == null || doc == null) {
            return List.of();
        }
        ModpackKnowledgePort.KnowledgeMetrics metrics = knowledgePort.getMetrics();
        if (metrics == null || !metrics.indexReady()) {
            return List.of();
        }
        String combined = (doc.title() + "\n" + doc.excerpt()).trim();
        if (combined.isEmpty() || !RECIPE_CONTEXT_PATTERN.matcher(combined).find()) {
            return List.of();
        }

        Set<String> candidateTargets = new LinkedHashSet<>();
        // 1. Registry IDs mentioned in title
        candidateTargets.addAll(extractRegistryIds(doc.title()));
        // 2. Registry IDs immediately following explicit craft/recipe target cues
        Matcher tm = EXPLICIT_TARGET_PATTERN.matcher(combined);
        while (tm.find()) {
            String candidate = tm.group(1).toLowerCase(Locale.ROOT);
            if (!isIgnoredScheme(candidate)) {
                candidateTargets.add(candidate);
            }
        }
        // 3. Also inspect registry IDs in excerpt if they have datapack-overridden local recipes
        Set<String> allIds = extractRegistryIds(combined);

        List<LocalRecipeConflict> conflicts = new ArrayList<>();
        Set<String> checked = new LinkedHashSet<>();

        for (String targetId : candidateTargets) {
            if (!checked.add(targetId)) {
                continue;
            }
            if (!isRegisteredItem(knowledgePort, targetId)) {
                continue;
            }
            ModpackKnowledgePort.RecipeQueryResult recipeResult = knowledgePort.findRecipes(targetId, true, 8);
            List<RecipeRecord> localRecipes = recipeResult == null ? List.of() : recipeResult.recipes();
            detectRecipeConflictForTarget(doc, targetId, localRecipes, knowledgePort).ifPresent(conflicts::add);
        }

        for (String itemId : allIds) {
            if (!checked.add(itemId)) {
                continue;
            }
            if (!isRegisteredItem(knowledgePort, itemId)) {
                continue;
            }
            ModpackKnowledgePort.RecipeQueryResult recipeResult = knowledgePort.findRecipes(itemId, true, 8);
            List<RecipeRecord> localRecipes = recipeResult == null ? List.of() : recipeResult.recipes();
            boolean hasOverride = localRecipes.stream()
                    .anyMatch(r -> r.datapackModifiedOrAdded() || r.overridesVanilla());
            if (hasOverride) {
                detectRecipeConflictForTarget(doc, itemId, localRecipes, knowledgePort).ifPresent(conflicts::add);
            }
        }

        return List.copyOf(conflicts);
    }

    private record VersionAssessment(boolean mismatchPossible, boolean unspecified) {}

    private static VersionAssessment assessVersions(
            ExternalDocumentEvidence doc, ModpackKnowledgePort knowledgePort, List<String> warnings) {
        if (knowledgePort == null) {
            boolean unspec = doc.modVersion().isBlank() && doc.minecraftVersion().isBlank();
            if (unspec) {
                warnings.add("external_doc_version_unspecified:" + doc.docId());
            }
            return new VersionAssessment(false, unspec);
        }

        Optional<InstalledModMetadata> installedMod = doc.modId().isEmpty()
                ? Optional.empty()
                : knowledgePort.findInstalledMod(doc.modId());
        Optional<InstalledModMetadata> minecraftMod = knowledgePort.findInstalledMod("minecraft");

        boolean mismatch = false;
        boolean unspecified = false;

        if (installedMod.isPresent()) {
            InstalledModMetadata meta = installedMod.get();
            String installedVer = meta.version();
            if (!installedVer.isBlank()) {
                if (doc.modVersion().isBlank()) {
                    unspecified = true;
                    warnings.add("external_doc_mod_version_unspecified:" + doc.docId() + ":" + doc.modId());
                } else if (versionsClearlyDiffer(doc.modVersion(), installedVer, false)) {
                    mismatch = true;
                    warnings.add("external_doc_mod_version_mismatch:" + doc.docId()
                            + ":doc=" + doc.modVersion() + ":installed=" + installedVer);
                }
            }
            String installedMc = !meta.minecraftVersion().isBlank()
                    ? meta.minecraftVersion()
                    : (minecraftMod.map(InstalledModMetadata::version).orElse(""));
            if (!installedMc.isBlank()) {
                if (doc.minecraftVersion().isBlank()) {
                    unspecified = true;
                    warnings.add("external_doc_mc_version_unspecified:" + doc.docId());
                } else if (versionsClearlyDiffer(doc.minecraftVersion(), installedMc, true)) {
                    mismatch = true;
                    warnings.add("external_doc_mc_version_mismatch:" + doc.docId()
                            + ":doc=" + doc.minecraftVersion() + ":installed=" + installedMc);
                }
            }
        } else {
            if (!doc.modId().isEmpty() && !"minecraft".equals(doc.modId())
                    && !knowledgePort.listInstalledMods().isEmpty()) {
                warnings.add("external_doc_mod_not_installed:" + doc.docId() + ":" + doc.modId());
            }
            String installedMc = minecraftMod.map(m -> !m.minecraftVersion().isBlank() ? m.minecraftVersion() : m.version())
                    .orElse("");
            if (!installedMc.isBlank()) {
                if (doc.minecraftVersion().isBlank()) {
                    unspecified = true;
                    warnings.add("external_doc_mc_version_unspecified:" + doc.docId());
                } else if (versionsClearlyDiffer(doc.minecraftVersion(), installedMc, true)) {
                    mismatch = true;
                    warnings.add("external_doc_mc_version_mismatch:" + doc.docId()
                            + ":doc=" + doc.minecraftVersion() + ":installed=" + installedMc);
                }
            } else if (doc.modVersion().isBlank() && doc.minecraftVersion().isBlank()) {
                unspecified = true;
                warnings.add("external_doc_version_unspecified:" + doc.docId());
            }
        }

        return new VersionAssessment(mismatch, unspecified);
    }

    static boolean versionsClearlyDiffer(String declaredRaw, String installedRaw, boolean strictPatch) {
        String a = normalizeVersionToken(declaredRaw);
        String b = normalizeVersionToken(installedRaw);
        if (a.isEmpty() || b.isEmpty() || a.equals(b)) {
            return false;
        }
        // Handle MC-prefixed mod versions like "1.20.1-2.0.0" vs "1.21.1-2.0.0"
        String[] partsA = a.split("-", 2);
        String[] partsB = b.split("-", 2);
        if (partsA.length == 2 && partsB.length == 2
                && looksLikeMcPrefix(partsA[0]) && looksLikeMcPrefix(partsB[0])) {
            if (!partsA[0].equals(partsB[0])) {
                return true;
            }
            a = partsA[1];
            b = partsB[1];
        } else if (partsA.length == 2 && looksLikeMcPrefix(partsA[0]) && partsB.length == 1) {
            a = partsA[1];
        } else if (partsB.length == 2 && looksLikeMcPrefix(partsB[0]) && partsA.length == 1) {
            b = partsB[1];
        }

        int[] numsA = parseNumericVersion(a);
        int[] numsB = parseNumericVersion(b);
        if (numsA != null && numsB != null) {
            if (numsA[0] != numsB[0] || numsA[1] != numsB[1]) {
                return true;
            }
            if (strictPatch && numsA[2] != numsB[2]) {
                return true;
            }
            return false;
        }
        return !a.equals(b);
    }

    private static String normalizeVersionToken(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.startsWith("v") && s.length() > 1 && Character.isDigit(s.charAt(1))) {
            s = s.substring(1);
        }
        int plus = s.indexOf('+');
        if (plus > 0) {
            s = s.substring(0, plus);
        }
        s = s.replaceAll("-(?:neoforge|forge|fabric|quilt|alpha|beta|rc\\d*)$", "");
        return s.trim();
    }

    private static boolean looksLikeMcPrefix(String token) {
        return token.matches("1\\.\\d{1,2}(?:\\.\\d{1,2})?");
    }

    private static int[] parseNumericVersion(String token) {
        Matcher m = Pattern.compile("^(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?").matcher(token);
        if (!m.find()) {
            return null;
        }
        int major = Integer.parseInt(m.group(1));
        int minor = m.group(2) != null ? Integer.parseInt(m.group(2)) : 0;
        int patch = m.group(3) != null ? Integer.parseInt(m.group(3)) : 0;
        return new int[] {major, minor, patch};
    }

    private static boolean isRegisteredItem(ModpackKnowledgePort knowledgePort, String itemId) {
        ModpackKnowledgePort.ItemLookupResult res = knowledgePort.inspectItem(itemId, 4);
        if (res == null || res.items().isEmpty()) {
            return false;
        }
        for (ItemIdentity item : res.items()) {
            if (item.registered() && item.itemId().equalsIgnoreCase(itemId)) {
                return true;
            }
        }
        return false;
    }

    private static RecipeRecord selectPrimaryRecipe(List<RecipeRecord> recipes) {
        if (recipes == null || recipes.isEmpty()) {
            return null;
        }
        RecipeRecord best = recipes.get(0);
        for (RecipeRecord r : recipes) {
            if ((r.datapackModifiedOrAdded() || r.overridesVanilla())
                    && !(best.datapackModifiedOrAdded() || best.overridesVanilla())) {
                best = r;
            }
        }
        return best;
    }

    static List<String> summarizeRecipeInputs(RecipeRecord recipe, ModpackKnowledgePort knowledgePort) {
        if (recipe == null) {
            return List.of();
        }
        if (knowledgePort != null) {
            List<String> summary = knowledgePort.getRecipeInputsSummary(recipe, 12);
            if (summary != null && !summary.isEmpty()) {
                return List.copyOf(summary);
            }
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (RecipeIngredientSpec ing : recipe.inputs()) {
            String key;
            if (ing.tagId() != null && !ing.tagId().isEmpty()) {
                key = "#" + ing.tagId();
            } else if (!ing.alternatives().isEmpty()) {
                key = ing.alternatives().get(0).itemId();
            } else if (!ing.rawSummary().isEmpty()) {
                key = ing.rawSummary();
            } else {
                continue;
            }
            counts.merge(key, ing.count(), Integer::sum);
        }
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            out.add(entry.getKey() + " x" + entry.getValue());
        }
        return List.copyOf(out);
    }

    private static Set<String> extractRegistryIds(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        Matcher m = REGISTRY_ITEM_ID_PATTERN.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String candidate = m.group(1);
            if (!isIgnoredScheme(candidate) && candidate.contains(":")) {
                out.add(candidate);
            }
        }
        return out;
    }

    private static boolean isIgnoredScheme(String id) {
        int colon = id.indexOf(':');
        if (colon <= 0) {
            return true;
        }
        String ns = id.substring(0, colon);
        if (NON_ITEM_SCHEMES.contains(ns)) {
            return true;
        }
        // Ignore bare numeric timestamps like 12:30
        if (ns.chars().allMatch(Character::isDigit)) {
            return true;
        }
        return false;
    }

    private static boolean mentionsItemId(String lowerText, String normItemId) {
        return lowerText.contains(normItemId);
    }

    private static boolean mentionsItemOrMaterial(String lowerText, String normItemId) {
        if (lowerText.contains(normItemId)) {
            return true;
        }
        String path = extractPath(normItemId);
        if (path.length() >= 3 && (lowerText.contains(path) || lowerText.contains(path.replace('_', ' ')))) {
            return true;
        }
        List<String> keywords = COMMON_MATERIAL_KEYWORDS.get(normItemId);
        if (keywords != null && matchesAnyMaterialPhrase(lowerText, keywords)) {
            return true;
        }
        return false;
    }

    private static Integer extractMentionedCountForItem(String lowerText, String normItemId) {
        List<String> tokens = new ArrayList<>();
        tokens.add(normItemId);
        String path = extractPath(normItemId);
        if (path.length() >= 3) {
            tokens.add(path.replace('_', ' '));
            tokens.add(path);
        }
        List<String> aliases = COMMON_MATERIAL_KEYWORDS.get(normItemId);
        if (aliases != null) {
            tokens.addAll(aliases);
        }
        for (String tok : tokens) {
            Pattern before = Pattern.compile("(?i)(?<![0-9])(\\d{1,3})\\s*(?:x\\s*|个\\s*)?" + Pattern.quote(tok));
            Matcher mb = before.matcher(lowerText);
            if (mb.find()) {
                return Integer.parseInt(mb.group(1));
            }
            Pattern after = Pattern.compile("(?i)" + Pattern.quote(tok) + "\\s*(?:x|\\*|×)\\s*(\\d{1,3})(?![0-9])");
            Matcher ma = after.matcher(lowerText);
            if (ma.find()) {
                return Integer.parseInt(ma.group(1));
            }
        }
        return null;
    }

    private static boolean matchesAnyMaterialPhrase(String lowerText, List<String> phrases) {
        for (String phrase : phrases) {
            if (phrase.isEmpty()) {
                continue;
            }
            if (isAsciiWord(phrase)) {
                Pattern p = Pattern.compile("(?i)(?<![a-z0-9_])" + Pattern.quote(phrase) + "s?(?![a-z0-9_])");
                if (p.matcher(lowerText).find()) {
                    return true;
                }
            } else if (lowerText.contains(phrase)) {
                return true;
            }
        }
        return false;
    }

    private static boolean anyAcceptedMatchesCategory(Set<String> acceptedItems, String canonicalItem) {
        // e.g. oak_planks matches any *_planks tag member
        if ("minecraft:oak_planks".equals(canonicalItem)) {
            return acceptedItems.stream().anyMatch(id -> id.endsWith("_planks"));
        }
        if ("minecraft:cobblestone".equals(canonicalItem)) {
            return acceptedItems.stream().anyMatch(id -> id.contains("cobblestone") || id.endsWith(":stone"));
        }
        return false;
    }

    private static boolean isAsciiWord(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 127) {
                return false;
            }
        }
        return true;
    }

    private static String extractPath(String itemId) {
        int colon = itemId.indexOf(':');
        return colon >= 0 ? itemId.substring(colon + 1) : itemId;
    }

    private static String normalizeWhitespace(String raw, boolean preserveNewlines) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        boolean prevSpace = false;
        int newlineRun = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '\u00A7' && i + 1 < raw.length()
                    && (!preserveNewlines || (raw.charAt(i + 1) != '\n' && raw.charAt(i + 1) != '\r'))) {
                i++;
                continue;
            }
            if (preserveNewlines && (c == '\n' || c == '\r')) {
                if (c == '\r' && i + 1 < raw.length() && raw.charAt(i + 1) == '\n') {
                    i++;
                }
                if (prevSpace && !sb.isEmpty() && sb.charAt(sb.length() - 1) == ' ') {
                    sb.setLength(sb.length() - 1);
                }
                if (!sb.isEmpty() && newlineRun < 2) {
                    sb.append('\n');
                    newlineRun++;
                }
                prevSpace = true;
            } else if (Character.isISOControl(c) || Character.isWhitespace(c)) {
                if (!prevSpace && !sb.isEmpty()) {
                    sb.append(' ');
                    prevSpace = true;
                }
            } else {
                sb.append(c);
                prevSpace = false;
                newlineRun = 0;
            }
        }
        return sb.toString().trim();
    }

    private static Map<String, List<String>> buildCommonMaterialKeywords() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("minecraft:diamond", List.of("diamond", "钻石"));
        m.put("minecraft:emerald", List.of("emerald", "绿宝石"));
        m.put("minecraft:iron_ingot", List.of("iron ingot", "铁锭"));
        m.put("minecraft:gold_ingot", List.of("gold ingot", "金锭"));
        m.put("minecraft:copper_ingot", List.of("copper ingot", "铜锭"));
        m.put("minecraft:netherite_ingot", List.of("netherite ingot", "下界合金锭"));
        m.put("minecraft:oak_planks", List.of("oak plank", "wooden plank", "wood plank", "橡木木板", "木板"));
        m.put("minecraft:obsidian", List.of("obsidian", "黑曜石"));
        m.put("minecraft:amethyst_shard", List.of("amethyst shard", "紫水晶碎片"));
        m.put("minecraft:blaze_rod", List.of("blaze rod", "烈焰棒"));
        m.put("minecraft:ender_pearl", List.of("ender pearl", "末影珍珠"));
        m.put("minecraft:redstone", List.of("redstone dust", "红石粉"));
        m.put("minecraft:lapis_lazuli", List.of("lapis lazuli", "青金石"));
        m.put("minecraft:quartz", List.of("nether quartz", "下界石英"));
        m.put("minecraft:stick", List.of("wooden stick", "木棍"));
        m.put("minecraft:cobblestone", List.of("cobblestone", "圆石"));
        m.put("minecraft:leather", List.of("leather", "皮革"));
        return Map.copyOf(m);
    }
}
