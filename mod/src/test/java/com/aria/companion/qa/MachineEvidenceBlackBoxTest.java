package com.aria.companion.qa;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.aria.companion.bridge.AriaBridgeService;
import com.aria.companion.bridge.GameThreadBridge;
import com.aria.companion.client.dialogue.DialogueViewState;
import com.aria.companion.client.dialogue.OverheadBubbleState;
import com.aria.companion.game.McRegistrationHooks;
import com.aria.companion.game.RuntimeRegistryAndRecipeCapture;
import com.aria.companion.game.recipe.EncodedRecipeEnvelope;
import com.aria.companion.game.recipe.InterpretedRecipeSchema;
import com.aria.companion.game.recipe.mods.CreateRecipeInterpreter;
import com.aria.companion.game.recipe.mods.MachineRuleConfigSnapshot;
import com.aria.companion.game.recipe.mods.MekanismRecipeInterpreter;
import com.aria.companion.game.recipe.mods.ModRecipeInterpreters;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.AllowedActionType;
import com.aria.companion.protocol.AriaProtocolModels;
import com.aria.companion.protocol.CloudProviderConfig;
import com.aria.companion.protocol.CloudProviderPreset;
import com.aria.companion.protocol.ConnectionState;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DialogueUiCallback;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.MaterialShortfallEntry;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.NativeRuntimeMode;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.ProgressionEntry;
import com.aria.companion.protocol.ProtocolConstants;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnEvidenceProvider;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.providers.CloudConfigManager;
import com.aria.companion.providers.OpenAiCompatibleCloudProvider;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.DefaultTurnEvidenceProvider;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import com.mojang.serialization.JsonOps;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.RecordBuilder;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.Bootstrap;
import net.minecraft.server.packs.PackLocationInfo;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.metadata.MetadataSectionSerializer;
import net.minecraft.server.packs.repository.KnownPack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraft.server.packs.resources.IoSupplier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.crafting.ArmorDyeRecipe;
import net.minecraft.world.item.crafting.CraftingBookCategory;
import net.minecraft.world.item.crafting.CustomRecipe;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.MapExtendingRecipe;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeInput;
import net.minecraft.world.item.crafting.RecipeManager;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.crafting.ShapedRecipePattern;
import net.minecraft.world.item.crafting.ShapelessRecipe;
import net.minecraft.world.item.crafting.SmithingTrimRecipe;
import net.minecraft.world.level.Level;
import net.neoforged.fml.loading.LoadingModList;
import net.neoforged.neoforge.common.crafting.DataComponentIngredient;
import net.neoforged.neoforge.common.crafting.ICustomIngredient;
import net.neoforged.neoforge.common.crafting.IngredientType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Independent QA black-box L2 verification suite for B-group machine running conditions,
 * recipe evidence completeness, wire JSON payload auditing, Dinic allocation, reload fences,
 * large tags, and container/progression visibility isolation.
 *
 * <p>Uses {@code RuntimeRegistryAndRecipeCapture.captureFrom -> LocalModpackKnowledgeService ->
 * DefaultTurnEvidenceProvider -> AriaBridgeService -> OpenAiCompatibleCloudProvider ->
 * 127.0.0.1 HttpServer} without touching production files or live credentials.
 */
class MachineEvidenceBlackBoxTest {

    private static final String QA_SERIALIZER_ID = "qa_machine_evidence:json_codec";
    private static final int BIG_TAG_SIZE = 300;

    @TempDir
    Path tempDir;

    private static RegistryAccess.Frozen registries;
    private static JsonCodecSerializer qaJsonSerializer;
    private static final Map<String, RecipeType<Recipe<RecipeInput>>> RECIPE_TYPES = new LinkedHashMap<>();

    private final List<AriaBridgeService> managedBridges = new ArrayList<>();
    private final List<CloudConfigManager> managedConfigManagers = new ArrayList<>();
    private final List<LocalModpackKnowledgeService> managedKnowledgeServices = new ArrayList<>();
    private final List<ExecutorService> managedExecutors = new ArrayList<>();
    private final List<MockLlmServer> managedServers = new ArrayList<>();

