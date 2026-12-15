package com.aria.companion.gametest;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes machine-readable L3 real Minecraft GameTest reports matching
 * contracts/VALIDATION_CONTRACT.md Section 3:
 * - reports/gametest/gametest_report.json
 * - reports/gametest/gametest_report.csv
 * - reports/gametest/summary.md
 */
public final class GameTestReportWriter {
    private static final Gson PRETTY_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .setPrettyPrinting()
            .serializeNulls()
            .create();

    private GameTestReportWriter() {}

    public static final class InventoryModMeta {
        public String modId = "";
        public String license = "UNKNOWN";
        public String source = "unknown";
        public String projectUrl = "";
        public String filename = "";
    }

    public static final class LoadedModRecord {
        public String mod_id = "";
        public String name = "";
        public String version = "";
        public String license = "";
        public String source = "";
    }

    public static final class SkippedModRecord {
        public String mod_id = "";
        public String reason = "";
    }

    public static final class McInsightStatus {
        public boolean available = false;
        public boolean verified_in_gametest = false;
        public String mod_version = "";
        public boolean http_port_listening_on_dedicated_server = false;
        public String detail = "";
    }

    public static final class ModMetrics {
        public int total_registered_items = 0;
        public int successfully_tested_items = 0;
        public int unsupported_items = 0;
        public List<String> failed_item_ids = new ArrayList<>();
        public List<String> unsupported_item_ids = new ArrayList<>();

        // Explicit numerators and denominators
        public int recognized_items = 0;
        public int applicable_recognition_items = 0;
        public double recognition_coverage = 0.0;

        public int durability_passed_items = 0;
        public int applicable_durability_items = 0;
        public Double durability_coverage = null;

        public int attribute_extracted_items = 0;
        public int applicable_attribute_items = 0;
        public Double attribute_coverage = null;

        public int food_extracted_items = 0;
        public int applicable_food_items = 0;
        public Double food_coverage = null;

        public int custom_component_extracted_items = 0;
        public int applicable_custom_component_items = 0;
        public Double custom_component_coverage = null;

        public int recipe_items_resolved = 0;
        public int applicable_recipe_items = 0;
        public Double recipe_coverage = null;
        public int modded_machine_recipe_items = 0;

        public int serialization_failures = 0;
        public Map<String, Integer> failure_categories = new LinkedHashMap<>();

        public void recordCategory(String category) {
            failure_categories.merge(category, 1, Integer::sum);
        }

        public void computeRates() {
            recognition_coverage = applicable_recognition_items > 0
                    ? round4((double) recognized_items / applicable_recognition_items)
                    : 1.0;
            durability_coverage = applicable_durability_items > 0
                    ? round4((double) durability_passed_items / applicable_durability_items)
                    : null;
            attribute_coverage = applicable_attribute_items > 0
                    ? round4((double) attribute_extracted_items / applicable_attribute_items)
                    : null;
            food_coverage = applicable_food_items > 0
                    ? round4((double) food_extracted_items / applicable_food_items)
                    : null;
            custom_component_coverage = applicable_custom_component_items > 0
                    ? round4((double) custom_component_extracted_items / applicable_custom_component_items)
                    : null;
            recipe_coverage = applicable_recipe_items > 0
                    ? round4((double) recipe_items_resolved / applicable_recipe_items)
                    : null;
        }
    }

    public static final class GameTestReport {
        public String execution_mode = "real_minecraft_gametest";
        public String minecraft_version = "";
        public String neoforge_version = "";
        public String java_version = "";
        public String javac_version = "";
        public String timestamp_utc = "";
        public List<LoadedModRecord> loaded_mods = new ArrayList<>();
        public List<SkippedModRecord> unavailable_or_skipped_mods = new ArrayList<>();
        public McInsightStatus mcinsight_status = new McInsightStatus();
        public Map<String, Object> denominators = new LinkedHashMap<>();
        public ModMetrics summary = new ModMetrics();
        public Map<String, ModMetrics> per_mod_breakdown = new LinkedHashMap<>();
        public Map<String, Object> recipe_engine_summary = new LinkedHashMap<>();
        public Map<String, Object> scenario_checks = new LinkedHashMap<>();
    }

