import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ItemUsageEntry;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MaterialShortfallEntry;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.aria.companion.runtime.JavaTurnRuntime;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.RuntimeMXBean;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.zip.GZIPInputStream;

/**
 * Pure-Java 21 real-class performance and correctness benchmark runner for Aria H-Benchmark.
 *
 * <p>Exercises unmodified Aria production classes compiled in the target baseline JAR:
 * {@link LocalModpackKnowledgeService}, {@link SaveScopedInventoryService},
 * {@link DefaultInformationVisibilityPolicy}, {@link DefaultTurnEvidenceProvider},
 * {@link ProtocolConstants#GSON}, {@link OpenAiCompatibleCloudProvider}, {@link JavaTurnRuntime},
 * and {@link AriaBridgeService}.
 *
 * <p>Benchmarking discipline:
 * <ul>
 *   <li>Loads the {@code h-benchmark-fixture-v1} JSON/JSON.GZ fixture into immutable Java protocol
 *       objects strictly BEFORE any timer starts (zero file I/O or JSON parsing inside timed spans).</li>
 *   <li>Uses monotonic {@link System#nanoTime()} exclusively for measured durations.</li>
 *   <li>Asserts result correctness BEFORE committing timing samples; hard-fails on core invariants
 *       while recording known baseline boundary gaps explicitly as {@code BASELINE_GAP_OBSERVED}.</li>
 *   <li>Supports strict cold-start execution (fresh JVM per sample, 0 warmup) and warmed execution
 *       (explicit warmup excluded from recorded samples).</li>
 *   <li>Records per-sample {@link GarbageCollectorMXBean} counts/ms deltas and heap usage.</li>
 * </ul>
 */
public final class AriaPerfBenchmark {
    private static final String HARNESS_VERSION = "h-benchmark-java-harness-v1";
    private static final String DUMMY_LOOPBACK_API_KEY = "bench-local-loopback-token-not-secret";
    private static final Gson PRETTY_GSON = new GsonBuilder()
            .disableHtmlEscaping()
            .serializeNulls()
            .setPrettyPrinting()
            .create();

    private static final List<GarbageCollectorMXBean> GC_BEANS =
            ManagementFactory.getGarbageCollectorMXBeans();

    private AriaPerfBenchmark() {}

    public static void main(String[] args) throws Exception {
        CliConfig cfg = CliConfig.parse(args);

        long loadStartNs = System.nanoTime();
        String fixtureSha256 = sha256File(cfg.fixturePath);
        String jarSha256 = (cfg.jarPath != null && Files.isRegularFile(cfg.jarPath))
                ? sha256File(cfg.jarPath)
                : "";
        LoadedFixture fixture = loadFixture(cfg.fixturePath);
        long fixtureLoadDurationNs = System.nanoTime() - loadStartNs;

        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "h-benchmark-java-raw-v1");
        root.addProperty("harness_version", HARNESS_VERSION);
        root.addProperty("mode", cfg.mode);
        root.addProperty("tier", cfg.tier.isEmpty() ? fixture.tier : cfg.tier);
        root.addProperty("cold_sample_index", cfg.coldSampleIndex);
        root.addProperty("timestamp_utc", Instant.now().toString());
        root.addProperty("commit_sha", cfg.commitSha);
        root.addProperty("jar_path", cfg.jarPath == null ? "" : cfg.jarPath.toString());
        root.addProperty("jar_sha256", jarSha256);
        root.addProperty("fixture_path", cfg.fixturePath.toString());
        root.addProperty("fixture_sha256", fixtureSha256);
        root.addProperty("fixture_schema_version", fixture.schemaVersion);
        root.addProperty("fixture_synthetic", fixture.synthetic);
        root.addProperty("fixture_disclaimer", fixture.disclaimer);
        root.addProperty("fixture_seed", fixture.seed);
        root.add("fixture_scale_summary", fixture.scaleSummaryJson);
        root.addProperty("untimed_fixture_load_ns", fixtureLoadDurationNs);
        root.addProperty("untimed_fixture_load_ms", fixtureLoadDurationNs / 1_000_000.0);
        root.add("jvm_environment", collectJvmEnvironment());

        JsonObject iterPlan = new JsonObject();
        if ("cold".equals(cfg.mode)) {
            iterPlan.addProperty("warmup_heavy", 0);
            iterPlan.addProperty("iters_heavy", 1);
            iterPlan.addProperty("warmup_medium", 0);
            iterPlan.addProperty("iters_medium", 1);
            iterPlan.addProperty("warmup_fast", 0);
            iterPlan.addProperty("iters_fast", 1);
            iterPlan.addProperty("warmup_tag_stress", 0);
            iterPlan.addProperty("iters_tag_stress", 1);
            iterPlan.addProperty("cold_execution_order",
                    "index_build -> inventory_aggregation -> item_lookup -> item_uses -> find_recipes"
                            + " -> material_shortfall -> evidence_generation -> serialization_size"
                            + " -> reload_index -> zero_model_calls_guard (last, guard-only)");
            iterPlan.addProperty("cold_execution_note",
                    "Each cold sample executes in a fresh OS JVM process with 0 warmup. Sequential execution within"
                            + " one cold JVM measures first-ever cold invocation for the leading op of each subsystem"
                            + " (index_build, ingest_containers, item_lookup, reload_index, openai_http_loopback);"
                            + " sibling sub-ops share classes loaded by earlier ops in the same subsystem."
                            + " zero_model_calls_guard runs strictly LAST after reload_index and is reported as a"
                            + " top-level functional guard rather than a latency table row.");
        } else {
            iterPlan.addProperty("warmup_heavy", cfg.warmupHeavy);
            iterPlan.addProperty("iters_heavy", cfg.itersHeavy);
            iterPlan.addProperty("warmup_medium", cfg.warmupMedium);
            iterPlan.addProperty("iters_medium", cfg.itersMedium);
            iterPlan.addProperty("warmup_fast", cfg.warmupFast);
            iterPlan.addProperty("iters_fast", cfg.itersFast);
            iterPlan.addProperty("warmup_tag_stress", cfg.warmupTagStress);
            iterPlan.addProperty("iters_tag_stress", cfg.itersTagStress);
        }
        root.add("iteration_plan", iterPlan);

        JsonObject operations = new JsonObject();
        JsonObject payloadSizes = new JsonObject();
        JsonObject zeroCallGuardResult = new JsonObject();
        JsonObject boundaryGapSummary = new JsonObject();

        if ("cold".equals(cfg.mode)) {
            runColdSuite(fixture, operations, payloadSizes, zeroCallGuardResult, boundaryGapSummary);
        } else {
            runWarmSuite(cfg, fixture, operations, payloadSizes, zeroCallGuardResult, boundaryGapSummary);
        }

        root.add("operations", operations);
        root.add("payload_sizes", payloadSizes);
        root.add("zero_model_calls_guard", zeroCallGuardResult);
        root.add("boundary_gap_summary", boundaryGapSummary);