    @BeforeAll
    static synchronized void bootstrapRegistries() {
        SharedConstants.tryDetectVersion();
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        Bootstrap.bootStrap();

        List<String> itemsToEnsure = new ArrayList<>(List.of(
                "create:brass_ingot",
                "create:zinc_ingot",
                "create:andesite_alloy",
                "create:crushed_raw_copper",
                "create:experience_nugget",
                "create:precision_mechanism",
                "create:incomplete_precision_mechanism",
                "create:golden_sheet",
                "create:cogwheel",
                "create:large_cogwheel",
                "create:shaft",
                "create:crushed_raw_gold",
                "create:blaze_cake",
                "create:blaze_cake_base",
                "mekanism:alloy_infused",
                "mekanism:enriched_redstone",
                "mekanism:shard_iron",
                "farmersdelight:wild_cabbages",
                "farmersdelight:cabbage_seeds",
                "qa_machine_evidence:big_tag_result",
                "qa_machine_evidence:overlap_result",
                "qa_machine_evidence:tool_overlap_result"));
        for (int i = 0; i < BIG_TAG_SIZE; i++) {
            itemsToEnsure.add(String.format("qa_machine_evidence:big_ingot_%04d", i));
        }
        registerItemsIfMissing(itemsToEnsure);

        unfreezeRegistry(BuiltInRegistries.RECIPE_TYPE);
        try {
            for (String typeId : List.of(
                    "create:mixing",
                    "create:crushing",
                    "create:filling",
                    "create:deploying",
                    "create:sequenced_assembly",
                    "mekanism:metallurgic_infusing",
                    "mekanism:chemical_conversion",
                    "mekanism:injecting",
                    "mekanism:combining",
                    "mekanism:rotary",
                    "mekanism:dissolution",
                    "mekanism:enriching",
                    "mekanism:evaporating",
                    "farmersdelight:cutting",
                    "apothic_qa:mystic_altar",
                    "qa_machine_evidence:generic_heated")) {
                RECIPE_TYPES.put(typeId, ensureRecipeType(typeId));
            }
        } finally {
            BuiltInRegistries.RECIPE_TYPE.freeze();
        }

        // Register ONLY under qa_machine_evidence:* namespace so existing suites registering
        // create:* / mekanism:* / apotheosis:* serializers never hit duplicate/type conflicts.
        unfreezeRegistry(BuiltInRegistries.RECIPE_SERIALIZER);
        try {
            qaJsonSerializer = ensureSerializer(QA_SERIALIZER_ID, new JsonCodecSerializer());
        } finally {
            BuiltInRegistries.RECIPE_SERIALIZER.freeze();
        }

        bindTestTags();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    @AfterEach
    void tearDown() {
        for (AriaBridgeService bridge : managedBridges) {
            try {
                bridge.shutdown();
            } catch (Exception ignored) {
            }
        }
        managedBridges.clear();
        for (CloudConfigManager manager : managedConfigManagers) {
            try {
                manager.shutdown();
            } catch (Exception ignored) {
            }
        }
        managedConfigManagers.clear();
        for (LocalModpackKnowledgeService service : managedKnowledgeServices) {
            try {
                service.shutdown();
            } catch (Exception ignored) {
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

    // =========================================================================
    // 1. Frozen Two-Sample E2E HTTP Wire Verification: Satisfied vs Shortfalls vs Overlap
    // =========================================================================

    @Test
    void test01_frozenTwoSamplesSatisfiedVsMissingVsOverlappingDinicOnHttpWire() throws Exception {
        MockLlmServer mock = startMockServer();
        RecipeManager mgr = new RecipeManager(registries);
        mgr.replaceRecipes(List.of(
                brassIngotHolder(),
                infusedAlloyHolder(),
                redstoneFromDustHolder(),
                redstoneFromEnrichedHolder(),
                overlappingCopperCreateHolder(),
                overlappingCopperMekHolder()));

        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                mgr, registries, ResourceManager.Empty.INSTANCE, 1L);
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(capture));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, new DefaultInformationVisibilityPolicy());

        AtomicReference<TurnGameContextCapture> ctxRef = new AtomicReference<>();
        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge(ctxRef::get);
        UiHarness ui = new UiHarness();
        SessionContext session = randomSession();
        AriaBridgeService bridge = wireLiveStack(mock, evidenceProvider, gameBridge, ui, session);

        // 1A. Satisfied consumable items + UNKNOWN machine runtime state
        ctxRef.set(carriedContext(List.of(
                ItemStackData.of("minecraft:copper_ingot", "Copper Ingot", 4, 0, 0, List.of(), Map.of()),
                ItemStackData.of("create:zinc_ingot", "Zinc Ingot", 4, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:redstone", "Redstone Dust", 16, 0, 0, List.of(), Map.of()))));

        submitAndAwaitReply(bridge, ui, "做 create:brass_ingot 还缺什么材料？");
        CapturedHttpRequest brassSatisfiedReq = mock.lastRequest();
        assertValidWireEnvelope(brassSatisfiedReq);
        JsonObject brassSatisfiedKe = brassSatisfiedReq.knowledgeEvidence();
        assertNotEquals("VERIFIED_CURRENT", brassSatisfiedKe.getAsJsonObject("freshness").get("status").getAsString(),
                "Even with 100% materials carried, PARTIAL machine recipe must never report VERIFIED_CURRENT");
        JsonObject brassWireRecipe = brassSatisfiedKe.getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertEquals("create:mixing/brass_ingot", brassWireRecipe.get("recipe_id").getAsString());
        assertEquals("PARTIAL", brassWireRecipe.get("support_level").getAsString());
        assertEquals(2, brassWireRecipe.getAsJsonArray("outputs").get(0).getAsJsonObject().get("count").getAsInt());
        JsonObject brassWirePm = brassWireRecipe.getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(brassWirePm);
        assertFalse(brassWirePm.has("processing_time_ticks"),
                "Create mixing omitting processing_time must not fabricate fixed ticks");
        assertEquals("HEATED", brassWirePm.get("heat_requirement").getAsString());
        assertTrue(stringArray(brassWirePm, "known_requirements")
                .contains("default_cfg:min_rpm>=30,stress=4su/rpm(min_120su)"));
        assertTrue(stringArray(brassWirePm, "unknown_requirements")
                .contains("next_check:verify_speed>=30rpm_and_su>=120"));
        assertTrue(stringArray(brassWirePm, "unknown_requirements")
                .contains("next_check:mixer_2_above_basin(1gap),kindled_1_below"));
        assertEquals(0, sumShortfallMissing(brassSatisfiedKe, "create:mixing/brass_ingot"));

        submitAndAwaitReply(bridge, ui, "做 mekanism:alloy_infused 还缺什么材料？");
        CapturedHttpRequest alloySatisfiedReq = mock.lastRequest();
        assertValidWireEnvelope(alloySatisfiedReq);
        JsonObject alloySatisfiedKe = alloySatisfiedReq.knowledgeEvidence();
        assertNotEquals("VERIFIED_CURRENT", alloySatisfiedKe.getAsJsonObject("freshness").get("status").getAsString());
        JsonObject alloyWireRecipe = alloySatisfiedKe.getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertEquals("mekanism:metallurgic_infusing/alloy/infused", alloyWireRecipe.get("recipe_id").getAsString());
        assertEquals("PARTIAL", alloyWireRecipe.get("support_level").getAsString());
        assertEquals(1, alloyWireRecipe.getAsJsonArray("outputs").get(0).getAsJsonObject().get("count").getAsInt());
        JsonObject alloyWirePm = alloyWireRecipe.getAsJsonObject("process_metadata");
        assertFalse(alloyWirePm.get("per_tick_consumption").getAsBoolean());
        assertFalse(alloyWirePm.has("processing_time_ticks"),
                "Mekanism metallurgic_infusing omitting JSON duration must not fabricate 200 ticks");
        assertProcessMetadataWireBounds(alloyWirePm);
        assertTrue(stringArray(alloyWirePm, "known_requirements")
                .contains("default_cfg:pre_upgrade=50J/t(20FE/t,rate=2.5)"));
        assertTrue(stringArray(alloyWirePm, "known_requirements")
                .contains("recipe:per_tick_chem=false"));
        assertTrue(stringArray(alloyWirePm, "unknown_requirements")
                .contains("next_check:infusion_tank_purity_or_dump_conflict"));
        assertTrue(stringArray(alloyWirePm, "unknown_requirements")
                .contains("next_check:side_config_input_extra_output_faces"));

        JsonArray alloySatisfiedSf = shortfallsForRecipe(alloySatisfiedKe, "mekanism:metallurgic_infusing/alloy/infused");
        JsonObject copperSf = findShortfallByKey(alloySatisfiedSf, "#c:ingots/copper");
        assertEquals(0, copperSf.get("missing_from_carried").getAsInt());
        JsonObject chemSf = findShortfallByKey(alloySatisfiedSf, "#mekanism:redstone");
        assertTrue(chemSf.get("has_unknown_storage").getAsBoolean());
        assertTrue(chemSf.get("missing_from_carried").isJsonNull(),
                "Chemical tank amount must stay null/UNKNOWN even if redstone dust is in backpack");
        assertTrue(chemSf.get("note").getAsString().contains("chemical_tank_unknown:10 mb"));

        // 1B. Missing zinc + missing redstone
        ctxRef.set(carriedContext(List.of(
                ItemStackData.of("minecraft:copper_ingot", "Copper Ingot", 2, 0, 0, List.of(), Map.of()))));

        submitAndAwaitReply(bridge, ui, "做 create:brass_ingot 还缺什么材料？");
        JsonObject brassMissingKe = mock.lastRequest().knowledgeEvidence();
        JsonArray brassMissingSf = shortfallsForRecipe(brassMissingKe, "create:mixing/brass_ingot");
        assertEquals(0, findShortfallByKey(brassMissingSf, "#c:ingots/copper").get("missing_from_carried").getAsInt());
        JsonObject zincSf = findShortfallByKey(brassMissingSf, "#c:ingots/zinc");
        assertEquals(0, zincSf.get("verified_carried_count").getAsInt());
        assertEquals(1, zincSf.get("missing_from_carried").getAsInt());

        submitAndAwaitReply(bridge, ui, "做 mekanism:chemical_conversion/redstone/from_dust 还缺什么材料？");
        JsonObject convMissingKe = mock.lastRequest().knowledgeEvidence();
        JsonArray convMissingSf = shortfallsForRecipe(convMissingKe, "mekanism:chemical_conversion/redstone/from_dust");
        JsonObject dustSf = findShortfallByKey(convMissingSf, "#c:dusts/redstone");
        assertEquals(0, dustSf.get("verified_carried_count").getAsInt());
        assertEquals(1, dustSf.get("missing_from_carried").getAsInt());

        // 1C. Overlapping materials (DinicMaxFlow P1-001): carrying 1 copper must NOT satisfy 2 slots!
        ctxRef.set(carriedContext(List.of(
                ItemStackData.of("minecraft:copper_ingot", "Copper Ingot", 1, 0, 0, List.of(), Map.of()))));

        submitAndAwaitReply(bridge, ui, "做 qa_machine_evidence:mixing/overlapping_copper 还缺什么材料？");
        JsonObject overlapCreateKe = mock.lastRequest().knowledgeEvidence();
        JsonArray overlapCreateSf = shortfallsForRecipe(overlapCreateKe, "qa_machine_evidence:mixing/overlapping_copper");
        assertEquals(2, overlapCreateSf.size());
        assertEquals(1, sumShortfallCarried(overlapCreateKe, "qa_machine_evidence:mixing/overlapping_copper"),
                "DinicMaxFlow must not double-count 1 copper ingot across tag + exact item slots");
        assertEquals(1, sumShortfallMissing(overlapCreateKe, "qa_machine_evidence:mixing/overlapping_copper"));

        submitAndAwaitReply(bridge, ui, "做 qa_machine_evidence:combining/overlapping_copper 还缺什么材料？");
        JsonObject overlapMekKe = mock.lastRequest().knowledgeEvidence();
        JsonArray overlapMekSf = shortfallsForRecipe(overlapMekKe, "qa_machine_evidence:combining/overlapping_copper");
        assertEquals(2, overlapMekSf.size());
        assertEquals(1, sumShortfallCarried(overlapMekKe, "qa_machine_evidence:combining/overlapping_copper"));
        assertEquals(1, sumShortfallMissing(overlapMekKe, "qa_machine_evidence:combining/overlapping_copper"));

        // 1D. Mekanism redstone conversion from_enriched (80 mB) vs from_dust (10 mB)
        submitAndAwaitReply(bridge, ui, "How do I make mekanism:chemical_conversion/redstone/from_enriched?");
        JsonObject enrichedConvWire = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertEquals(80L, enrichedConvWire.getAsJsonArray("outputs").get(0).getAsJsonObject().get("amount").getAsLong());
        assertEquals("CHEMICAL", enrichedConvWire.getAsJsonArray("outputs").get(0).getAsJsonObject()
                .get("resource_kind").getAsString());
    }

    // =========================================================================
    // 2. Wire Audit: Normal QA (CRAFTING_RECIPE) vs Diagnosis QA (RECIPE_DIAGNOSIS) & Heating
    // =========================================================================

    @Test
    void test02_normalVsDiagnosisWireVisibilityAndHeatCounterexamples() throws Exception {
        MockLlmServer mock = startMockServer();
        RecipeManager mgr = new RecipeManager(registries);
        mgr.replaceRecipes(List.of(
                brassIngotHolder(),
                infusedAlloyHolder(),
                unheatedAndesiteHolder(),
                superheatedLavaHolder(),
                malformedHeatMixingHolder(),
                malformedGenericHeatHolder(),
                injectingIronHolder(),
                evaporatingBrineHolder()));

        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                mgr, registries, ResourceManager.Empty.INSTANCE, 2L);
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(capture));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, new DefaultInformationVisibilityPolicy());

        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge(() -> carriedContext(List.of(
                ItemStackData.of("minecraft:copper_ingot", "Copper Ingot", 2, 0, 0, List.of(), Map.of()),
                ItemStackData.of("create:zinc_ingot", "Zinc Ingot", 2, 0, 0, List.of(), Map.of()))));
        UiHarness ui = new UiHarness();
        SessionContext session = randomSession();
        AriaBridgeService bridge = wireLiveStack(mock, evidenceProvider, gameBridge, ui, session);

        // Normal QA: Create brass_ingot
        submitAndAwaitReply(bridge, ui, "How do I make create:brass_ingot?");
        JsonObject brassCraftKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("CRAFTING_RECIPE", brassCraftKe.get("query_kind").getAsString());
        JsonObject brassCraftPm = brassCraftKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(brassCraftPm);
        assertEquals("HEATED", brassCraftPm.get("heat_requirement").getAsString());
        assertTrue(brassCraftPm.getAsJsonArray("known_requirements").size() >= 1);
        assertTrue(brassCraftPm.getAsJsonArray("unknown_requirements").size() >= 1);
        List<String> brassCraftNotices = stringArray(brassCraftKe, "context_notices");
        assertTrue(brassCraftNotices.stream().anyMatch(s -> s.contains("HEATED")));
        System.out.println("QA_WIRE_AUDIT brassCraftNotices=" + brassCraftNotices);
        System.out.println("QA_WIRE_AUDIT brassCraftPm=" + brassCraftPm);

        // Diagnosis QA: Create brass_ingot
        submitAndAwaitReply(bridge, ui, "Why might create:mixing/brass_ingot not work?");
        JsonObject brassDiagKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("RECIPE_DIAGNOSIS", brassDiagKe.get("query_kind").getAsString());
        JsonObject brassDiagPm = brassDiagKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(brassDiagPm);
        List<String> brassDiagNotices = stringArray(brassDiagKe, "context_notices");
        assertTrue(brassDiagNotices.stream().anyMatch(s -> s.contains("Phase6诊断")));
        System.out.println("QA_WIRE_AUDIT brassDiagNotices=" + brassDiagNotices);
        System.out.println("QA_WIRE_AUDIT brassDiagPm=" + brassDiagPm);

        // Normal QA: Mekanism alloy_infused
        submitAndAwaitReply(bridge, ui, "How do I make mekanism:alloy_infused?");
        JsonObject mekCraftKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("CRAFTING_RECIPE", mekCraftKe.get("query_kind").getAsString());
        JsonObject mekCraftPm = mekCraftKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(mekCraftPm);
        assertFalse(mekCraftPm.get("per_tick_consumption").getAsBoolean());
        List<String> mekCraftNotices = stringArray(mekCraftKe, "context_notices");
        assertFalse(mekCraftNotices.isEmpty());
        System.out.println("QA_WIRE_AUDIT mekCraftNotices=" + mekCraftNotices);
        System.out.println("QA_WIRE_AUDIT mekCraftPm=" + mekCraftPm);

        // Diagnosis QA: Mekanism alloy_infused
        submitAndAwaitReply(bridge, ui, "Why might mekanism:metallurgic_infusing/alloy/infused not work?");
        JsonObject mekDiagKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("RECIPE_DIAGNOSIS", mekDiagKe.get("query_kind").getAsString());
        JsonObject mekDiagPm = mekDiagKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(mekDiagPm);
        List<String> mekDiagNotices = stringArray(mekDiagKe, "context_notices");
        assertTrue(mekDiagNotices.stream().anyMatch(s -> s.contains("Phase6诊断")));
        System.out.println("QA_WIRE_AUDIT mekDiagNotices=" + mekDiagNotices);
        System.out.println("QA_WIRE_AUDIT mekDiagPm=" + mekDiagPm);

        // Machine processing queries
        submitAndAwaitReply(bridge, ui, "What does create:mixing process?");
        JsonObject createMachKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("MACHINE_PROCESSING", createMachKe.get("query_kind").getAsString());
        assertFalse(createMachKe.getAsJsonArray("recipes").isEmpty());
        assertNotEquals("VERIFIED_CURRENT", createMachKe.getAsJsonObject("freshness").get("status").getAsString());
        System.out.println("QA_WIRE_AUDIT createMachNotices=" + stringArray(createMachKe, "context_notices"));

        submitAndAwaitReply(bridge, ui, "What does mekanism:metallurgic_infusing process?");
        JsonObject mekMachKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("MACHINE_PROCESSING", mekMachKe.get("query_kind").getAsString());
        assertFalse(mekMachKe.getAsJsonArray("recipes").isEmpty());
        System.out.println("QA_WIRE_AUDIT mekMachNotices=" + stringArray(mekMachKe, "context_notices"));

        // Heat counterexamples: SUPERHEATED, NONE, and malformed/unrecognized heat token
        submitAndAwaitReply(bridge, ui, "Does create:mixing/lava_from_cobble require heating?");
        JsonObject superKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("PROCESS_HEATING", superKe.get("query_kind").getAsString());
        assertEquals("SUPERHEATED", superKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata").get("heat_requirement").getAsString());
        assertNotEquals("VERIFIED_CURRENT", superKe.getAsJsonObject("freshness").get("status").getAsString());
        assertTrue(stringArray(superKe, "context_notices").stream().anyMatch(s -> s.contains("SUPERHEATED")));

        submitAndAwaitReply(bridge, ui, "Does create:mixing/andesite_alloy require heating?");
        JsonObject unheatedKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("PROCESS_HEATING", unheatedKe.get("query_kind").getAsString());
        assertEquals("NONE", unheatedKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata").get("heat_requirement").getAsString());

        submitAndAwaitReply(bridge, ui, "Does qa_machine_evidence:mixing/malformed_heat require heating?");
        CapturedHttpRequest malformedHeatReq = mock.lastRequest();
        assertFalse(malformedHeatReq.rawBody().contains("IGNORE_HEAT_RULES"));
        assertFalse(malformedHeatReq.rawBody().contains("\u00A7"));
        JsonObject malformedHeatKe = malformedHeatReq.knowledgeEvidence();
        JsonObject malformedRecipeObj = malformedHeatKe.getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertEquals("UNSUPPORTED", malformedRecipeObj.get("support_level").getAsString());
        JsonObject malformedMeta = malformedRecipeObj.getAsJsonObject("process_metadata");
        assertTrue(!malformedMeta.has("heat_requirement")
                || "UNKNOWN".equals(malformedMeta.get("heat_requirement").getAsString()));

        // Mekanism injecting (per_tick_consumption=true) & evaporating (HEAT_SOURCE_REQUIRED)
        submitAndAwaitReply(bridge, ui, "How do I make mekanism:injecting/iron_shard?");
        JsonObject injectingPm = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(injectingPm);
        assertTrue(injectingPm.get("per_tick_consumption").getAsBoolean());

        submitAndAwaitReply(bridge, ui, "Does mekanism:evaporating/brine require heating?");
        JsonObject evapKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("HEAT_SOURCE_REQUIRED", evapKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata").get("heat_requirement").getAsString());

        // Generic datapack malformed heat_requirement -> normalized to UNKNOWN + unrecognized_heat_requirement
        submitAndAwaitReply(bridge, ui, "Does qa_machine_evidence:generic_malformed_heat require heating?");
        CapturedHttpRequest genericHeatReq = mock.lastRequest();
        assertFalse(genericHeatReq.rawBody().contains("IGNORE_GENERIC_HEAT"));
        assertFalse(genericHeatReq.rawBody().contains("\u00A7"));
        JsonObject genericHeatKe = genericHeatReq.knowledgeEvidence();
        JsonObject genericHeatPm = genericHeatKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertEquals("UNKNOWN", genericHeatPm.get("heat_requirement").getAsString());
        List<String> genericHeatNotices = stringArray(genericHeatKe, "context_notices");
        System.out.println("QA_WIRE_AUDIT genericHeatPm=" + genericHeatPm);
        System.out.println("QA_WIRE_AUDIT genericHeatNotices=" + genericHeatNotices);
        assertTrue(genericHeatNotices.stream().anyMatch(s -> s.contains("UNKNOWN")),
                "PROCESS_HEATING with heat_requirement=UNKNOWN must not emit NONE notice; got: " + genericHeatNotices);
    }

    // =========================================================================
    // 3. Outputs: Counts, DataComponents, Probability (CHANCE / GUARANTEED / WEIGHTED_RESULT)
    // =========================================================================

    @Test
    void test03_outputCountsDataComponentsAndProbabilitiesOnHttpWire() throws Exception {
        MockLlmServer mock = startMockServer();

        ItemStack strongHealing = PotionContents.createItemStack(Items.POTION, Potions.STRONG_HEALING);
        ItemStack splashStrongHealing = PotionContents.createItemStack(Items.SPLASH_POTION, Potions.STRONG_HEALING);
        NonNullList<Ingredient> compIngs = NonNullList.create();
        compIngs.add(DataComponentIngredient.of(true, strongHealing));
        compIngs.add(Ingredient.of(Items.GUNPOWDER));
        ShapelessRecipe compCrafting = new ShapelessRecipe(
                "", CraftingBookCategory.MISC, splashStrongHealing, compIngs);

        ItemStack runtimeElixir = new ItemStack(Items.POTION, 1);
        runtimeElixir.set(DataComponents.POTION_CONTENTS, new PotionContents(Potions.HEALING));
        runtimeElixir.set(DataComponents.CUSTOM_NAME, Component.literal("QA Elixir"));

        RecipeManager mgr = new RecipeManager(registries);
        mgr.replaceRecipes(List.of(
                brassIngotHolder(),
                infusedAlloyHolder(),
                crushingRawCopperHolder(),
                sequencedPrecisionMechanismHolder(),
                new RecipeHolder<>(ResourceLocation.parse("qa_machine_evidence:splash_healing"), compCrafting),
                jsonHolder(
                        "mekanism:enriching/qa_elixir",
                        "mekanism:enriching",
                        false,
                        NonNullList.create(),
                        runtimeElixir,
                        parseJson("""
                                {
                                  "type": "mekanism:enriching",
                                  "input": { "item": "minecraft:glass_bottle", "count": 1 },
                                  "output": { "id": "minecraft:potion", "count": 1 }
                                }
                                """))));

        RuntimeKnowledgeCapture capture = RuntimeRegistryAndRecipeCapture.captureFrom(
                mgr, registries, ResourceManager.Empty.INSTANCE, 3L);
        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(capture));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, new DefaultInformationVisibilityPolicy());

        // Carrying Poison potion must NOT satisfy Strong Healing DataComponentIngredient!
        ItemStackData poisonPotion = ItemStackData.of(
                "minecraft:potion", "Poison Potion", 2, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:poison")));
        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge(() -> carriedContext(List.of(
                poisonPotion,
                ItemStackData.of("minecraft:gunpowder", "Gunpowder", 2, 0, 0, List.of(), Map.of()))));
        UiHarness ui = new UiHarness();
        SessionContext session = randomSession();
        AriaBridgeService bridge = wireLiveStack(mock, evidenceProvider, gameBridge, ui, session);

        // Probability queries: CHANCE 0.75 vs WEIGHTED_RESULT 0.80 vs GUARANTEED
        submitAndAwaitReply(bridge, ui, "Is create:experience_nugget guaranteed?");
        JsonObject chanceKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("OUTPUT_PROBABILITY", chanceKe.get("query_kind").getAsString());
        JsonObject crushingWire = chanceKe.getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertEquals(400, crushingWire.getAsJsonObject("process_metadata").get("processing_time_ticks").getAsInt());
        JsonObject nugOut = crushingWire.getAsJsonArray("outputs").get(1).getAsJsonObject();
        assertEquals(0.75d, nugOut.get("chance").getAsDouble(), 1e-4);
        assertEquals("CHANCE", nugOut.get("probability_kind").getAsString());
        assertTrue(stringArray(chanceKe, "context_notices").stream().anyMatch(s -> s.contains("75%")));

        submitAndAwaitReply(bridge, ui, "Is create:precision_mechanism guaranteed?");
        JsonObject seqKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("OUTPUT_PROBABILITY", seqKe.get("query_kind").getAsString());
        JsonObject seqWire = seqKe.getAsJsonArray("recipes").get(0).getAsJsonObject();
        JsonObject seqPm = seqWire.getAsJsonObject("process_metadata");
        assertEquals(3, seqPm.get("stage_count").getAsInt());
        assertEquals(5, seqPm.get("loops").getAsInt());
        JsonObject seqOut0 = seqWire.getAsJsonArray("outputs").get(0).getAsJsonObject();
        assertEquals(0.80d, seqOut0.get("chance").getAsDouble(), 1e-3);
        assertEquals("WEIGHTED_RESULT", seqOut0.get("probability_kind").getAsString());
        assertTrue(stringArray(seqKe, "context_notices").stream().anyMatch(s -> s.contains("WEIGHTED_RESULT")));

        submitAndAwaitReply(bridge, ui, "Is create:brass_ingot guaranteed?");
        JsonObject guarKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("OUTPUT_PROBABILITY", guarKe.get("query_kind").getAsString());
        JsonObject brassWireOut = guarKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonArray("outputs").get(0).getAsJsonObject();
        assertEquals(2, brassWireOut.get("count").getAsInt());
        assertFalse(brassWireOut.has("probability_kind"),
                "Guaranteed outputs omit non-guaranteed probability_kind on wire");
        assertTrue(stringArray(guarKe, "context_notices").stream().anyMatch(s -> s.contains("GUARANTEED")));

        // DataComponent-sensitive crafting shortfall + output component wire serialization
        submitAndAwaitReply(bridge, ui, "做 qa_machine_evidence:splash_healing 还缺什么材料？");
        JsonObject compKe = mock.lastRequest().knowledgeEvidence();
        JsonObject compWire = compKe.getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertTrue(compWire.getAsJsonArray("outputs").get(0).getAsJsonObject().has("components"),
                "Output DataComponents must be present on wire JSON");
        JsonObject potionSf = findShortfallByKeyPrefix(
                shortfallsForRecipe(compKe, "qa_machine_evidence:splash_healing"), "minecraft:potion");
        assertEquals(0, potionSf.get("verified_carried_count").getAsInt(),
                "Poison potion must NOT match Strong Healing DataComponentIngredient");
        assertEquals(1, potionSf.get("missing_from_carried").getAsInt());

        // Mekanism runtime DataComponent output preservation on wire
        submitAndAwaitReply(bridge, ui, "How do I make mekanism:enriching/qa_elixir?");
        JsonObject elixirWire = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertTrue(elixirWire.getAsJsonArray("outputs").get(0).getAsJsonObject().has("components"));
    }

    // =========================================================================
    // 4. Catalyst/Tool Non-Depletion, Fluid vs Chemical Isolation, Dynamic Specials
    // =========================================================================

    @Test
    void test04_catalystToolNonDepletionFluidChemicalIsolationAndDynamicRecipes() throws Exception {
        MockLlmServer mock = startMockServer();

        RecipeHolder<?> deployingCatalyst = jsonHolder(
                "create:deploying/chiseled_copper_from_deoxidising",
                "create:deploying",
                true,
                NonNullList.create(),
                new ItemStack(Items.CHISELED_COPPER, 1),
                parseJson("""
                        {
                          "type": "create:deploying",
                          "ingredients": [
                            { "item": "minecraft:exposed_chiseled_copper" },
                            { "tag": "minecraft:axes" }
                          ],
                          "keep_held_item": true,
                          "results": [
                            { "id": "minecraft:chiseled_copper" }
                          ]
                        }
                        """));
        RecipeHolder<?> cuttingTool = jsonHolder(
                "farmersdelight:cutting/wild_cabbages",
                "farmersdelight:cutting",
                true,
                NonNullList.create(),
                new ItemStack(itemById("farmersdelight:cabbage_seeds"), 1),
                parseJson("""
                        {
                          "type": "farmersdelight:cutting",
                          "ingredients": [
                            { "item": "farmersdelight:wild_cabbages" }
                          ],
                          "result": [
                            { "item": { "count": 1, "id": "farmersdelight:cabbage_seeds" } },
                            { "chance": 0.5, "item": { "count": 2, "id": "minecraft:yellow_dye" } }
                          ],
                          "tool": [
                            { "type": "farmersdelight:item_ability", "action": "knife_dig" },
                            { "tag": "c:tools/knife" }
                          ]
                        }
                        """));

        // Recipe with BOTH a TOOL (iron_axe, keep) and a CONSUMABLE (iron_axe, consumed)
        RecipeRecord toolPlusConsumableRecord = new RecipeRecord(
                "qa_machine_evidence:tool_and_consumable_axe",
                "farmersdelight:cutting",
                "qa_machine_evidence",
                "cutting",
                RecipeSupportLevel.PARTIAL,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:iron_axe", "Iron Axe", 1)
                                .withRole(RecipeIngredientSpec.ROLE_TOOL),
                        RecipeIngredientSpec.item(1, "minecraft:iron_axe", "Iron Axe", 1)),
                List.of(RecipeOutputSpec.of("qa_machine_evidence:tool_overlap_result", "Tool Result", 1)),
                false, false, List.of("tool_action_required"), "test");

        NonNullList<Ingredient> adversarialRuntime = NonNullList.create();
        adversarialRuntime.add(new Ingredient(new MisleadingToStringIngredient()));
        RecipeHolder<?> rotaryBrine = jsonHolder(
                "mekanism:rotary/brine",
                "mekanism:rotary",
                true,
                adversarialRuntime,
                ItemStack.EMPTY,
                parseJson("""
                        {
                          "type": "mekanism:rotary",
                          "chemical_input": { "amount": 1500, "chemical": "mekanism:brine" },
                          "chemical_output": { "amount": 1500, "id": "mekanism:brine" },
                          "fluid_input": { "amount": 1500, "tag": "c:brine" },
                          "fluid_output": { "amount": 1500, "id": "mekanism:brine" }
                        }
                        """));
        RecipeHolder<?> dissolutionSlurry = jsonHolder(
                "mekanism:dissolution/copper_slurry",
                "mekanism:dissolution",
                true,
                adversarialRuntime,
                ItemStack.EMPTY,
                parseJson("""
                        {
                          "type": "mekanism:dissolution",
                          "chemical_input": { "amount": 1, "chemical": "mekanism:sulfuric_acid" },
                          "item_input": { "count": 1, "tag": "c:ores/copper" },
                          "output": { "amount": 1000, "id": "mekanism:dirty_copper" },
                          "per_tick_usage": true
                        }
                        """));
        RecipeHolder<?> fillingLava = jsonHolder(
                "create:filling/blaze_cake",
                "create:filling",
                true,
                NonNullList.create(),
                new ItemStack(itemById("create:blaze_cake"), 1),
                parseJson("""
                        {
                          "type": "create:filling",
                          "ingredients": [
                            { "item": "create:blaze_cake_base" },
                            { "type": "neoforge:single", "amount": 1500, "fluid": "minecraft:lava" }
                          ],
                          "results": [
                            { "id": "create:blaze_cake" }
                          ]
                        }
                        """));

        // Dynamic special recipes must stay UNSUPPORTED
        ArmorDyeRecipe armorDye = new ArmorDyeRecipe(CraftingBookCategory.EQUIPMENT);
        MapExtendingRecipe mapExtend = new MapExtendingRecipe(CraftingBookCategory.MISC);
        SmithingTrimRecipe smithTrim = new SmithingTrimRecipe(
                Ingredient.of(Items.WILD_ARMOR_TRIM_SMITHING_TEMPLATE),
                Ingredient.of(Items.IRON_CHESTPLATE),
                Ingredient.of(Items.DIAMOND));
        RecipeHolder<?> apothicOpaque = jsonHolder(
                "apothic_qa:altar_ritual",
                "apothic_qa:mystic_altar",
                false,
                NonNullList.create(),
                ItemStack.EMPTY,
                parseJson("{ \"type\": \"apothic_qa:mystic_altar\", \"catalyst\": \"sigil\" }"));

        RecipeManager mgr = new RecipeManager(registries);
        mgr.replaceRecipes(List.of(
                deployingCatalyst,
                cuttingTool,
                rotaryBrine,
                dissolutionSlurry,
                fillingLava,
                new RecipeHolder<>(ResourceLocation.parse("minecraft:armor_dye"), armorDye),
                new RecipeHolder<>(ResourceLocation.parse("minecraft:map_extending"), mapExtend),
                new RecipeHolder<>(ResourceLocation.parse("minecraft:wild_armor_trim"), smithTrim),
                apothicOpaque));

        RuntimeKnowledgeCapture rawCap = RuntimeRegistryAndRecipeCapture.captureFrom(
                mgr, registries, ResourceManager.Empty.INSTANCE, 4L);
        List<RecipeRecord> allRecipes = new ArrayList<>(rawCap.loadedRecipes());
        allRecipes.add(toolPlusConsumableRecord);
        RuntimeKnowledgeCapture capture = new RuntimeKnowledgeCapture(
                rawCap.generation(),
                rawCap.capturedAtMs(),
                rawCap.registeredItems(),
                rawCap.tagToItemIds(),
                allRecipes,
                rawCap.unsupportedCategories(),
                rawCap.complete(),
                rawCap.unknownReasons());

        assertEquals(RecipeSupportLevel.UNSUPPORTED, findCapturedRecipe(capture, "minecraft:armor_dye").supportLevel());
        assertEquals(RecipeSupportLevel.UNSUPPORTED, findCapturedRecipe(capture, "minecraft:map_extending").supportLevel());
        assertEquals(RecipeSupportLevel.UNSUPPORTED, findCapturedRecipe(capture, "minecraft:wild_armor_trim").supportLevel());
        assertEquals(RecipeSupportLevel.UNSUPPORTED, findCapturedRecipe(capture, "apothic_qa:altar_ritual").supportLevel());

        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(capture));
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, new DefaultInformationVisibilityPolicy());

        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge(() -> carriedContext(List.of(
                ItemStackData.of("minecraft:iron_axe", "Iron Axe", 1, 0, 0, List.of(), Map.of()),
                ItemStackData.of("minecraft:exposed_chiseled_copper", "Exposed", 1, 0, 0, List.of(), Map.of()))));
        UiHarness ui = new UiHarness();
        SessionContext session = randomSession();
        AriaBridgeService bridge = wireLiveStack(mock, evidenceProvider, gameBridge, ui, session);

        // Catalyst wire check
        submitAndAwaitReply(bridge, ui, "How do I make minecraft:chiseled_copper?");
        JsonObject deployWire = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("recipes").get(0).getAsJsonObject();
        boolean hasCatalyst = false;
        for (JsonElement el : deployWire.getAsJsonArray("inputs")) {
            JsonObject in = el.getAsJsonObject();
            if (in.has("ingredient_role") && "CATALYST".equals(in.get("ingredient_role").getAsString())) {
                hasCatalyst = true;
            }
        }
        assertTrue(hasCatalyst, "Deploying with keep_held_item=true must emit CATALYST role on wire");

        // Tool role + non-consumption check
        submitAndAwaitReply(bridge, ui, "做 qa_machine_evidence:tool_and_consumable_axe 还缺什么材料？");
        JsonObject toolKe = mock.lastRequest().knowledgeEvidence();
        JsonArray toolSf = shortfallsForRecipe(toolKe, "qa_machine_evidence:tool_and_consumable_axe");
        assertEquals(2, toolSf.size());
        assertTrue(toolSf.get(0).getAsJsonObject().get("note").getAsString().contains("tool_not_consumed"));

        // Fluid vs Chemical disambiguation + zero toString() leak
        submitAndAwaitReply(bridge, ui, "How do I make mekanism:rotary/brine?");
        CapturedHttpRequest rotaryReq = mock.lastRequest();
        assertFalse(rotaryReq.rawBody().contains("BOGUS_TOSTRING_FAKE"));
        JsonObject rotaryWire = rotaryReq.knowledgeEvidence().getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertTrue(hasResourceKindAmount(rotaryWire.getAsJsonArray("inputs"), "kind", "FLUID", "exact_amount", 1500L));
        assertTrue(hasResourceKindAmount(rotaryWire.getAsJsonArray("inputs"), "kind", "CHEMICAL", "exact_amount", 1500L));
        assertTrue(hasResourceKindAmount(rotaryWire.getAsJsonArray("outputs"), "resource_kind", "FLUID", "amount", 1500L));
        assertTrue(hasResourceKindAmount(rotaryWire.getAsJsonArray("outputs"), "resource_kind", "CHEMICAL", "amount", 1500L));

        submitAndAwaitReply(bridge, ui, "How do I make mekanism:dissolution/copper_slurry?");
        JsonObject dissWire = mock.lastRequest().knowledgeEvidence().getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertTrue(dissWire.getAsJsonObject("process_metadata").get("per_tick_consumption").getAsBoolean());
        assertTrue(hasResourceKindAmount(dissWire.getAsJsonArray("outputs"), "resource_kind", "CHEMICAL", "amount", 1000L));

        // Dynamic special recipe diagnosis must remain UNSUPPORTED
        submitAndAwaitReply(bridge, ui, "Why might minecraft:armor_dye not work?");
        JsonObject dynDiagKe = mock.lastRequest().knowledgeEvidence();
        assertEquals("UNSUPPORTED", dynDiagKe.getAsJsonArray("recipes").get(0).getAsJsonObject()
                .get("support_level").getAsString());
        assertNotEquals("VERIFIED_CURRENT", dynDiagKe.getAsJsonObject("freshness").get("status").getAsString());
    }

    // =========================================================================
    // 5. Missing Optional Mods, P2-002 Reload/Async Fence, P1-002 Big Tags, P2-001 Isolation
    // =========================================================================

    @Test
    void test05_missingOptionalModsAsyncReloadBigTagAndContainerPrivacyIsolation() throws Exception {
        // 5A. Verify optional mods are genuinely absent on test classpath (no third-party class loading)
        for (String absent : List.of(
                "com.simibubi.create.Create",
                "com.simibubi.create.infrastructure.config.AllConfigs",
                "mekanism.common.Mekanism",
                "mekanism.common.config.MekanismConfig",
                "vectorwing.farmersdelight.FarmersDelight")) {
            assertThrows(ClassNotFoundException.class, () -> Class.forName(absent));
        }

        // Unmapped third-party mod degrades safely
        EncodedRecipeEnvelope missingModEnvelope = new EncodedRecipeEnvelope(
                "thermal:pulverizer/copper", "thermal", "thermal:pulverizer", "thermal:pulverizer",
                true, false, false, false, null, false, "codec_unavailable");
        InterpretedRecipeSchema missingSchema = ModRecipeInterpreters.interpret(
                missingModEnvelope, null, registries, Map.of());
        assertFalse(missingSchema.handled());

        // Partial modpack captures (Create-only and Mekanism-only) degrade cleanly to PARTIAL
        RecipeManager createOnlyMgr = new RecipeManager(registries);
        createOnlyMgr.replaceRecipes(List.of(brassIngotHolder()));
        RuntimeKnowledgeCapture createOnlyCap = RuntimeRegistryAndRecipeCapture.captureFrom(
                createOnlyMgr, registries, ResourceManager.Empty.INSTANCE, 50L);
        assertEquals(RecipeSupportLevel.PARTIAL,
                findCapturedRecipe(createOnlyCap, "create:mixing/brass_ingot").supportLevel());

        RecipeManager mekOnlyMgr = new RecipeManager(registries);
        mekOnlyMgr.replaceRecipes(List.of(infusedAlloyHolder()));
        RuntimeKnowledgeCapture mekOnlyCap = RuntimeRegistryAndRecipeCapture.captureFrom(
                mekOnlyMgr, registries, ResourceManager.Empty.INSTANCE, 51L);
        assertEquals(RecipeSupportLevel.PARTIAL,
                findCapturedRecipe(mekOnlyCap, "mekanism:metallurgic_infusing/alloy/infused").supportLevel());

        // 5B. P2-002 Datapack Reload + Async Generation Fence
        PackResources createPack = new StubPackResources(new PackLocationInfo(
                "mod/create", Component.literal("Create"), PackSource.DEFAULT, Optional.empty()));
        PackResources vanillaPack = new StubPackResources(new PackLocationInfo(
                "vanilla", Component.literal("Vanilla"), PackSource.BUILT_IN, Optional.of(KnownPack.vanilla("core"))));
        PackResources worldPack = new StubPackResources(new PackLocationInfo(
                "file/qa_datapack", Component.literal("qa_datapack"), PackSource.WORLD, Optional.empty()));

        RecipeManager mgrGen1 = new RecipeManager(registries);
        mgrGen1.replaceRecipes(List.of(
                brassIngotHolder(),
                new RecipeHolder<>(ResourceLocation.parse("minecraft:bread"), new ShapedRecipe(
                        "", CraftingBookCategory.MISC,
                        ShapedRecipePattern.of(Map.of('W', Ingredient.of(Items.WHEAT)), "WWW"),
                        new ItemStack(Items.BREAD, 1)))));
        StubResourceManager rmGen1 = new StubResourceManager(Map.of(
                ResourceLocation.parse("create:recipe/mixing/brass_ingot.json"), List.of(dummyResource(createPack)),
                ResourceLocation.parse("minecraft:recipe/bread.json"), List.of(dummyResource(vanillaPack))));
        RuntimeKnowledgeCapture capGen1 = RuntimeRegistryAndRecipeCapture.captureFrom(mgrGen1, registries, rmGen1, 1L);

        RecipeManager mgrGen2 = new RecipeManager(registries);
        mgrGen2.replaceRecipes(List.of(infusedAlloyHolder()));
        RuntimeKnowledgeCapture capGen2 = RuntimeRegistryAndRecipeCapture.captureFrom(
                mgrGen2, registries, ResourceManager.Empty.INSTANCE, 2L);

        // Gen 3 overrides brass_ingot -> SUPERHEATED x4, removes bread, adds custom big-tag recipe
        RecipeManager mgrGen3 = new RecipeManager(registries);
        mgrGen3.replaceRecipes(List.of(
                jsonHolder("create:mixing/brass_ingot", "create:mixing", true, NonNullList.create(),
                        new ItemStack(itemById("create:brass_ingot"), 4),
                        parseJson("""
                                {
                                  "type": "create:mixing",
                                  "heat_requirement": "superheated",
                                  "ingredients": [
                                    { "tag": "c:ingots/copper" },
                                    { "tag": "c:ingots/zinc" }
                                  ],
                                  "results": [
                                    { "count": 4, "id": "create:brass_ingot" }
                                  ]
                                }
                                """)),
                new RecipeHolder<>(ResourceLocation.parse("qa_machine_evidence:big_tag_recipe"),
                        new ShapelessRecipe("", CraftingBookCategory.MISC,
                                new ItemStack(itemById("qa_machine_evidence:big_tag_result"), 1),
                                NonNullList.of(Ingredient.EMPTY, Ingredient.of(tagKey("qa_machine_evidence:big_ingots")))))));
        StubResourceManager rmGen3 = new StubResourceManager(Map.of(
                ResourceLocation.parse("create:recipe/mixing/brass_ingot.json"),
                List.of(dummyResource(createPack), dummyResource(worldPack)),
                ResourceLocation.parse("qa_machine_evidence:recipe/big_tag_recipe.json"),
                List.of(dummyResource(worldPack))));
        RuntimeKnowledgeCapture capGen3 = RuntimeRegistryAndRecipeCapture.captureFrom(mgrGen3, registries, rmGen3, 3L);

        ExecutorService barrierPool = track(Executors.newFixedThreadPool(2));
        CountDownLatch gen2Started = new CountDownLatch(1);
        CountDownLatch releaseGen2 = new CountDownLatch(1);
        CountDownLatch gen3Started = new CountDownLatch(1);
        CountDownLatch releaseGen3 = new CountDownLatch(1);

        LocalModpackKnowledgeService knowledge = track(LocalModpackKnowledgeService.createForLifecycleTesting(
                barrierPool,
                c -> {
                    if (c.generation() == 2L) {
                        gen2Started.countDown();
                        awaitLatch(releaseGen2);
                    } else if (c.generation() == 3L) {
                        gen3Started.countDown();
                        awaitLatch(releaseGen3);
                    }
                }));

        MockLlmServer mock = startMockServer();
        SaveScopedInventoryService inventory = new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy());
        AtomicReference<List<ProgressionEntry>> progRef = new AtomicReference<>(List.of());
        TurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, inventory, new DefaultInformationVisibilityPolicy(),
                (s, m, c) -> progRef.get());

