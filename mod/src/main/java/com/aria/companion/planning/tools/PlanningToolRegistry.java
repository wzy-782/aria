package com.aria.companion.planning.tools;

import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Reviewed, strictly read-only, bounded tool catalog exposed to the AI during multi-round
 * adventure planning.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Contains ONLY the 11 reviewed read-only tools (8 local Team B / J3 tools and 3 external
 *       Team F SPI tools).</li>
 *   <li>NEVER registers arbitrary shell, file, URL-fetch, or Minecraft command-execution tools.</li>
 *   <li>Any unrecognized or unreviewed tool name is rejected deterministically with
 *       {@value #STATUS_UNKNOWN_TOOL}.</li>
 * </ul>
 */
public final class PlanningToolRegistry {

    // Local read-only tools (Team B + J3 ports)
    public static final String TOOL_INSPECT_TARGET = "inspect_target";
    public static final String TOOL_INSPECT_HELD_ITEM = "inspect_held_item";
    public static final String TOOL_IDENTIFY_MOD = "identify_mod";
    public static final String TOOL_QUERY_INVENTORY = "query_inventory";
    public static final String TOOL_QUERY_RECIPE = "query_recipe";
    public static final String TOOL_QUERY_ITEM_USES = "query_item_uses";
    public static final String TOOL_QUERY_OBSERVATIONS = "query_observations";
    public static final String TOOL_FIND_CROSS_MOD_LINKS = "find_cross_mod_links";

    // External read-only tools (delegated strictly to Team F's ExternalKnowledgeRetrievalPort)
    public static final String TOOL_LOOKUP_MOD_DOCUMENTATION = "lookup_mod_documentation";
    public static final String TOOL_SEARCH_GAMEPLAY_KNOWLEDGE = "search_gameplay_knowledge";
    public static final String TOOL_RETRIEVE_PUBLIC_GUIDE = "retrieve_public_guide";

    // Canonical status codes shared by registry and executor
    public static final String STATUS_OK = "OK";
    public static final String STATUS_UNKNOWN_TOOL = "UNKNOWN_TOOL";
    public static final String STATUS_CANCELLED = "CANCELLED";
    public static final String STATUS_TOOL_BUDGET_EXCEEDED = "TOOL_BUDGET_EXCEEDED";
    public static final String STATUS_EXTERNAL_RETRIEVAL_BUDGET_EXCEEDED = "EXTERNAL_RETRIEVAL_BUDGET_EXCEEDED";
    public static final String STATUS_EXTERNAL_SERVICE_UNAVAILABLE = "EXTERNAL_SERVICE_UNAVAILABLE";
    public static final String STATUS_EXTERNAL_PRIVACY_REFUSED = "EXTERNAL_PRIVACY_REFUSED";
    public static final String STATUS_EXTERNAL_DISABLED_BY_POLICY = "EXTERNAL_DISABLED_BY_POLICY";

    public enum ToolCategory {
        LOCAL,
        EXTERNAL
    }

    public record ToolSpec(
            String name,
            ToolCategory category,
            boolean readOnly,
            String description,
            List<String> acceptedArgs,
            String exampleArgs,
            ExternalKnowledgeRetrievalPort.OperationKind externalOperationOrNull) {

        public ToolSpec {
            name = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            category = category == null ? ToolCategory.LOCAL : category;
            // Hard invariant: every planning tool in this registry is strictly read-only.
            readOnly = true;
            description = description == null ? "" : description.trim();
            acceptedArgs = acceptedArgs == null ? List.of() : List.copyOf(acceptedArgs);
            exampleArgs = exampleArgs == null ? "{}" : exampleArgs.trim();
        }

        public boolean isExternal() {
            return category == ToolCategory.EXTERNAL;
        }

        public boolean isLocal() {
            return category == ToolCategory.LOCAL;
        }
    }

    private static final List<ToolSpec> ALL_SPECS;
    private static final Map<String, ToolSpec> SPEC_BY_NAME;
    private static final List<String> ALL_NAMES;
    private static final List<String> LOCAL_NAMES;
    private static final List<String> EXTERNAL_NAMES;

    static {
        List<ToolSpec> specs = List.of(
                new ToolSpec(
                        TOOL_INSPECT_TARGET,
                        ToolCategory.LOCAL,
                        true,
                        "Inspect the player's current crosshair-targeted block, entity, or perceived object (registry ID, mod ownership, tags, state, interaction hint; never returns coordinates).",
                        List.of("focus"),
                        "{}",
                        null),
                new ToolSpec(
                        TOOL_INSPECT_HELD_ITEM,
                        ToolCategory.LOCAL,
                        true,
                        "Inspect the player's main-hand item (exact item ID, display name, count, durability, enchantments, safe component summary, tags, and mod ownership).",
                        List.of(),
                        "{}",
                        null),
                new ToolSpec(
                        TOOL_IDENTIFY_MOD,
                        ToolCategory.LOCAL,
                        true,
                        "Resolve mod ownership for a registry ID/namespace or inspect installed mod metadata (CONFIRMED/INFERRED/AMBIGUOUS/UNKNOWN); omit query or pass 'list' to list installed mods.",
                        List.of("query", "mod_id", "id", "namespace", "module_hint"),
                        "{\"query\":\"examplemod:relic\"}",
                        null),
                new ToolSpec(
                        TOOL_QUERY_INVENTORY,
                        ToolCategory.LOCAL,
                        true,
                        "Query carried, verified accessible, historical, and unknown counts for specific item IDs or #tags (stack-projected; never exposes unopened loot or full backpack dumps).",
                        List.of("item", "items", "tag", "query"),
                        "{\"item\":\"#c:ingots/iron\"}",
                        null),
                new ToolSpec(
                        TOOL_QUERY_RECIPE,
                        ToolCategory.LOCAL,
                        true,
                        "Query live loaded recipes producing an item or query, honoring active modpack/datapack overrides and removals (LOCAL_RUNTIME_WINS) and reporting SUPPORTED/PARTIAL/UNSUPPORTED honestly.",
                        List.of("item", "output", "query", "include_partial", "max_results"),
                        "{\"item\":\"mod_a:focus_core\"}",
                        null),
                new ToolSpec(
                        TOOL_QUERY_ITEM_USES,
                        ToolCategory.LOCAL,
                        true,
                        "Query live loaded recipes that consume an item or #tag as an ingredient or catalyst, surfacing cross-mod usages and recipe support levels.",
                        List.of("item", "input", "query", "include_partial", "max_results"),
                        "{\"item\":\"mod_a:ember_shard\"}",
                        null),
                new ToolSpec(
                        TOOL_QUERY_OBSERVATIONS,
                        ToolCategory.LOCAL,
                        true,
                        "Query save-scoped public exploration observations (visited biomes, observed structures/landmarks/entities/blocks/items; zero coordinates; structure completion stays COMPLETED_UNKNOWN).",
                        List.of("kind", "query", "mod_id", "max_results"),
                        "{\"kind\":\"STRUCTURE_OBSERVED\"}",
                        null),
                new ToolSpec(
                        TOOL_FIND_CROSS_MOD_LINKS,
                        ToolCategory.LOCAL,
                        true,
                        "Discover cross-mod ingredient and #tag links across distinct mod namespaces by combining complete tag membership resolution with live recipe usage lookup.",
                        List.of("item", "tag", "query"),
                        "{\"item\":\"mod_a:ember_shard\"}",
                        null),
                new ToolSpec(
                        TOOL_LOOKUP_MOD_DOCUMENTATION,
                        ToolCategory.EXTERNAL,
                        true,
                        "Look up external mod documentation/wiki for an unfamiliar mod or object; put the specific subject or article title in query (in the docs' language, e.g. English name for English mod wikis) and pass object_id (namespace:path) for a specific item, block, or entity (privacy-scrubbed; untrusted reference, local runtime wins).",
                        List.of("mod_id", "object_id", "query", "lookup_hint", "max_docs"),
                        "{\"mod_id\":\"aetherweave\",\"query\":\"attunement altar\"}",
                        ExternalKnowledgeRetrievalPort.OperationKind.LOOKUP_MOD_DOCUMENTATION),
                new ToolSpec(
                        TOOL_SEARCH_GAMEPLAY_KNOWLEDGE,
                        ToolCategory.EXTERNAL,
                        true,
                        "Search public Minecraft/mod gameplay wikis; put the specific subject or article title in query (English for English mod wikis, Chinese or English for vanilla) and pass object_id (namespace:path) when asking about a specific item, block, or entity (no coordinates, UUIDs, secrets, or inventory dumps; untrusted reference).",
                        List.of("query", "mod_id", "object_id", "max_docs"),
                        "{\"query\":\"how to activate rune obelisk\",\"mod_id\":\"aetherweave\"}",
                        ExternalKnowledgeRetrievalPort.OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE),
                new ToolSpec(
                        TOOL_RETRIEVE_PUBLIC_GUIDE,
                        ToolCategory.EXTERNAL,
                        true,
                        "Retrieve a public progression or mechanic guide; put the specific subject, mechanic, or article title in query/topic (in the docs' language, e.g. English for English mod wikis, Chinese or English for vanilla) and pass object_id (namespace:path) when targeting a specific item, block, or entity (untrusted reference; local runtime wins).",
                        List.of("query", "topic", "mod_id", "object_id", "max_docs"),
                        "{\"topic\":\"early magic progression\",\"mod_id\":\"aetherweave\"}",
                        ExternalKnowledgeRetrievalPort.OperationKind.RETRIEVE_PUBLIC_GUIDE));

        ALL_SPECS = List.copyOf(specs);
        Map<String, ToolSpec> byName = new LinkedHashMap<>();
        List<String> all = new ArrayList<>(specs.size());
        List<String> local = new ArrayList<>();
        List<String> external = new ArrayList<>();
        for (ToolSpec spec : specs) {
            byName.put(spec.name(), spec);
            all.add(spec.name());
            if (spec.isExternal()) {
                external.add(spec.name());
            } else {
                local.add(spec.name());
            }
        }
        SPEC_BY_NAME = Collections.unmodifiableMap(byName);
        ALL_NAMES = List.copyOf(all);
        LOCAL_NAMES = List.copyOf(local);
        EXTERNAL_NAMES = List.copyOf(external);
    }

    private PlanningToolRegistry() {}

    public static List<ToolSpec> allSpecs() {
        return ALL_SPECS;
    }

    public static List<ToolSpec> availableSpecs(boolean externalRetrievalAvailable) {
        if (externalRetrievalAvailable) {
            return ALL_SPECS;
        }
        List<ToolSpec> localOnly = new ArrayList<>(LOCAL_NAMES.size());
        for (ToolSpec spec : ALL_SPECS) {
            if (spec.isLocal()) {
                localOnly.add(spec);
            }
        }
        return List.copyOf(localOnly);
    }

    public static List<String> allToolNames() {
        return ALL_NAMES;
    }

    public static List<String> localToolNames() {
        return LOCAL_NAMES;
    }

    public static List<String> externalToolNames() {
        return EXTERNAL_NAMES;
    }

    public static List<String> availableToolNames(boolean externalRetrievalAvailable) {
        return externalRetrievalAvailable ? ALL_NAMES : LOCAL_NAMES;
    }

    public static Optional<ToolSpec> find(String rawToolName) {
        if (rawToolName == null || rawToolName.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(SPEC_BY_NAME.get(rawToolName.trim().toLowerCase(Locale.ROOT)));
    }

    public static boolean isRegistered(String rawToolName) {
        return find(rawToolName).isPresent();
    }

    public static boolean isExternalTool(String rawToolName) {
        return find(rawToolName).map(ToolSpec::isExternal).orElse(false);
    }

    /**
     * Validates a {@link PlanningToolRequest} against the strict reviewed catalog, returning a
     * ready-to-return {@value #STATUS_UNKNOWN_TOOL} rejection if unregistered.
     */
    public static Optional<PlanningToolResult> rejectIfUnknown(PlanningToolRequest request) {
        if (request == null) {
            return Optional.of(PlanningToolResult.rejected(
                    "tool-call",
                    "",
                    STATUS_UNKNOWN_TOOL,
                    "工具请求为空，已拒绝执行未登记工具。",
                    List.of("unknown_tool_rejected:null_request")));
        }
        String normalized = request.toolName() == null ? "" : request.toolName().trim().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty() || !SPEC_BY_NAME.containsKey(normalized)) {
            String safeName = normalized.isEmpty() ? "<blank>" : normalized;
            return Optional.of(PlanningToolResult.rejected(
                    request.callId(),
                    normalized,
                    STATUS_UNKNOWN_TOOL,
                    "拒绝执行未登记或不受支持的工具：" + safeName + "。规划仅允许使用已审查的只读工具。",
                    List.of("unknown_tool_rejected:" + safeName)));
        }
        return Optional.empty();
    }

    /**
     * Compact tool catalog description for embedding into the AI planning model prompt.
     */
    public static String buildCompactPromptSchema() {
        return buildCompactPromptSchema(true);
    }

    /**
     * Compact tool catalog description for embedding into the AI planning model prompt, omitting
     * external Team F tools when external retrieval is not connected.
     */
    public static String buildCompactPromptSchema(boolean externalRetrievalAvailable) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("Reviewed read-only planning tools (request via tool_requests[]; no command/file/URL tools exist):\n");
        for (ToolSpec spec : availableSpecs(externalRetrievalAvailable)) {
            sb.append("- ").append(spec.name())
                    .append(" [").append(spec.category().name().toLowerCase(Locale.ROOT)).append("]")
                    .append(" args=").append(spec.acceptedArgs().isEmpty() ? "none" : String.join("|", spec.acceptedArgs()))
                    .append(": ").append(spec.description()).append('\n');
        }
        if (!externalRetrievalAvailable) {
            sb.append("Note: External documentation retrieval is currently disconnected; rely only on local tools and local facts without fabricating docs.\n");
        }
        return sb.toString().trim();
    }
}
