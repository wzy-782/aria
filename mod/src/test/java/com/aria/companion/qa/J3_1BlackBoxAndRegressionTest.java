package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.client.dialogue.DialogueViewState;
import com.aria.companion.client.dialogue.OverheadBubbleState;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.InformationVisibilityPolicy;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryAwarenessPort;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MaterialShortfallEntry;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.NativeTurnRequest;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.providers.SessionCredentialStore;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Independent QA L2 adversarial black-box, regression, and microbenchmark suite for J3.1 hardening:
 * <ul>
 *   <li>{@code P1-001}: Exact overlapping-ingredient shortfall allocation (max-flow, greedy trap,
 *       component-sensitive overlap, 36+ stack large inventory, UNKNOWN inventory, independent recipes).</li>
 *   <li>{@code P1-002}: Complete local tag membership across 65 / 129 / 256 / 1000-member synthetic tags
 *       plus verified empty tags ({@code 0}) vs. unresolved tags ({@code UNKNOWN}).</li>
 *   <li>{@code P2-001}: End-to-end serialized HTTP JSON inspection ensuring unrelated chest stacks
 *       never leak on item queries while preserving container identity/freshness, accurate totals,
 *       and full bounded contents for explicit {@code CHEST_CONTENTS} queries.</li>
 *   <li>{@code P2-002}: Deterministic barrier tests for async index reload staleness and
 *       {@code server_stopping} non-republish guarantees.</li>
 *   <li>Lightweight warm-up + timed microbenchmark across index build, lookup, inventory aggregation,
 *       overlapping max-flow allocation, and evidence JSON payload sizes.</li>
 * </ul>
 */
class J3_1BlackBoxAndRegressionTest {

    @TempDir
    Path tempDir;