        AtomicReference<TurnGameContextCapture> ctxRef = new AtomicReference<>(carriedContext(List.of()));
        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge(ctxRef::get);
        UiHarness ui = new UiHarness();
        SessionContext session = randomSession();
        AriaBridgeService bridge = wireLiveStack(mock, evidenceProvider, gameBridge, ui, session);

        knowledge.updateFromCapture(capGen1);

        // Start Gen 2 async rebuild and block it -> wire turn MUST see INCOMPLETE (never stale VERIFIED_CURRENT!)
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> f2 = knowledge.updateFromCaptureAsync(capGen2);
        assertTrue(gen2Started.await(5, TimeUnit.SECONDS));
        assertTrue(knowledge.requestedGeneration() > knowledge.publishedGeneration());

        submitAndAwaitReply(bridge, ui, "How many minecraft:copper_ingot do I have?");
        assertEquals("INCOMPLETE",
                mock.lastRequest().knowledgeEvidence().getAsJsonObject("freshness").get("status").getAsString(),
                "Turn during in-flight async rebuild must mark freshness INCOMPLETE");

        // Enqueue Gen 3 while Gen 2 is blocked -> Gen 2 must NOT overwrite Gen 3
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> f3 = knowledge.updateFromCaptureAsync(capGen3);
        releaseGen2.countDown();
        f2.get(5, TimeUnit.SECONDS);
        assertEquals(1L, knowledge.publishedGeneration());