        if (cfg.outPath.getParent() != null) {
            Files.createDirectories(cfg.outPath.getParent());
        }
        Files.writeString(cfg.outPath, PRETTY_GSON.toJson(root), StandardCharsets.UTF_8);
        System.out.println("AriaPerfBenchmark completed mode=" + cfg.mode
                + " tier=" + (cfg.tier.isEmpty() ? fixture.tier : cfg.tier)
                + " ops=" + operations.size()
                + " out=" + cfg.outPath);
    }

    // -------------------------------------------------------------------------
    // Cold Suite: fresh JVM, 0 warmup, 1 measurement per op
    // -------------------------------------------------------------------------
    private static void runColdSuite(
            LoadedFixture f,
            JsonObject ops,
            JsonObject payloadSizes,
            JsonObject zeroCallGuardResult,
            JsonObject boundaryGapSummary) throws Exception {

        // (a) Cold index_build — very first timed op in fresh JVM (0 warmup, untouched classes)
        LocalModpackKnowledgeService gen1Knowledge = new LocalModpackKnowledgeService();
        try {
            ops.add("index_build", runSingleColdOp("index_build", () -> {
                gen1Knowledge.updateFromCapture(f.gen1Capture);
                return gen1Knowledge.getMetrics();
            }, metrics -> verifyIndexBuildGen1(metrics, f)));

            // (g.1) Cold inventory_aggregation.ingest_containers — untouched SaveScopedInventoryService
            DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
            SaveScopedInventoryService inventory = new SaveScopedInventoryService(
                    () -> f.baseCapturedAtMs, visibility);
            ops.add("inventory_aggregation.ingest_containers", runSingleColdOp(
                    "inventory_aggregation.ingest_containers",
                    () -> {
                        populateInventory(inventory, f);
                        return inventory;
                    },
                    inv -> verifyPopulatedInventory(inv, f)));

            // Build evidence provider wired to gen1Knowledge + inventory + visibility + progression
            DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                    gen1Knowledge, inventory, visibility,
                    (s, m, c) -> f.progressionEntries);

            // (g.2..g.5) Cold inventory queries
            runInventoryQueryOps(ops, f, inventory, 0, 1);

            // (c) Cold item_lookup
            runItemLookupOps(ops, f, gen1Knowledge, 0, 1, boundaryGapSummary);

            // (d) Cold item_uses
            runItemUsesOps(ops, f, gen1Knowledge, 0, 1);

            // (e) Cold find_recipes
            runFindRecipesOps(ops, f, gen1Knowledge, 0, 1);

            // (f) Cold material_shortfall
            runMaterialShortfallOps(ops, f, evidenceProvider, 0, 1, 0, 1, boundaryGapSummary);

            // (h) Cold evidence_generation (all 6 archetypes + tag count boundaries)
            Map<String, KnowledgeEvidenceBundle> archetypeBundles =
                    runEvidenceGenerationOps(ops, f, evidenceProvider, 0, 1, 0, 1, boundaryGapSummary);

            // (i) Cold serialization_size (GSON bundle + real OpenAiCompatibleCloudProvider loopback HTTP)
            runSerializationSizeOps(ops, payloadSizes, f, archetypeBundles, 0, 1);

            // (b) Cold reload_index (gen1 -> gen2 on live gen1Knowledge, BEFORE zero_model_calls_guard)
            ops.add("reload_index", runSingleColdOp("reload_index", () -> {
                gen1Knowledge.updateFromCapture(f.gen2Capture);
                return gen1Knowledge;
            }, svc -> verifyReloadGen2(svc, f)));

            // (j) Zero-model-calls guard runs STRICTLY LAST (top-level functional guard only)
            runZeroModelCallsGuard(zeroCallGuardResult, f);
        } finally {
            gen1Knowledge.shutdown();
        }
    }

    // -------------------------------------------------------------------------
    // Warm Suite: explicit warmup + measured M iterations, correctness BEFORE timing
    // -------------------------------------------------------------------------
    private static void runWarmSuite(
            CliConfig cfg,
            LoadedFixture f,
            JsonObject ops,
            JsonObject payloadSizes,
            JsonObject zeroCallGuardResult,
            JsonObject boundaryGapSummary) throws Exception {

        // (a) Warm index_build (fresh LocalModpackKnowledgeService per iter, created & shut down outside timer)
        ops.add("index_build", runWarmOpWithLifecycle(
                "index_build",
                cfg.warmupHeavy,
                cfg.itersHeavy,
                LocalModpackKnowledgeService::new,
                svc -> {
                    svc.updateFromCapture(f.gen1Capture);
                    return svc.getMetrics();
                },
                LocalModpackKnowledgeService::shutdown,
                metrics -> verifyIndexBuildGen1(metrics, f)));

        // (b) Warm reload_index (fresh gen1-loaded service per iter outside timer; timed updateFromCapture(gen2))
        ops.add("reload_index", runWarmOpWithLifecycle(
                "reload_index",
                cfg.warmupHeavy,
                cfg.itersHeavy,
                () -> {
                    LocalModpackKnowledgeService svc = new LocalModpackKnowledgeService(f.gen1Capture);
                    if (svc.currentGeneration() != f.gen1Capture.generation()) {
                        svc.shutdown();
                        throw new AssertionError("Expected gen1 setup before reload_index");
                    }
                    return svc;
                },
                svc -> {
                    svc.updateFromCapture(f.gen2Capture);
                    return svc;
                },
                LocalModpackKnowledgeService::shutdown,
                svc -> verifyReloadGen2(svc, f)));

        // Steady-state gen1 service + populated inventory + evidence provider for query ops (c)..(i)
        LocalModpackKnowledgeService gen1Knowledge = new LocalModpackKnowledgeService(f.gen1Capture);
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(
                () -> f.baseCapturedAtMs, visibility);
        populateInventory(inventory, f);
        verifyPopulatedInventory(inventory, f);
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                gen1Knowledge, inventory, visibility,
                (s, m, c) -> f.progressionEntries);

        try {
            // (c) Warm item_lookup
            runItemLookupOps(ops, f, gen1Knowledge, cfg.warmupFast, cfg.itersFast, boundaryGapSummary);

            // (d) Warm item_uses
            runItemUsesOps(ops, f, gen1Knowledge, cfg.warmupFast, cfg.itersFast, cfg.warmupMedium, cfg.itersMedium);

            // (e) Warm find_recipes
            runFindRecipesOps(ops, f, gen1Knowledge, cfg.warmupFast, cfg.itersFast);

            // (f) Warm material_shortfall
            runMaterialShortfallOps(
                    ops, f, evidenceProvider,
                    cfg.warmupFast, cfg.itersFast,
                    cfg.warmupTagStress, cfg.itersTagStress,
                    boundaryGapSummary);

            // (g.1) Warm inventory_aggregation.ingest_containers
            ops.add("inventory_aggregation.ingest_containers", runWarmOpWithLifecycle(
                    "inventory_aggregation.ingest_containers",
                    cfg.warmupMedium,
                    cfg.itersMedium,
                    () -> new SaveScopedInventoryService(() -> f.baseCapturedAtMs, visibility),
                    inv -> {
                        populateInventory(inv, f);
                        return inv;
                    },
                    inv -> {},
                    inv -> verifyPopulatedInventory(inv, f)));

            // (g.2..g.5) Warm inventory queries
            runInventoryQueryOps(ops, f, inventory, cfg.warmupFast, cfg.itersFast);

            // (h) Warm evidence_generation
            Map<String, KnowledgeEvidenceBundle> archetypeBundles =
                    runEvidenceGenerationOps(
                            ops, f, evidenceProvider,
                            cfg.warmupFast, cfg.itersFast,
                            cfg.warmupTagStress, cfg.itersTagStress,
                            boundaryGapSummary);

            // (i) Warm serialization_size (GSON + loopback OpenAI HTTP)
            runSerializationSizeOps(ops, payloadSizes, f, archetypeBundles, cfg.warmupMedium, cfg.itersMedium);

            // (j) Zero-model-calls guard (top-level functional guard only; NOT emitted into warm latency ops)
            runZeroModelCallsGuard(zeroCallGuardResult, f);
        } finally {
            gen1Knowledge.shutdown();
        }
    }

    // -------------------------------------------------------------------------
    // Operation Group Implementations
    // -------------------------------------------------------------------------

    private static void runItemLookupOps(
            JsonObject ops,
            LoadedFixture f,
            LocalModpackKnowledgeService knowledge,
            int warmup,
            int iters,
            JsonObject boundaryGapSummary) {
        ops.add("item_lookup.exact_id", runOp(
                "item_lookup.exact_id", warmup, iters,
                () -> knowledge.inspectItem("minecraft:iron_ingot", 8),
                res -> {
                    require(!res.items().isEmpty(), "item_lookup.exact_id returned empty");
                    require("minecraft:iron_ingot".equals(res.items().get(0).itemId()),
                            "item_lookup.exact_id top item mismatch: " + res.items().get(0).itemId());
                    return CheckOutcome.pass("exact_id=minecraft:iron_ingot, total=" + res.completeness().totalCount());
                }));

        ops.add("item_lookup.display_name", runOp(
                "item_lookup.display_name", warmup, iters,
                () -> knowledge.inspectItem("铁锭", 8),
                res -> {
                    boolean found = res.items().stream().anyMatch(i -> "minecraft:iron_ingot".equals(i.itemId()));
                    require(found, "item_lookup.display_name did not return minecraft:iron_ingot");
                    return CheckOutcome.pass("matched_display_name=铁锭, count=" + res.items().size());
                }));

        int[] tagSizes = {65, 129, 256, 1000};
        for (int sz : tagSizes) {
            String tag = "bench:tag_" + sz;
            String opName = "item_lookup.tag_" + sz;
            int expectedTotal = f.tagMemberCounts.getOrDefault(tag, sz);
            ops.add(opName, runOp(
                    opName, warmup, iters,
                    () -> knowledge.inspectItem("#" + tag, 64),
                    res -> {
                        require(res.completeness().totalCount() == expectedTotal,
                                opName + " totalCount=" + res.completeness().totalCount() + " expected=" + expectedTotal);
                        require(res.items().size() == Math.min(64, expectedTotal),
                                opName + " returned=" + res.items().size());
                        require(res.completeness().truncated() == (expectedTotal > 64),
                                opName + " truncated flag mismatch");
                        return CheckOutcome.pass("total=" + res.completeness().totalCount()
                                + ", bounded_returned=" + res.items().size()
                                + ", truncated=" + res.completeness().truncated());
                    }));

            // Also record resolveTagMembers truncation behavior for tag_65/129/256/1000
            List<String> resolvedMax = knowledge.resolveTagMembers(tag, expectedTotal);
            JsonObject gapInfo = new JsonObject();
            gapInfo.addProperty("tag", tag);
            gapInfo.addProperty("true_member_count", expectedTotal);
            gapInfo.addProperty("resolveTagMembers_requested", expectedTotal);
            gapInfo.addProperty("resolveTagMembers_returned", resolvedMax.size());
            boolean truncatedAt128 = resolvedMax.size() < expectedTotal;
            gapInfo.addProperty("status", truncatedAt128 ? "BASELINE_GAP_OBSERVED" : "PASS");
            if (truncatedAt128) {
                gapInfo.addProperty("note",
                        "LocalModpackKnowledgeService.resolveTagMembers capped at " + resolvedMax.size()
                                + " (HARD_MAX_TAG_MEMBERS=128) for " + expectedTotal + "-member tag");
            }
            boundaryGapSummary.add("resolveTagMembers_" + sz, gapInfo);
        }
    }

    private static void runItemUsesOps(
            JsonObject ops,
            LoadedFixture f,
            LocalModpackKnowledgeService knowledge,
            int warmup,
            int iters) {
        runItemUsesOps(ops, f, knowledge, warmup, iters, warmup, iters);
    }

    private static void runItemUsesOps(
            JsonObject ops,
            LoadedFixture f,
            LocalModpackKnowledgeService knowledge,
            int warmupFast,
            int itersFast,
            int warmupMed,
            int itersMed) {
        ExpectedUse ironExp = f.expectedItemUses.getOrDefault(
                "minecraft:iron_ingot", new ExpectedUse(1, "minecraft:iron_pickaxe"));
        ops.add("item_uses.iron_ingot", runOp(
                "item_uses.iron_ingot", warmupFast, itersFast,
                () -> knowledge.findItemUses("minecraft:iron_ingot", true, 10),
                res -> {
                    require(res.completeness().totalCount() >= ironExp.minTotalMatches,
                            "item_uses.iron_ingot total=" + res.completeness().totalCount()
                                    + " < min=" + ironExp.minTotalMatches);
                    require(!res.usages().isEmpty(), "item_uses.iron_ingot empty usages");
                    boolean hasRequired = res.usages().stream()
                            .anyMatch(u -> ironExp.mustContainRecipeId.equals(u.recipeId()));
                    if (!hasRequired && res.completeness().truncated()) {
                        // In large packs, minecraft:* sorts alphabetically after bench:/create:/mekanism:
                        // Verify with max cap=64 or verify recipe exists via direct lookup on mustContainRecipeId output.
                        ModpackKnowledgePort.UsageQueryResult wider =
                                knowledge.findItemUses("minecraft:iron_ingot", true, 64);
                        hasRequired = wider.usages().stream()
                                .anyMatch(u -> ironExp.mustContainRecipeId.equals(u.recipeId()));
                        if (!hasRequired) {
                            String outId = f.recipePrimaryOutputs.getOrDefault(
                                    ironExp.mustContainRecipeId, ironExp.mustContainRecipeId);
                            ModpackKnowledgePort.RecipeQueryResult direct =
                                    knowledge.findRecipes(outId, true, 8);
                            hasRequired = direct.recipes().stream()
                                    .anyMatch(r -> ironExp.mustContainRecipeId.equals(r.recipeId()));
                        }
                    }
                    require(hasRequired,
                            "item_uses.iron_ingot missing required recipe " + ironExp.mustContainRecipeId);
                    return CheckOutcome.pass("total=" + res.completeness().totalCount()
                            + ", returned=" + res.usages().size());
                }));

        ExpectedUse t1000Exp = f.expectedItemUses.getOrDefault(
                "bench:t1000_item_000", new ExpectedUse(5, "bench:recipe_tag_1000"));
        ops.add("item_uses.t1000_item_000", runOp(
                "item_uses.t1000_item_000", warmupFast, itersFast,
                () -> knowledge.findItemUses("bench:t1000_item_000", true, 10),
                res -> {
                    require(res.completeness().totalCount() >= t1000Exp.minTotalMatches,
                            "item_uses.t1000_item_000 total=" + res.completeness().totalCount()
                                    + " < min=" + t1000Exp.minTotalMatches);
                    boolean hasReq = res.usages().stream()
                            .anyMatch(u -> t1000Exp.mustContainRecipeId.equals(u.recipeId()));
                    if (!hasReq && res.completeness().truncated()) {
                        hasReq = knowledge.findItemUses("bench:t1000_item_000", true, 64).usages().stream()
                                .anyMatch(u -> t1000Exp.mustContainRecipeId.equals(u.recipeId()));
                    }
                    require(hasReq, "item_uses.t1000_item_000 missing " + t1000Exp.mustContainRecipeId);
                    return CheckOutcome.pass("total=" + res.completeness().totalCount()
                            + ", returned=" + res.usages().size());
                }));

        ops.add("item_uses.t256_item_000", runOp(
                "item_uses.t256_item_000", warmupFast, itersFast,
                () -> knowledge.findItemUses("bench:t256_item_000", true, 10),
                res -> {
                    require(res.completeness().totalCount() >= 1,
                            "item_uses.t256_item_000 total=" + res.completeness().totalCount());
                    boolean hasReq = res.usages().stream()
                            .anyMatch(u -> "bench:recipe_tag_256".equals(u.recipeId()));
                    if (!hasReq && res.completeness().truncated()) {
                        hasReq = knowledge.findItemUses("bench:t256_item_000", true, 64).usages().stream()
                                .anyMatch(u -> "bench:recipe_tag_256".equals(u.recipeId()));
                    }
                    require(hasReq, "item_uses.t256_item_000 missing bench:recipe_tag_256");
                    return CheckOutcome.pass("total=" + res.completeness().totalCount()
                            + ", returned=" + res.usages().size());
                }));

        ops.add("item_uses.tag_1000", runOp(
                "item_uses.tag_1000", warmupMed, itersMed,
                () -> knowledge.findItemUses("#bench:tag_1000", true, 10),
                res -> {
                    require(res.completeness().totalCount() >= t1000Exp.minTotalMatches,
                            "item_uses.tag_1000 total=" + res.completeness().totalCount());
                    require(!res.usages().isEmpty(), "item_uses.tag_1000 empty usages");
                    return CheckOutcome.pass("total=" + res.completeness().totalCount()
                            + ", returned=" + res.usages().size());
                }));
    }

    private static void runFindRecipesOps(
            JsonObject ops,
            LoadedFixture f,
            LocalModpackKnowledgeService knowledge,
            int warmup,
            int iters) {
        ops.add("find_recipes.iron_pickaxe", runOp(
                "find_recipes.iron_pickaxe", warmup, iters,
                () -> knowledge.findRecipes("minecraft:iron_pickaxe", true, 8),
                res -> {
                    boolean found = res.recipes().stream()
                            .anyMatch(r -> "minecraft:iron_pickaxe".equals(r.recipeId()));
                    require(found, "find_recipes.iron_pickaxe missing minecraft:iron_pickaxe");
                    return CheckOutcome.pass("recipes=" + res.recipes().size()
                            + ", total=" + res.completeness().totalCount());
                }));

        ops.add("find_recipes.shield", runOp(
                "find_recipes.shield", warmup, iters,
                () -> knowledge.findRecipes("minecraft:shield", true, 8),
                res -> {
                    Optional<RecipeRecord> shield = res.recipes().stream()
                            .filter(r -> "minecraft:shield".equals(r.recipeId()))
                            .findFirst();
                    require(shield.isPresent(), "find_recipes.shield missing minecraft:shield");
                    require(recipeUsesItem(shield.get(), "minecraft:iron_ingot"),
                            "gen1 shield must use minecraft:iron_ingot");
                    return CheckOutcome.pass("gen1 shield uses minecraft:iron_ingot, recipes=" + res.recipes().size());
                }));

        String outTag1000 = f.recipePrimaryOutputs.getOrDefault("bench:recipe_tag_1000", "bench:out_tag_1000");
        ops.add("find_recipes.out_tag_1000", runOp(
                "find_recipes.out_tag_1000", warmup, iters,
                () -> knowledge.findRecipes(outTag1000, true, 8),
                res -> {
                    boolean found = res.recipes().stream()
                            .anyMatch(r -> "bench:recipe_tag_1000".equals(r.recipeId()));
                    require(found, "find_recipes.out_tag_1000 (" + outTag1000 + ") missing bench:recipe_tag_1000");
                    return CheckOutcome.pass("output=" + outTag1000 + ", recipes=" + res.recipes().size());
                }));
    }

    private static void runMaterialShortfallOps(
            JsonObject ops,
            LoadedFixture f,
            DefaultTurnEvidenceProvider provider,
            int warmup,
            int iters,
            int warmupTagStress,
            int itersTagStress,
            JsonObject boundaryGapSummary) {

        // 1. iron_pickaxe (HARD FAIL core invariant)
        ops.add("material_shortfall.iron_pickaxe", runOp(
                "material_shortfall.iron_pickaxe", warmup, iters,
                () -> provider.resolveEvidence(
                        f.session, "What materials am I missing to craft minecraft:iron_pickaxe?", f.defaultTurnCtx),
                bundle -> {
                    require("MATERIAL_SHORTFALL".equals(bundle.queryKind()),
                            "Expected MATERIAL_SHORTFALL, got " + bundle.queryKind());
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "material_shortfall.iron_pickaxe");
                    MaterialShortfallEntry iron = findShortfall(bundle, "minecraft:iron_pickaxe", "minecraft:iron_ingot");
                    MaterialShortfallEntry stick = findShortfall(bundle, "minecraft:iron_pickaxe", "minecraft:stick");
                    require(iron != null && stick != null, "Missing iron_ingot or stick shortfall row");
                    ExpectedShortfallRow expIron = f.ironPickaxeExpected.getOrDefault(
                            "minecraft:iron_ingot", new ExpectedShortfallRow(3, 3, 0));
                    ExpectedShortfallRow expStick = f.ironPickaxeExpected.getOrDefault(
                            "minecraft:stick", new ExpectedShortfallRow(2, 2, 0));
                    require(iron.requiredCount() == expIron.required
                                    && Objects.equals(iron.verifiedCarriedCount(), expIron.carried)
                                    && Objects.equals(iron.missingFromCarried(), expIron.missing),
                            "iron_pickaxe iron shortfall mismatch: " + iron);
                    require(stick.requiredCount() == expStick.required
                                    && Objects.equals(stick.verifiedCarriedCount(), expStick.carried)
                                    && Objects.equals(stick.missingFromCarried(), expStick.missing),
                            "iron_pickaxe stick shortfall mismatch: " + stick);
                    return CheckOutcome.pass("iron=3/3(miss=0), stick=2/2(miss=0)");
                }));

        // 2. shield gen1 (HARD FAIL core invariant)
        ops.add("material_shortfall.shield", runOp(
                "material_shortfall.shield", warmup, iters,
                () -> provider.resolveEvidence(
                        f.session, "What materials am I missing to craft minecraft:shield?", f.defaultTurnCtx),
                bundle -> {
                    require("MATERIAL_SHORTFALL".equals(bundle.queryKind()),
                            "Expected MATERIAL_SHORTFALL, got " + bundle.queryKind());
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "material_shortfall.shield");
                    MaterialShortfallEntry iron = findShortfall(bundle, "minecraft:shield", "minecraft:iron_ingot");
                    MaterialShortfallEntry planks = findShortfall(bundle, "minecraft:shield", "#minecraft:planks");
                    require(iron != null && planks != null, "Missing iron_ingot or #minecraft:planks shortfall row");
                    ExpectedShortfallRow expIron = f.shieldGen1Expected.getOrDefault(
                            "minecraft:iron_ingot", new ExpectedShortfallRow(1, 3, 0));
                    ExpectedShortfallRow expPlanks = f.shieldGen1Expected.getOrDefault(
                            "#minecraft:planks", new ExpectedShortfallRow(6, 5, 1));
                    require(iron.requiredCount() == expIron.required
                                    && Objects.equals(iron.verifiedCarriedCount(), expIron.carried)
                                    && Objects.equals(iron.missingFromCarried(), expIron.missing),
                            "shield iron shortfall mismatch: " + iron);
                    require(planks.requiredCount() == expPlanks.required
                                    && Objects.equals(planks.verifiedCarriedCount(), expPlanks.carried)
                                    && Objects.equals(planks.missingFromCarried(), expPlanks.missing),
                            "shield planks shortfall mismatch: " + planks);
                    return CheckOutcome.pass("iron=1/3(miss=0), #planks=6/5(miss=1)");
                }));

        // 3..6. tag_65, tag_129, tag_256, tag_1000 tail-member shortfall (PASS vs BASELINE_GAP_OBSERVED)
        int[] tagSizes = {65, 129, 256, 1000};
        for (int sz : tagSizes) {
            String recipeId = "bench:recipe_tag_" + sz;
            String outItem = f.recipePrimaryOutputs.getOrDefault(recipeId, "bench:out_tag_" + sz);
            String reqTag = "#bench:tag_" + sz;
            ExpectedTagShortfall exp = f.tagShortfallExpected.getOrDefault(
                    recipeId, new ExpectedTagShortfall(reqTag, 4, 5, 0));
            String opName = "material_shortfall.tag_" + sz;
            ops.add(opName, runOp(
                    opName, warmupTagStress, itersTagStress,
                    () -> provider.resolveEvidence(
                            f.session, "What materials am I missing to craft " + outItem + "?", f.defaultTurnCtx),
                    bundle -> {
                        require("MATERIAL_SHORTFALL".equals(bundle.queryKind()),
                                opName + " queryKind=" + bundle.queryKind());
                        assertNoLeaks(bundle, f.forbiddenLeakTokens, opName);
                        MaterialShortfallEntry row = findShortfall(bundle, recipeId, exp.requiredTag);
                        require(row != null, opName + " missing shortfall row for " + recipeId + " / " + exp.requiredTag);
                        require(row.requiredCount() == exp.required,
                                opName + " requiredCount=" + row.requiredCount() + " expected=" + exp.required);
                        Integer actualCarried = row.verifiedCarriedCount();
                        Integer actualMissing = row.missingFromCarried();
                        boolean exactMatch = Objects.equals(actualCarried, exp.trueExpectedCarried)
                                && Objects.equals(actualMissing, exp.trueExpectedMissing);

                        JsonObject details = new JsonObject();
                        details.addProperty("recipe_id", recipeId);
                        details.addProperty("output_item", outItem);
                        details.addProperty("required_tag", exp.requiredTag);
                        details.addProperty("required_count", row.requiredCount());
                        details.addProperty("true_expected_carried", exp.trueExpectedCarried);
                        details.addProperty("true_expected_missing", exp.trueExpectedMissing);
                        details.addProperty("actual_carried", actualCarried);
                        details.addProperty("actual_missing", actualMissing);
                        details.addProperty("actual_accessible", row.verifiedAccessibleCount());
                        details.addProperty("status", exactMatch ? "PASS" : "BASELINE_GAP_OBSERVED");
                        if (!exactMatch) {
                            details.addProperty("gap_reason",
                                    "Tail tag member truncated by resolveTagMembers cap (DefaultTurnEvidenceProvider=64 / LocalModpackKnowledgeService=128)");
                        }
                        boundaryGapSummary.add(opName, details);

                        if (exactMatch) {
                            return CheckOutcome.pass("carried=" + actualCarried + ", missing=" + actualMissing, details);
                        }
                        return CheckOutcome.baselineGap(
                                "expected carried=" + exp.trueExpectedCarried + "/missing=" + exp.trueExpectedMissing
                                        + " but observed carried=" + actualCarried + "/missing=" + actualMissing,
                                details);
                    }));
        }

        // 7. overlap_alloy_plate shared-pool shortfall (PASS vs BASELINE_GAP_OBSERVED)
        String overlapOut = f.recipePrimaryOutputs.getOrDefault(
                "bench:recipe_overlap_alloy", "bench:overlap_alloy_plate");
        ops.add("material_shortfall.overlap_alloy", runOp(
                "material_shortfall.overlap_alloy", warmup, iters,
                () -> provider.resolveEvidence(
                        f.session, "What materials am I missing to craft " + overlapOut + "?", f.defaultTurnCtx),
                bundle -> {
                    require("MATERIAL_SHORTFALL".equals(bundle.queryKind()),
                            "overlap_alloy queryKind=" + bundle.queryKind());
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "material_shortfall.overlap_alloy");
                    MaterialShortfallEntry slot1 = findShortfall(
                            bundle, "bench:recipe_overlap_alloy", f.overlapExpected.slot1Item);
                    MaterialShortfallEntry slot2 = findShortfall(
                            bundle, "bench:recipe_overlap_alloy", f.overlapExpected.slot2Tag);
                    require(slot1 != null && slot2 != null, "overlap_alloy missing slot1 or slot2 shortfall row");
                    require(slot1.requiredCount() == f.overlapExpected.slot1Required
                                    && slot2.requiredCount() == f.overlapExpected.slot2Required,
                            "overlap_alloy required counts mismatch");

                    int sumMissing = (slot1.missingFromCarried() == null ? 0 : slot1.missingFromCarried())
                            + (slot2.missingFromCarried() == null ? 0 : slot2.missingFromCarried());
                    // True combined missing across overlapping slots: 2 + 3 - 3 = 2
                    boolean sharedPoolAccurate = (sumMissing == f.overlapExpected.trueExpectedCombinedMissing);

                    JsonObject details = new JsonObject();
                    details.addProperty("recipe_id", "bench:recipe_overlap_alloy");
                    details.addProperty("output_item", overlapOut);
                    details.addProperty("slot1_key", slot1.requiredItemOrTag());
                    details.addProperty("slot1_required", slot1.requiredCount());
                    details.addProperty("slot1_actual_carried", slot1.verifiedCarriedCount());
                    details.addProperty("slot1_actual_missing", slot1.missingFromCarried());
                    details.addProperty("slot2_key", slot2.requiredItemOrTag());
                    details.addProperty("slot2_required", slot2.requiredCount());
                    details.addProperty("slot2_actual_carried", slot2.verifiedCarriedCount());
                    details.addProperty("slot2_actual_missing", slot2.missingFromCarried());
                    details.addProperty("carried_iron_pool", f.overlapExpected.carriedIron);
                    details.addProperty("true_combined_required", f.overlapExpected.trueTotalRequiredCombined);
                    details.addProperty("true_expected_combined_missing", f.overlapExpected.trueExpectedCombinedMissing);
                    details.addProperty("actual_sum_missing", sumMissing);
                    details.addProperty("status", sharedPoolAccurate ? "PASS" : "BASELINE_GAP_OBSERVED");
                    if (!sharedPoolAccurate) {
                        details.addProperty("gap_reason",
                                "Independent slot evaluation double-counted carried minecraft:iron_ingot across concrete & #bench:overlap_ingots slots");
                    }
                    boundaryGapSummary.add("material_shortfall.overlap_alloy", details);

                    if (sharedPoolAccurate) {
                        return CheckOutcome.pass("combined_missing=" + sumMissing, details);
                    }
                    return CheckOutcome.baselineGap(
                            "true_combined_missing=" + f.overlapExpected.trueExpectedCombinedMissing
                                    + " but observed sum_missing=" + sumMissing
                                    + " (slot1_miss=" + slot1.missingFromCarried()
                                    + ", slot2_miss=" + slot2.missingFromCarried() + ")",
                            details);
                }));

        // 8. carriedStatus=UNKNOWN (HARD FAIL: must stay null, never collapse to 0!)
        ops.add("material_shortfall.carried_unknown", runOp(
                "material_shortfall.carried_unknown", warmup, iters,
                () -> provider.resolveEvidence(
                        f.session, "What materials am I missing to craft minecraft:iron_pickaxe?", f.unknownCarriedTurnCtx),
                bundle -> {
                    require("MATERIAL_SHORTFALL".equals(bundle.queryKind()),
                            "carried_unknown queryKind=" + bundle.queryKind());
                    require(!bundle.shortfalls().isEmpty(), "carried_unknown shortfalls empty");
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "material_shortfall.carried_unknown");
                    for (MaterialShortfallEntry entry : bundle.shortfalls()) {
                        require(entry.verifiedCarriedCount() == null,
                                "carried_unknown collapsed verifiedCarriedCount to " + entry.verifiedCarriedCount());
                        require(entry.missingFromCarried() == null,
                                "carried_unknown collapsed missingFromCarried to " + entry.missingFromCarried());
                        require(entry.hasUnknownStorage(), "carried_unknown hasUnknownStorage must be true");
                    }
                    return CheckOutcome.pass("all " + bundle.shortfalls().size()
                            + " shortfall rows preserved null carried/missing with hasUnknownStorage=true");
                }));
    }

    private static void runInventoryQueryOps(
            JsonObject ops,
            LoadedFixture f,
            SaveScopedInventoryService inventory,
            int warmup,
            int iters) {

        List<String> concreteTargets = f.hasSingleChestUpdateDedup
                ? List.of("minecraft:iron_ingot", "minecraft:potion", f.doubleChestItemId, f.singleChestItemId)
                : List.of("minecraft:iron_ingot", "minecraft:potion", f.doubleChestItemId);
        ops.add("inventory_aggregation.count_concrete", runOp(
                "inventory_aggregation.count_concrete", warmup, iters,
                () -> inventory.countItems(f.session, f.defaultTurnCtx, concreteTargets, Map.of()),
                rows -> {
                    AggregatedItemCount iron = rows.stream()
                            .filter(r -> "minecraft:iron_ingot".equals(r.itemId()))
                            .findFirst().orElse(null);
                    require(iron != null, "count_concrete missing minecraft:iron_ingot");
                    require(Objects.equals(iron.verifiedCarriedCount(), f.expectedIronCarried),
                            "iron carried=" + iron.verifiedCarriedCount() + " expected=" + f.expectedIronCarried);
                    require(Objects.equals(iron.verifiedAccessibleStorageCount(), f.expectedIronAccessible),
                            "iron accessible=" + iron.verifiedAccessibleStorageCount()
                                    + " expected=" + f.expectedIronAccessible);
                    int actualIronHist = iron.historicalObservedStorageCount() == null
                            ? 0 : iron.historicalObservedStorageCount();
                    require(actualIronHist == f.expectedIronHistorical,
                            "iron historical=" + actualIronHist + " expected=" + f.expectedIronHistorical);
                    require(iron.hasUnknownSources() == f.expectedIronHasUnknown,
                            "iron hasUnknownSources=" + iron.hasUnknownSources()
                                    + " expected=" + f.expectedIronHasUnknown);

                    long potionRows = rows.stream()
                            .filter(r -> "minecraft:potion".equals(r.itemId()))
                            .count();
                    require(potionRows == f.expectedPotionVariants,
                            "potion distinct variants=" + potionRows + " expected=" + f.expectedPotionVariants);

                    AggregatedItemCount dc = rows.stream()
                            .filter(r -> f.doubleChestItemId.equals(r.itemId()))
                            .findFirst().orElse(null);
                    require(dc != null, "count_concrete missing " + f.doubleChestItemId);
                    require(Objects.equals(dc.historicalObservedStorageCount(), f.expectedDoubleChestCount),
                            "double-chest dedup failed: actual=" + dc.historicalObservedStorageCount()
                                    + " expected=" + f.expectedDoubleChestCount
                                    + " forbidden=" + f.forbiddenDoubleChestCount);
                    require(!Objects.equals(dc.historicalObservedStorageCount(), f.forbiddenDoubleChestCount),
                            "double-chest count doubled to " + f.forbiddenDoubleChestCount);

                    String singleChestNote = "";
                    if (f.hasSingleChestUpdateDedup) {
                        AggregatedItemCount sc = rows.stream()
                                .filter(r -> f.singleChestItemId.equals(r.itemId()))
                                .findFirst().orElse(null);
                        require(sc != null, "count_concrete missing singleChestUpdateDedup " + f.singleChestItemId);
                        require(Objects.equals(sc.historicalObservedStorageCount(), f.expectedSingleChestCount),
                                "single-chest update dedup failed: actual=" + sc.historicalObservedStorageCount()
                                        + " expected=" + f.expectedSingleChestCount
                                        + " forbidden=" + f.forbiddenSingleChestCount);
                        require(!Objects.equals(sc.historicalObservedStorageCount(), f.forbiddenSingleChestCount),
                                "single-chest update summed to " + f.forbiddenSingleChestCount);
                        singleChestNote = ", single_chest_update=" + sc.historicalObservedStorageCount()
                                + " (!=" + f.forbiddenSingleChestCount + ")";
                    }

                    return CheckOutcome.pass("iron=3c/4a/" + actualIronHist + "h, potions=" + potionRows
                            + " variants, double_chest=" + dc.historicalObservedStorageCount()
                            + " (!=" + f.forbiddenDoubleChestCount + ")" + singleChestNote);
                }));

        Map<String, Set<String>> tag1000Map = Map.of("bench:tag_1000", f.fullTag1000Members);
        ops.add("inventory_aggregation.count_tag_1000", runOp(
                "inventory_aggregation.count_tag_1000", warmup, iters,
                () -> inventory.countItems(f.session, f.defaultTurnCtx, List.of("#bench:tag_1000"), tag1000Map),
                rows -> {
                    require(rows.size() == 1, "count_tag_1000 expected 1 row, got " + rows.size());
                    AggregatedItemCount row = rows.get(0);
                    require("#bench:tag_1000".equals(row.itemId()), "unexpected tag row id: " + row.itemId());
                    require(row.verifiedCarriedCount() != null && row.verifiedCarriedCount() >= 5,
                            "count_tag_1000 carried=" + row.verifiedCarriedCount() + " expected >= 5");
                    return CheckOutcome.pass("tag=#bench:tag_1000, carried=" + row.verifiedCarriedCount()
                            + ", historical=" + row.historicalObservedStorageCount());
                }));

        ops.add("inventory_aggregation.inspect_full", runOp(
                "inventory_aggregation.inspect_full", warmup, iters,
                () -> inventory.inspectInventory(f.session, f.defaultTurnCtx, null, null, 64, 256),
                snap -> {
                    require(snap.carriedStatus() == EvidenceStatus.VERIFIED_CURRENT,
                            "inspect_full carriedStatus=" + snap.carriedStatus());
                    require(snap.containers().size() <= 64, "inspect_full containers exceeded 64");
                    require(snap.itemTotals().size() <= 256, "inspect_full totals exceeded 256");
                    require(!snap.unsupportedSystems().isEmpty(), "inspect_full expected unsupportedSystems");
                    String json = ProtocolConstants.GSON.toJson(snap);
                    assertStringHasNoLeaks(json, f.forbiddenLeakTokens, "inventory_aggregation.inspect_full");
                    return CheckOutcome.pass("containers=" + snap.containers().size()
                            + ", totals=" + snap.itemTotals().size()
                            + ", unsupported=" + snap.unsupportedSystems());
                }));

        ops.add("inventory_aggregation.inspect_filtered", runOp(
                "inventory_aggregation.inspect_filtered", warmup, iters,
                () -> inventory.inspectInventory(f.session, f.defaultTurnCtx, "minecraft:iron_ingot", null, 64, 256),
                snap -> {
                    AggregatedItemCount iron = snap.itemTotals().stream()
                            .filter(r -> "minecraft:iron_ingot".equals(r.itemId()))
                            .findFirst().orElse(null);
                    require(iron != null, "inspect_filtered missing minecraft:iron_ingot");
                    require(Objects.equals(iron.verifiedCarriedCount(), f.expectedIronCarried)
                                    && Objects.equals(iron.verifiedAccessibleStorageCount(), f.expectedIronAccessible),
                            "inspect_filtered iron counts mismatch: " + iron);
                    return CheckOutcome.pass("filtered_totals=" + snap.itemTotals().size()
                            + ", filtered_containers=" + snap.containers().size());
                }));
    }

    private static Map<String, KnowledgeEvidenceBundle> runEvidenceGenerationOps(
            JsonObject ops,
            LoadedFixture f,
            DefaultTurnEvidenceProvider provider,
            int warmup,
            int iters,
            int warmupTagStress,
            int itersTagStress,
            JsonObject boundaryGapSummary) {

        Map<String, KnowledgeEvidenceBundle> samples = new LinkedHashMap<>();

        // 1. HELD_ITEM
        AtomicReference<KnowledgeEvidenceBundle> heldRef = new AtomicReference<>();
        ops.add("evidence_generation.held_item", runOp(
                "evidence_generation.held_item", warmup, iters,
                () -> provider.resolveEvidence(f.session, "What am I holding in my main hand?", f.defaultTurnCtx),
                bundle -> {
                    require("HELD_ITEM".equals(bundle.queryKind()), "Expected HELD_ITEM, got " + bundle.queryKind());
                    require(f.mainHandItem.itemId().equalsIgnoreCase(bundle.resolvedSubjectId()),
                            "held_item subject=" + bundle.resolvedSubjectId());
                    require(bundle.publicProgression().stream().anyMatch(p -> "quest:public_iron_age".equals(p.entryId())),
                            "held_item missing public progression quest:public_iron_age");
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "evidence_generation.held_item");
                    heldRef.set(bundle);
                    return CheckOutcome.pass("subject=" + bundle.resolvedSubjectId()
                            + ", publicProg=" + bundle.publicProgression().size());
                }));
        samples.put("HELD_ITEM", heldRef.get());

        // 2. ITEM_USES
        AtomicReference<KnowledgeEvidenceBundle> usesRef = new AtomicReference<>();
        ops.add("evidence_generation.item_uses", runOp(
                "evidence_generation.item_uses", warmup, iters,
                () -> provider.resolveEvidence(f.session, "What is minecraft:iron_ingot used for?", f.defaultTurnCtx),
                bundle -> {
                    require("ITEM_USES".equals(bundle.queryKind()), "Expected ITEM_USES, got " + bundle.queryKind());
                    require(!bundle.usages().isEmpty() && bundle.usages().size() <= KnowledgeEvidenceBundle.MAX_USAGES,
                            "item_uses count=" + bundle.usages().size());
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "evidence_generation.item_uses");
                    usesRef.set(bundle);
                    return CheckOutcome.pass("usages=" + bundle.usages().size()
                            + ", total=" + bundle.completeness().totalCount());
                }));
        samples.put("ITEM_USES", usesRef.get());

        // 3. CRAFTING_RECIPE
        AtomicReference<KnowledgeEvidenceBundle> craftRef = new AtomicReference<>();
        ops.add("evidence_generation.crafting_recipe", runOp(
                "evidence_generation.crafting_recipe", warmup, iters,
                () -> provider.resolveEvidence(f.session, "How do I craft minecraft:iron_pickaxe?", f.defaultTurnCtx),
                bundle -> {
                    require("CRAFTING_RECIPE".equals(bundle.queryKind()),
                            "Expected CRAFTING_RECIPE, got " + bundle.queryKind());
                    require(bundle.recipes().stream().anyMatch(r -> "minecraft:iron_pickaxe".equals(r.recipeId())),
                            "crafting_recipe missing minecraft:iron_pickaxe");
                    require(!bundle.shortfalls().isEmpty(), "crafting_recipe missing shortfalls");
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "evidence_generation.crafting_recipe");
                    craftRef.set(bundle);
                    return CheckOutcome.pass("recipes=" + bundle.recipes().size()
                            + ", shortfalls=" + bundle.shortfalls().size());
                }));
        samples.put("CRAFTING_RECIPE", craftRef.get());

        // 4. MATERIAL_SHORTFALL
        AtomicReference<KnowledgeEvidenceBundle> shortfallRef = new AtomicReference<>();
        ops.add("evidence_generation.material_shortfall", runOp(
                "evidence_generation.material_shortfall", warmup, iters,
                () -> provider.resolveEvidence(
                        f.session, "What materials am I missing to craft minecraft:shield?", f.defaultTurnCtx),
                bundle -> {
                    require("MATERIAL_SHORTFALL".equals(bundle.queryKind()),
                            "Expected MATERIAL_SHORTFALL, got " + bundle.queryKind());
                    require(!bundle.shortfalls().isEmpty(), "material_shortfall empty");
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "evidence_generation.material_shortfall");
                    shortfallRef.set(bundle);
                    return CheckOutcome.pass("shortfalls=" + bundle.shortfalls().size()
                            + ", containers=" + bundle.relevantContainers().size());
                }));
        samples.put("MATERIAL_SHORTFALL", shortfallRef.get());

        // 5. ITEM_COUNT (concrete)
        AtomicReference<KnowledgeEvidenceBundle> countRef = new AtomicReference<>();
        ops.add("evidence_generation.item_count", runOp(
                "evidence_generation.item_count", warmup, iters,
                () -> provider.resolveEvidence(f.session, "How many minecraft:iron_ingot do I have?", f.defaultTurnCtx),
                bundle -> {
                    require("ITEM_COUNT".equals(bundle.queryKind()), "Expected ITEM_COUNT, got " + bundle.queryKind());
                    AggregatedItemCount iron = bundle.relevantItemCounts().stream()
                            .filter(c -> "minecraft:iron_ingot".equals(c.itemId()))
                            .findFirst().orElse(null);
                    require(iron != null, "item_count missing minecraft:iron_ingot");
                    require(Objects.equals(iron.verifiedCarriedCount(), f.expectedIronCarried)
                                    && Objects.equals(iron.verifiedAccessibleStorageCount(), f.expectedIronAccessible),
                            "item_count iron mismatch: " + iron);
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "evidence_generation.item_count");
                    countRef.set(bundle);
                    return CheckOutcome.pass("carried=" + iron.verifiedCarriedCount()
                            + ", accessible=" + iron.verifiedAccessibleStorageCount()
                            + ", containers=" + bundle.relevantContainers().size());
                }));
        samples.put("ITEM_COUNT", countRef.get());

        // 5b. ITEM_COUNT on #bench:tag_65 / 129 / 256 / 1000 (explicitly testing CONTRACT 5.3 tag-count cap!)
        int[] tagSizes = {65, 129, 256, 1000};
        for (int sz : tagSizes) {
            String tag = "#bench:tag_" + sz;
            String opName = "evidence_generation.item_count_tag_" + sz;
            int expectedCarried = f.tagShortfallExpected.getOrDefault(
                    "bench:recipe_tag_" + sz, new ExpectedTagShortfall(tag, 4, 5, 0)).trueExpectedCarried;
            ops.add(opName, runOp(
                    opName, warmupTagStress, itersTagStress,
                    () -> provider.resolveEvidence(f.session, "How many " + tag + " do I have?", f.defaultTurnCtx),
                    bundle -> {
                        require("ITEM_COUNT".equals(bundle.queryKind()), opName + " queryKind=" + bundle.queryKind());
                        assertNoLeaks(bundle, f.forbiddenLeakTokens, opName);
                        AggregatedItemCount row = bundle.relevantItemCounts().stream()
                                .filter(c -> tag.equalsIgnoreCase(c.itemId()))
                                .findFirst().orElse(null);
                        require(row != null, opName + " missing count row for " + tag);
                        Integer actualCarried = row.verifiedCarriedCount();
                        boolean exactMatch = Objects.equals(actualCarried, expectedCarried);
                        JsonObject details = new JsonObject();
                        details.addProperty("tag", tag);
                        details.addProperty("true_expected_carried", expectedCarried);
                        details.addProperty("actual_carried", actualCarried);
                        details.addProperty("actual_accessible", row.verifiedAccessibleStorageCount());
                        details.addProperty("actual_historical", row.historicalObservedStorageCount());
                        details.addProperty("status", exactMatch ? "PASS" : "BASELINE_GAP_OBSERVED");
                        if (!exactMatch) {
                            details.addProperty("gap_reason",
                                    "DefaultTurnEvidenceProvider.resolveItemCount calls resolveTagMembers(normTag, 64), truncating tail member");
                        }
                        boundaryGapSummary.add(opName, details);
                        if (exactMatch) {
                            return CheckOutcome.pass("carried=" + actualCarried, details);
                        }
                        return CheckOutcome.baselineGap(
                                "expected carried=" + expectedCarried + " but observed=" + actualCarried, details);
                    }));
        }

        // 6. CHEST_CONTENTS (live open container + historical double chest + unopened loot guard)
        AtomicReference<KnowledgeEvidenceBundle> chestRef = new AtomicReference<>();
        ops.add("evidence_generation.chest_contents", runOp(
                "evidence_generation.chest_contents", warmup, iters,
                () -> provider.resolveEvidence(
                        f.session, "What useful items are in this chest?", f.defaultTurnCtx),
                bundle -> {
                    require("CHEST_CONTENTS".equals(bundle.queryKind()),
                            "Expected CHEST_CONTENTS, got " + bundle.queryKind());
                    require(bundle.dataFreshness().status() == EvidenceStatus.VERIFIED_CURRENT,
                            "live open chest freshness=" + bundle.dataFreshness().status());
                    require(!bundle.relevantItemCounts().isEmpty(), "live chest item counts empty");
                    assertNoLeaks(bundle, f.forbiddenLeakTokens, "evidence_generation.chest_contents");
                    chestRef.set(bundle);
                    return CheckOutcome.pass("freshness=" + bundle.dataFreshness().status()
                            + ", items=" + bundle.relevantItemCounts().size());
                }));
        samples.put("CHEST_CONTENTS", chestRef.get());

        // Verify unopened loot container restriction explicitly (always checked before recording)
        if (f.unopenedLootTurnCtx != null) {
            ops.add("evidence_generation.chest_contents_unopened_loot", runOp(
                    "evidence_generation.chest_contents_unopened_loot", warmup, iters,
                    () -> provider.resolveEvidence(
                            f.session, "What useful items are in this chest?", f.unopenedLootTurnCtx),
                    bundle -> {
                        require("CHEST_CONTENTS".equals(bundle.queryKind()),
                                "unopened_loot queryKind=" + bundle.queryKind());
                        require(bundle.dataFreshness().status() == EvidenceStatus.UNKNOWN,
                                "unopened_loot freshness must be UNKNOWN, got " + bundle.dataFreshness().status());
                        require(bundle.relevantItemCounts().isEmpty(),
                                "unopened_loot must not expose item counts");
                        require(bundle.unknownReasons().stream()
                                        .anyMatch(r -> r.contains("unopened_loot")),
                                "unopened_loot missing restriction reason: " + bundle.unknownReasons());
                        assertNoLeaks(bundle, f.forbiddenLeakTokens, "chest_contents_unopened_loot");
                        return CheckOutcome.pass("freshness=UNKNOWN, reason=" + bundle.unknownReasons());
                    }));
        }

        // Verify historical double chest returns HISTORICAL_OBSERVATION & deduped count 42
        if (f.historicalDoubleChestTurnCtx != null) {
            ops.add("evidence_generation.chest_contents_historical_double", runOp(
                    "evidence_generation.chest_contents_historical_double", warmup, iters,
                    () -> provider.resolveEvidence(
                            f.session, "What useful items are in this chest?", f.historicalDoubleChestTurnCtx),
                    bundle -> {
                        require("CHEST_CONTENTS".equals(bundle.queryKind()),
                                "historical_double queryKind=" + bundle.queryKind());
                        require(bundle.dataFreshness().status() == EvidenceStatus.HISTORICAL_OBSERVATION,
                                "historical_double freshness=" + bundle.dataFreshness().status());
                        AggregatedItemCount marker = bundle.relevantItemCounts().stream()
                                .filter(c -> f.doubleChestItemId.equals(c.itemId()))
                                .findFirst().orElse(null);
                        require(marker != null
                                        && Objects.equals(marker.historicalObservedStorageCount(), f.expectedDoubleChestCount)
                                        && marker.verifiedAccessibleStorageCount() == null,
                                "historical_double dedup or freshness separation mismatch: " + marker);
                        assertNoLeaks(bundle, f.forbiddenLeakTokens, "chest_contents_historical_double");
                        return CheckOutcome.pass("freshness=HISTORICAL_OBSERVATION, marker_count="
                                + marker.historicalObservedStorageCount());
                    }));
        }

        return samples;
    }

    private static void runSerializationSizeOps(
            JsonObject ops,
            JsonObject payloadSizes,
            LoadedFixture f,
            Map<String, KnowledgeEvidenceBundle> archetypeBundles,
            int warmup,
            int iters) throws Exception {

        // 1. Time serialization_size.gson_bundle FIRST on a deterministic archetype BEFORE running
        //    the 6-archetype GSON size sweep so cold mode captures an un-prewarmed serialization sample.
        final String timedGsonArchetype = archetypeBundles.containsKey("MATERIAL_SHORTFALL")
                ? "MATERIAL_SHORTFALL"
                : archetypeBundles.keySet().iterator().next();
        KnowledgeEvidenceBundle timedGsonBundle = archetypeBundles.get(timedGsonArchetype);
        AtomicInteger timedGsonBytesRef = new AtomicInteger(-1);
        ops.add("serialization_size.gson_bundle", runOp(
                "serialization_size.gson_bundle", warmup, iters,
                () -> ProtocolConstants.GSON.toJson(timedGsonBundle).getBytes(StandardCharsets.UTF_8),
                bytes -> {
                    require(bytes.length > 0, "gson_bundle empty");
                    require(bytes.length <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                            "gson_bundle exceeded 65536 bytes: " + bytes.length);
                    String json = new String(bytes, StandardCharsets.UTF_8);
                    assertStringHasNoLeaks(json, f.forbiddenLeakTokens, "gson_" + timedGsonArchetype);
                    int prev = timedGsonBytesRef.get();
                    if (prev < 0) {
                        timedGsonBytesRef.set(bytes.length);
                    } else {
                        require(bytes.length == prev, "gson_bundle byte length drifted: " + bytes.length);
                    }
                    return CheckOutcome.pass("archetype=" + timedGsonArchetype + ", utf8_bytes=" + bytes.length);
                }));

        // Now sweep all 6 archetypes to record exact UTF-8 byte sizes & verify zero hidden leaks
        JsonObject gsonByArchetype = new JsonObject();
        int maxGsonBytes = 0;
        String largestArchetype = "";
        for (Map.Entry<String, KnowledgeEvidenceBundle> entry : archetypeBundles.entrySet()) {
            byte[] bytes = ProtocolConstants.GSON.toJson(entry.getValue()).getBytes(StandardCharsets.UTF_8);
            String json = new String(bytes, StandardCharsets.UTF_8);
            assertStringHasNoLeaks(json, f.forbiddenLeakTokens, "gson_" + entry.getKey());
            gsonByArchetype.addProperty(entry.getKey(), bytes.length);
            if (bytes.length > maxGsonBytes) {
                maxGsonBytes = bytes.length;
                largestArchetype = entry.getKey();
            }
        }
        payloadSizes.add("gson_bundle_utf8_bytes_by_archetype", gsonByArchetype);
        payloadSizes.addProperty("gson_bundle_timed_archetype", timedGsonArchetype);
        payloadSizes.addProperty("gson_bundle_max_utf8_bytes", maxGsonBytes);
        payloadSizes.addProperty("gson_bundle_max_archetype", largestArchetype);
        final String finalLargestArchetype = largestArchetype;

        // 2. Real OpenAiCompatibleCloudProvider outbound HTTP request capture on 127.0.0.1 ephemeral port
        AtomicReference<byte[]> lastCapturedBody = new AtomicReference<>(new byte[0]);
        AtomicInteger serverHits = new AtomicInteger(0);
        HttpServer server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try {
                serverHits.incrementAndGet();
                byte[] body = exchange.getRequestBody().readAllBytes();
                lastCapturedBody.set(body);
                byte[] resp = ("{\"id\":\"bench-resp\",\"model\":\"bench-model\","
                        + "\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\","
                        + "\"content\":\"{\\\"dialogue\\\":\\\"已核对当前合成与库存证据。\\\",\\\"overhead_bubble\\\":\\\"已核对\\\"}\"},"
                        + "\"finish_reason\":\"stop\"}],"
                        + "\"usage\":{\"prompt_tokens\":100,\"completion_tokens\":16,\"total_tokens\":116}}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
                exchange.sendResponseHeaders(200, resp.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(resp);
                }
            } finally {
                exchange.close();
            }
        });
        var serverExec = Executors.newFixedThreadPool(2, r -> {
            Thread t = new Thread(r, "bench-loopback-http");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(serverExec);
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        SessionCredentialStore credStore = new SessionCredentialStore();
        credStore.setSessionCredential(DUMMY_LOOPBACK_API_KEY, baseUrl);
        CloudProviderConfig cloudCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "bench-model", 10_000, 256);
        OpenAiCompatibleCloudProvider cloudProvider = new OpenAiCompatibleCloudProvider(() -> cloudCfg, credStore);

        try {
            Map<String, NativeTurnRequest> requestsByArchetype = new LinkedHashMap<>();
            for (Map.Entry<String, KnowledgeEvidenceBundle> entry : archetypeBundles.entrySet()) {
                NativeTurnRequest req = NativeTurnRequest.fromCapture(
                        "bench-ser-" + entry.getKey(),
                        f.session,
                        "Bench query for " + entry.getKey(),
                        false,
                        f.mainHandPresent).withKnowledgeEvidence(entry.getValue());
                requestsByArchetype.put(entry.getKey(), req);
            }

            // Pick richest GSON archetype as the timed HTTP loopback target so cold mode times
            // the very first OpenAiCompatibleCloudProvider.generateReply() invocation in the JVM!
            final String timedArchetype = requestsByArchetype.containsKey(finalLargestArchetype)
                    ? finalLargestArchetype
                    : requestsByArchetype.keySet().iterator().next();
            NativeTurnRequest timedReq = requestsByArchetype.get(timedArchetype);

            ops.add("serialization_size.openai_http_loopback", runOp(
                    "serialization_size.openai_http_loopback", Math.min(warmup, 5), Math.min(iters, 20),
                    () -> {
                        try {
                            return cloudProvider.generateReply(timedReq, CancellationToken.NONE)
                                    .get(10, TimeUnit.SECONDS);
                        } catch (Exception ex) {
                            throw new RuntimeException(ex);
                        }
                    },
                    reply -> {
                        byte[] captured = lastCapturedBody.get();
                        String bodyStr = new String(captured, StandardCharsets.UTF_8);
                        require("ok".equals(reply.status), "openai_http_loopback reply status=" + reply.status);
                        require(reply.action != null && "NONE".equals(reply.action.type),
                                "cloud reply must enforce action.type=NONE");
                        require(captured.length > 0
                                        && captured.length <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                                "openai_http_loopback body bytes=" + captured.length);
                        assertStringHasNoLeaks(bodyStr, f.forbiddenLeakTokens, "openai_http_" + timedArchetype);
                        require(!bodyStr.contains(DUMMY_LOOPBACK_API_KEY),
                                "API key leaked into outbound JSON request body!");
                        return CheckOutcome.pass("archetype=" + timedArchetype
                                + ", http_utf8_bytes=" + captured.length
                                + " <= " + OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
                    }));

            // Verify exact outbound HTTP request bytes & zero hidden leaks for ALL 6 archetypes
            JsonObject httpByArchetype = new JsonObject();
            int maxHttpBytes = 0;
            String maxHttpArchetype = "";
            for (Map.Entry<String, NativeTurnRequest> entry : requestsByArchetype.entrySet()) {
                AriaProtocolModels.CompanionReplyResponse reply =
                        cloudProvider.generateReply(entry.getValue(), CancellationToken.NONE)
                                .get(10, TimeUnit.SECONDS);
                byte[] captured = lastCapturedBody.get();
                String bodyStr = new String(captured, StandardCharsets.UTF_8);

                require("ok".equals(reply.status), "cloud loopback reply status=" + reply.status);
                require(reply.action != null && "NONE".equals(reply.action.type),
                        "cloud reply must enforce action.type=NONE");
                require(captured.length > 0 && captured.length <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                        "HTTP request body exceeded 65536 bytes for " + entry.getKey() + ": " + captured.length);
                assertStringHasNoLeaks(bodyStr, f.forbiddenLeakTokens, "openai_http_" + entry.getKey());
                require(!bodyStr.contains(DUMMY_LOOPBACK_API_KEY),
                        "API key leaked into outbound JSON request body!");

                httpByArchetype.addProperty(entry.getKey(), captured.length);
                if (captured.length > maxHttpBytes) {
                    maxHttpBytes = captured.length;
                    maxHttpArchetype = entry.getKey();
                }
            }

            payloadSizes.add("openai_http_request_utf8_bytes_by_archetype", httpByArchetype);
            payloadSizes.addProperty("openai_http_request_max_utf8_bytes", maxHttpBytes);
            payloadSizes.addProperty("openai_http_request_max_archetype", maxHttpArchetype);
            payloadSizes.addProperty("openai_max_request_bytes_cap", OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
            payloadSizes.addProperty("all_under_cap", maxHttpBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
            payloadSizes.addProperty("zero_hidden_leaks_verified", true);
        } finally {
            cloudProvider.shutdown();
            credStore.clear();
            server.stop(0);
            serverExec.shutdownNow();
        }
    }

    private static void runZeroModelCallsGuard(
            JsonObject guardOut,
            LoadedFixture f) throws Exception {
        AtomicInteger httpHits = new AtomicInteger(0);
        HttpServer server = HttpServer.create(
                new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        server.createContext("/", exchange -> {
            httpHits.incrementAndGet();
            byte[] resp = "{\"error\":\"unexpected_model_call\"}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(500, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            } finally {
                exchange.close();
            }
        });
        var serverExec = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "bench-zero-call-server");
            t.setDaemon(true);
            return t;
        });
        server.setExecutor(serverExec);
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        SessionCredentialStore credStore = new SessionCredentialStore();
        credStore.setSessionCredential(DUMMY_LOOPBACK_API_KEY, baseUrl);
        CloudProviderConfig cloudCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, baseUrl, "bench-model", 5_000, 128);
        OpenAiCompatibleCloudProvider cloudProvider = new OpenAiCompatibleCloudProvider(() -> cloudCfg, credStore);
        JavaTurnRuntime runtime = JavaTurnRuntime.forLiveCloud(cloudProvider, 5_000L);
        AriaBridgeService bridge = new AriaBridgeService(runtime, GameThreadBridge.NO_OP, Runnable::run);
        DefaultInformationVisibilityPolicy visibility = new DefaultInformationVisibilityPolicy();
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(() -> f.baseCapturedAtMs, visibility);
        bridge.setTurnEvidenceProvider(new DefaultTurnEvidenceProvider(
                knowledge, inventory, visibility, (s, m, c) -> f.progressionEntries));

        try {
            int[] counts = new int[5]; // [containers, invalidations, reloads, gameEvents, localControls]
            JsonObject opJson = runSingleColdOp("zero_model_calls_guard", () -> {
                // 1. Session lifecycle + health probe
                bridge.onSessionStarted(f.session);
                bridge.probeHealthAsync();

                // 2. Container observations
                populateInventory(inventory, f);
                counts[0] = f.containerObservations.size();

                // 3. Container invalidations & unloaded marks
                inventory.invalidateContainerAt(
                        f.session.saveId(), f.session.playerUuid(),
                        "minecraft:overworld", 0, 64, 0, "block_broken");
                inventory.markContainerUnloaded(
                        f.session.saveId(), f.session.playerUuid(),
                        ContainerIdentity.single(
                                f.session.saveId(), f.session.playerUuid(),
                                "minecraft:overworld", 200, 64, 200, "minecraft:chest", "Far Chest"));
                counts[1] = 2;

                // 4. Datapack invalidation + gen1 + gen2 reload
                knowledge.invalidate("datapack_reload");
                knowledge.updateFromCapture(f.gen1Capture);
                knowledge.updateFromCapture(f.gen2Capture);
                counts[2] = 2;

                // 5. Passive GameEvents enqueued & flush attempted
                String[] eventTypes = {
                        "inventory_change", "container_opened", "item_pickup", "block_break", "entity_death"
                };
                for (int i = 0; i < eventTypes.length; i++) {
                    AriaProtocolModels.GameEvent evt = new AriaProtocolModels.GameEvent();
                    evt.eventId = "bench-evt-" + i;
                    evt.dedupKey = "bench-dedup-" + i;
                    evt.sessionId = f.session.sessionId();
                    evt.saveId = f.session.saveId();
                    evt.playerUuid = f.session.playerUuid();
                    evt.timestampMs = f.baseCapturedAtMs + i;
                    evt.eventType = eventTypes[i];
                    bridge.enqueueEvent(evt);
                    counts[3]++;
                }
                bridge.flushEventsAsync();

                // 6. Local companion controls (FOLLOW/STAY buttons + direct local commands)
                boolean followOk = bridge.issueLocalControl(AllowedActionType.FOLLOW);
                boolean stayOk = bridge.issueLocalControl(AllowedActionType.STAY);
                String directFollowId = bridge.sendMessage("跟我来", false);
                String directStayId = bridge.sendMessage("留在这里", false);
                if (!followOk || !stayOk || directFollowId.isEmpty() || directStayId.isEmpty()) {
                    throw new AssertionError("Local control dispatch failed unexpectedly");
                }
                counts[4] = 4;

                // 7. Session end
                inventory.onSessionEnded(f.session);
                bridge.onSessionEnded();
                return counts;
            }, ignored -> {
                try {
                    Thread.sleep(50L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                }
                int hits = httpHits.get();
                require(hits == 0, "ZERO-MODEL-CALLS GUARD FAILED: observed " + hits + " outbound HTTP hits!");
                return CheckOutcome.pass("httpHits=0 after containerObs=" + counts[0]
                        + ", invalidations=" + counts[1]
                        + ", reloads=" + counts[2]
                        + ", gameEvents=" + counts[3]
                        + ", localControls=" + counts[4]);
            });

            long guardElapsedNs = opJson.getAsJsonArray("samples_ns").get(0).getAsLong();
            guardOut.addProperty("passed", httpHits.get() == 0);
            guardOut.addProperty("verified_before_recording", true);
            guardOut.addProperty("http_hits", httpHits.get());
            guardOut.addProperty("elapsed_ns", guardElapsedNs);
            guardOut.addProperty("elapsed_ms", guardElapsedNs / 1_000_000.0);
            guardOut.addProperty("container_observations_recorded", counts[0]);
            guardOut.addProperty("container_invalidations_fired", counts[1]);
            guardOut.addProperty("datapack_reloads_fired", counts[2]);
            guardOut.addProperty("passive_game_events_enqueued", counts[3]);
            guardOut.addProperty("local_controls_issued", counts[4]);
        } finally {
            bridge.shutdown();
            cloudProvider.shutdown();
            knowledge.shutdown();
            credStore.clear();
            server.stop(0);
            serverExec.shutdownNow();
        }
    }

    // -------------------------------------------------------------------------
    // Core Correctness Verifiers (HARD FAIL on core invariants)
    // -------------------------------------------------------------------------

    private static CheckOutcome verifyIndexBuildGen1(
            ModpackKnowledgePort.KnowledgeMetrics m, LoadedFixture f) {
        require(m.indexReady(), "index_build: indexReady must be true");
        require(m.generation() == f.expGen1Generation,
                "index_build: generation=" + m.generation() + " expected=" + f.expGen1Generation);
        require(m.indexedItemCount() == f.expGen1Items,
                "index_build: indexedItemCount=" + m.indexedItemCount() + " expected=" + f.expGen1Items);
        require(m.indexedRecipeCount() == f.expGen1Recipes,
                "index_build: indexedRecipeCount=" + m.indexedRecipeCount() + " expected=" + f.expGen1Recipes);
        require(m.indexedTagCount() == f.expGen1Tags,
                "index_build: indexedTagCount=" + m.indexedTagCount() + " expected=" + f.expGen1Tags);
        if (f.expGen1Supported >= 0) {
            require(m.supportedRecipeCount() == f.expGen1Supported,
                    "index_build: supported=" + m.supportedRecipeCount() + " expected=" + f.expGen1Supported);
        }
        if (f.expGen1Partial >= 0) {
            require(m.partialRecipeCount() == f.expGen1Partial,
                    "index_build: partial=" + m.partialRecipeCount() + " expected=" + f.expGen1Partial);
        }
        if (f.expGen1Unsupported >= 0) {
            require(m.unsupportedRecipeCount() == f.expGen1Unsupported,
                    "index_build: unsupported=" + m.unsupportedRecipeCount() + " expected=" + f.expGen1Unsupported);
        }
        return CheckOutcome.pass("gen=" + m.generation()
                + ", items=" + m.indexedItemCount()
                + ", recipes=" + m.indexedRecipeCount()
                + ", tags=" + m.indexedTagCount()
                + " (sup=" + m.supportedRecipeCount()
                + ", part=" + m.partialRecipeCount()
                + ", unsup=" + m.unsupportedRecipeCount() + ")");
    }

    private static CheckOutcome verifyReloadGen2(LocalModpackKnowledgeService svc, LoadedFixture f) {
        ModpackKnowledgePort.KnowledgeMetrics m = svc.getMetrics();
        require(m.indexReady(), "reload_index: indexReady must be true");
        require(m.generation() == f.expGen2Generation,
                "reload_index: generation=" + m.generation() + " expected=" + f.expGen2Generation);
        require(m.indexedRecipeCount() == f.expGen2Recipes,
                "reload_index: indexedRecipeCount=" + m.indexedRecipeCount() + " expected=" + f.expGen2Recipes);

        // Shield override verification
        ModpackKnowledgePort.RecipeQueryResult shieldRes = svc.findRecipes("minecraft:shield", true, 8);
        Optional<RecipeRecord> shieldOpt = shieldRes.recipes().stream()
                .filter(r -> "minecraft:shield".equals(r.recipeId()))
                .findFirst();
        require(shieldOpt.isPresent(), "reload_index: minecraft:shield missing after reload");
        RecipeRecord shield = shieldOpt.get();
        require(shield.datapackModifiedOrAdded() && shield.overridesVanilla(),
                "reload_index: minecraft:shield missing override flags");
        require(recipeUsesItem(shield, f.expReloadShieldUses),
                "reload_index: minecraft:shield must use " + f.expReloadShieldUses);
        require(!recipeUsesItem(shield, f.expReloadShieldNotUses),
                "reload_index: minecraft:shield must NOT use " + f.expReloadShieldNotUses);

        // Added recipe verification
        String addedOut = f.gen2RecipePrimaryOutputs.getOrDefault(f.expReloadAddedRecipeId, "minecraft:torch");
        ModpackKnowledgePort.RecipeQueryResult addedRes = svc.findRecipes(addedOut, true, 64);
        boolean addedFound = addedRes.recipes().stream()
                .anyMatch(r -> f.expReloadAddedRecipeId.equals(r.recipeId()));
        require(addedFound, "reload_index: added recipe " + f.expReloadAddedRecipeId
                + " not found via output " + addedOut);

        // Removed recipe verification
        String removedOut = f.recipePrimaryOutputs.getOrDefault(f.expReloadRemovedRecipeId, "");
        if (!removedOut.isEmpty()) {
            ModpackKnowledgePort.RecipeQueryResult remRes = svc.findRecipes(removedOut, true, 64);
            boolean stillPresent = remRes.recipes().stream()
                    .anyMatch(r -> f.expReloadRemovedRecipeId.equals(r.recipeId()));
            require(!stillPresent, "reload_index: removed recipe " + f.expReloadRemovedRecipeId + " still present!");
        }

        return CheckOutcome.pass("gen=" + m.generation()
                + ", recipes=" + m.indexedRecipeCount()
                + ", shield_uses=" + f.expReloadShieldUses
                + ", added=" + f.expReloadAddedRecipeId
                + ", removed=" + f.expReloadRemovedRecipeId);
    }

    private static void populateInventory(SaveScopedInventoryService inv, LoadedFixture f) {
        for (ObservedContainerRecord rec : f.containerObservations) {
            inv.recordContainerObservation(f.session, rec);
        }
        for (UnsupportedStorageSpec spec : f.unsupportedStorage) {
            ContainerIdentity cid = ContainerIdentity.single(
                    f.session.saveId(),
                    f.session.playerUuid(),
                    spec.dimension, spec.x, spec.y, spec.z,
                    spec.containerType, spec.label);
            inv.recordUnsupportedStorage(
                    f.session.saveId(), f.session.playerUuid(),
                    cid, spec.systemName, spec.reason);
        }
    }

    private static CheckOutcome verifyPopulatedInventory(SaveScopedInventoryService inv, LoadedFixture f) {
        List<AggregatedItemCount> dcRows = inv.countItems(
                f.session, f.defaultTurnCtx, List.of(f.doubleChestItemId), Map.of());
        AggregatedItemCount dc = dcRows.stream()
                .filter(r -> f.doubleChestItemId.equals(r.itemId()))
                .findFirst().orElse(null);
        require(dc != null, "populated inventory missing " + f.doubleChestItemId);
        require(Objects.equals(dc.historicalObservedStorageCount(), f.expectedDoubleChestCount),
                "double-chest dedup failed: got " + dc.historicalObservedStorageCount()
                        + " expected " + f.expectedDoubleChestCount);
        require(!Objects.equals(dc.historicalObservedStorageCount(), f.forbiddenDoubleChestCount),
                "double-chest doubled to " + f.forbiddenDoubleChestCount);

        String singleChestNote = "";
        if (f.hasSingleChestUpdateDedup) {
            List<AggregatedItemCount> scRows = inv.countItems(
                    f.session, f.defaultTurnCtx, List.of(f.singleChestItemId), Map.of());
            AggregatedItemCount sc = scRows.stream()
                    .filter(r -> f.singleChestItemId.equals(r.itemId()))
                    .findFirst().orElse(null);
            require(sc != null, "populated inventory missing singleChestUpdateDedup " + f.singleChestItemId);
            require(Objects.equals(sc.historicalObservedStorageCount(), f.expectedSingleChestCount),
                    "single-chest update dedup failed: got " + sc.historicalObservedStorageCount()
                            + " expected " + f.expectedSingleChestCount);
            require(!Objects.equals(sc.historicalObservedStorageCount(), f.forbiddenSingleChestCount),
                    "single-chest update summed to " + f.forbiddenSingleChestCount);
            singleChestNote = ", single_chest_update=" + sc.historicalObservedStorageCount();
        }

        // Cross-save isolation check
        InventoryEvidenceSnapshot secondarySnap = inv.inspectInventory(
                f.secondarySession, null, null, null, 64, 256);
        require(secondarySnap.containers().isEmpty(),
                "cross-save leak! secondarySession saw " + secondarySnap.containers().size() + " containers");

        // Unopened loot secret stripping check
        InventoryEvidenceSnapshot primarySnap = inv.inspectInventory(
                f.session, f.defaultTurnCtx, null, null, 64, 256);
        assertStringHasNoLeaks(ProtocolConstants.GSON.toJson(primarySnap),
                f.forbiddenLeakTokens, "populateInventory");

        return CheckOutcome.pass("ingested=" + f.containerObservations.size()
                + ", double_chest=" + dc.historicalObservedStorageCount()
                + singleChestNote
                + ", cross_save_containers=0");
    }

    // -------------------------------------------------------------------------
    // Timing & Measurement Harness Helpers
    // -------------------------------------------------------------------------

    @FunctionalInterface
    private interface ResultVerifier<T> {
        CheckOutcome verify(T result);
    }

    private record CheckOutcome(String status, String summary, JsonObject details) {
        static CheckOutcome pass(String summary) {
            return new CheckOutcome("PASS", summary, null);
        }

        static CheckOutcome pass(String summary, JsonObject details) {
            return new CheckOutcome("PASS", summary, details);
        }

        static CheckOutcome baselineGap(String summary, JsonObject details) {
            return new CheckOutcome("BASELINE_GAP_OBSERVED", summary, details);
        }
    }

    private record GcSnapshot(long count, long timeMs, long usedHeapBytes, long totalHeapBytes, long maxHeapBytes) {}

    private static GcSnapshot captureGc() {
        long count = 0L;
        long timeMs = 0L;
        for (GarbageCollectorMXBean bean : GC_BEANS) {
            long c = bean.getCollectionCount();
            long t = bean.getCollectionTime();
            if (c > 0L) {
                count += c;
            }
            if (t > 0L) {
                timeMs += t;
            }
        }
        Runtime rt = Runtime.getRuntime();
        long total = rt.totalMemory();
        long used = total - rt.freeMemory();
        return new GcSnapshot(count, timeMs, used, total, rt.maxMemory());
    }

    private static <T> JsonObject runSingleColdOp(
            String opName, Supplier<T> action, ResultVerifier<T> verifier) {
        GcSnapshot gcBefore = captureGc();
        long t0 = System.nanoTime();
        T result = action.get();
        long elapsedNs = System.nanoTime() - t0;
        GcSnapshot gcAfter = captureGc();

        // Correctness asserted strictly BEFORE recording timing sample!
        CheckOutcome outcome = verifier.verify(result);

        JsonArray samplesNs = new JsonArray();
        samplesNs.add(elapsedNs);
        JsonArray gcCountDeltas = new JsonArray();
        gcCountDeltas.add(Math.max(0L, gcAfter.count - gcBefore.count));
        JsonArray gcTimeDeltas = new JsonArray();
        gcTimeDeltas.add(Math.max(0L, gcAfter.timeMs - gcBefore.timeMs));

        return buildOpRecord(
                opName, 0, 1, samplesNs, gcCountDeltas, gcTimeDeltas,
                gcBefore, gcAfter, outcome, true);
    }

    private static <T> JsonObject runOp(
            String opName, int warmupIters, int measuredIters, Supplier<T> action, ResultVerifier<T> verifier) {
        if (warmupIters == 0 && measuredIters == 1) {
            return runSingleColdOp(opName, action, verifier);
        }

        // 1. Warmup phase (strictly excluded from recorded samples)
        T lastWarmupResult = null;
        for (int w = 0; w < warmupIters; w++) {
            lastWarmupResult = action.get();
        }
        if (lastWarmupResult == null) {
            lastWarmupResult = action.get();
        }
        // 2. Full correctness verification BEFORE entering measured timing loop
        CheckOutcome preOutcome = verifier.verify(lastWarmupResult);

        // 3. Measured loop with per-sample GC delta + post-timer correctness verification BEFORE recording
        JsonArray samplesNs = new JsonArray();
        JsonArray gcCountDeltas = new JsonArray();
        JsonArray gcTimeDeltas = new JsonArray();
        GcSnapshot blockBefore = captureGc();

        CheckOutcome finalOutcome = preOutcome;
        for (int i = 0; i < measuredIters; i++) {
            GcSnapshot sBefore = captureGc();
            long t0 = System.nanoTime();
            T res = action.get();
            long elapsedNs = System.nanoTime() - t0;
            GcSnapshot sAfter = captureGc();

            // Verify every measured result AFTER stopping timer and BEFORE committing sample
            finalOutcome = verifier.verify(res);
            samplesNs.add(elapsedNs);
            gcCountDeltas.add(Math.max(0L, sAfter.count - sBefore.count));
            gcTimeDeltas.add(Math.max(0L, sAfter.timeMs - sBefore.timeMs));
        }
        GcSnapshot blockAfter = captureGc();

        return buildOpRecord(
                opName, warmupIters, measuredIters, samplesNs, gcCountDeltas, gcTimeDeltas,
                blockBefore, blockAfter, finalOutcome, true);
    }

    private static <S, R> JsonObject runWarmOpWithLifecycle(
            String opName,
            int warmupIters,
            int measuredIters,
            Supplier<S> setup,
            java.util.function.Function<S, R> action,
            Consumer<S> teardown,
            ResultVerifier<R> verifier) {

        // Warmup + pre-measurement correctness verification
        CheckOutcome preOutcome = null;
        int totalWarm = Math.max(1, warmupIters);
        for (int w = 0; w < totalWarm; w++) {
            S state = setup.get();
            try {
                R res = action.apply(state);
                if (w == totalWarm - 1) {
                    preOutcome = verifier.verify(res);
                }
            } finally {
                teardown.accept(state);
            }
        }

        JsonArray samplesNs = new JsonArray();
        JsonArray gcCountDeltas = new JsonArray();
        JsonArray gcTimeDeltas = new JsonArray();
        GcSnapshot blockBefore = captureGc();
        CheckOutcome finalOutcome = preOutcome;

        for (int i = 0; i < measuredIters; i++) {
            S state = setup.get();
            try {
                GcSnapshot sBefore = captureGc();
                long t0 = System.nanoTime();
                R res = action.apply(state);
                long elapsedNs = System.nanoTime() - t0;
                GcSnapshot sAfter = captureGc();

                finalOutcome = verifier.verify(res);
                samplesNs.add(elapsedNs);
                gcCountDeltas.add(Math.max(0L, sAfter.count - sBefore.count));
                gcTimeDeltas.add(Math.max(0L, sAfter.timeMs - sBefore.timeMs));
            } finally {
                teardown.accept(state);
            }
        }
        GcSnapshot blockAfter = captureGc();

        return buildOpRecord(
                opName, warmupIters, measuredIters, samplesNs, gcCountDeltas, gcTimeDeltas,
                blockBefore, blockAfter, finalOutcome, true);
    }

    private static JsonObject buildOpRecord(
            String opName,
            int warmupIters,
            int measuredIters,
            JsonArray samplesNs,
            JsonArray gcCountDeltas,
            JsonArray gcTimeDeltas,
            GcSnapshot before,
            GcSnapshot after,
            CheckOutcome outcome,
            boolean verifiedBeforeRecording) {
        JsonObject obj = new JsonObject();
        obj.addProperty("op_name", opName);
        obj.addProperty("warmup_iterations", warmupIters);
        obj.addProperty("measured_iterations", measuredIters);
        obj.addProperty("timer_clock", "System.nanoTime");
        obj.addProperty("verified_before_recording", verifiedBeforeRecording);
        obj.addProperty("correctness_status", outcome.status);
        obj.addProperty("correctness_summary", outcome.summary);
        if (outcome.details != null) {
            obj.add("correctness_details", outcome.details);
        }
        long timedGcCountSum = 0L;
        for (JsonElement el : gcCountDeltas) {
            timedGcCountSum += el.getAsLong();
        }
        long timedGcTimeSum = 0L;
        for (JsonElement el : gcTimeDeltas) {
            timedGcTimeSum += el.getAsLong();
        }
        obj.add("samples_ns", samplesNs);
        obj.add("sample_gc_count_deltas", gcCountDeltas);
        obj.add("sample_gc_time_ms_deltas", gcTimeDeltas);
        obj.addProperty("gc_total_count_delta", timedGcCountSum);
        obj.addProperty("gc_total_time_ms_delta", timedGcTimeSum);
        obj.addProperty("outer_block_gc_count_delta", Math.max(0L, after.count - before.count));
        obj.addProperty("outer_block_gc_time_ms_delta", Math.max(0L, after.timeMs - before.timeMs));
        obj.addProperty("heap_before_bytes", before.usedHeapBytes);
        obj.addProperty("heap_after_bytes", after.usedHeapBytes);
        obj.addProperty("heap_total_after_bytes", after.totalHeapBytes);
        obj.addProperty("heap_max_bytes", after.maxHeapBytes);
        return obj;
    }

    // -------------------------------------------------------------------------
    // Assertion & Helper Utilities
    // -------------------------------------------------------------------------

    private static void require(boolean cond, String message) {
        if (!cond) {
            throw new AssertionError("HARD_FAIL correctness assertion failed: " + message);
        }
    }

    private static void assertNoLeaks(
            KnowledgeEvidenceBundle bundle, List<String> forbiddenTokens, String context) {
        String json = ProtocolConstants.GSON.toJson(bundle);
        assertStringHasNoLeaks(json, forbiddenTokens, context);
    }

    private static void assertStringHasNoLeaks(String text, List<String> forbiddenTokens, String context) {
        for (String token : forbiddenTokens) {
            if (token != null && !token.isEmpty() && text.contains(token)) {
                throw new AssertionError("HARD_FAIL forbidden leak token '" + token + "' found in " + context);
            }
        }
    }

    private static boolean recipeUsesItem(RecipeRecord recipe, String itemId) {
        String norm = itemId.toLowerCase(Locale.ROOT);
        for (RecipeIngredientSpec spec : recipe.inputs()) {
            if (spec == null) {
                continue;
            }
            for (IngredientAlternative alt : spec.alternatives()) {
                if (alt != null && norm.equals(alt.itemId())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static MaterialShortfallEntry findShortfall(
            KnowledgeEvidenceBundle bundle, String recipeId, String requiredItemOrTag) {
        String normKey = requiredItemOrTag.toLowerCase(Locale.ROOT);
        for (MaterialShortfallEntry e : bundle.shortfalls()) {
            if (recipeId.equalsIgnoreCase(e.recipeId())
                    && e.requiredItemOrTag().toLowerCase(Locale.ROOT).startsWith(normKey)) {
                return e;
            }
        }
        return null;
    }

    private static JsonObject collectJvmEnvironment() {
        JsonObject env = new JsonObject();
        RuntimeMXBean rtMx = ManagementFactory.getRuntimeMXBean();
        env.addProperty("jvm_pid", ProcessHandle.current().pid());
        env.addProperty("java_version", System.getProperty("java.version", ""));
        env.addProperty("java_runtime_version", System.getProperty("java.runtime.version", ""));
        env.addProperty("java_vendor", System.getProperty("java.vendor", ""));
        env.addProperty("java_vm_name", System.getProperty("java.vm.name", ""));
        env.addProperty("os_name", System.getProperty("os.name", ""));
        env.addProperty("os_version", System.getProperty("os.version", ""));
        env.addProperty("os_arch", System.getProperty("os.arch", ""));
        env.addProperty("available_processors", Runtime.getRuntime().availableProcessors());
        env.addProperty("heap_max_bytes", Runtime.getRuntime().maxMemory());

        JsonArray jvmArgs = new JsonArray();
        for (String arg : rtMx.getInputArguments()) {
            jvmArgs.add(arg);
        }
        env.add("jvm_input_arguments", jvmArgs);

        JsonArray gcNames = new JsonArray();
        for (GarbageCollectorMXBean gc : GC_BEANS) {
            gcNames.add(gc.getName());
        }
        env.add("gc_collectors", gcNames);
        return env;
    }

    private static String sha256File(Path path) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(Files.newInputStream(path))) {
            byte[] buf = new byte[65536];
            int r;
            while ((r = in.read(buf)) != -1) {
                md.update(buf, 0, r);
            }
        }
        byte[] digest = md.digest();
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    // -------------------------------------------------------------------------
    // Fixture Loading (Strictly Untimed, Defensive h-benchmark-fixture-v1 Parser)
    // -------------------------------------------------------------------------

    private record UnsupportedStorageSpec(
            String dimension, int x, int y, int z, String containerType, String label, String systemName, String reason) {}

    private record ExpectedUse(int minTotalMatches, String mustContainRecipeId) {}

    private record ExpectedShortfallRow(int required, int carried, int missing) {}

    private record ExpectedTagShortfall(
            String requiredTag, int required, int trueExpectedCarried, int trueExpectedMissing) {}

    private record ExpectedOverlapShortfall(
            String slot1Item, int slot1Required, String slot2Tag, int slot2Required,
            int carriedIron, int trueTotalRequiredCombined, int trueExpectedCombinedMissing) {}

    private static final class LoadedFixture {
        String schemaVersion;
        String tier;
        boolean synthetic;
        String disclaimer;
        long seed;
        JsonObject scaleSummaryJson;

        RuntimeKnowledgeCapture gen1Capture;
        RuntimeKnowledgeCapture gen2Capture;
        long baseCapturedAtMs;
        Map<String, Integer> tagMemberCounts = new HashMap<>();
        Set<String> fullTag1000Members = Set.of();
        Map<String, String> recipePrimaryOutputs = new HashMap<>();
        Map<String, String> gen2RecipePrimaryOutputs = new HashMap<>();

        SessionContext session;
        SessionContext secondarySession;
        HeldItemSnapshot mainHandItem;
        MainHandCaptureResult mainHandPresent;
        List<ItemStackData> carriedStacks;
        ObservedContainerRecord openContainerNow;
        List<ObservedContainerRecord> containerObservations;
        List<UnsupportedStorageSpec> unsupportedStorage;
        List<ProgressionEntry> progressionEntries;

        TurnGameContextCapture defaultTurnCtx;
        TurnGameContextCapture unknownCarriedTurnCtx;
        TurnGameContextCapture unopenedLootTurnCtx;
        TurnGameContextCapture historicalDoubleChestTurnCtx;

        // Expected answers
        long expGen1Generation = 1L;
        int expGen1Items;
        int expGen1Recipes;
        int expGen1Tags;
        int expGen1Supported = -1;
        int expGen1Partial = -1;
        int expGen1Unsupported = -1;

        long expGen2Generation = 2L;
        int expGen2Recipes;
        String expReloadShieldUses = "minecraft:copper_ingot";
        String expReloadShieldNotUses = "minecraft:iron_ingot";
        String expReloadAddedRecipeId = "bench:datapack_copper_torch";
        String expReloadRemovedRecipeId = "bench:removable_legacy_recipe";

        Map<String, ExpectedUse> expectedItemUses = new HashMap<>();
        int expectedIronCarried = 3;
        int expectedIronAccessible = 4;
        int expectedIronHistorical = 0;
        boolean expectedIronHasUnknown = true;
        int expectedPotionVariants = 2;
        String doubleChestItemId = "bench:double_chest_marker_ingot";
        int expectedDoubleChestCount = 42;
        int forbiddenDoubleChestCount = 84;
        boolean hasSingleChestUpdateDedup = false;
        String singleChestItemId = "minecraft:copper_ingot";
        int expectedSingleChestCount = 19;
        int forbiddenSingleChestCount = 29;

        Map<String, ExpectedShortfallRow> ironPickaxeExpected = new HashMap<>();
        Map<String, ExpectedShortfallRow> shieldGen1Expected = new HashMap<>();
        Map<String, ExpectedTagShortfall> tagShortfallExpected = new HashMap<>();
        ExpectedOverlapShortfall overlapExpected = new ExpectedOverlapShortfall(
                "minecraft:iron_ingot", 2, "#bench:overlap_ingots", 3, 3, 5, 2);
        List<String> forbiddenLeakTokens = List.of(
                "BENCH_HIDDEN_SPOILER_TITLE_999",
                "BENCH_HIDDEN_REWARD_999",
                "BENCH_HIDDEN_REQ_999",
                "bench:secret_unopened_loot_gem");
    }

    private static LoadedFixture loadFixture(Path path) throws IOException {
        JsonObject root;
        try (InputStream rawIn = new BufferedInputStream(Files.newInputStream(path));
                InputStream decoded = path.toString().endsWith(".gz") ? new GZIPInputStream(rawIn) : rawIn;
                Reader reader = new InputStreamReader(decoded, StandardCharsets.UTF_8)) {
            root = JsonParser.parseReader(reader).getAsJsonObject();
        }

        LoadedFixture f = new LoadedFixture();
        f.schemaVersion = str(root, "schemaVersion", "");
        require("h-benchmark-fixture-v1".equals(f.schemaVersion),
                "Unsupported fixture schemaVersion: " + f.schemaVersion);

        JsonObject meta = obj(root, "metadata");
        f.tier = str(meta, "tier", "unknown");
        f.synthetic = bool(meta, "synthetic", true);
        f.disclaimer = str(meta, "disclaimer", "");
        f.seed = lng(meta, "seed", 0L);
        f.scaleSummaryJson = obj(meta, "scaleSummary");

        // Parse baselineCapture (gen1)
        JsonObject bc = obj(root, "baselineCapture");
        long gen1 = lng(bc, "generation", 1L);
        long capMs1 = lng(bc, "capturedAtMs", 1765843200000L);
        f.baseCapturedAtMs = capMs1;
        boolean complete1 = bool(bc, "complete", true);
        List<String> unknownReasons1 = strList(bc, "unknownReasons");
        List<String> unsupportedCats1 = strList(bc, "unsupportedCategories");

        List<ItemIdentity> items = new ArrayList<>();
        for (JsonElement el : arr(bc, "registeredItems")) {
            JsonObject o = el.getAsJsonObject();
            items.add(new ItemIdentity(
                    str(o, "itemId", ""),
                    str(o, "namespace", ""),
                    str(o, "path", ""),
                    str(o, "displayName", ""),
                    str(o, "description", ""),
                    strList(o, "tags"),
                    bool(o, "registered", true)));
        }

        Map<String, List<String>> tagToItems = new LinkedHashMap<>();
        JsonObject tagObj = obj(bc, "tagToItemIds");
        for (Map.Entry<String, JsonElement> e : tagObj.entrySet()) {
            List<String> members = new ArrayList<>();
            if (e.getValue().isJsonArray()) {
                for (JsonElement m : e.getValue().getAsJsonArray()) {
                    members.add(m.getAsString());
                }
            }
            String normTag = ItemIdentity.normalizeTagId(e.getKey());
            tagToItems.put(normTag, members);
            f.tagMemberCounts.put(normTag, members.size());
        }
        if (tagToItems.containsKey("bench:tag_1000")) {
            f.fullTag1000Members = Set.copyOf(tagToItems.get("bench:tag_1000"));
        }

        List<RecipeRecord> gen1Recipes = new ArrayList<>();
        for (JsonElement el : arr(bc, "loadedRecipes")) {
            RecipeRecord r = parseRecipe(el.getAsJsonObject());
            gen1Recipes.add(r);
            if (!r.outputs().isEmpty() && !r.outputs().get(0).itemId().isEmpty()) {
                f.recipePrimaryOutputs.put(r.recipeId(), r.outputs().get(0).itemId());
            }
        }

        f.gen1Capture = new RuntimeKnowledgeCapture(
                gen1, capMs1, items, tagToItems, gen1Recipes, unsupportedCats1, complete1, unknownReasons1);

        // Build gen2Capture by applying reloadPatch strictly outside timers
        JsonObject rp = obj(root, "reloadPatch");
        long gen2 = lng(rp, "generation", gen1 + 1L);
        long capMs2 = lng(rp, "capturedAtMs", capMs1 + 60_000L);
        Set<String> removeIds = new LinkedHashSet<>();
        for (String rid : strList(rp, "removeRecipeIds")) {
            removeIds.add(rid.trim().toLowerCase(Locale.ROOT));
        }
        Map<String, RecipeRecord> gen2Map = new LinkedHashMap<>();
        for (RecipeRecord r : gen1Recipes) {
            if (!removeIds.contains(r.recipeId())) {
                gen2Map.put(r.recipeId(), r);
            }
        }
        for (JsonElement el : arr(rp, "upsertRecipes")) {
            RecipeRecord r = parseRecipe(el.getAsJsonObject());
            gen2Map.put(r.recipeId(), r);
            if (!r.outputs().isEmpty() && !r.outputs().get(0).itemId().isEmpty()) {
                f.gen2RecipePrimaryOutputs.put(r.recipeId(), r.outputs().get(0).itemId());
            }
        }
        List<RecipeRecord> gen2Recipes = new ArrayList<>(gen2Map.values());
        f.gen2Capture = new RuntimeKnowledgeCapture(
                gen2, capMs2, items, tagToItems, gen2Recipes, unsupportedCats1, complete1, unknownReasons1);

        // Parse inventoryFixture
        JsonObject invF = obj(root, "inventoryFixture");
        f.session = parseSession(obj(invF, "session"));
        f.secondarySession = parseSession(obj(invF, "secondarySession"));
        f.mainHandItem = parseHeldItem(obj(invF, "mainHandItem"));
        f.mainHandPresent = MainHandCaptureResult.of(f.mainHandItem, "minecraft:overworld", capMs1);

        f.carriedStacks = new ArrayList<>();
        for (JsonElement el : arr(invF, "carriedStacks")) {
            f.carriedStacks.add(parseItemStack(el.getAsJsonObject()));
        }

        f.openContainerNow = invF.has("openContainerNow") && invF.get("openContainerNow").isJsonObject()
                ? parseObservedContainer(invF.getAsJsonObject("openContainerNow"), f.session)
                : null;

        f.containerObservations = new ArrayList<>();
        ContainerIdentity unopenedLootId = null;
        ContainerIdentity doubleChestId = null;
        for (JsonElement el : arr(invF, "containerObservations")) {
            ObservedContainerRecord rec = parseObservedContainer(el.getAsJsonObject(), f.session);
            f.containerObservations.add(rec);
            if (unopenedLootId == null && isUnopenedLootRecord(rec)) {
                unopenedLootId = rec.identity();
            }
            if (doubleChestId == null && rec.identity().doubleContainer()) {
                doubleChestId = rec.identity();
            }
        }

        f.unsupportedStorage = new ArrayList<>();
        for (JsonElement el : arr(invF, "unsupportedStorage")) {
            JsonObject o = el.getAsJsonObject();
            f.unsupportedStorage.add(new UnsupportedStorageSpec(
                    str(o, "dimension", "minecraft:overworld"),
                    numInt(o, "x", 0),
                    numInt(o, "y", 64),
                    numInt(o, "z", 0),
                    str(o, "containerType", "ae2:crafting_terminal"),
                    str(o, "label", ""),
                    str(o, "systemName", ""),
                    str(o, "reason", "unsupported_storage")));
        }

        f.progressionEntries = new ArrayList<>();
        for (JsonElement el : arr(invF, "progressionEntries")) {
            JsonObject o = el.getAsJsonObject();
            VisibilityLevel vis = parseVisibility(str(o, "visibility", "UNKNOWN"));
            List<String> rewards = o.has("visibleRewards") ? strList(o, "visibleRewards") : strList(o, "rewards");
            List<String> reqs = o.has("visibleRequirements")
                    ? strList(o, "visibleRequirements") : strList(o, "requirements");
            f.progressionEntries.add(new ProgressionEntry(
                    str(o, "entryId", ""),
                    str(o, "sourceMod", ""),
                    str(o, "title", ""),
                    str(o, "summary", ""),
                    vis,
                    bool(o, "completed", false),
                    rewards,
                    reqs,
                    str(o, "unknownReason", "")));
        }

        // Construct TurnGameContextCaptures
        ContainerIdentity openTargetId = f.openContainerNow == null ? null : f.openContainerNow.identity();
        f.defaultTurnCtx = new TurnGameContextCapture(
                f.mainHandPresent,
                null,
                List.of(),
                f.carriedStacks,
                EvidenceStatus.VERIFIED_CURRENT,
                openTargetId != null ? "block" : "none",
                openTargetId != null ? openTargetId.containerType() : "",
                openTargetId != null ? openTargetId.label() : "",
                openTargetId != null ? openTargetId.x() : null,
                openTargetId != null ? openTargetId.y() : null,
                openTargetId != null ? openTargetId.z() : null,
                openTargetId,
                f.openContainerNow,
                capMs1,
                "minecraft:overworld",
                List.of());

        f.unknownCarriedTurnCtx = new TurnGameContextCapture(
                MainHandCaptureResult.unavailable("main_hand_unavailable"),
                null,
                List.of(),
                List.of(),
                EvidenceStatus.UNKNOWN,
                "none",
                "",
                "",
                null, null, null,
                null,
                null,
                capMs1,
                "minecraft:overworld",
                List.of("carried_inventory_unavailable"));

        if (unopenedLootId != null) {
            f.unopenedLootTurnCtx = new TurnGameContextCapture(
                    f.mainHandPresent,
                    null,
                    List.of(),
                    f.carriedStacks,
                    EvidenceStatus.VERIFIED_CURRENT,
                    "block",
                    unopenedLootId.containerType(),
                    unopenedLootId.label(),
                    unopenedLootId.x(),
                    unopenedLootId.y(),
                    unopenedLootId.z(),
                    unopenedLootId,
                    null,
                    capMs1,
                    unopenedLootId.dimension(),
                    List.of());
        }

        if (doubleChestId != null) {
            f.historicalDoubleChestTurnCtx = new TurnGameContextCapture(
                    f.mainHandPresent,
                    null,
                    List.of(),
                    f.carriedStacks,
                    EvidenceStatus.VERIFIED_CURRENT,
                    "block",
                    doubleChestId.containerType(),
                    doubleChestId.label(),
                    doubleChestId.x(),
                    doubleChestId.y(),
                    doubleChestId.z(),
                    doubleChestId,
                    null,
                    capMs1,
                    doubleChestId.dimension(),
                    List.of());
        }

        // Parse expectedAnswers
        JsonObject exp = obj(root, "expectedAnswers");
        JsonObject expGen1 = obj(exp, "indexBuildGen1");
        f.expGen1Generation = lng(expGen1, "generation", gen1);
        f.expGen1Items = numInt(expGen1, "indexedItemCount", items.size());
        f.expGen1Recipes = numInt(expGen1, "indexedRecipeCount", gen1Recipes.size());
        f.expGen1Tags = numInt(expGen1, "indexedTagCount", tagToItems.size());
        if (expGen1.has("supportedRecipeCount")) {
            f.expGen1Supported = numInt(expGen1, "supportedRecipeCount", -1);
        }
        if (expGen1.has("partialRecipeCount")) {
            f.expGen1Partial = numInt(expGen1, "partialRecipeCount", -1);
        }
        if (expGen1.has("unsupportedRecipeCount")) {
            f.expGen1Unsupported = numInt(expGen1, "unsupportedRecipeCount", -1);
        }

        JsonObject expGen2 = obj(exp, "reloadGen2");
        f.expGen2Generation = lng(expGen2, "generation", gen2);
        f.expGen2Recipes = numInt(expGen2, "indexedRecipeCount", gen2Recipes.size());
        f.expReloadShieldUses = str(expGen2, "shieldUsesItem", "minecraft:copper_ingot");
        f.expReloadShieldNotUses = str(expGen2, "shieldNotUsesItem", "minecraft:iron_ingot");
        f.expReloadAddedRecipeId = str(expGen2, "addedRecipeId", "bench:datapack_copper_torch");
        f.expReloadRemovedRecipeId = str(expGen2, "removedRecipeId", "bench:removable_legacy_recipe");

        JsonObject expUses = obj(exp, "sentinelItemUses");
        for (Map.Entry<String, JsonElement> e : expUses.entrySet()) {
            if (e.getValue().isJsonObject()) {
                JsonObject uo = e.getValue().getAsJsonObject();
                f.expectedItemUses.put(
                        e.getKey(),
                        new ExpectedUse(numInt(uo, "minTotalMatches", 1), str(uo, "mustContainRecipeId", "")));
            }
        }

        JsonObject expInv = obj(exp, "sentinelInventoryCounts");
        if (expInv.has("minecraft:iron_ingot") && expInv.get("minecraft:iron_ingot").isJsonObject()) {
            JsonObject io = expInv.getAsJsonObject("minecraft:iron_ingot");
            f.expectedIronCarried = numInt(io, "verifiedCarried", 3);
            f.expectedIronAccessible = numInt(io, "verifiedAccessibleStorage", 4);
            f.expectedIronHistorical = numInt(io, "historicalObservedStorage", 0);
            f.expectedIronHasUnknown = bool(io, "hasUnknownSources", true);
        }
        if (expInv.has("minecraft:potion") && expInv.get("minecraft:potion").isJsonObject()) {
            f.expectedPotionVariants = numInt(expInv.getAsJsonObject("minecraft:potion"), "distinctVariantRows", 2);
        }
        if (expInv.has("doubleChestIronDedup") && expInv.get("doubleChestIronDedup").isJsonObject()) {
            JsonObject dc = expInv.getAsJsonObject("doubleChestIronDedup");
            f.doubleChestItemId = str(dc, "itemId", "bench:double_chest_marker_ingot");
            f.expectedDoubleChestCount = numInt(dc, "expectedHistoricalCount", 42);
            f.forbiddenDoubleChestCount = numInt(dc, "forbiddenDoubledCount", 84);
        }
        if (expInv.has("singleChestUpdateDedup") && expInv.get("singleChestUpdateDedup").isJsonObject()) {
            JsonObject sc = expInv.getAsJsonObject("singleChestUpdateDedup");
            f.hasSingleChestUpdateDedup = true;
            f.singleChestItemId = str(sc, "itemId", "minecraft:copper_ingot");
            f.expectedSingleChestCount = numInt(sc, "expectedHistoricalCount", 19);
            f.forbiddenSingleChestCount = numInt(sc, "forbiddenSummedCount", 29);
        }

        JsonObject expSf = obj(exp, "sentinelShortfalls");
        parseShortfallMap(obj(expSf, "minecraft:iron_pickaxe"), f.ironPickaxeExpected);
        parseShortfallMap(obj(expSf, "minecraft:shield_gen1"), f.shieldGen1Expected);
        for (int sz : new int[]{65, 129, 256, 1000}) {
            String key = "bench:recipe_tag_" + sz;
            if (expSf.has(key) && expSf.get(key).isJsonObject()) {
                JsonObject to = expSf.getAsJsonObject(key);
                f.tagShortfallExpected.put(key, new ExpectedTagShortfall(
                        str(to, "requiredTag", "#bench:tag_" + sz),
                        numInt(to, "required", 4),
                        numInt(to, "trueExpectedCarried", 5),
                        numInt(to, "trueExpectedMissing", 0)));
            }
        }
        if (expSf.has("bench:recipe_overlap_alloy") && expSf.get("bench:recipe_overlap_alloy").isJsonObject()) {
            JsonObject oo = expSf.getAsJsonObject("bench:recipe_overlap_alloy");
            f.overlapExpected = new ExpectedOverlapShortfall(
                    str(oo, "slot1Item", "minecraft:iron_ingot"),
                    numInt(oo, "slot1Required", 2),
                    str(oo, "slot2Tag", "#bench:overlap_ingots"),
                    numInt(oo, "slot2Required", 3),
                    numInt(oo, "carriedIron", 3),
                    numInt(oo, "trueTotalRequiredCombined", 5),
                    numInt(oo, "trueExpectedCombinedMissing", 2));
        }

        List<String> leaks = strList(exp, "forbiddenLeakTokens");
        if (!leaks.isEmpty()) {
            f.forbiddenLeakTokens = leaks;
        }
        return f;
    }

    private static boolean isUnopenedLootRecord(ObservedContainerRecord rec) {
        String ur = rec.unknownReason().toLowerCase(Locale.ROOT);
        if (ur.contains("unopened_loot") || ur.contains("loot_container_restricted")) {
            return true;
        }
        for (String r : rec.unsupportedReasons()) {
            if (r != null && r.toLowerCase(Locale.ROOT).contains("unopened_loot")) {
                return true;
            }
        }
        return rec.identity().containerType().toLowerCase(Locale.ROOT).contains("unopened_loot")
                || rec.identity().label().toLowerCase(Locale.ROOT).contains("unopened_loot");
    }

    private static void parseShortfallMap(JsonObject obj, Map<String, ExpectedShortfallRow> target) {
        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
            if (e.getValue().isJsonObject()) {
                JsonObject r = e.getValue().getAsJsonObject();
                target.put(e.getKey(), new ExpectedShortfallRow(
                        numInt(r, "required", 1),
                        numInt(r, "carried", 0),
                        numInt(r, "missing", 0)));
            }
        }
    }

    private static RecipeRecord parseRecipe(JsonObject o) {
        List<RecipeIngredientSpec> inputs = new ArrayList<>();
        for (JsonElement el : arr(o, "inputs")) {
            JsonObject io = el.getAsJsonObject();
            List<IngredientAlternative> alts = new ArrayList<>();
            for (JsonElement aEl : arr(io, "alternatives")) {
                JsonObject ao = aEl.getAsJsonObject();
                alts.add(new IngredientAlternative(
                        str(ao, "itemId", ""),
                        str(ao, "displayName", ""),
                        parseObjectMap(ao.get("requiredComponents"))));
            }
            inputs.add(new RecipeIngredientSpec(
                    numInt(io, "slotIndex", 0),
                    str(io, "kind", RecipeIngredientSpec.KIND_ITEM),
                    nullableStr(io, "tagId"),
                    alts,
                    numInt(io, "count", 1),
                    bool(io, "customOrUnsupported", false),
                    str(io, "unsupportedReason", ""),
                    str(io, "rawSummary", "")));
        }

        List<RecipeOutputSpec> outputs = new ArrayList<>();
        for (JsonElement el : arr(o, "outputs")) {
            JsonObject oo = el.getAsJsonObject();
            outputs.add(new RecipeOutputSpec(
                    str(oo, "itemId", ""),
                    str(oo, "displayName", ""),
                    numInt(oo, "count", 1),
                    parseObjectMap(oo.get("components")),
                    bool(oo, "dynamicOrEmpty", false)));
        }

        RecipeSupportLevel level = parseSupportLevel(str(o, "supportLevel", "SUPPORTED"));
        return new RecipeRecord(
                str(o, "recipeId", ""),
                str(o, "recipeType", ""),
                str(o, "modNamespace", ""),
                str(o, "categoryLabel", ""),
                level,
                inputs,
                outputs,
                bool(o, "datapackModifiedOrAdded", false),
                bool(o, "overridesVanilla", false),
                strList(o, "unsupportedMechanics"),
                str(o, "source", "vanilla"));
    }

    private static SessionContext parseSession(JsonObject o) {
        return new SessionContext(
                str(o, "sessionId", "bench-sess"),
                str(o, "saveId", "bench-save"),
                str(o, "playerUuid", "00000000-0000-4000-8000-000000000001"));
    }

    private static HeldItemSnapshot parseHeldItem(JsonObject o) {
        if (o.isEmpty() || bool(o, "empty", false)) {
            return HeldItemSnapshot.emptyHand();
        }
        return HeldItemSnapshot.of(
                str(o, "itemId", ""),
                str(o, "displayName", ""),
                numInt(o, "count", 1),
                numInt(o, "damage", 0),
                numInt(o, "maxDamage", 0),
                strList(o, "enchantments"),
                parseObjectMap(o.get("components")));
    }

    private static ItemStackData parseItemStack(JsonObject o) {
        return new ItemStackData(
                str(o, "itemId", ""),
                str(o, "displayName", ""),
                numInt(o, "count", 1),
                numInt(o, "damage", 0),
                numInt(o, "maxDamage", 0),
                strList(o, "enchantments"),
                parseObjectMap(o.get("components")),
                nullableStr(o, "componentSignature"));
    }

    private static ObservedContainerRecord parseObservedContainer(JsonObject o, SessionContext fallbackSession) {
        JsonObject idObj = obj(o, "identity");
        String saveId = str(idObj, "saveId", fallbackSession.saveId());
        String playerUuid = str(idObj, "playerUuid", fallbackSession.playerUuid());
        ContainerIdentity identity = new ContainerIdentity(
                saveId,
                playerUuid,
                str(idObj, "dimension", "minecraft:overworld"),
                numInt(idObj, "x", 0),
                numInt(idObj, "y", 64),
                numInt(idObj, "z", 0),
                nullableStr(idObj, "secondaryDimension"),
                nullableInt(idObj, "secondaryX"),
                nullableInt(idObj, "secondaryY"),
                nullableInt(idObj, "secondaryZ"),
                nullableStr(idObj, "canonicalKey"),
                str(idObj, "containerType", "minecraft:chest"),
                str(idObj, "label", ""),
                bool(idObj, "doubleContainer", false));

        EvidenceStatus status = parseEvidenceStatus(str(o, "status", "HISTORICAL_OBSERVATION"));
        Long observedAtMs = nullableLong(o, "observedAtMs");
        List<ItemStackData> stacks = new ArrayList<>();
        for (JsonElement el : arr(o, "stacks")) {
            stacks.add(parseItemStack(el.getAsJsonObject()));
        }
        return new ObservedContainerRecord(
                identity,
                status,
                observedAtMs,
                stacks,
                strList(o, "unsupportedReasons"),
                str(o, "unknownReason", ""));
    }

    private static Map<String, Object> parseObjectMap(JsonElement el) {
        if (el == null || !el.isJsonObject()) {
            return Map.of();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : el.getAsJsonObject().entrySet()) {
            out.put(e.getKey(), parseJsonValue(e.getValue()));
        }
        return out;
    }

    private static Object parseJsonValue(JsonElement el) {
        if (el == null || el.isJsonNull()) {
            return null;
        }
        if (el.isJsonPrimitive()) {
            var p = el.getAsJsonPrimitive();
            if (p.isBoolean()) {
                return p.getAsBoolean();
            }
            if (p.isNumber()) {
                double d = p.getAsDouble();
                long l = p.getAsLong();
                return (d == (double) l) ? l : d;
            }
            return p.getAsString();
        }
        if (el.isJsonArray()) {
            List<Object> list = new ArrayList<>();
            for (JsonElement item : el.getAsJsonArray()) {
                list.add(parseJsonValue(item));
            }
            return list;
        }
        if (el.isJsonObject()) {
            return parseObjectMap(el);
        }
        return el.toString();
    }

    private static RecipeSupportLevel parseSupportLevel(String raw) {
        try {
            return RecipeSupportLevel.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (Exception ex) {
            return RecipeSupportLevel.UNSUPPORTED;
        }
    }

    private static EvidenceStatus parseEvidenceStatus(String raw) {
        try {
            return EvidenceStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (Exception ex) {
            return EvidenceStatus.UNKNOWN;
        }
    }

    private static VisibilityLevel parseVisibility(String raw) {
        try {
            return VisibilityLevel.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (Exception ex) {
            return VisibilityLevel.UNKNOWN;
        }
    }

    private static JsonObject obj(JsonObject parent, String key) {
        if (parent != null && parent.has(key) && parent.get(key).isJsonObject()) {
            return parent.getAsJsonObject(key);
        }
        return new JsonObject();
    }

    private static JsonArray arr(JsonObject parent, String key) {
        if (parent != null && parent.has(key) && parent.get(key).isJsonArray()) {
            return parent.getAsJsonArray(key);
        }
        return new JsonArray();
    }

    private static String str(JsonObject parent, String key, String def) {
        if (parent != null && parent.has(key) && !parent.get(key).isJsonNull()) {
            return parent.get(key).getAsString();
        }
        return def;
    }

    private static String nullableStr(JsonObject parent, String key) {
        if (parent != null && parent.has(key) && !parent.get(key).isJsonNull()) {
            return parent.get(key).getAsString();
        }
        return null;
    }

    private static int numInt(JsonObject parent, String key, int def) {
        if (parent != null && parent.has(key) && !parent.get(key).isJsonNull()) {
            return parent.get(key).getAsInt();
        }
        return def;
    }

    private static Integer nullableInt(JsonObject parent, String key) {
        if (parent != null && parent.has(key) && !parent.get(key).isJsonNull()) {
            return parent.get(key).getAsInt();
        }
        return null;
    }

    private static long lng(JsonObject parent, String key, long def) {
        if (parent != null && parent.has(key) && !parent.get(key).isJsonNull()) {
            return parent.get(key).getAsLong();
        }
        return def;
    }

    private static Long nullableLong(JsonObject parent, String key) {
        if (parent != null && parent.has(key) && !parent.get(key).isJsonNull()) {
            return parent.get(key).getAsLong();
        }
        return null;
    }

    private static boolean bool(JsonObject parent, String key, boolean def) {
        if (parent != null && parent.has(key) && !parent.get(key).isJsonNull()) {
            return parent.get(key).getAsBoolean();
        }
        return def;
    }

    private static List<String> strList(JsonObject parent, String key) {
        List<String> out = new ArrayList<>();
        for (JsonElement el : arr(parent, key)) {
            if (!el.isJsonNull()) {
                out.add(el.getAsString());
            }
        }
        return out;
    }

    // -------------------------------------------------------------------------
    // CLI Argument Parsing
    // -------------------------------------------------------------------------

    private static final class CliConfig {
        Path fixturePath;
        Path outPath;
        Path jarPath;
        String mode = "warm";
        String tier = "";
        String commitSha = "unknown";
        int coldSampleIndex = 0;
        int warmupHeavy = 3;
        int itersHeavy = 15;
        int warmupMedium = 5;
        int itersMedium = 30;
        int warmupFast = 50;
        int itersFast = 100;
        int warmupTagStress = 5;
        int itersTagStress = 20;

        static CliConfig parse(String[] args) {
            CliConfig c = new CliConfig();
            for (int i = 0; i < args.length; i++) {
                String a = args[i];
                switch (a) {
                    case "--fixture" -> c.fixturePath = Path.of(args[++i]);
                    case "--out" -> c.outPath = Path.of(args[++i]);
                    case "--jar" -> c.jarPath = Path.of(args[++i]);
                    case "--mode" -> c.mode = args[++i].trim().toLowerCase(Locale.ROOT);
                    case "--tier" -> c.tier = args[++i].trim().toLowerCase(Locale.ROOT);
                    case "--commit" -> c.commitSha = args[++i].trim();
                    case "--cold-sample-index" -> c.coldSampleIndex = Integer.parseInt(args[++i]);
                    case "--warmup-heavy" -> c.warmupHeavy = Integer.parseInt(args[++i]);
                    case "--iters-heavy" -> c.itersHeavy = Integer.parseInt(args[++i]);
                    case "--warmup-medium" -> c.warmupMedium = Integer.parseInt(args[++i]);
                    case "--iters-medium" -> c.itersMedium = Integer.parseInt(args[++i]);
                    case "--warmup-fast" -> c.warmupFast = Integer.parseInt(args[++i]);
                    case "--iters-fast" -> c.itersFast = Integer.parseInt(args[++i]);
                    case "--warmup-tag-stress" -> c.warmupTagStress = Integer.parseInt(args[++i]);
                    case "--iters-tag-stress" -> c.itersTagStress = Integer.parseInt(args[++i]);
                    default -> throw new IllegalArgumentException("Unknown argument: " + a);
                }
            }
            if (c.fixturePath == null || c.outPath == null) {
                throw new IllegalArgumentException("Required: --fixture <path> --out <path>");
            }
            if (!"cold".equals(c.mode) && !"warm".equals(c.mode)) {
                throw new IllegalArgumentException("--mode must be 'cold' or 'warm', got: " + c.mode);
            }
            return c;
        }
    }
}