    private final List<AriaBridgeService> managedBridges = new ArrayList<>();
    private final List<CloudConfigManager> managedConfigManagers = new ArrayList<>();
    private final List<LocalModpackKnowledgeService> managedKnowledgeServices = new ArrayList<>();
    private final List<OpenAiCompatibleCloudProvider> managedProviders = new ArrayList<>();
    private final List<ExecutorService> managedExecutors = new ArrayList<>();
    private final List<MockLlmServer> managedServers = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (AriaBridgeService bridge : managedBridges) {
            try {
                bridge.shutdown();
            } catch (Exception ignored) {
                // Best-effort test cleanup.
            }
        }
        managedBridges.clear();
        for (CloudConfigManager manager : managedConfigManagers) {
            try {
                manager.shutdown();
            } catch (Exception ignored) {
                // Best-effort test cleanup.
            }
        }
        managedConfigManagers.clear();
        for (OpenAiCompatibleCloudProvider provider : managedProviders) {
            try {
                provider.shutdown();
            } catch (Exception ignored) {
                // Best-effort test cleanup.
            }
        }
        managedProviders.clear();
        for (LocalModpackKnowledgeService service : managedKnowledgeServices) {
            try {
                service.shutdown();
            } catch (Exception ignored) {
                // Best-effort test cleanup.
            }
        }
        managedKnowledgeServices.clear();
        for (ExecutorService exec : managedExecutors) {
            exec.shutdownNow();
        }
        managedExecutors.clear();
        for (MockLlmServer server : managedServers) {
            server.close();
        }
        managedServers.clear();
    }

    private AriaBridgeService track(AriaBridgeService bridge) {
        managedBridges.add(bridge);
        return bridge;
    }

    private CloudConfigManager track(CloudConfigManager manager) {
        managedConfigManagers.add(manager);
        return manager;
    }

    private LocalModpackKnowledgeService track(LocalModpackKnowledgeService service) {
        managedKnowledgeServices.add(service);
        return service;
    }

    private OpenAiCompatibleCloudProvider track(OpenAiCompatibleCloudProvider provider) {
        managedProviders.add(provider);
        return provider;
    }

    private ExecutorService track(ExecutorService exec) {
        managedExecutors.add(exec);
        return exec;
    }

    private MockLlmServer startMockServer() throws IOException {
        MockLlmServer server = new MockLlmServer();
        managedServers.add(server);
        return server;
    }

    // =========================================================================
    // P1-001: Overlapping Ingredient Allocation (No Double-Counting)
    // =========================================================================

    @Test
    void p1_001_overlappingTagAndExactRecipeNeverDoubleCounts4OakPlanks() {
        List<ItemIdentity> items = List.of(
                item("minecraft:oak_planks", "橡木木板", List.of("minecraft:planks")),
                item("minecraft:birch_planks", "白桦木板", List.of("minecraft:planks")),
                item("minecraft:spruce_planks", "云杉木板", List.of("minecraft:planks")),
                item("testmod:plank_frame", "木板框架", List.of()));
        List<IngredientAlternative> planksAlts = List.of(
                IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                IngredientAlternative.of("minecraft:birch_planks", "白桦木板"),
                IngredientAlternative.of("minecraft:spruce_planks", "云杉木板"));
        RecipeRecord frameRecipe = new RecipeRecord(
                "testmod:plank_frame_recipe",
                "minecraft:crafting_shaped",
                "testmod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "minecraft:planks", planksAlts, 4),
                        RecipeIngredientSpec.item(1, "minecraft:oak_planks", "橡木木板", 4)),
                List.of(RecipeOutputSpec.of("testmod:plank_frame", "木板框架", 1)),
                false,
                false,
                List.of(),
                "test_capture");

        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L,
                1_000L,
                items,
                Map.of("minecraft:planks", List.of("minecraft:oak_planks", "minecraft:birch_planks", "minecraft:spruce_planks")),
                List.of(frameRecipe),
                List.of(),
                true,
                List.of())));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, new DefaultInformationVisibilityPolicy());

        SessionContext session = randomSession();

        // Case 1: Only 4 oak_planks carried -> total required is 8 (#planks x4 + oak_planks x4), MUST miss 4!
        TurnGameContextCapture only4Oak = carriedContext(List.of(
                ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of())));
        KnowledgeEvidenceBundle bundle4 = provider.resolveEvidence(
                session, "做 testmod:plank_frame 还缺什么材料？", only4Oak);

        List<MaterialShortfallEntry> shortfalls4 = shortfallsForRecipe(bundle4, "testmod:plank_frame_recipe");
        assertAll(
                () -> assertEquals(2, shortfalls4.size()),
                () -> assertEquals(4, sumCarried(shortfalls4),
                        "4 physical oak planks must never be counted twice across overlapping groups: " + shortfalls4),
                () -> assertEquals(4, sumMissing(shortfalls4),
                        "Recipe requiring #planks x4 + oak_planks x4 with 4 oak_planks must be short 4: " + shortfalls4));

        // Case 2: 4 oak_planks + 4 birch_planks -> birch satisfies #planks x4, oak satisfies oak_planks x4 -> 0 missing!
        TurnGameContextCapture fourOakFourBirch = carriedContext(List.of(
                ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:birch_planks", "白桦木板", 4, 0, 0, List.of(), Map.of())));
        KnowledgeEvidenceBundle bundle8 = provider.resolveEvidence(
                session, "做 testmod:plank_frame 还缺什么材料？", fourOakFourBirch);

        List<MaterialShortfallEntry> shortfalls8 = shortfallsForRecipe(bundle8, "testmod:plank_frame_recipe");
        assertEquals(2, shortfalls8.size());
        assertEquals(8, sumCarried(shortfalls8));
        assertEquals(0, sumMissing(shortfalls8),
                "4 oak_planks + 4 birch_planks must completely satisfy #planks x4 + oak_planks x4: " + shortfalls8);
    }

    @Test
    void p1_001_overlappingGreedyFailComponentVariantsLargeStacksUnknownAndAlternativeRecipes() {
        List<ItemIdentity> items = List.of(
                item("minecraft:oak_planks", "橡木木板", List.of("minecraft:planks", "test:wood_ab", "test:g1", "test:g2")),
                item("minecraft:birch_planks", "白桦木板", List.of("minecraft:planks", "test:wood_ab", "test:g1", "test:g3")),
                item("minecraft:spruce_planks", "云杉木板", List.of("minecraft:planks", "test:g2")),
                item("minecraft:iron_ingot", "铁锭", List.of()),
                item("minecraft:potion", "药水", List.of("test:vessels")),
                item("testmod:greedy_trap_2", "贪心陷阱二", List.of()),
                item("testmod:greedy_trap_3", "贪心陷阱三", List.of()),
                item("testmod:potion_overlap", "药水合成", List.of()),
                item("testmod:bulk_frame", "大型木框", List.of()),
                item("testmod:alt_shield", "双配方盾", List.of()));

        Map<String, List<String>> tags = Map.of(
                "minecraft:planks", List.of("minecraft:oak_planks", "minecraft:birch_planks", "minecraft:spruce_planks"),
                // oak listed BEFORE birch so a naive greedy allocator consumes oak for group 0 and fails group 1!
                "test:wood_ab", List.of("minecraft:oak_planks", "minecraft:birch_planks"),
                "test:g1", List.of("minecraft:oak_planks", "minecraft:birch_planks"),
                "test:g2", List.of("minecraft:oak_planks", "minecraft:spruce_planks"),
                "test:g3", List.of("minecraft:birch_planks"),
                "test:vessels", List.of("minecraft:potion"));

        RecipeRecord greedyTrap2 = new RecipeRecord(
                "testmod:greedy_trap_2_recipe",
                "minecraft:crafting_shaped",
                "testmod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "test:wood_ab", List.of(
                                IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                                IngredientAlternative.of("minecraft:birch_planks", "白桦木板")), 2),
                        RecipeIngredientSpec.item(1, "minecraft:oak_planks", "橡木木板", 2)),
                List.of(RecipeOutputSpec.of("testmod:greedy_trap_2", "贪心陷阱二", 1)),
                false, false, List.of(), "test_capture");

        RecipeRecord greedyTrap3 = new RecipeRecord(
                "testmod:greedy_trap_3_recipe",
                "minecraft:crafting_shaped",
                "testmod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "test:g1", List.of(
                                IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                                IngredientAlternative.of("minecraft:birch_planks", "白桦木板")), 2),
                        RecipeIngredientSpec.tag(1, "test:g2", List.of(
                                IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                                IngredientAlternative.of("minecraft:spruce_planks", "云杉木板")), 2),
                        RecipeIngredientSpec.tag(2, "test:g3", List.of(
                                IngredientAlternative.of("minecraft:birch_planks", "白桦木板")), 2)),
                List.of(RecipeOutputSpec.of("testmod:greedy_trap_3", "贪心陷阱三", 1)),
                false, false, List.of(), "test_capture");

        RecipeRecord potionOverlap = new RecipeRecord(
                "testmod:potion_overlap_recipe",
                "minecraft:crafting_shapeless",
                "testmod",
                "alchemy",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "test:vessels", List.of(
                                IngredientAlternative.of("minecraft:potion", "药水")), 1),
                        new RecipeIngredientSpec(
                                1,
                                RecipeIngredientSpec.KIND_ITEM,
                                null,
                                List.of(new IngredientAlternative(
                                        "minecraft:potion",
                                        "治疗药水",
                                        Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")))),
                                1,
                                false,
                                "",
                                "strong_healing")),
                List.of(RecipeOutputSpec.of("testmod:potion_overlap", "药水合成", 1)),
                false, false, List.of(), "test_capture");

        RecipeRecord bulkFrame = new RecipeRecord(
                "testmod:bulk_frame_recipe",
                "minecraft:crafting_shaped",
                "testmod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "minecraft:planks", List.of(
                                IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                                IngredientAlternative.of("minecraft:birch_planks", "白桦木板"),
                                IngredientAlternative.of("minecraft:spruce_planks", "云杉木板")), 20),
                        RecipeIngredientSpec.item(1, "minecraft:oak_planks", "橡木木板", 20)),
                List.of(RecipeOutputSpec.of("testmod:bulk_frame", "大型木框", 1)),
                false, false, List.of(), "test_capture");

        RecipeRecord altOverlapping = new RecipeRecord(
                "testmod:alt_shield_a",
                "minecraft:crafting_shaped",
                "testmod",
                "equipment",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "minecraft:planks", List.of(
                                IngredientAlternative.of("minecraft:oak_planks", "橡木木板")), 4),
                        RecipeIngredientSpec.item(1, "minecraft:oak_planks", "橡木木板", 4)),
                List.of(RecipeOutputSpec.of("testmod:alt_shield", "双配方盾", 1)),
                false, false, List.of(), "test_capture");
        RecipeRecord altNonOverlapping = new RecipeRecord(
                "testmod:alt_shield_b",
                "minecraft:crafting_shaped",
                "testmod",
                "equipment",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:oak_planks", "橡木木板", 4),
                        RecipeIngredientSpec.item(1, "minecraft:iron_ingot", "铁锭", 1)),
                List.of(RecipeOutputSpec.of("testmod:alt_shield", "双配方盾", 1)),
                false, false, List.of(), "test_capture");

        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_000L, items, tags,
                List.of(greedyTrap2, greedyTrap3, potionOverlap, bulkFrame, altOverlapping, altNonOverlapping),
                List.of(), true, List.of())));
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge,
                new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy()),
                new DefaultInformationVisibilityPolicy());
        SessionContext session = randomSession();

        // 1) Greedy fail (2-group & 3-group): 2 oak + 2 birch (+ 2 spruce) -> optimal flow has 0 missing!
        TurnGameContextCapture greedyCtx = carriedContext(List.of(
                ItemStackData.of("minecraft:oak_planks", "橡木木板", 2, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:birch_planks", "白桦木板", 2, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:spruce_planks", "云杉木板", 2, 0, 0, List.of(), Map.of())));
        List<MaterialShortfallEntry> g2 = shortfallsForRecipe(
                provider.resolveEvidence(session, "做 testmod:greedy_trap_2 还缺什么材料？", greedyCtx),
                "testmod:greedy_trap_2_recipe");
        assertEquals(0, sumMissing(g2), "Optimal max-flow must solve 2-group greedy trap: " + g2);

        List<MaterialShortfallEntry> g3 = shortfallsForRecipe(
                provider.resolveEvidence(session, "做 testmod:greedy_trap_3 还缺什么材料？", greedyCtx),
                "testmod:greedy_trap_3_recipe");
        assertEquals(0, sumMissing(g3), "Optimal max-flow must solve 3-group greedy trap: " + g3);

        // 2) Component-sensitive overlap: 1 strong_healing potion CANNOT fill both generic potion & healing slot!
        ItemStackData healingPotion = ItemStackData.of(
                "minecraft:potion", "治疗药水", 1, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")));
        ItemStackData poisonPotion = ItemStackData.of(
                "minecraft:potion", "剧毒药水", 1, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:poison")));

        List<MaterialShortfallEntry> oneHealing = shortfallsForRecipe(
                provider.resolveEvidence(session, "做 testmod:potion_overlap 还缺什么材料？",
                        carriedContext(List.of(healingPotion))),
                "testmod:potion_overlap_recipe");

        List<MaterialShortfallEntry> healingPlusPoison = shortfallsForRecipe(
                provider.resolveEvidence(session, "做 testmod:potion_overlap 还缺什么材料？",
                        carriedContext(List.of(healingPotion, poisonPotion))),
                "testmod:potion_overlap_recipe");

        // 3) Large repeated stacks (36 separate 1-count slots of oak_planks -> 36 total vs 40 required)
        List<ItemStackData> thirtySixStacks = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            thirtySixStacks.add(ItemStackData.of("minecraft:oak_planks", "橡木木板", 1, 0, 0, List.of(), Map.of()));
        }
        List<MaterialShortfallEntry> bulk36 = shortfallsForRecipe(
                provider.resolveEvidence(session, "做 testmod:bulk_frame 还缺什么材料？",
                        carriedContext(thirtySixStacks)),
                "testmod:bulk_frame_recipe");

        // 4) Unknown carried inventory -> ALL counts & missing remain null (never 0)
        TurnGameContextCapture unknownCtx = new TurnGameContextCapture(
                MainHandCaptureResult.unavailable("server_unavailable"),
                null, List.of(), List.of(), EvidenceStatus.UNKNOWN,
                "none", "", "", null, null, null, null, null,
                1_000L, "minecraft:overworld", List.of("server_unavailable"));
        List<MaterialShortfallEntry> unknownShortfalls = shortfallsForRecipe(
                provider.resolveEvidence(session, "做 testmod:greedy_trap_2 还缺什么材料？", unknownCtx),
                "testmod:greedy_trap_2_recipe");

        // 5) Alternative recipes stay independent (4 oak + 1 iron satisfies recipe B without depletion from recipe A)
        TurnGameContextCapture altCtx = carriedContext(List.of(
                ItemStackData.of("minecraft:oak_planks", "橡木木板", 4, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:iron_ingot", "铁锭", 1, 0, 0, List.of(), Map.of())));
        KnowledgeEvidenceBundle altBundle = provider.resolveEvidence(
                session, "做 testmod:alt_shield 还缺什么材料？", altCtx);
        List<MaterialShortfallEntry> recipeA = shortfallsForRecipe(altBundle, "testmod:alt_shield_a");
        List<MaterialShortfallEntry> recipeB = shortfallsForRecipe(altBundle, "testmod:alt_shield_b");

        assertAll(
                () -> assertEquals(1, sumCarried(oneHealing), "Single healing potion cannot count twice: " + oneHealing),
                () -> assertEquals(1, sumMissing(oneHealing), "Single healing potion leaves 1 missing: " + oneHealing),
                () -> assertEquals(2, sumCarried(healingPlusPoison)),
                () -> assertEquals(0, sumMissing(healingPlusPoison),
                        "Poison fills generic slot while healing fills required-component slot: " + healingPlusPoison),
                () -> assertEquals(36, sumCarried(bulk36)),
                () -> assertEquals(4, sumMissing(bulk36),
                        "36 repeated oak_planks stacks must total 36 (missing 4 out of 40): " + bulk36),
                () -> assertFalse(unknownShortfalls.isEmpty()),
                () -> {
                    for (MaterialShortfallEntry entry : unknownShortfalls) {
                        assertNull(entry.verifiedCarriedCount(), "Unknown inventory must keep carried null: " + entry);
                        assertNull(entry.missingFromCarried(), "Unknown inventory must keep missing null: " + entry);
                        assertTrue(entry.hasUnknownStorage());
                    }
                },
                () -> assertEquals(4, sumMissing(recipeA), "Recipe A cannot double-count 4 oak_planks: " + recipeA),
                () -> assertEquals(0, sumMissing(recipeB),
                        "Alternative Recipe B must independently consume 4 oak_planks + 1 iron_ingot: " + recipeB));
    }

    // =========================================================================
    // P1-002: Complete Local Tag Membership (65, 129, 256, 1000 & Empty vs Unresolved)
    // =========================================================================

    @Test
    void p1_002_syntheticLargeTagsExactCountsShortfallsAndEmptyVsUnresolvedTags() {
        List<ItemIdentity> items = new ArrayList<>();
        Map<String, List<String>> tagToItems = new LinkedHashMap<>();
        List<RecipeRecord> recipes = new ArrayList<>();

        int[] tagSizes = {65, 129, 256, 1_000};
        for (int size : tagSizes) {
            String tagId = "test:tag_" + size;
            List<String> memberIds = new ArrayList<>(size);
            List<IngredientAlternative> boundedAlts = new ArrayList<>(Math.min(size, 128));
            for (int i = 0; i < size; i++) {
                String id = String.format("test:t%d_item_%04d", size, i);
                String name = "Tag" + size + "Item" + i;
                items.add(item(id, name, List.of(tagId)));
                memberIds.add(id);
                if (boundedAlts.size() < 128) {
                    boundedAlts.add(IngredientAlternative.of(id, name));
                }
            }
            tagToItems.put(tagId, List.copyOf(memberIds));

            String outputId = "test:craft_from_" + size;
            items.add(item(outputId, "产物" + size, List.of()));
            recipes.add(new RecipeRecord(
                    "test:recipe_" + size,
                    "minecraft:crafting_shapeless",
                    "test",
                    "misc",
                    RecipeSupportLevel.SUPPORTED,
                    List.of(RecipeIngredientSpec.tag(0, tagId, boundedAlts, 5)),
                    List.of(RecipeOutputSpec.of(outputId, "产物" + size, 1)),
                    false, false, List.of(), "test_capture"));
        }

        // Verified empty tag present in capture (0 members), while test:unresolved_tag is absent completely.
        tagToItems.put("test:empty_tag", List.of());

        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_000L, items, tagToItems, recipes, List.of(), true, List.of())));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, new DefaultInformationVisibilityPolicy());
        SessionContext session = randomSession();

        // Model-facing bounded tag list stays capped <= 128, while complete membership holds all 1000!
        assertTrue(knowledge.resolveTagMembers("test:tag_1000", 512).size() <= 128);
        ModpackKnowledgePort.TagMembershipResolution res1000 =
                knowledge.resolveCompleteTagMembership("test:tag_1000");
        assertTrue(res1000.resolved());
        assertTrue(res1000.complete());
        assertEquals(1_000, res1000.totalMemberCount());

        ModpackKnowledgePort.TagMembershipResolution emptyRes =
                knowledge.resolveCompleteTagMembership("test:empty_tag");
        assertTrue(emptyRes.resolved());
        assertTrue(emptyRes.complete());
        assertEquals(0, emptyRes.totalMemberCount());

        ModpackKnowledgePort.TagMembershipResolution unresolvedRes =
                knowledge.resolveCompleteTagMembership("test:unresolved_tag");
        assertFalse(unresolvedRes.resolved());
        assertFalse(unresolvedRes.complete());

        // Player carries ONLY the VERY LAST member (#65, #129, #256, #1000) x5 each!
        List<ItemStackData> carriedLastMembers = List.of(
                ItemStackData.of("test:t65_item_0064", "Tag65Item64", 5, 0, 0, List.of(), Map.of()),
                ItemStackData.of("test:t129_item_0128", "Tag129Item128", 5, 0, 0, List.of(), Map.of()),
                ItemStackData.of("test:t256_item_0255", "Tag256Item255", 5, 0, 0, List.of(), Map.of()),
                ItemStackData.of("test:t1000_item_0999", "Tag1000Item999", 5, 0, 0, List.of(), Map.of()));
        TurnGameContextCapture ctx = carriedContext(carriedLastMembers);

        List<org.junit.jupiter.api.function.Executable> tagChecks = new ArrayList<>();
        for (int size : tagSizes) {
            String tagQuery = "#test:tag_" + size;
            KnowledgeEvidenceBundle countBundle = provider.resolveEvidence(
                    session, "How many " + tagQuery + " do I have?", ctx);
            AggregatedItemCount countRow = findCountRow(countBundle, tagQuery);
            tagChecks.add(() -> assertEquals("ITEM_COUNT", countBundle.queryKind()));
            tagChecks.add(() -> assertNotNull(countRow, "Missing tag count row for " + tagQuery));
            tagChecks.add(() -> assertEquals(5, countRow == null ? null : countRow.verifiedCarriedCount(),
                    "Tag " + tagQuery + " must find owned last member #" + size + " (got " + countRow + ")"));

            KnowledgeEvidenceBundle shortfallBundle = provider.resolveEvidence(
                    session, "制作 test:craft_from_" + size + " 还缺什么材料？", ctx);
            List<MaterialShortfallEntry> shortfalls = shortfallsForRecipe(shortfallBundle, "test:recipe_" + size);
            tagChecks.add(() -> assertEquals(1, shortfalls.size()));
            tagChecks.add(() -> assertEquals(5, shortfalls.isEmpty() ? null : shortfalls.get(0).verifiedCarriedCount(),
                    "Shortfall for " + tagQuery + " must find owned last member #" + size));
            tagChecks.add(() -> assertEquals(0, shortfalls.isEmpty() ? null : shortfalls.get(0).missingFromCarried(),
                    "Shortfall for " + tagQuery + " must be 0 with 5 last-member items"));
        }

        // Verified empty tag -> exact 0 (never unknown/unresolved)!
        KnowledgeEvidenceBundle emptyBundle = provider.resolveEvidence(
                session, "How many #test:empty_tag do I have?", ctx);
        AggregatedItemCount emptyCount = findCountRow(emptyBundle, "#test:empty_tag");
        tagChecks.add(() -> assertNotNull(emptyCount));
        tagChecks.add(() -> assertEquals(0, emptyCount == null ? null : emptyCount.verifiedCarriedCount(),
                "Verified empty tag must count as exact 0, not null: " + emptyCount));
        tagChecks.add(() -> assertFalse(emptyCount != null && emptyCount.hasUnknownSources(),
                "Verified empty tag must not claim unknown sources: " + emptyCount));

        // Unresolved tag -> explicit null & unknown (never 0)!
        KnowledgeEvidenceBundle unresolvedBundle = provider.resolveEvidence(
                session, "How many #test:unresolved_tag do I have?", ctx);
        AggregatedItemCount unresolvedCount = findCountRow(unresolvedBundle, "#test:unresolved_tag");
        tagChecks.add(() -> {
            assertNotNull(unresolvedCount);
            assertNull(unresolvedCount.verifiedCarriedCount(),
                    "Unresolved tag must remain null, never silently 0: " + unresolvedCount);
            assertTrue(unresolvedCount.hasUnknownSources());
            assertTrue(unresolvedCount.unknownReasons().stream().anyMatch(r -> r.contains("unresolved_tag")),
                    "Unresolved tag must emit unresolved_tag reason: " + unresolvedCount);
        });

        assertAll(tagChecks);
    }

    // =========================================================================
    // P2-001: End-to-End Serialized HTTP JSON Body Leak & Projection Audit
    // =========================================================================

    @Test
    void p2_001_endToEndSerializedHttpOmitsUnrelatedChestContentsAndPreservesChestContentsQuery() throws Exception {
        MockLlmServer mock = startMockServer();
        List<ItemIdentity> items = List.of(
                item("minecraft:iron_ingot", "铁锭", List.of("c:ingots/iron")),
                item("minecraft:diamond", "钻石", List.of("c:gems/diamond")),
                item("minecraft:written_book", "成书", List.of()),
                item("create:zinc_ingot", "锌锭", List.of("c:ingots/zinc")));
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(new RuntimeKnowledgeCapture(
                1L, 1_000L, items, Map.of("c:ingots/iron", List.of("minecraft:iron_ingot")),
                List.of(), List.of(), true, List.of())));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());

        SessionContext session = randomSession();
        ContainerIdentity liveChestId = ContainerIdentity.single(
                session.saveId(), session.playerUuid(), "minecraft:overworld", 10, 64, 10, "minecraft:chest", "Mixed Supply Chest");
        List<ItemStackData> mixedStacks = List.of(
                ItemStackData.of("minecraft:iron_ingot", "铁锭", 32, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:diamond", "钻石", 12, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:written_book", "Secret Diary", 1, 0, 0, List.of(),
                        Map.of("has_custom_name", true, "custom_name", "Secret Diary")),
                ItemStackData.of("create:zinc_ingot", "Zinc Ingot", 7, 0, 0, List.of(), Map.of()));
        long liveObservedAt = 1_765_800_111_000L;
        ObservedContainerRecord liveMixedChest = ObservedContainerRecord.verifiedCurrent(
                liveChestId, liveObservedAt, mixedStacks);

        AtomicReference<TurnGameContextCapture> ctxRef = new AtomicReference<>(turnContext(
                MainHandCaptureResult.empty("minecraft:overworld", liveObservedAt),
                List.of(), EvidenceStatus.VERIFIED_CURRENT, liveChestId, liveMixedChest));

        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge(ctxRef::get);
        UiHarness ui = new UiHarness();
        AriaBridgeService bridge = wireLiveStack(mock, knowledge, inventory, gameBridge, ui, session);

        // 1. Live mixed chest + "How many iron ingots do I have?"
        submitAndAwaitReply(bridge, ui, "How many iron ingots do I have?");
        CapturedHttpRequest liveCountReq = mock.lastRequest();
        String liveRawBody = liveCountReq.rawBody();

        assertAll(
                () -> assertFalse(liveRawBody.contains("diamond"), "Unrelated diamond leaked into serialized HTTP body"),
                () -> assertFalse(liveRawBody.contains("Secret Diary"), "Unrelated custom-named book leaked into HTTP body"),
                () -> assertFalse(liveRawBody.contains("written_book"), "Unrelated written_book leaked into HTTP body"),
                () -> assertFalse(liveRawBody.contains("zinc_ingot"), "Unrelated modded item leaked into HTTP body"),
                () -> assertFalse(liveRawBody.contains("Zinc Ingot"), "Unrelated modded display name leaked into HTTP body"));

        JsonObject liveKe = liveCountReq.userContextJson().getAsJsonObject("knowledge_evidence");
        assertEquals("ITEM_COUNT", liveKe.get("query_kind").getAsString());
        JsonObject ironCountJson = findJsonItemCount(liveKe, "minecraft:iron_ingot");
        assertNotNull(ironCountJson);
        assertEquals(32, ironCountJson.get("verified_accessible_storage_count").getAsInt());
        assertEquals(32, ironCountJson.get("verified_total_available_now").getAsInt());

        JsonArray liveContainers = liveKe.getAsJsonArray("relevant_containers");
        assertNotNull(liveContainers);
        assertEquals(1, liveContainers.size());
        JsonObject liveContainerJson = liveContainers.get(0).getAsJsonObject();
        assertEquals(liveChestId.canonicalKey(), liveContainerJson.get("canonical_key").getAsString());
        assertEquals("VERIFIED_CURRENT", liveContainerJson.get("status").getAsString());
        assertEquals(liveObservedAt, liveContainerJson.get("observed_at_ms").getAsLong());
        JsonArray liveContainerStacks = liveContainerJson.getAsJsonArray("stacks");
        assertNotNull(liveContainerStacks);
        assertEquals(1, liveContainerStacks.size());
        assertEquals("minecraft:iron_ingot", liveContainerStacks.get(0).getAsJsonObject().get("item_id").getAsString());
        assertEquals(32, liveContainerStacks.get(0).getAsJsonObject().get("count").getAsInt());

        // 2. Explicit CHEST_CONTENTS query on the SAME chest MUST still preserve full bounded contents!
        submitAndAwaitReply(bridge, ui, "What useful items are in this chest?");
        CapturedHttpRequest contentsReq = mock.lastRequest();
        String contentsRawBody = contentsReq.rawBody();
        JsonObject contentsKe = contentsReq.userContextJson().getAsJsonObject("knowledge_evidence");
        assertEquals("CHEST_CONTENTS", contentsKe.get("query_kind").getAsString());
        assertTrue(contentsRawBody.contains("minecraft:iron_ingot"));
        assertTrue(contentsRawBody.contains("minecraft:diamond"), "CHEST_CONTENTS must keep diamond");
        assertTrue(contentsRawBody.contains("Secret Diary"), "CHEST_CONTENTS must keep custom-named book");
        assertTrue(contentsRawBody.contains("create:zinc_ingot"), "CHEST_CONTENTS must keep modded item");

        // 3. Historical mixed chest (chest closed / observed earlier) + "How many iron ingots do I have?"
        SessionContext histSession = randomSession();
        ContainerIdentity histChestId = ContainerIdentity.single(
                histSession.saveId(), histSession.playerUuid(), "minecraft:overworld", 20, 64, 20, "minecraft:chest", "Old Depot Chest");
        long histObservedAt = 1_765_800_222_000L;
        inventory.recordContainerObservation(histSession, ObservedContainerRecord.historical(histChestId, histObservedAt, mixedStacks));
        ctxRef.set(turnContext(
                MainHandCaptureResult.empty("minecraft:overworld", histObservedAt + 5_000L),
                List.of(), EvidenceStatus.VERIFIED_CURRENT, null, null));
        bridge.onSessionStarted(histSession);
        ui.pumpUi();

        submitAndAwaitReply(bridge, ui, "How many iron ingots do I have?");
        CapturedHttpRequest histReq = mock.lastRequest();
        String histRawBody = histReq.rawBody();

        assertFalse(histRawBody.contains("diamond"), "Historical chest leaked diamond into HTTP body:\n" + histRawBody);
        assertFalse(histRawBody.contains("Secret Diary"), "Historical chest leaked Secret Diary into HTTP body:\n" + histRawBody);
        assertFalse(histRawBody.contains("written_book"), "Historical chest leaked written_book into HTTP body:\n" + histRawBody);
        assertFalse(histRawBody.contains("zinc_ingot"), "Historical chest leaked modded item into HTTP body:\n" + histRawBody);

        JsonObject histKe = histReq.userContextJson().getAsJsonObject("knowledge_evidence");
        JsonObject histIron = findJsonItemCount(histKe, "minecraft:iron_ingot");
        assertNotNull(histIron);
        assertTrue(histIron.get("verified_accessible_storage_count").isJsonNull());
        assertEquals(32, histIron.get("historical_observed_storage_count").getAsInt());

        JsonArray histContainers = histKe.getAsJsonArray("relevant_containers");
        assertNotNull(histContainers);
        assertEquals(1, histContainers.size());
        JsonObject histContainerJson = histContainers.get(0).getAsJsonObject();
        assertEquals(histChestId.canonicalKey(), histContainerJson.get("canonical_key").getAsString());
        assertEquals("HISTORICAL_OBSERVATION", histContainerJson.get("status").getAsString());
        assertEquals(histObservedAt, histContainerJson.get("observed_at_ms").getAsLong());
        assertEquals(1, histContainerJson.getAsJsonArray("stacks").size());
        assertEquals("minecraft:iron_ingot", histContainerJson.getAsJsonArray("stacks").get(0).getAsJsonObject().get("item_id").getAsString());

        // 4. Direct OpenAiCompatibleCloudProvider defense-in-depth: even if an unfiltered container
        // reaches provider serialization for ITEM_COUNT, unrelated stacks must still be stripped on the wire!
        SessionCredentialStore directStore = new SessionCredentialStore();
        String directKey = "sk-qa-p2-001-defense-" + UUID.randomUUID();
        directStore.setSessionCredential(directKey, mock.baseUrl());
        CloudProviderConfig directCfg = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, mock.baseUrl(), "qa-mock-j31", 5_000, 512);
        OpenAiCompatibleCloudProvider directProvider = track(
                new OpenAiCompatibleCloudProvider(() -> directCfg, directStore));

        KnowledgeEvidenceBundle unfilteredBundle = new KnowledgeEvidenceBundle(
                "ITEM_COUNT",
                "minecraft:iron_ingot",
                DataFreshness.verifiedCurrent(liveObservedAt, "test"),
                CompletenessInfo.complete(1),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(new AggregatedItemCount(
                        "minecraft:iron_ingot", "铁锭", "plain", false, 0, 32, null, false, List.of(), liveObservedAt)),
                List.of(liveMixedChest),
                List.of(),
                false,
                List.of(),
                List.of(),
                List.of());
        NativeTurnRequest directReq = new NativeTurnRequest(
                "req-p2-defense",
                session,
                "How many iron ingots do I have?",
                false,
                HeldItemSnapshot.emptyHand(),
                liveObservedAt,
                "minecraft:overworld",
                List.of()).withKnowledgeEvidence(unfilteredBundle);
        directProvider.generateReply(directReq, CancellationToken.NONE).get(5, TimeUnit.SECONDS);

        String defenseRaw = mock.lastRequest().rawBody();
        assertFalse(defenseRaw.contains("diamond"), "Provider defense-in-depth failed to strip diamond:\n" + defenseRaw);
        assertFalse(defenseRaw.contains("Secret Diary"), "Provider defense-in-depth failed to strip Secret Diary:\n" + defenseRaw);
        assertFalse(defenseRaw.contains("zinc_ingot"), "Provider defense-in-depth failed to strip modded item:\n" + defenseRaw);
        assertTrue(defenseRaw.contains("minecraft:iron_ingot"));
    }

    // =========================================================================
    // P2-002: Async Index Reload Staleness & Server Stopping Non-Republish
    // =========================================================================

    @Test
    void p2_002_asyncIndexReloadStalenessAndServerStoppingNonRepublish() throws Exception {
        ExecutorService barrierPool = track(Executors.newFixedThreadPool(2));
        CountDownLatch gen2Started = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);
        CountDownLatch gen3Started = new CountDownLatch(1);
        CountDownLatch releaseGen3 = new CountDownLatch(1);
        CountDownLatch gen4Started = new CountDownLatch(1);
        CountDownLatch releaseGen4 = new CountDownLatch(1);

        LocalModpackKnowledgeService knowledge = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                barrierPool,
                capture -> {
                    long gen = capture.generation();
                    if (gen == 2L) {
                        gen2Started.countDown();
                        awaitBarrier(releaseGen2);
                    } else if (gen == 3L) {
                        gen3Started.countDown();
                        awaitBarrier(releaseGen3);
                    } else if (gen == 4L) {
                        gen4Started.countDown();
                        awaitBarrier(releaseGen4);
                    }
                }));

        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge,
                new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy()),
                new DefaultInformationVisibilityPolicy());
        SessionContext session = randomSession();
        TurnGameContextCapture ctx = carriedContext(List.of());

        // Gen 1 sync baseline -> VERIFIED_CURRENT
        knowledge.updateFromCapture(simpleCapture(1L, "minecraft:oak_planks", "minecraft:oak_button"));
        assertEquals(1L, knowledge.requestedGeneration());
        assertEquals(1L, knowledge.publishedGeneration());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT,
                evidenceProvider.resolveEvidence(session, "怎么合成 minecraft:oak_button？", ctx).dataFreshness().status());

        // Start Gen 2 async reload and block inside worker -> requestedGeneration(2) > publishedGeneration(1)
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen2Future =
                knowledge.updateFromCaptureAsync(simpleCapture(2L, "minecraft:birch_planks", "minecraft:birch_button"));
        assertTrue(gen2Started.await(5, TimeUnit.SECONDS));
        assertTrue(knowledge.requestedGeneration() > knowledge.publishedGeneration());

        ModpackKnowledgePort.ItemLookupResult duringReload = knowledge.inspectItem("minecraft:oak_planks", 4);
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, duringReload.freshness().status());
        assertEquals(EvidenceStatus.INCOMPLETE, duringReload.freshness().status());

        KnowledgeEvidenceBundle bundleDuringReload = evidenceProvider.resolveEvidence(
                session, "怎么合成 minecraft:oak_button？", ctx);
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, bundleDuringReload.dataFreshness().status());

        // Queue Gen 3 while Gen 2 is mid-build, release Gen 2 first -> Gen 2 MUST NOT publish over Gen 3!
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen3Future =
                knowledge.updateFromCaptureAsync(simpleCapture(3L, "minecraft:spruce_planks", "minecraft:spruce_button"));
        assertEquals(3L, knowledge.requestedGeneration());
        releaseGen2.countDown();
        gen2Future.get(5, TimeUnit.SECONDS);
        assertEquals(1L, knowledge.publishedGeneration());
        assertTrue(knowledge.inspectItem("minecraft:birch_planks", 4).items().stream()
                .noneMatch(it -> "minecraft:birch_planks".equals(it.itemId())));

        assertTrue(gen3Started.await(5, TimeUnit.SECONDS));
        releaseGen3.countDown();
        gen3Future.get(5, TimeUnit.SECONDS);
        assertEquals(3L, knowledge.publishedGeneration());
        assertEquals(EvidenceStatus.VERIFIED_CURRENT,
                knowledge.inspectItem("minecraft:spruce_planks", 4).freshness().status());

        // Start Gen 4 async build, block at barrier, invoke invalidate("server_stopping") -> must never republish!
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> gen4Future =
                knowledge.updateFromCaptureAsync(simpleCapture(4L, "minecraft:jungle_planks", "minecraft:jungle_button"));
        assertTrue(gen4Started.await(5, TimeUnit.SECONDS));

        long t0 = System.nanoTime();
        knowledge.invalidate("server_stopping");
        long invalidateMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertTrue(invalidateMs < 200L, "server_stopping invalidate must remain non-blocking, took " + invalidateMs + " ms");
        assertFalse(knowledge.getMetrics().indexReady());

        releaseGen4.countDown();
        ModpackKnowledgePort.KnowledgeMetrics afterStop = gen4Future.get(5, TimeUnit.SECONDS);
        assertFalse(afterStop.indexReady(), "Pre-shutdown async index task must never republish after server_stopping");
        assertEquals(EvidenceStatus.UNKNOWN, knowledge.inspectItem("minecraft:jungle_planks", 4).freshness().status());
        assertEquals(EvidenceStatus.UNKNOWN,
                evidenceProvider.resolveEvidence(session, "怎么合成 minecraft:jungle_button？", ctx).dataFreshness().status());
    }

    // =========================================================================
    // Lightweight Warm-Up + Timed Microbenchmark
    // =========================================================================

    @Test
    void benchmark_j3_1IndexQueryInventoryMaxFlowAndPayloadBytes() throws Exception {
        // Synthetic scale pack: 3,000 items, 5,000 recipes, 500 tags + one 1,000-member tag + overlapping recipe.
        int itemCount = 3_000;
        int recipeCount = 5_000;
        List<ItemIdentity> items = new ArrayList<>(itemCount + 10);
        Map<String, List<String>> tags = new LinkedHashMap<>();
        List<String> tag1000Members = new ArrayList<>(1_000);
        for (int i = 0; i < itemCount; i++) {
            String id = "benchmod:item_" + i;
            List<String> itemTags = i < 1_000 ? List.of("bench:tag_1000", "bench:tag_" + (i % 250)) : List.of("bench:tag_" + (i % 250));
            items.add(item(id, "压测物品" + i, itemTags));
            if (i < 1_000) {
                tag1000Members.add(id);
            }
        }
        items.add(item("minecraft:oak_planks", "橡木木板", List.of("minecraft:planks")));
        items.add(item("minecraft:birch_planks", "白桦木板", List.of("minecraft:planks")));
        items.add(item("minecraft:iron_ingot", "铁锭", List.of("c:ingots/iron")));
        items.add(item("minecraft:diamond", "钻石", List.of()));
        items.add(item("minecraft:written_book", "成书", List.of()));
        items.add(item("benchmod:overlap_target", "重叠测试构件", List.of()));

        tags.put("bench:tag_1000", List.copyOf(tag1000Members));
        tags.put("minecraft:planks", List.of("minecraft:oak_planks", "minecraft:birch_planks"));

        List<RecipeRecord> recipes = new ArrayList<>(recipeCount);
        recipes.add(new RecipeRecord(
                "benchmod:overlap_recipe",
                "minecraft:crafting_shaped",
                "benchmod",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "minecraft:planks", List.of(
                                IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                                IngredientAlternative.of("minecraft:birch_planks", "白桦木板")), 16),
                        RecipeIngredientSpec.item(1, "minecraft:oak_planks", "橡木木板", 16)),
                List.of(RecipeOutputSpec.of("benchmod:overlap_target", "重叠测试构件", 1)),
                false, false, List.of(), "bench_capture"));
        for (int i = 1; i < recipeCount; i++) {
            String inId = "benchmod:item_" + (i % itemCount);
            String outId = "benchmod:item_" + ((i + 7) % itemCount);
            recipes.add(new RecipeRecord(
                    "benchmod:rec_" + i,
                    "minecraft:crafting_shapeless",
                    "benchmod",
                    "misc",
                    RecipeSupportLevel.SUPPORTED,
                    List.of(RecipeIngredientSpec.item(0, inId, "压测物品", 1)),
                    List.of(RecipeOutputSpec.of(outId, "压测产物", 1)),
                    false, false, List.of(), "bench_capture"));
        }
        RuntimeKnowledgeCapture scaleCapture = new RuntimeKnowledgeCapture(
                1L, 1_000L, items, tags, recipes, List.of(), true, List.of());

        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService());
        // Warm-up index build
        knowledge.updateFromCapture(scaleCapture);
        long buildStartNs = System.nanoTime();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                2L, 2_000L, items, tags, recipes, List.of(), true, List.of()));
        long indexBuildMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - buildStartNs);

        SaveScopedInventoryService inventory = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        DefaultTurnEvidenceProvider provider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, new DefaultInformationVisibilityPolicy());
        SessionContext session = randomSession();
        for (int c = 0; c < 100; c++) {
            ContainerIdentity cid = ContainerIdentity.single(
                    session.saveId(), session.playerUuid(), "minecraft:overworld", c * 2, 64, 0, "minecraft:chest", "BenchChest" + c);
            List<ItemStackData> stacks = new ArrayList<>(27);
            stacks.add(ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()));
            stacks.add(ItemStackData.of("minecraft:diamond", "钻石", 2, 0, 0, List.of(), Map.of()));
            stacks.add(ItemStackData.of("minecraft:written_book", "Secret Diary", 1, 0, 0, List.of(),
                    Map.of("has_custom_name", true)));
            for (int s = 3; s < 27; s++) {
                stacks.add(ItemStackData.of("benchmod:item_" + ((c * 24 + s) % 1_000), "压测物品", 8, 0, 0, List.of(), Map.of()));
            }
            inventory.recordContainerObservation(session, ObservedContainerRecord.historical(cid, 10_000L + c, stacks));
        }

        List<ItemStackData> carriedStacks = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            carriedStacks.add(ItemStackData.of("minecraft:oak_planks", "橡木木板", 1, 0, 0, List.of(), Map.of()));
        }
        carriedStacks.add(ItemStackData.of("benchmod:item_0999", "压测物品999", 5, 0, 0, List.of(), Map.of()));
        TurnGameContextCapture ctx = carriedContext(carriedStacks);

        // Warm-up passes
        for (int w = 0; w < 20; w++) {
            knowledge.inspectItem("benchmod:item_" + (w % 500), 8);
            knowledge.findRecipes("benchmod:overlap_target", true, 8);
            knowledge.resolveCompleteTagMembership("bench:tag_1000");
            inventory.countItems(session, ctx, List.of("#bench:tag_1000"), Map.of("bench:tag_1000", Set.copyOf(tag1000Members)));
            provider.resolveEvidence(session, "做 benchmod:overlap_target 还缺什么材料？", ctx);
        }

        int runs = 100;
        long[] queryUs = new long[runs];
        long[] invAggUs = new long[runs];
        long[] maxFlowUs = new long[runs];
        Map<String, Set<String>> tagMap1000 = Map.of("bench:tag_1000", Set.copyOf(tag1000Members));
        KnowledgeEvidenceBundle lastOverlapBundle = null;

        for (int i = 0; i < runs; i++) {
            long q0 = System.nanoTime();
            knowledge.inspectItem("benchmod:item_" + (i % 500), 8);
            knowledge.findRecipes("benchmod:overlap_target", true, 8);
            knowledge.findItemUses("minecraft:oak_planks", true, 10);
            knowledge.resolveCompleteTagMembership("bench:tag_1000");
            queryUs[i] = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - q0);

            long a0 = System.nanoTime();
            inventory.countItems(session, ctx, List.of("#bench:tag_1000", "minecraft:iron_ingot"), tagMap1000);
            inventory.inspectInventoryForItems(session, ctx, List.of("minecraft:iron_ingot"), Map.of(), null, 4, 16);
            invAggUs[i] = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - a0);

            long m0 = System.nanoTime();
            lastOverlapBundle = provider.resolveEvidence(session, "做 benchmod:overlap_target 还缺什么材料？", ctx);
            maxFlowUs[i] = TimeUnit.NANOSECONDS.toMicros(System.nanoTime() - m0);
        }

        Arrays.sort(queryUs);
        Arrays.sort(invAggUs);
        Arrays.sort(maxFlowUs);

        KnowledgeEvidenceBundle itemCountBundle = provider.resolveEvidence(session, "How many iron ingots do I have?", ctx);
        int overlapBundleBytes = ProtocolConstants.GSON.toJson(lastOverlapBundle).getBytes(StandardCharsets.UTF_8).length;
        int itemCountBundleBytes = ProtocolConstants.GSON.toJson(itemCountBundle).getBytes(StandardCharsets.UTF_8).length;

        MockLlmServer mock = startMockServer();
        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge(() -> ctx);
        UiHarness ui = new UiHarness();
        AriaBridgeService bridge = wireLiveStack(mock, knowledge, inventory, gameBridge, ui, session);
        submitAndAwaitReply(bridge, ui, "How many iron ingots do I have?");
        int outboundHttpBytes = mock.lastRequest().byteLength();

        System.out.printf(
                "[QA_J3_1_BENCHMARK] items=%d recipes=%d indexBuildMs=%d queryP50Us=%d queryP95Us=%d "
                        + "invAggP50Us=%d invAggP95Us=%d maxFlowEvidenceP50Us=%d maxFlowEvidenceP95Us=%d "
                        + "overlapBundleBytes=%d itemCountBundleBytes=%d outboundHttpBytes=%d%n",
                knowledge.getMetrics().indexedItemCount(),
                knowledge.getMetrics().indexedRecipeCount(),
                indexBuildMs,
                queryUs[50], queryUs[95],
                invAggUs[50], invAggUs[95],
                maxFlowUs[50], maxFlowUs[95],
                overlapBundleBytes,
                itemCountBundleBytes,
                outboundHttpBytes);

        assertTrue(indexBuildMs < 5_000L);
        assertTrue(queryUs[95] < 50_000L);
        assertTrue(invAggUs[95] < 100_000L);
        assertTrue(maxFlowUs[95] < 100_000L);
        assertTrue(outboundHttpBytes > 0 && outboundHttpBytes <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private static SessionContext randomSession() {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return new SessionContext("sess-j31-" + id, "save-j31-" + id, UUID.randomUUID().toString());
    }

    private static ItemIdentity item(String id, String displayName, List<String> tags) {
        int colon = id.indexOf(':');
        String ns = colon > 0 ? id.substring(0, colon) : "minecraft";
        String path = colon > 0 ? id.substring(colon + 1) : id;
        return new ItemIdentity(id, ns, path, displayName, "", tags, true);
    }

    private static TurnGameContextCapture carriedContext(List<ItemStackData> carried) {
        return turnContext(
                MainHandCaptureResult.empty("minecraft:overworld", 1_000L),
                carried,
                EvidenceStatus.VERIFIED_CURRENT,
                null,
                null);
    }

    private static TurnGameContextCapture turnContext(
            MainHandCaptureResult mainHand,
            List<ItemStackData> carried,
            EvidenceStatus carriedStatus,
            ContainerIdentity targetContainer,
            ObservedContainerRecord openContainerNow) {
        return new TurnGameContextCapture(
                mainHand,
                null,
                List.of(),
                carried,
                carriedStatus,
                targetContainer == null ? "none" : "block",
                targetContainer == null ? "" : targetContainer.containerType(),
                targetContainer == null ? "" : targetContainer.label(),
                targetContainer == null ? null : targetContainer.x(),
                targetContainer == null ? null : targetContainer.y(),
                targetContainer == null ? null : targetContainer.z(),
                targetContainer,
                openContainerNow,
                System.currentTimeMillis(),
                "minecraft:overworld",
                List.of());
    }

    private static List<MaterialShortfallEntry> shortfallsForRecipe(KnowledgeEvidenceBundle bundle, String recipeId) {
        return bundle.shortfalls().stream()
                .filter(e -> recipeId.equals(e.recipeId()))
                .toList();
    }

    private static int sumCarried(List<MaterialShortfallEntry> entries) {
        int total = 0;
        for (MaterialShortfallEntry e : entries) {
            assertNotNull(e.verifiedCarriedCount(), "Expected non-null verifiedCarriedCount in " + e);
            total += e.verifiedCarriedCount();
        }
        return total;
    }

    private static int sumMissing(List<MaterialShortfallEntry> entries) {
        int total = 0;
        for (MaterialShortfallEntry e : entries) {
            assertNotNull(e.missingFromCarried(), "Expected non-null missingFromCarried in " + e);
            total += e.missingFromCarried();
        }
        return total;
    }

    private static AggregatedItemCount findCountRow(KnowledgeEvidenceBundle bundle, String itemIdOrTag) {
        for (AggregatedItemCount row : bundle.relevantItemCounts()) {
            if (itemIdOrTag.equalsIgnoreCase(row.itemId())) {
                return row;
            }
        }
        return null;
    }

    private static JsonObject findJsonItemCount(JsonObject ke, String itemId) {
        JsonArray counts = ke.getAsJsonArray("relevant_item_counts");
        if (counts == null) {
            return null;
        }
        for (JsonElement el : counts) {
            JsonObject obj = el.getAsJsonObject();
            if (itemId.equals(obj.get("item_id").getAsString())) {
                return obj;
            }
        }
        return null;
    }

    private AriaBridgeService wireLiveStack(
            MockLlmServer mock,
            LocalModpackKnowledgeService knowledge,
            SaveScopedInventoryService inventory,
            ConfigurableGameBridge gameBridge,
            UiHarness ui,
            SessionContext session) {
        TurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, new DefaultInformationVisibilityPolicy());
        Path cfgFile = tempDir.resolve("aria-cloud-" + UUID.randomUUID() + ".json");
        CloudConfigManager cfg = track(new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cfgFile));
        cfg.saveConfiguration(
                new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, mock.baseUrl(), "qa-mock-j31", 5_000, 512),
                "sk-qa-j31-mock-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16),
                false);
        AriaBridgeService bridge = track(McRegistrationHooks.createBridgeService(
                AriaConfig.forNativeMode(NativeRuntimeMode.JAVA_LIVE, 5_000), cfg, evidenceProvider));
        bridge.setGameBridge(gameBridge);
        ui.attachTo(bridge);
        bridge.onSessionStarted(session);
        ui.pumpUi();
        ui.viewState.syncFromActionPort(bridge);
        return bridge;
    }

    private static AriaProtocolModels.CompanionReplyResponse submitAndAwaitReply(
            AriaBridgeService bridge, UiHarness ui, String question) throws InterruptedException {
        int before = ui.deliveredReplies.size();
        ui.viewState.setDraftInput(question);
        DialogueViewState.SubmitOutcome out = ui.viewState.submitDraft(bridge, false);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, out, "Expected SENT for question: " + question);
        ui.awaitUntil(() -> ui.deliveredReplies.size() > before, 5_000L,
                "Timed out waiting reply; errors=" + ui.deliveredErrors);
        return ui.deliveredReplies.get(ui.deliveredReplies.size() - 1);
    }

    private static void awaitBarrier(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Barrier latch timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ex);
        }
    }

    private static RuntimeKnowledgeCapture simpleCapture(long gen, String plankId, String outputId) {
        return new RuntimeKnowledgeCapture(
                gen,
                1_000L * gen,
                List.of(
                        item(plankId, plankId, List.of("minecraft:planks")),
                        item(outputId, outputId, List.of())),
                Map.of("minecraft:planks", List.of(plankId)),
                List.of(new RecipeRecord(
                        outputId,
                        "minecraft:crafting_shapeless",
                        "minecraft",
                        "redstone",
                        RecipeSupportLevel.SUPPORTED,
                        List.of(RecipeIngredientSpec.item(0, plankId, plankId, 1)),
                        List.of(RecipeOutputSpec.of(outputId, outputId, 1)),
                        false,
                        false,
                        List.of(),
                        "test_capture")),
                List.of(),
                true,
                List.of());
    }

    private record CapturedHttpRequest(String rawBody, JsonObject userContextJson, int byteLength) {}

    private static final class MockLlmServer implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService executor;
        private final List<CapturedHttpRequest> requests = new CopyOnWriteArrayList<>();

        MockLlmServer() throws IOException {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.executor = Executors.newCachedThreadPool();
            this.server.setExecutor(executor);
            this.server.createContext("/v1/chat/completions", this::handle);
            this.server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        }

        CapturedHttpRequest lastRequest() {
            return requests.isEmpty() ? null : requests.get(requests.size() - 1);
        }

        private void handle(HttpExchange exchange) throws IOException {
            byte[] rawBytes = exchange.getRequestBody().readAllBytes();
            String raw = new String(rawBytes, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
            JsonArray messages = root.getAsJsonArray("messages");
            String userContent = messages.get(messages.size() - 1).getAsJsonObject().get("content").getAsString();
            JsonObject userCtx = JsonParser.parseString(userContent).getAsJsonObject();
            requests.add(new CapturedHttpRequest(raw, userCtx, rawBytes.length));

            JsonObject resp = new JsonObject();
            resp.addProperty("id", "chatcmpl-qa-j31-" + requests.size());
            resp.addProperty("model", "qa-mock-j31");
            JsonArray choices = new JsonArray();
            JsonObject choice = new JsonObject();
            choice.addProperty("index", 0);
            JsonObject msg = new JsonObject();
            msg.addProperty("role", "assistant");
            msg.addProperty("content", "{\"dialogue\":\"已核查J3.1本地证据。\",\"overhead_bubble\":\"已核查证据\"}");
            choice.add("message", msg);
            choice.addProperty("finish_reason", "stop");
            choices.add(choice);
            resp.add("choices", choices);
            byte[] out = ProtocolConstants.GSON.toJson(resp).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(200, out.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(out);
            }
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private static final class ConfigurableGameBridge implements GameThreadBridge {
        private final Function<SessionContext, TurnGameContextCapture> turnCaptureFn;

        ConfigurableGameBridge(java.util.function.Supplier<TurnGameContextCapture> supplier) {
            this.turnCaptureFn = s -> supplier.get();
        }

        @Override
        public void runOnServerThread(Runnable task) {
            task.run();
        }

        @Override
        public CompletableFuture<AriaProtocolModels.WorldSnapshot> captureSnapshotAsync(SessionContext session) {
            return NO_OP.captureSnapshotAsync(session);
        }

        @Override
        public CompletableFuture<TurnGameContextCapture> captureTurnContextAsync(SessionContext session) {
            return CompletableFuture.completedFuture(turnCaptureFn.apply(session));
        }

        @Override
        public ApplyOutcome applyCompanionActionOnServerThread(
                SessionContext session, AllowedActionType action, String reason) {
            return ApplyOutcome.APPLIED;
        }

        @Override
        public boolean summonOrCallCompanion(SessionContext session) {
            return true;
        }

        @Override
        public void showOverheadBubbleOnCompanion(SessionContext session, String bubbleText, long durationMs) {}

        @Override
        public boolean isSessionStillCurrent(SessionContext session) {
            return true;
        }
    }

    private static final class UiHarness {
        final OverheadBubbleState bubbleState = new OverheadBubbleState();
        final DialogueViewState viewState = new DialogueViewState(bubbleState);
        final ConcurrentLinkedQueue<Runnable> uiQueue = new ConcurrentLinkedQueue<>();
        final List<AriaProtocolModels.CompanionReplyResponse> deliveredReplies = new CopyOnWriteArrayList<>();
        final List<String> deliveredErrors = new CopyOnWriteArrayList<>();

        void attachTo(AriaBridgeService bridge) {
            bridge.setUiExecutor(uiQueue::add);
            bridge.setUiCallback(new DialogueUiCallback() {
                @Override
                public void onReplyReceived(AriaProtocolModels.CompanionReplyResponse reply) {
                    deliveredReplies.add(reply);
                    viewState.onReplyReceived(reply);
                }

                @Override
                public void onError(String requestId, String errorCode, String userMessage) {
                    deliveredErrors.add(errorCode + ":" + userMessage);
                    viewState.onError(requestId, errorCode, userMessage);
                }

                @Override
                public void onPendingChanged(boolean pending, String activeRequestId) {
                    viewState.onPendingChanged(pending, activeRequestId);
                }

                @Override
                public void onConnectionStateChanged(ConnectionState state, String detail) {
                    viewState.onConnectionStateChanged(state, detail);
                }

                @Override
                public void onOverheadBubble(String speaker, String bubbleText, long durationMs) {
                    viewState.onOverheadBubble(speaker, bubbleText, durationMs);
                }

                @Override
                public void onSessionChanged(SessionContext newSession) {
                    viewState.onSessionChanged(newSession);
                }
            });
        }

        void pumpUi() {
            Runnable task;
            while ((task = uiQueue.poll()) != null) {
                task.run();
            }
        }

        void awaitUntil(BooleanSupplier cond, long timeoutMs, String msg) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            while (System.nanoTime() < deadline) {
                pumpUi();
                if (cond.getAsBoolean()) {
                    pumpUi();
                    return;
                }
                Thread.sleep(5L);
            }
            pumpUi();
            assertTrue(cond.getAsBoolean(), msg);
        }
    }
}