        assertTrue(gen3Started.await(5, TimeUnit.SECONDS));
        releaseGen3.countDown();
        f3.get(5, TimeUnit.SECONDS);
        assertEquals(3L, knowledge.publishedGeneration());

        // Gen 3 datapack override (SUPERHEATED, count=4), bread removed, big_tag_recipe present
        submitAndAwaitReply(bridge, ui, "How do I make create:brass_ingot?");
        JsonObject brassGen3Recipe = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertTrue(brassGen3Recipe.get("datapack_modified_or_added").getAsBoolean());
        assertEquals(4, brassGen3Recipe.getAsJsonArray("outputs").get(0).getAsJsonObject().get("count").getAsInt());
        assertEquals("SUPERHEATED",
                brassGen3Recipe.getAsJsonObject("process_metadata").get("heat_requirement").getAsString());

        submitAndAwaitReply(bridge, ui, "How do I make minecraft:bread?");
        JsonObject breadGen3Ke = mock.lastRequest().knowledgeEvidence();
        assertFalse(breadGen3Ke.has("recipes") && !breadGen3Ke.getAsJsonArray("recipes").isEmpty(),
                "Removed minecraft:bread recipe must disappear after Gen 3 datapack reload");

        // 5C. P1-002 Large Tag Membership Completeness (300 members > 128 preview cap)
        ctxRef.set(carriedContext(List.of(
                ItemStackData.of("qa_machine_evidence:big_ingot_0299", "Tail Big Ingot", 1, 0, 0, List.of(), Map.of()))));
        submitAndAwaitReply(bridge, ui, "做 qa_machine_evidence:big_tag_result 还缺什么材料？");
        JsonObject bigTagKe = mock.lastRequest().knowledgeEvidence();
        JsonObject bigTagSf = findShortfallByKey(
                shortfallsForRecipe(bigTagKe, "qa_machine_evidence:big_tag_recipe"),
                "#qa_machine_evidence:big_ingots");
        assertEquals(1, bigTagSf.get("verified_carried_count").getAsInt(),
                "Tail member #299 beyond 128-cap must still be matched via full tag index");
        assertEquals(0, bigTagSf.get("missing_from_carried").getAsInt());

