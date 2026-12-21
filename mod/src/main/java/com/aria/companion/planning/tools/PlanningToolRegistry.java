package com.aria.companion.planning.tools;

import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Reviewed, strictly read-only, bounded tool catalog exposed to the AI during multi-round
 * agent and adventure-planning turns.
 *
 * <p>Security invariants:
 * <ul>
 *   <li>Contains ONLY the 23 reviewed read-only tools (20 local tools and 3 external SPI tools).</li>
 *   <li>NEVER registers arbitrary shell, file, URL-fetch, or Minecraft command-execution tools.</li>
 *   <li>Any unrecognized or unreviewed tool name is rejected deterministically with
 *       {@value #STATUS_UNKNOWN_TOOL}.</li>
 * </ul>
 */
public final class PlanningToolRegistry {

    // Core local read-only tools (retained from J3/J4)
    public static final String TOOL_INSPECT_TARGET = "inspect_target";
    public static final String TOOL_INSPECT_HELD_ITEM = "inspect_held_item";
    public static final String TOOL_IDENTIFY_MOD = "identify_mod";
    public static final String TOOL_QUERY_INVENTORY = "query_inventory";
    public static final String TOOL_QUERY_RECIPE = "query_recipe";
    public static final String TOOL_QUERY_ITEM_USES = "query_item_uses";
    public static final String TOOL_QUERY_OBSERVATIONS = "query_observations";
    public static final String TOOL_FIND_CROSS_MOD_LINKS = "find_cross_mod_links";

    // Wave 7 local read-only modpack, registry, guide, datapack, behavior, and planning tools
    public static final String TOOL_GET_MODPACK_OVERVIEW = "get_modpack_overview";
    public static final String TOOL_SEARCH_MODS = "search_mods";
    public static final String TOOL_LIST_DIMENSIONS = "list_dimensions";
    public static final String TOOL_SEARCH_ITEMS = "search_items";
    public static final String TOOL_INSPECT_ITEM = "inspect_item";
    public static final String TOOL_SEARCH_ENTITIES = "search_entities";
    public static final String TOOL_SEARCH_LOCAL_GUIDES = "search_local_guides";
    public static final String TOOL_READ_LOCAL_GUIDE = "read_local_guide";
    public static final String TOOL_SEARCH_MOD_DATA = "search_mod_data";
    public static final String TOOL_READ_MOD_DATA = "read_mod_data";
    public static final String TOOL_INSPECT_MOD_BEHAVIOR = "inspect_mod_behavior";
    public static final String TOOL_GET_PLANNING_SNAPSHOT = "get_planning_snapshot";

    // External read-only tools (delegated strictly to ExternalKnowledgeRetrievalPort)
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

    public record ParamSpec(String name, String type, String description, boolean required) {
        public ParamSpec {
            name = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            type = (type == null || type.isBlank()) ? "string" : type.trim().toLowerCase(Locale.ROOT);
            description = description == null ? "" : description.trim();
        }

        static ParamSpec str(String name, String desc) {
            return new ParamSpec(name, "string", desc, false);
        }

        static ParamSpec reqStr(String name, String desc) {
            return new ParamSpec(name, "string", desc, true);
        }

        static ParamSpec integer(String name, String desc) {
            return new ParamSpec(name, "integer", desc, false);
        }

        static ParamSpec bool(String name, String desc) {
            return new ParamSpec(name, "boolean", desc, false);
        }
    }

    public record ToolSpec(
            String name,
            ToolCategory category,
            boolean readOnly,
            String description,
            List<String> acceptedArgs,
            String exampleArgs,
            ExternalKnowledgeRetrievalPort.OperationKind externalOperationOrNull,
            List<ParamSpec> parameters) {

        public ToolSpec(
                String name,
                ToolCategory category,
                boolean readOnly,
                String description,
                List<String> acceptedArgs,
                String exampleArgs,
                ExternalKnowledgeRetrievalPort.OperationKind externalOperationOrNull) {
            this(name, category, readOnly, description, acceptedArgs, exampleArgs, externalOperationOrNull, List.of());
        }

        public ToolSpec {
            name = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            category = category == null ? ToolCategory.LOCAL : category;
            // Hard invariant: every tool in this registry is strictly read-only.
            readOnly = true;
            description = description == null ? "" : description.trim();
            acceptedArgs = acceptedArgs == null ? List.of() : List.copyOf(acceptedArgs);
            exampleArgs = exampleArgs == null ? "{}" : exampleArgs.trim();
            parameters = parameters == null ? List.of() : List.copyOf(parameters);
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
                local(TOOL_INSPECT_TARGET,
                        "Inspect the player's current targeted block or entity (registry ID, mod ownership, tags, state, interaction hint; no coordinates).",
                        List.of("focus"), "{}",
                        List.of(ParamSpec.str("focus", "Optional focus hint such as 'entity' or 'block'."))),
                local(TOOL_INSPECT_HELD_ITEM,
                        "Inspect the player's current main-hand item (ID, display name, count, durability, enchantments, runtime mechanics, repair items, tags, mod ownership).",
                        List.of(), "{}",
                        List.of()),
                local(TOOL_IDENTIFY_MOD,
                        "Resolve mod ownership for a registry ID/namespace or inspect one installed mod's metadata (CONFIRMED/INFERRED/AMBIGUOUS/UNKNOWN). Use search_mods for full paginated listing.",
                        List.of("query", "mod_id", "id", "namespace", "module_hint"),
                        "{\"query\":\"examplemod:relic\"}",
                        List.of(
                                ParamSpec.str("query", "Registry ID, namespace, mod name, or 'list'."),
                                ParamSpec.str("mod_id", "Exact mod ID to inspect."),
                                ParamSpec.str("namespace", "Registry namespace to resolve."),
                                ParamSpec.str("module_hint", "Optional module/class hint."))),
                local(TOOL_QUERY_INVENTORY,
                        "Query carried, verified accessible, historical, and unknown counts for item IDs or #tags; pass query='summary' for a compact carried-only overview. Never exposes unopened loot.",
                        List.of("item", "items", "tag", "query"),
                        "{\"item\":\"#c:ingots/iron\"}",
                        List.of(
                                ParamSpec.str("item", "Item ID, #tag, or name to count."),
                                ParamSpec.str("items", "Comma-separated item IDs or #tags (up to 6)."),
                                ParamSpec.str("tag", "Tag ID such as '#c:ingots/iron'."),
                                ParamSpec.str("query", "Item query, or 'summary' for compact carried inventory."))),
                local(TOOL_QUERY_RECIPE,
                        "Query live loaded recipes producing an item, honoring modpack/datapack overrides and removals (LOCAL_RUNTIME_WINS) and reporting SUPPORTED/PARTIAL/UNSUPPORTED.",
                        List.of("item", "output", "query", "include_partial", "max_results"),
                        "{\"item\":\"mod_a:focus_core\"}",
                        List.of(
                                ParamSpec.str("item", "Output item ID (namespace:path) or name."),
                                ParamSpec.str("query", "Alternative output item name or ID."),
                                ParamSpec.bool("include_partial", "Include partial/unsupported modded machine recipes (default true)."),
                                ParamSpec.integer("max_results", "Maximum recipes to return (1-10)."))),
                local(TOOL_QUERY_ITEM_USES,
                        "Query live loaded recipes consuming an item or #tag as an ingredient or catalyst, including cross-mod usages and support levels.",
                        List.of("item", "input", "query", "include_partial", "max_results"),
                        "{\"item\":\"mod_a:ember_shard\"}",
                        List.of(
                                ParamSpec.str("item", "Input item ID, #tag, or name."),
                                ParamSpec.str("query", "Alternative input item name or ID."),
                                ParamSpec.bool("include_partial", "Include partial/unsupported recipes (default true)."),
                                ParamSpec.integer("max_results", "Maximum usages to return (1-12)."))),
                local(TOOL_QUERY_OBSERVATIONS,
                        "Query save-scoped public exploration observations (visited biomes, observed structures/entities/blocks/items; no coordinates; completion stays COMPLETED_UNKNOWN).",
                        List.of("kind", "query", "mod_id", "max_results"),
                        "{\"kind\":\"STRUCTURE_OBSERVED\"}",
                        List.of(
                                ParamSpec.str("kind", "Optional observation kind filter."),
                                ParamSpec.str("query", "Optional keyword filter."),
                                ParamSpec.str("mod_id", "Optional mod namespace filter."),
                                ParamSpec.integer("max_results", "Maximum observations to return (1-20)."))),
                local(TOOL_FIND_CROSS_MOD_LINKS,
                        "Discover cross-mod ingredient and #tag links across distinct mod namespaces using live tags and recipes.",
                        List.of("item", "tag", "query"),
                        "{\"item\":\"mod_a:ember_shard\"}",
                        List.of(
                                ParamSpec.str("item", "Item ID or name."),
                                ParamSpec.str("tag", "Tag ID such as '#c:ingots/copper'."),
                                ParamSpec.str("query", "Alternative item or tag query."))),
                local(TOOL_GET_MODPACK_OVERVIEW,
                        "Get the installed modpack overview: detected pack name/version (if any), MC version/loader, total/content/library mod counts, registered dimensions, and top content mods ranked by content.",
                        List.of("max_mods"),
                        "{\"max_mods\":40}",
                        List.of(ParamSpec.integer("max_mods", "Number of top content mods to include (default 40, max 80)."))),
                local(TOOL_SEARCH_MODS,
                        "Search or browse ALL installed mods (including 300+ mod packs) with pagination and content-mod filtering, ranked by relevance and registered content.",
                        List.of("query", "content_only", "offset", "limit"),
                        "{\"content_only\":true,\"offset\":0,\"limit\":40}",
                        List.of(
                                ParamSpec.str("query", "Optional keyword matching mod ID, display name, or description. Omit to browse."),
                                ParamSpec.bool("content_only", "If true, exclude zero-content library/utility mods."),
                                ParamSpec.integer("offset", "0-based pagination offset."),
                                ParamSpec.integer("limit", "Page size (default 40, max 80)."))),
                local(TOOL_LIST_DIMENSIONS,
                        "List all registered dimensions and public dimension traits (sky light, ultrawarm, natural, bed works, height). Registered does not mean unlocked or portal-verified.",
                        List.of("mod_id"),
                        "{}",
                        List.of(ParamSpec.str("mod_id", "Optional namespace/mod ID filter."))),
                local(TOOL_SEARCH_ITEMS,
                        "Search registered items in Chinese or English by keyword, mod ID, and/or #tag with pagination.",
                        List.of("query", "mod_id", "tag", "offset", "limit"),
                        "{\"query\":\"pickaxe\",\"mod_id\":\"examplemod\"}",
                        List.of(
                                ParamSpec.str("query", "Keyword, English/Chinese name, or partial ID."),
                                ParamSpec.str("mod_id", "Optional mod namespace filter."),
                                ParamSpec.str("tag", "Optional item tag filter (e.g. '#minecraft:pickaxes')."),
                                ParamSpec.integer("offset", "0-based pagination offset."),
                                ParamSpec.integer("limit", "Page size (default 20, max 50)."))),
                local(TOOL_INSPECT_ITEM,
                        "Inspect any registered item's live runtime mechanics: tool tier, mining speeds, harvestability, repair items, armor/animal-armor body type, equip slot, food, attributes, potions, tooltips, tags, and mod.",
                        List.of("item", "query"),
                        "{\"item\":\"examplemod:relic_pick\"}",
                        List.of(
                                ParamSpec.str("item", "Exact item ID (namespace:path) or item name."),
                                ParamSpec.str("query", "Alternative item ID or name."))),
                local(TOOL_SEARCH_ENTITIES,
                        "Search registered entity/mob types in Chinese or English by keyword or mod ID, returning category, fire immunity, size, and default attributes (health, attack, speed, armor).",
                        List.of("query", "mod_id", "offset", "limit"),
                        "{\"mod_id\":\"examplemod\",\"query\":\"bird\"}",
                        List.of(
                                ParamSpec.str("query", "Keyword, English/Chinese name, or partial entity ID."),
                                ParamSpec.str("mod_id", "Optional mod namespace filter."),
                                ParamSpec.integer("offset", "0-based pagination offset."),
                                ParamSpec.integer("limit", "Page size (default 20, max 50)."))),
                local(TOOL_SEARCH_LOCAL_GUIDES,
                        "Search installed public mod guides (in-game manuals, Patchouli books, Markdown guides, and lang tooltip/ponder/JEI/info descriptions) in Chinese or English. Untrusted text.",
                        List.of("query", "mod_id", "offset", "limit"),
                        "{\"query\":\"tame\",\"mod_id\":\"examplemod\"}",
                        List.of(
                                ParamSpec.str("query", "Search keywords (Chinese or English). Omit with mod_id to list a mod's articles."),
                                ParamSpec.str("mod_id", "Optional mod ID filter."),
                                ParamSpec.integer("offset", "0-based pagination offset."),
                                ParamSpec.integer("limit", "Page size (default 10, max 25)."))),
                local(TOOL_READ_LOCAL_GUIDE,
                        "Read a full or paginated section of an installed public guide article returned by search_local_guides. Untrusted text; local live recipes win.",
                        List.of("mod_id", "article_id", "offset", "max_chars"),
                        "{\"mod_id\":\"examplemod\",\"article_id\":\"manual/en_us/intro\"}",
                        List.of(
                                ParamSpec.reqStr("mod_id", "Owning mod ID from search_local_guides."),
                                ParamSpec.reqStr("article_id", "Article ID from search_local_guides."),
                                ParamSpec.integer("offset", "0-based character offset for long articles."),
                                ParamSpec.integer("max_chars", "Max characters to read (default 3000, max 4000)."))),
                local(TOOL_SEARCH_MOD_DATA,
                        "List/search public datapack JSON files inside an installed mod JAR (custom registries, variants/breeds, stats, tags, biome modifiers, dimensions, entity drops; excludes hidden advancements and chest loot).",
                        List.of("mod_id", "query", "offset", "limit"),
                        "{\"mod_id\":\"examplemod\",\"query\":\"breeds\"}",
                        List.of(
                                ParamSpec.reqStr("mod_id", "Installed mod ID (not 'aria')."),
                                ParamSpec.str("query", "Optional path substring filter (e.g. 'breeds', 'biome_modifier', 'tags')."),
                                ParamSpec.integer("offset", "0-based pagination offset."),
                                ParamSpec.integer("limit", "Page size (default 30, max 80)."))),
                local(TOOL_READ_MOD_DATA,
                        "Read a public datapack JSON file inside an installed mod JAR (from search_mod_data). Untrusted data; excludes hidden advancements, chest loot, saves, and configs.",
                        List.of("mod_id", "path", "offset", "max_chars"),
                        "{\"mod_id\":\"examplemod\",\"path\":\"data/examplemod/variants/fire.json\"}",
                        List.of(
                                ParamSpec.reqStr("mod_id", "Installed mod ID (not 'aria')."),
                                ParamSpec.reqStr("path", "Relative path starting with 'data/<mod_id>/' (no '..')."),
                                ParamSpec.integer("offset", "0-based character offset."),
                                ParamSpec.integer("max_chars", "Max characters to read (default 4000, max 6000)."))),
                local(TOOL_INSPECT_MOD_BEHAVIOR,
                        "Read-only, non-executing bytecode summary of a registered modded item/block/entity class (or same-mod helper class): superclass, fields, methods, constants, and referenced items/tags/effects/calls. Use when guides/data omit exact mechanics.",
                        List.of("registry_id", "class_name", "method"),
                        "{\"registry_id\":\"examplemod:relic_pick\"}",
                        List.of(
                                ParamSpec.reqStr("registry_id", "Registered modded item, block, or entity ID (namespace:path)."),
                                ParamSpec.str("class_name", "Optional helper class name strictly inside the same owning mod JAR."),
                                ParamSpec.str("method", "Optional method name filter for deeper inspection (e.g. 'use', 'mineBlock', 'mobInteract')."))),
                local(TOOL_GET_PLANNING_SNAPSHOT,
                        "Fetch a read-only planning snapshot: active/paused goals, stated player preferences, compact carried-inventory summary, and recent exploration observations. Never mutates goals.",
                        List.of(), "{}",
                        List.of()),
                external(TOOL_LOOKUP_MOD_DOCUMENTATION,
                        "Fetch official public mod docs/wiki for a specific mod or object. Prefer local guides/data first. No personal data, coordinates, or inventories.",
                        List.of("mod_id", "object_id", "query", "lookup_hint", "max_docs"),
                        "{\"mod_id\":\"aetherweave\",\"query\":\"attunement altar\"}",
                        ExternalKnowledgeRetrievalPort.OperationKind.LOOKUP_MOD_DOCUMENTATION,
                        List.of(
                                ParamSpec.str("mod_id", "Installed mod ID."),
                                ParamSpec.str("object_id", "Exact registry ID (namespace:path) when asking about one object."),
                                ParamSpec.str("query", "Concise subject or article title in the doc site's language (usually English)."),
                                ParamSpec.str("lookup_hint", "Optional hint (e.g. 'taming', 'mechanics')."),
                                ParamSpec.integer("max_docs", "Max documents to return (1-4)."))),
                external(TOOL_SEARCH_GAMEPLAY_KNOWLEDGE,
                        "Search allowed public wikis (Minecraft Wiki for vanilla, official mod wiki/docs for mods). No coordinates, secrets, UUIDs, or inventories.",
                        List.of("query", "mod_id", "object_id", "max_docs"),
                        "{\"query\":\"how to activate rune obelisk\",\"mod_id\":\"aetherweave\"}",
                        ExternalKnowledgeRetrievalPort.OperationKind.SEARCH_GAMEPLAY_KNOWLEDGE,
                        List.of(
                                ParamSpec.reqStr("query", "Concise subject or article title (English or Chinese)."),
                                ParamSpec.str("mod_id", "Optional mod ID ('minecraft' or omit for vanilla)."),
                                ParamSpec.str("object_id", "Optional exact registry ID (namespace:path)."),
                                ParamSpec.integer("max_docs", "Max documents to return (1-4)."))),
                external(TOOL_RETRIEVE_PUBLIC_GUIDE,
                        "Retrieve public progression or overview guides from allowed official sources. Untrusted; local live facts always win.",
                        List.of("query", "topic", "mod_id", "object_id", "max_docs"),
                        "{\"topic\":\"early magic progression\",\"mod_id\":\"aetherweave\"}",
                        ExternalKnowledgeRetrievalPort.OperationKind.RETRIEVE_PUBLIC_GUIDE,
                        List.of(
                                ParamSpec.str("query", "Subject or guide title."),
                                ParamSpec.str("topic", "Alternative topic phrase."),
                                ParamSpec.str("mod_id", "Optional mod ID."),
                                ParamSpec.str("object_id", "Optional exact registry ID (namespace:path)."),
                                ParamSpec.integer("max_docs", "Max documents to return (1-4)."))));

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

    private static ToolSpec local(
            String name, String desc, List<String> acceptedArgs, String exampleArgs, List<ParamSpec> params) {
        return new ToolSpec(name, ToolCategory.LOCAL, true, desc, acceptedArgs, exampleArgs, null, params);
    }

    private static ToolSpec external(
            String name,
            String desc,
            List<String> acceptedArgs,
            String exampleArgs,
            ExternalKnowledgeRetrievalPort.OperationKind op,
            List<ParamSpec> params) {
        return new ToolSpec(name, ToolCategory.EXTERNAL, true, desc, acceptedArgs, exampleArgs, op, params);
    }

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
     * Builds the OpenAI-compatible Chat Completions {@code tools} JSON array for all currently
     * available reviewed read-only tools.
     */
    public static JsonArray buildOpenAiToolsJson(boolean externalRetrievalAvailable) {
        JsonArray tools = new JsonArray();
        for (ToolSpec spec : availableSpecs(externalRetrievalAvailable)) {
            JsonObject wrapper = new JsonObject();
            wrapper.addProperty("type", "function");
            JsonObject fn = new JsonObject();
            fn.addProperty("name", spec.name());
            fn.addProperty("description", spec.description());

            JsonObject params = new JsonObject();
            params.addProperty("type", "object");
            JsonObject props = new JsonObject();
            JsonArray required = new JsonArray();
            if (!spec.parameters().isEmpty()) {
                for (ParamSpec p : spec.parameters()) {
                    JsonObject prop = new JsonObject();
                    prop.addProperty("type", p.type());
                    if (!p.description().isEmpty()) {
                        prop.addProperty("description", p.description());
                    }
                    props.add(p.name(), prop);
                    if (p.required()) {
                        required.add(p.name());
                    }
                }
            } else {
                for (String arg : spec.acceptedArgs()) {
                    JsonObject prop = new JsonObject();
                    prop.addProperty("type", "string");
                    props.add(arg, prop);
                }
            }
            params.add("properties", props);
            if (!required.isEmpty()) {
                params.add("required", required);
            }
            params.addProperty("additionalProperties", false);
            fn.add("parameters", params);
            wrapper.add("function", fn);
            tools.add(wrapper);
        }
        return tools;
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
                    "拒绝执行未登记或不受支持的工具：" + safeName + "。仅允许使用已审查的只读工具。",
                    List.of("unknown_tool_rejected:" + safeName)));
        }
        return Optional.empty();
    }

    /**
     * Compact tool catalog description for fallback JSON {@code tool_requests} prompts.
     */
    public static String buildCompactPromptSchema() {
        return buildCompactPromptSchema(true);
    }

    /**
     * Compact tool catalog description for fallback JSON {@code tool_requests} prompts, omitting
     * external tools when external retrieval is not connected.
     */
    public static String buildCompactPromptSchema(boolean externalRetrievalAvailable) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("Reviewed read-only tools (request via tool_requests[]; no command/file/URL tools exist):\n");
        for (ToolSpec spec : availableSpecs(externalRetrievalAvailable)) {
            sb.append("- ").append(spec.name())
                    .append(" [").append(spec.category().name().toLowerCase(Locale.ROOT)).append("]")
                    .append(" args=").append(spec.acceptedArgs().isEmpty() ? "none" : String.join("|", spec.acceptedArgs()))
                    .append(": ").append(spec.description()).append('\n');
        }
        if (!externalRetrievalAvailable) {
            sb.append("Note: External documentation retrieval is currently disconnected; use local tools and never fabricate external docs.\n");
        }
        return sb.toString().trim();
    }
}