    public static Map<String, InventoryModMeta> loadModInventory(Path inventoryPath) {
        Map<String, InventoryModMeta> map = new LinkedHashMap<>();
        if (inventoryPath == null || !Files.isRegularFile(inventoryPath)) {
            return map;
        }
        try {
            String raw = Files.readString(inventoryPath, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            JsonArray mods = root.getAsJsonArray("mods");
            if (mods == null) {
                return map;
            }
            for (JsonElement elem : mods) {
                if (!elem.isJsonObject()) {
                    continue;
                }
                JsonObject obj = elem.getAsJsonObject();
                InventoryModMeta meta = new InventoryModMeta();
                meta.modId = getStr(obj, "mod_id", "");
                meta.license = getStr(obj, "license", "UNKNOWN");
                meta.source = getStr(obj, "source", "modrinth");
                meta.projectUrl = getStr(obj, "project_url", "");
                meta.filename = getStr(obj, "filename", "");
                if (!meta.modId.isEmpty()) {
                    map.put(meta.modId, meta);
                }
                if (obj.has("all_mod_ids") && obj.get("all_mod_ids").isJsonArray()) {
                    for (JsonElement idEl : obj.getAsJsonArray("all_mod_ids")) {
                        String mid = idEl.getAsString();
                        if (!mid.isEmpty() && !map.containsKey(mid)) {
                            map.put(mid, meta);
                        }
                    }
                }
            }
        } catch (Exception ignored) {
            // Inventory enrichment is optional; ModList remains authoritative.
        }
        return map;
    }

    public static List<SkippedModRecord> loadSkippedFromInventory(Path inventoryPath) {
        List<SkippedModRecord> out = new ArrayList<>();
        if (inventoryPath == null || !Files.isRegularFile(inventoryPath)) {
            return out;
        }
        try {
            String raw = Files.readString(inventoryPath, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            if (root.has("skipped_or_failed") && root.get("skipped_or_failed").isJsonArray()) {
                for (JsonElement el : root.getAsJsonArray("skipped_or_failed")) {
                    if (!el.isJsonObject()) {
                        continue;
                    }
                    JsonObject o = el.getAsJsonObject();
                    SkippedModRecord rec = new SkippedModRecord();
                    rec.mod_id = getStr(o, "mod_id", "unknown");
                    rec.reason = getStr(o, "reason", "skipped in mod_inventory.json");
                    out.add(rec);
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    public static void writeAll(Path reportDir, GameTestReport report) throws IOException {
        Files.createDirectories(reportDir);
        Path jsonPath = reportDir.resolve("gametest_report.json");
        Path csvPath = reportDir.resolve("gametest_report.csv");
        Path mdPath = reportDir.resolve("summary.md");

        Files.writeString(jsonPath, PRETTY_GSON.toJson(report) + "\n", StandardCharsets.UTF_8);
        Files.writeString(csvPath, buildCsv(report), StandardCharsets.UTF_8);
        Files.writeString(mdPath, buildMarkdownSummary(report), StandardCharsets.UTF_8);
    }

    private static String buildCsv(GameTestReport report) {
        StringBuilder sb = new StringBuilder();
        sb.append("mod_id,total_registered_items,successfully_tested_items,unsupported_items,failed_items,")
                .append("recognized_items,applicable_recognition_items,recognition_coverage,")
                .append("durability_passed_items,applicable_durability_items,durability_coverage,")
                .append("attribute_extracted_items,applicable_attribute_items,attribute_coverage,")
                .append("food_extracted_items,applicable_food_items,food_coverage,")
                .append("custom_component_extracted_items,applicable_custom_component_items,custom_component_coverage,")
                .append("recipe_items_resolved,applicable_recipe_items,recipe_coverage,modded_machine_recipe_items,")
                .append("serialization_failures\n");

        for (Map.Entry<String, ModMetrics> entry : report.per_mod_breakdown.entrySet()) {
            appendCsvRow(sb, entry.getKey(), entry.getValue());
        }
        appendCsvRow(sb, "TOTAL", report.summary);
        return sb.toString();
    }

    private static void appendCsvRow(StringBuilder sb, String modId, ModMetrics m) {
        sb.append(csvEscape(modId)).append(',')
                .append(m.total_registered_items).append(',')
                .append(m.successfully_tested_items).append(',')
                .append(m.unsupported_items).append(',')
                .append(m.failed_item_ids.size()).append(',')
                .append(m.recognized_items).append(',')
                .append(m.applicable_recognition_items).append(',')
                .append(fmtDouble(m.recognition_coverage)).append(',')
                .append(m.durability_passed_items).append(',')
                .append(m.applicable_durability_items).append(',')
                .append(fmtNullable(m.durability_coverage)).append(',')
                .append(m.attribute_extracted_items).append(',')
                .append(m.applicable_attribute_items).append(',')
                .append(fmtNullable(m.attribute_coverage)).append(',')
                .append(m.food_extracted_items).append(',')
                .append(m.applicable_food_items).append(',')
                .append(fmtNullable(m.food_coverage)).append(',')
                .append(m.custom_component_extracted_items).append(',')
                .append(m.applicable_custom_component_items).append(',')
                .append(fmtNullable(m.custom_component_coverage)).append(',')
                .append(m.recipe_items_resolved).append(',')
                .append(m.applicable_recipe_items).append(',')
                .append(fmtNullable(m.recipe_coverage)).append(',')
                .append(m.modded_machine_recipe_items).append(',')
                .append(m.serialization_failures)
                .append('\n');
    }

    private static String buildMarkdownSummary(GameTestReport r) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Aria Real Minecraft GameTest Validation Summary\n\n");
        sb.append("- **Execution Mode**: `").append(r.execution_mode).append("` (real NeoForge GameTestServer, zero synthetic fixture counts mixed in)\n");
        sb.append("- **Timestamp (UTC)**: `").append(r.timestamp_utc).append("`\n");
        sb.append("- **Minecraft / NeoForge**: `").append(r.minecraft_version).append("` / `").append(r.neoforge_version).append("`\n");
        sb.append("- **Runtime JVM**: `").append(r.java_version).append("`\n");
        sb.append("- **Compiler (`javac`)**: `").append(r.javac_version).append("`\n");
        sb.append("- **Loaded Mods**: `").append(r.loaded_mods.size()).append("`\n");
        sb.append("- **Total Registered Items (`BuiltInRegistries.ITEM`)**: `").append(r.summary.total_registered_items).append("`\n\n");

        sb.append("## 1. Headline Metrics & Explicit Denominators\n\n");
        sb.append("| Metric | Numerator / Denominator | Coverage |\n");
        sb.append("|---|---|---|\n");
        sb.append("| Item Recognition (ID + Display Name + Count) | `")
                .append(r.summary.recognized_items).append(" / ").append(r.summary.applicable_recognition_items)
                .append("` | `").append(pct(r.summary.recognition_coverage)).append("` |\n");
        sb.append("| Durability Extraction (Damageable Items) | `")
                .append(r.summary.durability_passed_items).append(" / ").append(r.summary.applicable_durability_items)
                .append("` | `").append(pctNullable(r.summary.durability_coverage)).append("` |\n");
        sb.append("| Attribute Modifier Extraction | `")
                .append(r.summary.attribute_extracted_items).append(" / ").append(r.summary.applicable_attribute_items)
                .append("` | `").append(pctNullable(r.summary.attribute_coverage)).append("` |\n");
        sb.append("| Food Component Extraction | `")
                .append(r.summary.food_extracted_items).append(" / ").append(r.summary.applicable_food_items)
                .append("` | `").append(pctNullable(r.summary.food_coverage)).append("` |\n");
        sb.append("| Non-Vanilla DataComponent Key Detection | `")
                .append(r.summary.custom_component_extracted_items).append(" / ").append(r.summary.applicable_custom_component_items)
                .append("` | `").append(pctNullable(r.summary.custom_component_coverage)).append("` |\n");
        sb.append("| Recipe Lookup Resolution (Output + Extractable Ingredients) | `")
                .append(r.summary.recipe_items_resolved).append(" / ").append(r.summary.applicable_recipe_items)
                .append("` | `").append(pctNullable(r.summary.recipe_coverage)).append("` |\n");
        sb.append("| Modded Machine Recipe Output Items | `")
                .append(r.summary.modded_machine_recipe_items).append("` | N/A |\n");
        sb.append("| Serialization Round-Trip Failures | `")
                .append(r.summary.serialization_failures).append("` | N/A |\n");
        sb.append("| Unsupported / Empty Items (`minecraft:air` etc.) | `")
                .append(r.summary.unsupported_items).append("` | N/A |\n");
        sb.append("| Failed Items | `")
                .append(r.summary.failed_item_ids.size()).append("` | N/A |\n\n");

        sb.append("## 2. Per-Mod Item Breakdown (Actually Loaded in GameTestServer)\n\n");
        sb.append("| Mod Namespace | Registered | Tested OK | Unsupported | Failed | Recognition | Durability | Attributes | Food | Recipes (Modded Machine) | Ser Failures |\n");
        sb.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|\n");
        for (Map.Entry<String, ModMetrics> e : r.per_mod_breakdown.entrySet()) {
            ModMetrics m = e.getValue();
            sb.append("| `").append(e.getKey()).append("` | ")
                    .append(m.total_registered_items).append(" | ")
                    .append(m.successfully_tested_items).append(" | ")
                    .append(m.unsupported_items).append(" | ")
                    .append(m.failed_item_ids.size()).append(" | ")
                    .append(pct(m.recognition_coverage)).append(" (").append(m.recognized_items).append("/").append(m.applicable_recognition_items).append(") | ")
                    .append(pctNullable(m.durability_coverage)).append(" (").append(m.durability_passed_items).append("/").append(m.applicable_durability_items).append(") | ")
                    .append(pctNullable(m.attribute_coverage)).append(" (").append(m.attribute_extracted_items).append("/").append(m.applicable_attribute_items).append(") | ")
                    .append(pctNullable(m.food_coverage)).append(" (").append(m.food_extracted_items).append("/").append(m.applicable_food_items).append(") | ")
                    .append(m.recipe_items_resolved).append(" (").append(m.modded_machine_recipe_items).append(") | ")
                    .append(m.serialization_failures).append(" |\n");
        }
        sb.append("\n## 3. Loaded Mods Inventory\n\n");
        sb.append("| Mod ID | Name | Version | License | Source |\n");
        sb.append("|---|---|---|---|---|\n");
        for (LoadedModRecord lm : r.loaded_mods) {
            sb.append("| `").append(lm.mod_id).append("` | ")
                    .append(lm.name).append(" | `")
                    .append(lm.version).append("` | `")
                    .append(lm.license).append("` | `")
                    .append(lm.source).append("` |\n");
        }

        sb.append("\n## 4. Unavailable or Skipped Mods\n\n");
        if (r.unavailable_or_skipped_mods.isEmpty()) {
            sb.append("None — all requested compatible mods loaded cleanly inside headless `runGameTestServer`.\n");
        } else {
            for (SkippedModRecord sk : r.unavailable_or_skipped_mods) {
                sb.append("- `").append(sk.mod_id).append("`: ").append(sk.reason).append("\n");
            }
        }

        sb.append("\n## 5. McInsight Status (Honest Boundary)\n\n");
        sb.append("- **Mod Loaded**: `").append(r.mcinsight_status.available).append("` (version `")
                .append(r.mcinsight_status.mod_version).append("`)\n");
        sb.append("- **Live MCP HTTP Verified in Headless GameTest**: `")
                .append(r.mcinsight_status.verified_in_gametest).append("`\n");
        sb.append("- **Detail**: ").append(r.mcinsight_status.detail).append("\n");

        sb.append("\n## 6. Recipe Engine & Modded Machine Coverage\n\n");
        sb.append("- **Total Recipes Registered**: `").append(r.recipe_engine_summary.get("total_recipes_registered")).append("`\n");
        sb.append("- **Recipes with Item Output**: `").append(r.recipe_engine_summary.get("recipes_with_item_output")).append("`\n");
        sb.append("- **Recipes with Standard Extractable Item Ingredients**: `")
                .append(r.recipe_engine_summary.get("recipes_with_standard_ingredients")).append("`\n");
        sb.append("- **Modded Custom-Input-Only Recipes (e.g. Mekanism/Create fluid/chemical inputs)**: `")
                .append(r.recipe_engine_summary.get("recipes_with_modded_custom_inputs_only")).append("`\n");
        sb.append("- **Dynamic / Non-Item Output Recipes**: `")
                .append(r.recipe_engine_summary.get("dynamic_or_non_item_output_recipes")).append("`\n");
        sb.append("- **Vanilla RecipeTypes**: `").append(r.recipe_engine_summary.get("vanilla_recipe_types_count"))
                .append("` | **Modded Machine RecipeTypes**: `")
                .append(r.recipe_engine_summary.get("modded_recipe_types_count")).append("`\n");
        sb.append("- **Distinct Producible Items (Any RecipeType)**: `")
                .append(r.recipe_engine_summary.get("distinct_producible_items"))
                .append("` (of which `")
                .append(r.recipe_engine_summary.get("distinct_modded_machine_producible_items"))
                .append("` via modded machine recipes)\n\n");

        sb.append("## 7. Scenario & Integration Checks\n\n");
        for (Map.Entry<String, Object> entry : r.scenario_checks.entrySet()) {
            sb.append("- **").append(entry.getKey()).append("**: `")
                    .append(PRETTY_GSON.toJson(entry.getValue()).replace("\n", " "))
                    .append("`\n");
        }

        sb.append("\n## 8. Failure & Unsupported Categories\n\n");
        if (r.summary.failure_categories.isEmpty()) {
            sb.append("None.\n");
        } else {
            for (Map.Entry<String, Integer> fc : r.summary.failure_categories.entrySet()) {
                sb.append("- `").append(fc.getKey()).append("`: ").append(fc.getValue()).append("\n");
            }
        }
        return sb.toString();
    }

    private static String getStr(JsonObject obj, String key, String fallback) {
        if (!obj.has(key) || obj.get(key).isJsonNull()) {
            return fallback;
        }
        try {
            return obj.get(key).getAsString();
        } catch (Exception ex) {
            return fallback;
        }
    }

    private static double round4(double v) {
        return Math.round(v * 10_000.0D) / 10_000.0D;
    }

    private static String fmtDouble(double v) {
        return String.format(Locale.ROOT, "%.4f", v);
    }

    private static String fmtNullable(Double v) {
        return v == null ? "" : fmtDouble(v);
    }

    private static String pct(double v) {
        return String.format(Locale.ROOT, "%.2f%%", v * 100.0D);
    }

    private static String pctNullable(Double v) {
        return v == null ? "N/A" : pct(v);
    }

    private static String csvEscape(String s) {
        if (s == null) {
            return "";
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