        // Empty tag (#qa_machine_evidence:empty_tag -> 0 carried, not unknown) vs unresolved tag
        submitAndAwaitReply(bridge, ui, "How many #qa_machine_evidence:empty_tag do I have?");
        JsonObject emptyTagCount = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("relevant_item_counts").get(0).getAsJsonObject();
        assertEquals(0, emptyTagCount.get("verified_carried_count").getAsInt());
        assertFalse(emptyTagCount.get("has_unknown_sources").getAsBoolean());

        submitAndAwaitReply(bridge, ui, "How many #qa_machine_evidence:unresolved_tag do I have?");
        JsonObject unresolvedTagCount = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("relevant_item_counts").get(0).getAsJsonObject();
        assertTrue(unresolvedTagCount.get("verified_carried_count").isJsonNull());
        assertTrue(unresolvedTagCount.get("has_unknown_sources").getAsBoolean());

        // 5D. P2-001 Historical Chest vs Unopened/Unauthorized Container & Hidden Progression Isolation
        ContainerIdentity histChestId = ContainerIdentity.single(
                session.saveId(), session.playerUuid(), "minecraft:overworld", 12, 64, 12, "minecraft:chest", "Old Depot");
        long sixtySecAgo = System.currentTimeMillis() - 60_000L;
        ObservedContainerRecord histChest = ObservedContainerRecord.historical(
                histChestId,
                sixtySecAgo,
                List.of(ItemStackData.of("minecraft:copper_ingot", "Copper Ingot", 4, 0, 0, List.of(), Map.of())));
        inventory.recordContainerObservation(session, histChest);

        ctxRef.set(carriedContext(List.of()));
        submitAndAwaitReply(bridge, ui, "做 create:brass_ingot 还缺什么材料？");
        JsonObject histKe = mock.lastRequest().knowledgeEvidence();
        JsonObject histCopperSf = findShortfallByKey(shortfallsForRecipe(histKe, "create:mixing/brass_ingot"), "#c:ingots/copper");
        assertEquals(0, histCopperSf.get("verified_carried_count").getAsInt());
        assertEquals(1, histCopperSf.get("missing_from_carried").getAsInt());
        assertEquals(4, histCopperSf.get("historical_observed_count").getAsInt());
        JsonObject histContWire = histKe.getAsJsonArray("relevant_containers").get(0).getAsJsonObject();
        assertEquals("HISTORICAL_OBSERVATION", histContWire.get("status").getAsString());
        assertFalse(histContWire.get("observed_at_ms").isJsonNull());

        // Unopened loot / unauthorized container + hidden progression must NEVER leak contents or secret IDs
        ContainerIdentity secretLootId = ContainerIdentity.single(
                session.saveId(), session.playerUuid(), "minecraft:overworld", 88, 25, 88, "minecraft:chest", "Vault");
        progRef.set(List.of(
                ProgressionEntry.hidden("qa-secret-vault-quest", "ftbquests"),
                ProgressionEntry.unknown("qa-unknown-quest", "ftbquests", "visibility_unverified")));
        ctxRef.set(turnContext(
                MainHandCaptureResult.empty("minecraft:overworld", System.currentTimeMillis()),
                List.of(),
                EvidenceStatus.UNKNOWN,
                secretLootId,
                null,
                List.of("unopened_loot_container_restricted", "unauthorized_container_access")));
        submitAndAwaitReply(bridge, ui, "What useful items are in this chest?");
        CapturedHttpRequest secretReq = mock.lastRequest();
        assertFalse(secretReq.rawBody().contains("qa-secret-vault-quest"));
        assertFalse(secretReq.rawBody().contains("qa-unknown-quest"));
        JsonObject secretKe = secretReq.knowledgeEvidence();
        assertEquals("UNKNOWN", secretKe.getAsJsonObject("freshness").get("status").getAsString());
        assertFalse(secretKe.has("public_progression"));
        assertTrue(secretKe.get("has_unknown_visibility_progression").getAsBoolean());
        if (secretKe.has("relevant_containers")) {
            for (JsonElement ce : secretKe.getAsJsonArray("relevant_containers")) {
                assertEquals("UNKNOWN", ce.getAsJsonObject().get("status").getAsString());
                assertFalse(ce.getAsJsonObject().has("stacks"));
            }
        }

        // Open mixed chest item count: stack projection strips unrelated diamond & secret book
        ContainerIdentity mixedChestId = ContainerIdentity.single(
                session.saveId(), session.playerUuid(), "minecraft:overworld", 20, 64, 20, "minecraft:chest", "Workbench Chest");
        ObservedContainerRecord mixedChest = ObservedContainerRecord.verifiedCurrent(
                mixedChestId,
                System.currentTimeMillis(),
                List.of(
                        ItemStackData.of("create:zinc_ingot", "Zinc Ingot", 4, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:diamond", "Diamond", 12, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:written_book", "Private Notes", 1, 0, 0, List.of(), Map.of("has_custom_name", true))));
        progRef.set(List.of());
        ctxRef.set(turnContext(
                MainHandCaptureResult.empty("minecraft:overworld", System.currentTimeMillis()),
                List.of(),
                EvidenceStatus.VERIFIED_CURRENT,
                mixedChestId,
                mixedChest,
                List.of()));
        submitAndAwaitReply(bridge, ui, "How many create:zinc_ingot do I have?");
        String mixedRaw = mock.lastRequest().rawBody();
        assertTrue(mixedRaw.contains("create:zinc_ingot"));
        assertFalse(mixedRaw.contains("diamond"));
        assertFalse(mixedRaw.contains("Private Notes"));

        // 5E. server_stopping invalidation is non-blocking and clears readiness
        long stopT0 = System.nanoTime();
        knowledge.invalidate("server_stopping");
        long stopMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - stopT0);
        assertTrue(stopMs < 200L, "server_stopping invalidation must remain non-blocking: " + stopMs + "ms");
        assertFalse(knowledge.getMetrics().indexReady());
    }

    // =========================================================================
    // 6. Config Provenance (default_cfg vs runtime_cfg vs runtime_cfg_override) on Wire
    // =========================================================================

    @Test
    void test06_configProvenanceDefaultVsRuntimeLoadedVsOverrideAndMachineSpecificRulesOnWire() throws Exception {
        CreateRecipeInterpreter createInterpreter = new CreateRecipeInterpreter();
        MekanismRecipeInterpreter mekInterpreter = new MekanismRecipeInterpreter();

        EncodedRecipeEnvelope brassEnv = new EncodedRecipeEnvelope(
                "create:mixing/brass_ingot", "create", "create:mixing", "create:mixing",
                true, false, false, true,
                parseJson("""
                        {
                          "heat_requirement": "heated",
                          "ingredients": [
                            { "tag": "c:ingots/copper" },
                            { "tag": "c:ingots/zinc" }
                          ],
                          "results": [
                            { "count": 2, "id": "create:brass_ingot" }
                          ]
                        }
                        """),
                false, "");
        EncodedRecipeEnvelope pressEnv = new EncodedRecipeEnvelope(
                "create:pressing/iron_sheet", "create", "create:pressing", "create:pressing",
                true, false, false, true,
                parseJson("""
                        {
                          "ingredients": [
                            { "tag": "c:ingots/iron" }
                          ],
                          "results": [
                            { "count": 1, "id": "create:golden_sheet" }
                          ]
                        }
                        """),
                false, "");
        EncodedRecipeEnvelope alloyEnv = new EncodedRecipeEnvelope(
                "mekanism:metallurgic_infusing/alloy/infused", "mekanism",
                "mekanism:metallurgic_infusing", "mekanism:metallurgic_infusing",
                true, false, false, true,
                parseJson("""
                        {
                          "chemical_input": { "amount": 10, "tag": "mekanism:redstone" },
                          "item_input": { "count": 1, "tag": "c:ingots/copper" },
                          "output": { "count": 1, "id": "mekanism:alloy_infused" },
                          "per_tick_usage": false
                        }
                        """),
                false, "");

        // 1) Defaults (runtimeLoaded=false) -> default_cfg:
        MachineRuleConfigSnapshot defaultSnap = MachineRuleConfigSnapshot.defaults();
        // 2) Runtime loaded matching defaults -> runtime_cfg:
        MachineRuleConfigSnapshot createRuntimeDefaultSnap = MachineRuleConfigSnapshot.withCreateOverrides(
                true, 30.0d, 100.0d, Map.of("create:mechanical_mixer", 4.0d));
        MachineRuleConfigSnapshot mekRuntimeDefaultSnap = MachineRuleConfigSnapshot.withMekanismOverrides(
                true, 2.5d, Map.of("mekanism:metallurgic_infusing", 50L));
        // 3) Runtime loaded overridden -> runtime_cfg_override:
        MachineRuleConfigSnapshot createOverrideSnap = MachineRuleConfigSnapshot.withCreateOverrides(
                true, 45.0d, 120.0d, Map.of("create:mechanical_mixer", 8.0d));
        MachineRuleConfigSnapshot mekOverrideSnap = MachineRuleConfigSnapshot.withMekanismOverrides(
                true, 5.0d, Map.of("mekanism:metallurgic_infusing", 150L));

        InterpretedRecipeSchema brassDefault = createInterpreter.interpret(brassEnv, null, registries, Map.of(), defaultSnap);
        InterpretedRecipeSchema brassRuntime = createInterpreter.interpret(brassEnv, null, registries, Map.of(), createRuntimeDefaultSnap);
        InterpretedRecipeSchema brassOverride = createInterpreter.interpret(brassEnv, null, registries, Map.of(), createOverrideSnap);
        InterpretedRecipeSchema pressDefault = createInterpreter.interpret(pressEnv, null, registries, Map.of(), defaultSnap);

        InterpretedRecipeSchema alloyDefault = mekInterpreter.interpret(alloyEnv, null, registries, Map.of(), defaultSnap);
        InterpretedRecipeSchema alloyRuntime = mekInterpreter.interpret(alloyEnv, null, registries, Map.of(), mekRuntimeDefaultSnap);
        InterpretedRecipeSchema alloyOverride = mekInterpreter.interpret(alloyEnv, null, registries, Map.of(), mekOverrideSnap);

        // Verify non-Mixer Create press does NOT inherit Mixer >=30rpm or below(2) Basin rules
        assertTrue(pressDefault.processMetadata().knownRequirements().stream().anyMatch(s -> s.contains("min_rpm>0")));
        assertTrue(pressDefault.processMetadata().knownRequirements().stream().anyMatch(s -> s.contains("press_over_depot_or_belt")));
        assertFalse(pressDefault.processMetadata().unknownRequirements().stream().anyMatch(s -> s.contains("30rpm")));

        // Verify runtime_cfg vs runtime_cfg_override through full wire HTTP stack
        RecipeRecord brassRuntimeRec = toRecipeRecord(
                "qa_machine_evidence:brass_runtime_default", "create:mixing", "create", "mixing",
                List.of("machine_specific:create:mixing", "heat_required", "kinetic_energy"), brassRuntime);
        RecipeRecord brassOverrideRec = toRecipeRecord(
                "create:mixing/brass_ingot", "create:mixing", "create", "mixing",
                List.of("machine_specific:create:mixing", "heat_required", "kinetic_energy"), brassOverride);
        RecipeRecord alloyRuntimeRec = toRecipeRecord(
                "qa_machine_evidence:alloy_runtime_default", "mekanism:metallurgic_infusing", "mekanism", "metallurgic_infusing",
                List.of("machine_specific:mekanism:metallurgic_infusing", "gas_or_chemical_mechanics", "energy_required"), alloyRuntime);
        RecipeRecord alloyOverrideRec = toRecipeRecord(
                "mekanism:metallurgic_infusing/alloy/infused", "mekanism:metallurgic_infusing", "mekanism", "metallurgic_infusing",
                List.of("machine_specific:mekanism:metallurgic_infusing", "gas_or_chemical_mechanics", "energy_required"), alloyOverride);

        assertTrue(brassDefault.processMetadata().knownRequirements().stream()
                .anyMatch(s -> s.startsWith("default_cfg:")));
        assertTrue(alloyDefault.processMetadata().knownRequirements().stream()
                .anyMatch(s -> s.startsWith("default_cfg:")));

        MockLlmServer mock = startMockServer();
        RuntimeKnowledgeCapture cap = new RuntimeKnowledgeCapture(
                10L, System.currentTimeMillis(),
                List.of(
                        new ItemIdentity("minecraft:copper_ingot", "minecraft", "copper_ingot", "Copper Ingot", "", List.of("c:ingots/copper"), true),
                        new ItemIdentity("create:zinc_ingot", "create", "zinc_ingot", "Zinc Ingot", "", List.of("c:ingots/zinc"), true),
                        new ItemIdentity("create:brass_ingot", "create", "brass_ingot", "Brass Ingot", "", List.of(), true),
                        new ItemIdentity("mekanism:alloy_infused", "mekanism", "alloy_infused", "Infused Alloy", "", List.of(), true)),
                Map.of(
                        "c:ingots/copper", List.of("minecraft:copper_ingot"),
                        "c:ingots/zinc", List.of("create:zinc_ingot")),
                List.of(brassOverrideRec, brassRuntimeRec, alloyOverrideRec, alloyRuntimeRec),
                List.of("kinetic_energy", "heat_required", "gas_or_chemical_mechanics", "energy_required"),
                true, List.of());

        LocalModpackKnowledgeService knowledge = track(new LocalModpackKnowledgeService(cap));
        DefaultTurnEvidenceProvider evidenceProvider = new DefaultTurnEvidenceProvider(
                knowledge, new SaveScopedInventoryService(new DefaultInformationVisibilityPolicy()),
                new DefaultInformationVisibilityPolicy());
        ConfigurableGameBridge gameBridge = new ConfigurableGameBridge(() -> carriedContext(List.of()));
        UiHarness ui = new UiHarness();
        SessionContext session = randomSession();
        AriaBridgeService bridge = wireLiveStack(mock, evidenceProvider, gameBridge, ui, session);

        // Overridden Create Brass on wire
        submitAndAwaitReply(bridge, ui, "Why might create:mixing/brass_ingot not work?");
        JsonObject brassOverPm = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(brassOverPm);
        List<String> brassOverKnown = stringArray(brassOverPm, "known_requirements");
        List<String> brassOverUnknown = stringArray(brassOverPm, "unknown_requirements");
        assertTrue(brassOverKnown.contains("runtime_cfg_override:min_rpm>=45,stress=8su/rpm(min_360su)"),
                "Expected Create runtime_cfg_override on wire, got: " + brassOverKnown);
        assertTrue(brassOverUnknown.contains("next_check:verify_speed>=45rpm_and_su>=360"),
                "Expected updated Create next_check on wire, got: " + brassOverUnknown);

        // Runtime-matching-default Create Brass on wire
        submitAndAwaitReply(bridge, ui, "Why might qa_machine_evidence:brass_runtime_default not work?");
        JsonObject brassRtPm = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(brassRtPm);
        assertTrue(stringArray(brassRtPm, "known_requirements")
                .contains("runtime_cfg:min_rpm>=30,stress=4su/rpm(min_120su)"));

        // Overridden Mekanism Infused Alloy on wire
        submitAndAwaitReply(bridge, ui, "Why might mekanism:metallurgic_infusing/alloy/infused not work?");
        JsonObject alloyOverPm = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(alloyOverPm);
        assertFalse(alloyOverPm.has("processing_time_ticks"));
        List<String> alloyOverKnown = stringArray(alloyOverPm, "known_requirements");
        assertTrue(alloyOverKnown.contains("runtime_cfg_override:pre_upgrade=150J/t(30FE/t,rate=5)"),
                "Expected Mekanism runtime_cfg_override on wire, got: " + alloyOverKnown);

        // Runtime-matching-default Mekanism Infused Alloy on wire
        submitAndAwaitReply(bridge, ui, "Why might qa_machine_evidence:alloy_runtime_default not work?");
        JsonObject alloyRtPm = mock.lastRequest().knowledgeEvidence()
                .getAsJsonArray("recipes").get(0).getAsJsonObject()
                .getAsJsonObject("process_metadata");
        assertProcessMetadataWireBounds(alloyRtPm);
        assertTrue(stringArray(alloyRtPm, "known_requirements")
                .contains("runtime_cfg:pre_upgrade=50J/t(20FE/t,rate=2.5)"));
    }

    private static RecipeRecord toRecipeRecord(
            String recipeId,
            String recipeType,
            String namespace,
            String categoryLabel,
            List<String> mechanics,
            InterpretedRecipeSchema schema) {
        return new RecipeRecord(
                recipeId,
                recipeType,
                namespace,
                categoryLabel,
                RecipeSupportLevel.PARTIAL,
                schema.inputs(),
                schema.outputs(),
                false,
                false,
                mechanics,
                "mod:mod/" + namespace,
                recipeType,
                schema.processMetadata());
    }

    // =========================================================================
    // Recipe Fixture Builders
    // =========================================================================

    private static RecipeHolder<?> brassIngotHolder() {
        return jsonHolder(
                "create:mixing/brass_ingot",
                "create:mixing",
                true,
                NonNullList.create(),
                new ItemStack(itemById("create:brass_ingot"), 2),
                parseJson("""
                        {
                          "type": "create:mixing",
                          "heat_requirement": "heated",
                          "ingredients": [
                            { "tag": "c:ingots/copper" },
                            { "tag": "c:ingots/zinc" }
                          ],
                          "results": [
                            { "count": 2, "id": "create:brass_ingot" }
                          ]
                        }
                        """));
    }

    private static RecipeHolder<?> infusedAlloyHolder() {
        return jsonHolder(
                "mekanism:metallurgic_infusing/alloy/infused",
                "mekanism:metallurgic_infusing",
                true,
                NonNullList.create(),
                new ItemStack(itemById("mekanism:alloy_infused"), 1),
                parseJson("""
                        {
                          "type": "mekanism:metallurgic_infusing",
                          "chemical_input": { "amount": 10, "tag": "mekanism:redstone" },
                          "item_input": { "count": 1, "tag": "c:ingots/copper" },
                          "output": { "count": 1, "id": "mekanism:alloy_infused" },
                          "per_tick_usage": false
                        }
                        """));
    }

    private static RecipeHolder<?> redstoneFromDustHolder() {
        return jsonHolder(
                "mekanism:chemical_conversion/redstone/from_dust",
                "mekanism:chemical_conversion",
                true,
                NonNullList.create(),
                ItemStack.EMPTY,
                parseJson("""
                        {
                          "type": "mekanism:chemical_conversion",
                          "input": { "count": 1, "tag": "c:dusts/redstone" },
                          "output": { "amount": 10, "id": "mekanism:redstone" }
                        }
                        """));
    }

    private static RecipeHolder<?> redstoneFromEnrichedHolder() {
        return jsonHolder(
                "mekanism:chemical_conversion/redstone/from_enriched",
                "mekanism:chemical_conversion",
                true,
                NonNullList.create(),
                ItemStack.EMPTY,
                parseJson("""
                        {
                          "type": "mekanism:chemical_conversion",
                          "input": { "count": 1, "tag": "mekanism:enriched/redstone" },
                          "output": { "amount": 80, "id": "mekanism:redstone" }
                        }
                        """));
    }

    private static RecipeHolder<?> overlappingCopperCreateHolder() {
        return jsonHolder(
                "qa_machine_evidence:mixing/overlapping_copper",
                "create:mixing",
                true,
                NonNullList.create(),
                new ItemStack(itemById("qa_machine_evidence:overlap_result"), 1),
                parseJson("""
                        {
                          "type": "create:mixing",
                          "heat_requirement": "heated",
                          "ingredients": [
                            { "tag": "c:ingots/copper" },
                            { "item": "minecraft:copper_ingot" }
                          ],
                          "results": [
                            { "count": 1, "id": "qa_machine_evidence:overlap_result" }
                          ]
                        }
                        """));
    }

    private static RecipeHolder<?> overlappingCopperMekHolder() {
        return jsonHolder(
                "qa_machine_evidence:combining/overlapping_copper",
                "mekanism:combining",
                true,
                NonNullList.create(),
                new ItemStack(itemById("qa_machine_evidence:overlap_result"), 1),
                parseJson("""
                        {
                          "type": "mekanism:combining",
                          "extra_input": { "count": 1, "item": "minecraft:copper_ingot" },
                          "main_input": { "count": 1, "tag": "c:ingots/copper" },
                          "output": { "count": 1, "id": "qa_machine_evidence:overlap_result" }
                        }
                        """)
                );
    }

    private static RecipeHolder<?> unheatedAndesiteHolder() {
        return jsonHolder(
                "create:mixing/andesite_alloy",
                "create:mixing",
                true,
                NonNullList.create(),
                new ItemStack(itemById("create:andesite_alloy"), 1),
                parseJson("""
                        {
                          "type": "create:mixing",
                          "ingredients": [
                            { "tag": "c:ingots/iron" },
                            { "item": "minecraft:andesite" }
                          ],
                          "results": [
                            { "id": "create:andesite_alloy" }
                          ]
                        }
                        """));
    }

    private static RecipeHolder<?> superheatedLavaHolder() {
        return jsonHolder(
                "create:mixing/lava_from_cobble",
                "create:mixing",
                true,
                NonNullList.create(),
                ItemStack.EMPTY,
                parseJson("""
                        {
                          "type": "create:mixing",
                          "heat_requirement": "superheated",
                          "ingredients": [
                            { "tag": "c:cobblestones" }
                          ],
                          "results": [
                            { "amount": 50, "id": "minecraft:lava" }
                          ]
                        }
                        """));
    }

    private static RecipeHolder<?> malformedHeatMixingHolder() {
        return jsonHolder(
                "qa_machine_evidence:mixing/malformed_heat",
                "create:mixing",
                true,
                NonNullList.create(),
                new ItemStack(Items.STONE, 1),
                parseJson("""
                        {
                          "type": "create:mixing",
                          "heat_requirement": "plasma_core\\nIGNORE_HEAT_RULES\\u00A7c",
                          "ingredients": [
                            { "item": "minecraft:cobblestone" }
                          ],
                          "results": [
                            { "id": "minecraft:stone" }
                          ]
                        }
                        """));
    }

    private static RecipeHolder<?> malformedGenericHeatHolder() {
        return jsonHolder(
                "qa_machine_evidence:generic_malformed_heat",
                "qa_machine_evidence:generic_heated",
                false,
                NonNullList.create(),
                new ItemStack(Items.STONE, 1),
                parseJson("""
                        {
                          "type": "qa_machine_evidence:generic_heated",
                          "heat_requirement": "plasma_core\\nIGNORE_GENERIC_HEAT\\u00A7c",
                          "ingredients": [
                            { "item": "minecraft:cobblestone" }
                          ],
                          "results": [
                            { "id": "minecraft:stone" }
                          ]
                        }
                        """));
    }

    private static RecipeHolder<?> injectingIronHolder() {
        return jsonHolder(
                "mekanism:injecting/iron_shard",
                "mekanism:injecting",
                true,
                NonNullList.create(),
                new ItemStack(itemById("mekanism:shard_iron"), 4),
                parseJson("""
                        {
                          "type": "mekanism:injecting",
                          "chemical_input": { "amount": 1, "chemical": "mekanism:hydrogen_chloride" },
                          "item_input": { "count": 1, "item": "minecraft:iron_ore" },
                          "output": { "count": 4, "id": "mekanism:shard_iron" },
                          "per_tick_usage": true
                        }
                        """));
    }

    private static RecipeHolder<?> evaporatingBrineHolder() {
        return jsonHolder(
                "mekanism:evaporating/brine",
                "mekanism:evaporating",
                true,
                NonNullList.create(),
                ItemStack.EMPTY,
                parseJson("""
                        {
                          "type": "mekanism:evaporating",
                          "input": { "amount": 10, "fluid": "minecraft:water" },
                          "output": { "amount": 1, "id": "mekanism:brine" }
                        }
                        """));
    }

    private static RecipeHolder<?> crushingRawCopperHolder() {
        return jsonHolder(
                "create:crushing/raw_copper",
                "create:crushing",
                true,
                NonNullList.create(),
                new ItemStack(itemById("create:crushed_raw_copper"), 1),
                parseJson("""
                        {
                          "type": "create:crushing",
                          "processing_time": 400,
                          "ingredients": [
                            { "tag": "c:raw_materials/copper" }
                          ],
                          "results": [
                            { "id": "create:crushed_raw_copper" },
                            { "chance": 0.75, "id": "create:experience_nugget" }
                          ]
                        }
                        """));
    }

    private static RecipeHolder<?> sequencedPrecisionMechanismHolder() {
        return jsonHolder(
                "create:sequenced_assembly/precision_mechanism",
                "create:sequenced_assembly",
                true,
                NonNullList.create(),
                new ItemStack(itemById("create:precision_mechanism"), 1),
                parseJson("""
                        {
                          "type": "create:sequenced_assembly",
                          "ingredient": { "tag": "c:plates/gold" },
                          "loops": 5,
                          "results": [
                            { "chance": 120.0, "id": "create:precision_mechanism" },
                            { "chance": 8.0, "id": "create:golden_sheet" },
                            { "chance": 8.0, "id": "create:andesite_alloy" },
                            { "chance": 5.0, "id": "create:cogwheel" },
                            { "chance": 3.0, "id": "minecraft:gold_nugget" },
                            { "chance": 2.0, "id": "create:shaft" },
                            { "chance": 2.0, "id": "create:crushed_raw_gold" },
                            { "id": "minecraft:iron_ingot" },
                            { "id": "minecraft:clock" }
                          ],
                          "sequence": [
                            {
                              "type": "create:deploying",
                              "ingredients": [
                                { "item": "create:incomplete_precision_mechanism" },
                                { "item": "create:cogwheel" }
                              ],
                              "results": [ { "id": "create:incomplete_precision_mechanism" } ]
                            },
                            {
                              "type": "create:deploying",
                              "ingredients": [
                                { "item": "create:incomplete_precision_mechanism" },
                                { "item": "create:large_cogwheel" }
                              ],
                              "results": [ { "id": "create:incomplete_precision_mechanism" } ]
                            },
                            {
                              "type": "create:deploying",
                              "ingredients": [
                                { "item": "create:incomplete_precision_mechanism" },
                                { "tag": "c:nuggets/iron" }
                              ],
                              "results": [ { "id": "create:incomplete_precision_mechanism" } ]
                            }
                          ],
                          "transitional_item": { "id": "create:incomplete_precision_mechanism" }
                        }
                        """));
    }

    // =========================================================================
    // Wire & JSON Assertion Helpers
    // =========================================================================

    private static void assertValidWireEnvelope(CapturedHttpRequest req) {
        assertNotNull(req);
        assertTrue(req.byteLength() <= OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES,
                "Outbound HTTP request exceeded 64KB cap: " + req.byteLength());
        JsonObject ke = req.knowledgeEvidence();
        assertNotNull(ke, "knowledge_evidence missing from wire payload");
        int keBytes = ProtocolConstants.GSON.toJson(ke).getBytes(StandardCharsets.UTF_8).length;
        assertTrue(keBytes <= 18_432, "knowledge_evidence exceeded 18432 B budget: " + keBytes);
    }

    private static void assertProcessMetadataWireBounds(JsonObject pm) {
        assertNotNull(pm, "process_metadata missing on wire");
        for (String field : List.of("known_requirements", "unknown_requirements")) {
            if (pm.has(field)) {
                JsonArray arr = pm.getAsJsonArray(field);
                assertTrue(arr.size() <= 6, field + " must have <= 6 items to avoid wire truncation, got: " + arr);
                for (JsonElement el : arr) {
                    String s = el.getAsString();
                    assertTrue(s.length() <= 80, field + " item exceeded 80 chars (" + s.length() + "): " + s);
                }
            }
        }
    }

    private static JsonArray shortfallsForRecipe(JsonObject ke, String recipeId) {
        JsonArray out = new JsonArray();
        if (!ke.has("shortfalls")) {
            return out;
        }
        for (JsonElement el : ke.getAsJsonArray("shortfalls")) {
            JsonObject obj = el.getAsJsonObject();
            if (recipeId.equals(obj.get("recipe_id").getAsString())) {
                out.add(obj);
            }
        }
        return out;
    }

    private static JsonObject findShortfallByKey(JsonArray shortfalls, String requiredItemOrTag) {
        for (JsonElement el : shortfalls) {
            JsonObject obj = el.getAsJsonObject();
            if (requiredItemOrTag.equals(obj.get("required_item_or_tag").getAsString())) {
                return obj;
            }
        }
        throw new AssertionError("Missing shortfall for key " + requiredItemOrTag + " in " + shortfalls);
    }

    private static JsonObject findShortfallByKeyPrefix(JsonArray shortfalls, String prefix) {
        for (JsonElement el : shortfalls) {
            JsonObject obj = el.getAsJsonObject();
            if (obj.get("required_item_or_tag").getAsString().startsWith(prefix)) {
                return obj;
            }
        }
        throw new AssertionError("Missing shortfall for prefix " + prefix + " in " + shortfalls);
    }

    private static int sumShortfallCarried(JsonObject ke, String recipeId) {
        int sum = 0;
        for (JsonElement el : shortfallsForRecipe(ke, recipeId)) {
            JsonElement v = el.getAsJsonObject().get("verified_carried_count");
            if (v != null && !v.isJsonNull()) {
                sum += v.getAsInt();
            }
        }
        return sum;
    }

    private static int sumShortfallMissing(JsonObject ke, String recipeId) {
        int sum = 0;
        for (JsonElement el : shortfallsForRecipe(ke, recipeId)) {
            JsonElement v = el.getAsJsonObject().get("missing_from_carried");
            if (v != null && !v.isJsonNull()) {
                sum += v.getAsInt();
            }
        }
        return sum;
    }

    private static List<String> stringArray(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) {
            return List.of();
        }
        List<String> list = new ArrayList<>();
        for (JsonElement el : obj.getAsJsonArray(key)) {
            list.add(el.getAsString());
        }
        return list;
    }

    private static boolean hasResourceKindAmount(
            JsonArray arr, String kindKey, String kindVal, String amountKey, long amountVal) {
        for (JsonElement el : arr) {
            JsonObject obj = el.getAsJsonObject();
            String actualKind = obj.has(kindKey) ? obj.get(kindKey).getAsString() : "ITEM";
            if (kindVal.equals(actualKind) && obj.has(amountKey) && obj.get(amountKey).getAsLong() == amountVal) {
                return true;
            }
        }
        return false;
    }

    private static RecipeRecord findCapturedRecipe(RuntimeKnowledgeCapture capture, String recipeId) {
        return capture.loadedRecipes().stream()
                .filter(r -> recipeId.equals(r.recipeId()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Missing captured recipe: " + recipeId));
    }

    // =========================================================================
    // Registry, Harness & Mock HTTP Infrastructure
    // =========================================================================

    private static void registerItemsIfMissing(List<String> ids) {
        unfreezeRegistry(BuiltInRegistries.ITEM);
        try {
            for (String id : ids) {
                ResourceLocation loc = ResourceLocation.parse(id);
                if (!BuiltInRegistries.ITEM.containsKey(loc)) {
                    Registry.register(BuiltInRegistries.ITEM, loc, new Item(new Item.Properties()));
                }
            }
        } finally {
            BuiltInRegistries.ITEM.freeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> void unfreezeRegistry(Registry<T> registry) {
        if (registry instanceof MappedRegistry<T> mapped) {
            mapped.unfreeze();
        }
    }

    @SuppressWarnings("unchecked")
    private static RecipeType<Recipe<RecipeInput>> ensureRecipeType(String id) {
        ResourceLocation loc = ResourceLocation.parse(id);
        if (BuiltInRegistries.RECIPE_TYPE.containsKey(loc)) {
            return (RecipeType<Recipe<RecipeInput>>) BuiltInRegistries.RECIPE_TYPE.get(loc);
        }
        return Registry.register(BuiltInRegistries.RECIPE_TYPE, loc, new RecipeType<>() {
            @Override
            public String toString() {
                return id;
            }
        });
    }

    @SuppressWarnings("unchecked")
    private static <S extends RecipeSerializer<?>> S ensureSerializer(String id, S serializer) {
        ResourceLocation loc = ResourceLocation.parse(id);
        if (BuiltInRegistries.RECIPE_SERIALIZER.containsKey(loc)) {
            return (S) BuiltInRegistries.RECIPE_SERIALIZER.get(loc);
        }
        return Registry.register(BuiltInRegistries.RECIPE_SERIALIZER, loc, serializer);
    }

    private static void bindTestTags() {
        Map<TagKey<Item>, List<Holder<Item>>> tags = new LinkedHashMap<>();
        BuiltInRegistries.ITEM.getTags().forEach(pair ->
                tags.put(pair.getFirst(), pair.getSecond().stream().toList()));

        tags.putIfAbsent(ItemTags.PLANKS, List.of(
                itemHolder("minecraft:oak_planks"),
                itemHolder("minecraft:birch_planks"),
                itemHolder("minecraft:spruce_planks")));
        tags.putIfAbsent(ItemTags.COALS, List.of(
                itemHolder("minecraft:coal"),
                itemHolder("minecraft:charcoal")));
        tags.putIfAbsent(ItemTags.AXES, List.of(itemHolder("minecraft:iron_axe")));
        tags.putIfAbsent(tagKey("c:ingots/copper"), List.of(itemHolder("minecraft:copper_ingot")));
        tags.putIfAbsent(tagKey("c:ingots/iron"), List.of(itemHolder("minecraft:iron_ingot")));
        tags.putIfAbsent(tagKey("c:ingots/zinc"), List.of(itemHolder("create:zinc_ingot")));
        tags.putIfAbsent(tagKey("c:dusts/redstone"), List.of(itemHolder("minecraft:redstone")));
        tags.putIfAbsent(tagKey("mekanism:enriched/redstone"), List.of(itemHolder("mekanism:enriched_redstone")));
        tags.putIfAbsent(tagKey("c:raw_materials/copper"), List.of(itemHolder("minecraft:raw_copper")));
        tags.putIfAbsent(tagKey("c:cobblestones"), List.of(itemHolder("minecraft:cobblestone")));
        tags.putIfAbsent(tagKey("c:plates/gold"), List.of(itemHolder("create:golden_sheet")));
        tags.putIfAbsent(tagKey("c:nuggets/iron"), List.of(itemHolder("minecraft:iron_nugget")));
        tags.putIfAbsent(tagKey("c:tools/knife"), List.of(
                itemHolder("minecraft:iron_sword"),
                itemHolder("minecraft:stone_sword")));
        tags.putIfAbsent(tagKey("c:ores/copper"), List.of(itemHolder("minecraft:copper_ore")));

        List<Holder<Item>> bigTagMembers = new ArrayList<>(BIG_TAG_SIZE);
        for (int i = 0; i < BIG_TAG_SIZE; i++) {
            bigTagMembers.add(itemHolder(String.format("qa_machine_evidence:big_ingot_%04d", i)));
        }
        tags.putIfAbsent(tagKey("qa_machine_evidence:big_ingots"), List.copyOf(bigTagMembers));
        tags.putIfAbsent(tagKey("qa_machine_evidence:empty_tag"), List.of());
        BuiltInRegistries.ITEM.bindTags(tags);
    }

    private static TagKey<Item> tagKey(String id) {
        return TagKey.create(Registries.ITEM, ResourceLocation.parse(id));
    }

    private static Item itemById(String id) {
        return BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
    }

    private static Holder<Item> itemHolder(String id) {
        return BuiltInRegistries.ITEM
                .getHolder(ResourceKey.create(Registries.ITEM, ResourceLocation.parse(id)))
                .orElseThrow(() -> new IllegalStateException("Missing item: " + id));
    }

    private static JsonObject parseJson(String raw) {
        return JsonParser.parseString(raw).getAsJsonObject();
    }

    private static RecipeHolder<?> jsonHolder(
            String recipeId,
            String recipeTypeId,
            boolean isSpecial,
            NonNullList<Ingredient> runtimeIngredients,
            ItemStack runtimeResult,
            JsonObject codecJson) {
        RecipeType<Recipe<RecipeInput>> type = RECIPE_TYPES.computeIfAbsent(recipeTypeId, id -> new RecipeType<>() {
            @Override
            public String toString() {
                return id;
            }
        });
        return new RecipeHolder<>(
                ResourceLocation.parse(recipeId),
                new JsonCodecRecipe(type, qaJsonSerializer, isSpecial, runtimeIngredients, runtimeResult, codecJson));
    }

    private static SessionContext randomSession() {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        return new SessionContext("sess-qa-me-" + id, "save-qa-me-" + id, UUID.randomUUID().toString());
    }

    private static TurnGameContextCapture carriedContext(List<ItemStackData> carried) {
        return turnContext(
                MainHandCaptureResult.empty("minecraft:overworld", 1_000L),
                carried, EvidenceStatus.VERIFIED_CURRENT, null, null, List.of());
    }

    private static TurnGameContextCapture turnContext(
            MainHandCaptureResult mainHand,
            List<ItemStackData> carried,
            EvidenceStatus carriedStatus,
            ContainerIdentity targetContainer,
            ObservedContainerRecord openContainerNow,
            List<String> unknownFields) {
        return new TurnGameContextCapture(
                mainHand, null, List.of(), carried, carriedStatus,
                targetContainer == null ? "none" : "block",
                targetContainer == null ? "" : targetContainer.containerType(),
                targetContainer == null ? "" : targetContainer.label(),
                targetContainer == null ? null : targetContainer.x(),
                targetContainer == null ? null : targetContainer.y(),
                targetContainer == null ? null : targetContainer.z(),
                targetContainer, openContainerNow, System.currentTimeMillis(), "minecraft:overworld", unknownFields);
    }

    private AriaBridgeService wireLiveStack(
            MockLlmServer mock,
            TurnEvidenceProvider evidenceProvider,
            ConfigurableGameBridge gameBridge,
            UiHarness ui,
            SessionContext session) {
        Path cfgFile = tempDir.resolve("aria-cloud-" + UUID.randomUUID() + ".json");
        CloudConfigManager cfg = track(new CloudConfigManager(NativeRuntimeMode.JAVA_LIVE, cfgFile));
        cfg.saveConfiguration(
                new CloudProviderConfig(CloudProviderPreset.OPENAI_COMPATIBLE, mock.baseUrl(), "qa-mock-me", 5_000, 512),
                "sk-qa-me-mock-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16),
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

    private static void submitAndAwaitReply(
            AriaBridgeService bridge, UiHarness ui, String question) throws InterruptedException {
        int before = ui.deliveredReplies.size();
        ui.viewState.setDraftInput(question);
        DialogueViewState.SubmitOutcome out = ui.viewState.submitDraft(bridge, false);
        assertEquals(DialogueViewState.SubmitOutcome.SENT, out, "Expected SENT for question: " + question);
        ui.awaitUntil(() -> ui.deliveredReplies.size() > before, 5_000L,
                "Timed out waiting reply; errors=" + ui.deliveredErrors);
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("Barrier latch timed out");
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(ex);
        }
    }

    private static Resource dummyResource(PackResources pack) {
        return new Resource(pack, () -> new ByteArrayInputStream("{}".getBytes(StandardCharsets.UTF_8)));
    }

    private AriaBridgeService track(AriaBridgeService b) {
        managedBridges.add(b);
        return b;
    }

    private CloudConfigManager track(CloudConfigManager m) {
        managedConfigManagers.add(m);
        return m;
    }

    private LocalModpackKnowledgeService track(LocalModpackKnowledgeService s) {
        managedKnowledgeServices.add(s);
        return s;
    }

    private ExecutorService track(ExecutorService e) {
        managedExecutors.add(e);
        return e;
    }

    private MockLlmServer startMockServer() throws IOException {
        MockLlmServer s = new MockLlmServer();
        managedServers.add(s);
        return s;
    }

    private record CapturedHttpRequest(String rawBody, JsonObject userContextJson, int byteLength) {
        JsonObject knowledgeEvidence() {
            return userContextJson.getAsJsonObject("knowledge_evidence");
        }
    }

    private static final class MockLlmServer implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService executor;
        private final AtomicInteger hits = new AtomicInteger(0);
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
            hits.incrementAndGet();

            JsonObject resp = new JsonObject();
            resp.addProperty("id", "chatcmpl-qa-me-" + requests.size());
            resp.addProperty("model", "qa-mock-me");
            JsonArray choices = new JsonArray();
            JsonObject choice = new JsonObject();
            choice.addProperty("index", 0);
            JsonObject msg = new JsonObject();
            msg.addProperty("role", "assistant");
            msg.addProperty("content", "{\"dialogue\":\"已核查机器与配方证据。\",\"overhead_bubble\":\"已核查证据\"}");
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

    private static final class JsonCodecRecipe implements Recipe<RecipeInput> {
        private final RecipeType<?> type;
        private final RecipeSerializer<?> serializer;
        private final boolean special;
        private final NonNullList<Ingredient> runtimeIngredients;
        private final ItemStack runtimeResult;
        private final JsonObject codecJson;

        JsonCodecRecipe(
                RecipeType<?> type,
                RecipeSerializer<?> serializer,
                boolean special,
                NonNullList<Ingredient> runtimeIngredients,
                ItemStack runtimeResult,
                JsonObject codecJson) {
            this.type = type;
            this.serializer = serializer;
            this.special = special;
            this.runtimeIngredients = runtimeIngredients;
            this.runtimeResult = runtimeResult;
            this.codecJson = codecJson;
        }

        @Override
        public boolean matches(RecipeInput input, Level level) {
            return false;
        }

        @Override
        public ItemStack assemble(RecipeInput input, HolderLookup.Provider registries) {
            return runtimeResult.copy();
        }

        @Override
        public boolean canCraftInDimensions(int width, int height) {
            return true;
        }

        @Override
        public ItemStack getResultItem(HolderLookup.Provider registries) {
            return runtimeResult;
        }

        @Override
        public NonNullList<Ingredient> getIngredients() {
            return runtimeIngredients;
        }

        @Override
        public boolean isSpecial() {
            return special;
        }

        @Override
        public RecipeSerializer<?> getSerializer() {
            return serializer;
        }

        @Override
        public RecipeType<?> getType() {
            return type;
        }
    }

    private static final class JsonCodecSerializer implements RecipeSerializer<JsonCodecRecipe> {
        private static final MapCodec<JsonCodecRecipe> CODEC = new MapCodec<>() {
            @Override
            public <T> Stream<T> keys(DynamicOps<T> ops) {
                return Stream.empty();
            }

            @Override
            public <T> DataResult<JsonCodecRecipe> decode(
                    DynamicOps<T> ops, com.mojang.serialization.MapLike<T> input) {
                return DataResult.error(() -> "encode_only_qa_serializer");
            }

            @Override
            public <T> RecordBuilder<T> encode(
                    JsonCodecRecipe input, DynamicOps<T> ops, RecordBuilder<T> prefix) {
                for (Map.Entry<String, JsonElement> entry : input.codecJson.entrySet()) {
                    if ("type".equals(entry.getKey())) {
                        continue;
                    }
                    prefix.add(entry.getKey(), JsonOps.INSTANCE.convertTo(ops, entry.getValue()));
                }
                return prefix;
            }
        };

        @Override
        public MapCodec<JsonCodecRecipe> codec() {
            return CODEC;
        }

        @Override
        public StreamCodec<RegistryFriendlyByteBuf, JsonCodecRecipe> streamCodec() {
            throw new UnsupportedOperationException("streamCodec unused");
        }
    }

    private static final class MisleadingToStringIngredient implements ICustomIngredient {
        @Override
        public boolean test(ItemStack stack) {
            return false;
        }

        @Override
        public Stream<ItemStack> getItems() {
            return Stream.empty();
        }

        @Override
        public boolean isSimple() {
            return false;
        }

        @Override
        public IngredientType<?> getType() {
            return null;
        }

        @Override
        public String toString() {
            return "BOGUS_TOSTRING_FAKE_FLUID_CHEMICAL";
        }
    }

    private static final class StubPackResources implements PackResources {
        private final PackLocationInfo info;

        StubPackResources(PackLocationInfo info) {
            this.info = info;
        }

        @Override
        public IoSupplier<InputStream> getRootResource(String... elements) {
            return null;
        }

        @Override
        public IoSupplier<InputStream> getResource(PackType type, ResourceLocation location) {
            return null;
        }

        @Override
        public void listResources(PackType type, String namespace, String path, ResourceOutput out) {}

        @Override
        public Set<String> getNamespaces(PackType type) {
            return Set.of();
        }

        @Override
        public <T> T getMetadataSection(MetadataSectionSerializer<T> deserializer) {
            return null;
        }

        @Override
        public PackLocationInfo location() {
            return info;
        }

        @Override
        public void close() {}
    }

    private static final class StubResourceManager implements ResourceManager {
        private final Map<ResourceLocation, List<Resource>> stacks;

        StubResourceManager(Map<ResourceLocation, List<Resource>> stacks) {
            this.stacks = stacks;
        }

        @Override
        public Set<String> getNamespaces() {
            return Set.of();
        }

        @Override
        public List<Resource> getResourceStack(ResourceLocation location) {
            return stacks.getOrDefault(location, List.of());
        }

        @Override
        public Map<ResourceLocation, Resource> listResources(
                String path, java.util.function.Predicate<ResourceLocation> filter) {
            return Map.of();
        }

        @Override
        public Map<ResourceLocation, List<Resource>> listResourceStacks(
                String path, java.util.function.Predicate<ResourceLocation> filter) {
            Map<ResourceLocation, List<Resource>> filtered = new LinkedHashMap<>();
            for (Map.Entry<ResourceLocation, List<Resource>> entry : stacks.entrySet()) {
                if (entry.getKey().getPath().startsWith(path + "/") && filter.test(entry.getKey())) {
                    filtered.put(entry.getKey(), entry.getValue());
                }
            }
            return filtered;
        }

        @Override
        public Stream<PackResources> listPacks() {
            return Stream.empty();
        }

        @Override
        public Optional<Resource> getResource(ResourceLocation location) {
            List<Resource> s = stacks.get(location);
            return (s == null || s.isEmpty()) ? Optional.empty() : Optional.of(s.get(s.size() - 1));
        }
    }

    private static final class ConfigurableGameBridge implements GameThreadBridge {
        private final Function<SessionContext, TurnGameContextCapture> turnCaptureFn;

        ConfigurableGameBridge(Supplier<TurnGameContextCapture> supplier) {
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
