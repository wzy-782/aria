package com.aria.companion.tools;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.protocol.AggregatedItemCount;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeProcessMetadata;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeStageSpec;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class LocalModpackKnowledgeServiceTest {

    private final List<LocalModpackKnowledgeService> servicesToClose = new ArrayList<>();

    @AfterEach
    void tearDown() {
        for (LocalModpackKnowledgeService svc : servicesToClose) {
            svc.shutdown();
        }
        servicesToClose.clear();
    }

    private LocalModpackKnowledgeService newService(RuntimeKnowledgeCapture capture) {
        LocalModpackKnowledgeService svc = capture == null
                ? new LocalModpackKnowledgeService()
                : new LocalModpackKnowledgeService(capture);
        servicesToClose.add(svc);
        return svc;
    }

    @Test
    void enforcesPureJavaBoundaryZeroMinecraftImportsAndZeroNetworkClients() throws Exception {
        Path toolsDir = Path.of("src/main/java/com/aria/companion/tools");
        if (!Files.exists(toolsDir)) {
            toolsDir = Path.of("mod/src/main/java/com/aria/companion/tools");
        }
        assertTrue(Files.isDirectory(toolsDir), "Expected tools source dir at " + toolsDir);
        try (Stream<Path> walk = Files.walk(toolsDir)) {
            List<Path> javaFiles = walk.filter(p -> p.toString().endsWith(".java")).toList();
            assertFalse(javaFiles.isEmpty());
            for (Path file : javaFiles) {
                String src = Files.readString(file, StandardCharsets.UTF_8);
                assertFalse(src.matches("(?s).*\\bimport\\s+net\\.minecraft\\..*"), "Forbidden Minecraft import in " + file);
                assertFalse(src.matches("(?s).*\\bimport\\s+net\\.neoforged\\..*"), "Forbidden NeoForge import in " + file);
                assertFalse(src.contains("java.net.http"), "Forbidden HTTP client in " + file);
                assertFalse(src.contains("HttpURLConnection"), "Forbidden network call in " + file);
            }
        }
    }

    @Test
    void indexesItemsByIdTokensZhEnAndNamespaceAndResolvesTagMembers() {
        RuntimeKnowledgeCapture capture = sampleCapture(1L);
        LocalModpackKnowledgeService svc = newService(capture);

        assertEquals(1L, svc.currentGeneration());
        ModpackKnowledgePort.KnowledgeMetrics metrics = svc.getMetrics();
        assertTrue(metrics.indexReady());
        assertTrue(metrics.lastBuildDurationMs() >= 0L);
        assertEquals(6, metrics.indexedItemCount());
        assertTrue(metrics.indexedTagCount() >= 2);

        // Exact ID, normalized EN tokens, ZH CJK tokens, namespace, and tag query
        assertEquals("minecraft:iron_ingot", svc.inspectItem("minecraft:iron_ingot", 5).items().get(0).itemId());
        assertEquals("minecraft:iron_ingot", svc.inspectItem("Iron Ingot", 5).items().get(0).itemId());
        assertEquals("minecraft:iron_ingot", svc.inspectItem("铁锭", 5).items().get(0).itemId());
        assertEquals("create:mechanical_press", svc.inspectItem("动力压", 5).items().get(0).itemId());
        assertEquals("create:mechanical_press", svc.inspectItem("mechanical press", 5).items().get(0).itemId());

        ModpackKnowledgePort.ItemLookupResult createNs = svc.inspectItem("create", 5);
        assertFalse(createNs.items().isEmpty());
        assertTrue(createNs.items().stream().allMatch(i -> "create".equals(i.namespace())));

        List<String> planks = svc.resolveTagMembers("#minecraft:planks", 10);
        assertEquals(List.of("minecraft:oak_planks", "minecraft:birch_planks"), planks);
        assertEquals(List.of("minecraft:oak_planks"), svc.resolveTagMembers("minecraft:planks", 1));

        // DEF-J3-001 regression: #tag inspectItem & findRecipes must never leak unrelated same-namespace items
        ModpackKnowledgePort.ItemLookupResult tagInspect = svc.inspectItem("#minecraft:planks", 8);
        assertEquals(2, tagInspect.items().size());
        assertEquals(
                List.of("minecraft:birch_planks", "minecraft:oak_planks"),
                tagInspect.items().stream().map(ItemIdentity::itemId).toList());
        assertTrue(svc.findRecipes("#minecraft:planks", true, 8).recipes().isEmpty());

        // Also works when tag membership comes only from tagToItemIds (ItemIdentity.tags() empty)
        // and when findRecipes("#tag") resolves recipes producing member items.
        RecipeRecord logToPlanks = new RecipeRecord(
                "minecraft:oak_planks",
                "minecraft:crafting_shapeless",
                "minecraft",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "minecraft:oak_log", "橡木原木", 1)),
                List.of(RecipeOutputSpec.of("minecraft:oak_planks", "橡木木板", 4)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");
        RecipeRecord unrelatedStone = new RecipeRecord(
                "minecraft:stone_smelting",
                "minecraft:smelting",
                "minecraft",
                "smelting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "minecraft:cobblestone", "圆石", 1)),
                List.of(RecipeOutputSpec.of("minecraft:stone", "石头", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");
        RuntimeKnowledgeCapture tagMapOnly = new RuntimeKnowledgeCapture(
                99L,
                1_765_800_000_000L,
                List.of(
                        new ItemIdentity("minecraft:oak_log", "minecraft", "oak_log", "橡木原木", "", List.of(), true),
                        new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板", "", List.of(), true),
                        new ItemIdentity("minecraft:stone", "minecraft", "stone", "石头", "", List.of(), true)),
                Map.of(
                        "minecraft:logs", List.of("minecraft:oak_log"),
                        "minecraft:planks", List.of("minecraft:oak_planks")),
                List.of(logToPlanks, unrelatedStone),
                List.of(),
                true,
                List.of());
        LocalModpackKnowledgeService tagOnlySvc = newService(tagMapOnly);
        ModpackKnowledgePort.ItemLookupResult logsLookup = tagOnlySvc.inspectItem("#minecraft:logs", 8);
        assertEquals(1, logsLookup.items().size());
        assertEquals("minecraft:oak_log", logsLookup.items().get(0).itemId());
        ModpackKnowledgePort.RecipeQueryResult tagRecipeRes = tagOnlySvc.findRecipes("#minecraft:planks", true, 8);
        assertEquals(1, tagRecipeRes.recipes().size());
        assertEquals("minecraft:oak_planks", tagRecipeRes.recipes().get(0).recipeId());
    }

    @Test
    void prioritizesDatapackOverridesAndHandlesRecipeModificationRemovalAndInvalidation() {
        RecipeRecord vanillaShield = new RecipeRecord(
                "minecraft:shield",
                "minecraft:crafting_shaped",
                "minecraft",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "minecraft:planks",
                                List.of(IngredientAlternative.of("minecraft:oak_planks", "橡木木板")), 6),
                        RecipeIngredientSpec.item(1, "minecraft:iron_ingot", "铁锭", 1)),
                List.of(RecipeOutputSpec.of("minecraft:shield", "盾牌", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        RecipeRecord datapackShieldOverride = new RecipeRecord(
                "kubejs:hard_shield",
                "minecraft:crafting_shaped",
                "kubejs",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "minecraft:planks",
                                List.of(IngredientAlternative.of("minecraft:oak_planks", "橡木木板")), 6),
                        RecipeIngredientSpec.item(1, "create:brass_ingot", "黄铜锭", 2)),
                List.of(RecipeOutputSpec.of("minecraft:shield", "盾牌", 1)),
                true,
                true,
                List.of(),
                "datapack_override");

        RecipeRecord temporaryFurnace = new RecipeRecord(
                "minecraft:iron_from_ore",
                "minecraft:smelting",
                "minecraft",
                "smelting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "minecraft:raw_iron", "粗铁", 1)),
                List.of(RecipeOutputSpec.of("minecraft:iron_ingot", "铁锭", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        RuntimeKnowledgeCapture gen1 = new RuntimeKnowledgeCapture(
                1L,
                1_000_000L,
                List.of(
                        new ItemIdentity("minecraft:shield", "minecraft", "shield", "盾牌", "", List.of(), true),
                        new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板", "", List.of("minecraft:planks"), true),
                        new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of(), true),
                        new ItemIdentity("create:brass_ingot", "create", "brass_ingot", "黄铜锭", "", List.of(), true)),
                Map.of("minecraft:planks", List.of("minecraft:oak_planks")),
                List.of(vanillaShield, datapackShieldOverride, temporaryFurnace),
                List.of(),
                true,
                List.of());

        LocalModpackKnowledgeService svc = newService(gen1);
        ModpackKnowledgePort.RecipeQueryResult shieldRes = svc.findRecipes("盾牌", true, 5);
        assertEquals(EvidenceStatus.VERIFIED_CURRENT, shieldRes.freshness().status());
        assertEquals(2, shieldRes.recipes().size());
        assertEquals("kubejs:hard_shield", shieldRes.recipes().get(0).recipeId());
        assertTrue(shieldRes.recipes().get(0).overridesVanilla());

        // Invalidate during datapack reload: stale recipes must NEVER be returned as current
        svc.invalidate("datapack_reload");
        assertFalse(svc.getMetrics().indexReady());
        assertEquals("datapack_reload", svc.getMetrics().invalidationReason());
        ModpackKnowledgePort.RecipeQueryResult whileReloading = svc.findRecipes("minecraft:shield", true, 5);
        assertEquals(EvidenceStatus.UNKNOWN, whileReloading.freshness().status());
        assertTrue(whileReloading.recipes().isEmpty());

        // Generation 2 removes temporaryFurnace and keeps only modified shield
        RuntimeKnowledgeCapture gen2 = new RuntimeKnowledgeCapture(
                2L,
                2_000_000L,
                gen1.registeredItems(),
                gen1.tagToItemIds(),
                List.of(datapackShieldOverride),
                List.of(),
                true,
                List.of());
        svc.updateFromCapture(gen2);
        assertTrue(svc.getMetrics().indexReady());
        assertEquals(2L, svc.currentGeneration());
        assertTrue(svc.findRecipes("minecraft:iron_ingot", true, 5).recipes().isEmpty());
        assertEquals(1, svc.findRecipes("minecraft:shield", true, 5).recipes().size());

        // Stale gen 1 capture must be ignored once gen 2 is active
        svc.updateFromCapture(gen1);
        assertEquals(2L, svc.currentGeneration());
        assertEquals(1, svc.findRecipes("minecraft:shield", true, 5).recipes().size());
    }

    @Test
    void surfacesUnsupportedModdedMechanicsAndCustomIngredientsHonestly() {
        RecipeRecord claimedSupportedMachine = new RecipeRecord(
                "mekanism:metallurgic_infusing/alloy_infused",
                "mekanism:metallurgic_infusing",
                "mekanism",
                "infusing",
                // Deliberately passed as SUPPORTED to verify service downgrades arbitrary modded machines
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 1),
                        RecipeIngredientSpec.unsupported(1, "chemical_infuse_type_required", "mekanism:redstone 10mB")),
                List.of(RecipeOutputSpec.of("mekanism:alloy_infused", "灌注合金", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        RecipeRecord fluidMultiblock = new RecipeRecord(
                "create:mixing/heated_brass",
                "create:mixing",
                "create",
                "heated_mixing",
                RecipeSupportLevel.PARTIAL,
                List.of(RecipeIngredientSpec.item(0, "create:copper_ingot", "铜锭", 1)),
                List.of(RecipeOutputSpec.of("create:brass_ingot", "黄铜锭", 1)),
                false,
                false,
                List.of("fluid_mechanics", "heat_requirement"),
                "minecraft_recipe_manager");

        RecipeRecord dynamicSpecial = new RecipeRecord(
                "minecraft:armor_dye",
                "minecraft:crafting_special_armordye",
                "minecraft",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(),
                List.of(RecipeOutputSpec.dynamicOutput("dyed_armor")),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        RuntimeKnowledgeCapture capture = new RuntimeKnowledgeCapture(
                3L,
                3_000_000L,
                List.of(
                        new ItemIdentity("mekanism:alloy_infused", "mekanism", "alloy_infused", "灌注合金", "", List.of(), true),
                        new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of(), true),
                        new ItemIdentity("create:brass_ingot", "create", "brass_ingot", "黄铜锭", "", List.of(), true)),
                Map.of(),
                List.of(claimedSupportedMachine, fluidMultiblock, dynamicSpecial),
                List.of("energy_mechanics", "multiblock_mechanics"),
                true,
                List.of());

        LocalModpackKnowledgeService svc = newService(capture);
        ModpackKnowledgePort.KnowledgeMetrics metrics = svc.getMetrics();
        assertEquals(0, metrics.supportedRecipeCount());
        assertEquals(2, metrics.partialRecipeCount());
        assertEquals(1, metrics.unsupportedRecipeCount());
        assertTrue(metrics.unsupportedCategoryCounts().containsKey("gas_or_chemical_mechanics"));
        assertTrue(metrics.unsupportedCategoryCounts().containsKey("fluid_mechanics"));
        assertTrue(metrics.unsupportedCategoryCounts().containsKey("energy_mechanics"));

        // When includePartialAndUnsupported=false, modded machine is excluded AND mechanics are surfaced
        ModpackKnowledgePort.RecipeQueryResult strictRes = svc.findRecipes("mekanism:alloy_infused", false, 5);
        assertTrue(strictRes.recipes().isEmpty());
        assertFalse(strictRes.unsupportedMechanics().isEmpty());
        assertTrue(strictRes.unsupportedMechanics().contains("chemical_infuse_type_required"));
        assertTrue(strictRes.unsupportedMechanics().contains("gas_or_chemical_mechanics"));

        // When includePartialAndUnsupported=true, recipe is PARTIAL (never SUPPORTED)
        ModpackKnowledgePort.RecipeQueryResult fullRes = svc.findRecipes("mekanism:alloy_infused", true, 5);
        assertEquals(1, fullRes.recipes().size());
        assertEquals(RecipeSupportLevel.PARTIAL, fullRes.recipes().get(0).supportLevel());

        // Ingredient resolution explicitly marks custom/unsupported slot
        ModpackKnowledgePort.IngredientResolutionResult ingRes =
                svc.resolveIngredient(claimedSupportedMachine.inputs().get(1), 5);
        assertTrue(ingRes.customOrUnsupported());
        assertEquals("chemical_infuse_type_required", ingRes.unsupportedReason());
        assertTrue(ingRes.alternatives().isEmpty());

        // Usage query finds iron_ingot use in modded machine and surfaces mechanics
        ModpackKnowledgePort.UsageQueryResult ironUses = svc.findItemUses("minecraft:iron_ingot", true, 10);
        assertEquals(1, ironUses.usages().size());
        assertEquals(RecipeSupportLevel.PARTIAL, ironUses.usages().get(0).supportLevel());
        assertFalse(ironUses.unsupportedMechanics().isEmpty());
    }

    @Test
    void respectsComponentSensitiveAlternativesAndAsyncSwap() throws Exception {
        IngredientAlternative healAlt = new IngredientAlternative(
                "minecraft:potion", "治疗药水", Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")));
        IngredientAlternative poisonAlt = new IngredientAlternative(
                "minecraft:potion", "剧毒药水", Map.of("potion", Map.of("potion_id", "minecraft:poison")));
        RecipeIngredientSpec potionSlot = new RecipeIngredientSpec(
                0, RecipeIngredientSpec.KIND_ALTERNATIVES, null, List.of(healAlt, poisonAlt), 1, false, "", "potion");

        LocalModpackKnowledgeService svc = newService(null);
        CompletableFuture<ModpackKnowledgePort.KnowledgeMetrics> future =
                svc.updateFromCaptureAsync(sampleCapture(10L));
        ModpackKnowledgePort.KnowledgeMetrics metrics = future.get();
        assertTrue(metrics.indexReady());
        assertEquals(10L, metrics.generation());

        // Player carries poison potion (not strong_healing), so poisonAlt must be prioritized!
        ItemStackData carriedPoison = ItemStackData.of(
                "minecraft:potion", "剧毒药水", 1, 0, 0, List.of(),
                Map.of("potion", Map.of("potion_id", "minecraft:poison")));
        ContainerIdentity chestId = ContainerIdentity.single(
                "s1", "p1", "minecraft:overworld", 0, 64, 0, "minecraft:chest", "Chest");
        InventoryEvidenceSnapshot inv = new InventoryEvidenceSnapshot(
                "s1", "p1", 5000L, EvidenceStatus.VERIFIED_CURRENT,
                List.of(), List.of(carriedPoison),
                List.of(ObservedContainerRecord.verifiedCurrent(chestId, 5000L, List.of())),
                List.<AggregatedItemCount>of(), List.of(), List.of());

        List<IngredientAlternative> ordered = svc.getAvailableAlternatives(potionSlot, inv, 5);
        assertEquals(2, ordered.size());
        assertEquals("剧毒药水", ordered.get(0).displayName());

        List<String> inSummary = svc.getRecipeInputsSummary(sampleCapture(10L).loadedRecipes().get(0), 10);
        assertFalse(inSummary.isEmpty());
        List<String> outSummary = svc.getRecipeOutputsSummary(sampleCapture(10L).loadedRecipes().get(0), 10);
        assertEquals(1, outSummary.size());
        assertTrue(outSummary.get(0).contains("minecraft:shield"));
    }

    @Test
    void handlesConcurrentReadersDuringAsyncGenerationRebuildsSafely() throws Exception {
        LocalModpackKnowledgeService svc = newService(sampleCapture(1L));
        List<CompletableFuture<Void>> tasks = new ArrayList<>();
        for (int g = 2; g <= 8; g++) {
            final long gen = g;
            tasks.add(svc.updateFromCaptureAsync(sampleCapture(gen)).thenAccept(m -> assertTrue(m.generation() >= 1L)));
            tasks.add(CompletableFuture.runAsync(() -> {
                for (int i = 0; i < 20; i++) {
                    ModpackKnowledgePort.RecipeQueryResult r = svc.findRecipes("minecraft:shield", true, 5);
                    assertNotNull(r);
                    assertFalse(r.recipes().isEmpty());
                    assertFalse(svc.findItemUses("minecraft:oak_planks", true, 5).usages().isEmpty());
                }
            }));
        }
        CompletableFuture.allOf(tasks.toArray(new CompletableFuture[0])).join();
        assertEquals(8L, svc.currentGeneration());
    }

    @Test
    void resolvesCompleteThousandMemberTagAndOwnedTailAlternativeWhileKeepingDisplayBounded() {
        List<ItemIdentity> items = new ArrayList<>();
        List<String> tagMembers = new ArrayList<>();
        for (int i = 1; i <= 1000; i++) {
            String itemId = "synthetic:member_" + String.format("%04d", i);
            items.add(new ItemIdentity(itemId, "synthetic", "member_" + i, "Member " + i, "", List.of("synthetic:bulk"), true));
            tagMembers.add(itemId);
        }
        LocalModpackKnowledgeService svc = newService(new RuntimeKnowledgeCapture(
                1L,
                1_765_800_000_000L,
                items,
                Map.of("synthetic:bulk", tagMembers, "synthetic:empty", List.of()),
                List.of(),
                List.of(),
                true,
                List.of()));

        // Bounded display stays capped at 128
        assertEquals(128, svc.resolveTagMembers("synthetic:bulk", 500).size());

        // Complete indexed membership returns all 1,000 members
        ModpackKnowledgePort.TagMembershipResolution complete = svc.resolveCompleteTagMembership("synthetic:bulk");
        assertTrue(complete.resolved());
        assertTrue(complete.complete());
        assertEquals(1000, complete.memberItemIds().size());
        assertTrue(complete.memberItemIds().contains("synthetic:member_1000"));

        // Verified empty vs unresolved distinction
        ModpackKnowledgePort.TagMembershipResolution empty = svc.resolveCompleteTagMembership("synthetic:empty");
        assertTrue(empty.resolved());
        assertTrue(empty.complete());
        assertTrue(empty.memberItemIds().isEmpty());

        ModpackKnowledgePort.TagMembershipResolution unresolved = svc.resolveCompleteTagMembership("synthetic:unknown_tag");
        assertFalse(unresolved.resolved());

        // getAvailableAlternatives prioritizes tail item #1000 owned in inventory without pre-truncating at 128
        ItemStackData ownedTail = ItemStackData.of(
                "synthetic:member_1000", "Member 1000", 4, 64, 0, List.of(), Map.of());
        InventoryEvidenceSnapshot inv = new InventoryEvidenceSnapshot(
                "s1", "p1", 5000L, EvidenceStatus.VERIFIED_CURRENT,
                List.of(), List.of(ownedTail), List.of(),
                List.<AggregatedItemCount>of(),
                List.of(), List.of());
        RecipeIngredientSpec bulkSpec = RecipeIngredientSpec.tag(0, "synthetic:bulk", List.of(), 1);
        List<IngredientAlternative> avail = svc.getAvailableAlternatives(bulkSpec, inv, 8);
        assertEquals("synthetic:member_1000", avail.get(0).itemId());
    }

    @Test
    void preservesFluidChemicalToolCatalystMetadataAndIndexesMachineAndProcessQueries() {
        RecipeProcessMetadata mixingMeta = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                "mixing",
                100,
                RecipeProcessMetadata.HEAT_HEATED,
                false,
                1,
                1,
                List.of(),
                List.of("heat_requirement=HEATED"),
                List.of("machine_kinetic_rpm_minimum", "machine_placement_basin_below_processor"));
        RecipeRecord brassMixing = new RecipeRecord(
                "create:mixing/brass_ingot",
                "create:mixing",
                "create",
                "mixing",
                RecipeSupportLevel.SUPPORTED, // Intentionally set SUPPORTED to verify normalizeRecipe forces PARTIAL
                List.of(
                        RecipeIngredientSpec.tag(0, "c:ingots/copper",
                                List.of(IngredientAlternative.of("minecraft:copper_ingot", "铜锭")), 1),
                        RecipeIngredientSpec.tag(1, "c:ingots/zinc",
                                List.of(IngredientAlternative.of("create:zinc_ingot", "锌锭")), 1)),
                List.of(RecipeOutputSpec.of("create:brass_ingot", "黄铜锭", 2)),
                false,
                false,
                List.of("kinetic_energy", "heat_required"),
                "mod/create",
                "create:mixing",
                mixingMeta);

        RecipeProcessMetadata rotaryMeta = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                "rotary",
                1,
                RecipeProcessMetadata.HEAT_NONE,
                true,
                1,
                1,
                List.of(),
                List.of("per_tick_usage=true"),
                List.of("machine_energy_fe_per_tick"));
        RecipeRecord rotaryFluidToChem = new RecipeRecord(
                "mekanism:rotary/water_vapor",
                "mekanism:rotary",
                "mekanism",
                "rotary",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.fluid(0, "minecraft:water", false, List.of(), 2500L, true, "minecraft:water 2500 mb")),
                List.of(RecipeOutputSpec.chemical("mekanism:steam", "蒸汽", 2500L)),
                false,
                false,
                List.of("fluid_mechanics", "gas_or_chemical_mechanics"),
                "mod/mekanism",
                "mekanism:rotary",
                rotaryMeta);

        RecipeRecord cuttingBoard = new RecipeRecord(
                "farmersdelight:cutting/melon",
                "farmersdelight:cutting",
                "farmersdelight",
                "cutting",
                RecipeSupportLevel.PARTIAL,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:melon", "西瓜", 1),
                        RecipeIngredientSpec.tag(1, "c:tools/knife",
                                List.of(IngredientAlternative.of("farmersdelight:iron_knife", "铁刀")), 1)
                                .withRole(RecipeIngredientSpec.ROLE_TOOL)),
                List.of(
                        RecipeOutputSpec.of("minecraft:melon_slice", "西瓜片", 9),
                        RecipeOutputSpec.chanceItem("minecraft:melon_seeds", "西瓜种子", 1, Map.of(), 0.5d, RecipeOutputSpec.PROB_CHANCE)),
                false,
                false,
                List.of("tool_action_required", "chance_based_output"),
                "mod/farmersdelight",
                "farmersdelight:cutting",
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "cutting",
                        null,
                        RecipeProcessMetadata.HEAT_NONE,
                        false,
                        1,
                        1,
                        List.of(),
                        List.of("tool=#c:tools/knife"),
                        List.of("tool_durability")));

        RecipeRecord deployingCatalyst = new RecipeRecord(
                "create:deploying/sand_cast",
                "create:deploying",
                "create",
                "deploying",
                RecipeSupportLevel.PARTIAL,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:copper_ingot", "铜锭", 1),
                        RecipeIngredientSpec.item(1, "create:brass_hand", "黄铜手部零件", 1)
                                .withRole(RecipeIngredientSpec.ROLE_CATALYST)),
                List.of(RecipeOutputSpec.of("create:brass_ingot", "黄铜锭", 1)),
                false,
                false,
                List.of("kinetic_energy", "catalyst_required"),
                "mod/create",
                "create:deploying",
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_CODEC_JSON,
                        "deploying",
                        null,
                        RecipeProcessMetadata.HEAT_NONE,
                        false,
                        2,
                        3,
                        List.of(new RecipeStageSpec(
                                0, "create:deploying", "create:incomplete_cast",
                                List.of(RecipeIngredientSpec.item(0, "create:brass_hand", "黄铜手部零件", 1)
                                        .withRole(RecipeIngredientSpec.ROLE_CATALYST)),
                                "", null, List.of("keep_held_item"))),
                        List.of("keep_held_item=true"),
                        List.of()));

        RecipeRecord dynamicOpaque = new RecipeRecord(
                "apotheosis:smithing/gem_socket",
                "minecraft:smithing_transform",
                "apotheosis",
                "smithing_transform",
                RecipeSupportLevel.UNSUPPORTED,
                List.of(),
                List.of(RecipeOutputSpec.dynamicOutput("apotheosis:smithing/gem_socket")),
                false,
                false,
                List.of("dynamic_special_crafting"),
                "mod/apotheosis",
                "apotheosis:gem_socket",
                new RecipeProcessMetadata(
                        RecipeProcessMetadata.METHOD_REJECTED_DYNAMIC, "smithing_transform", null, "", null,
                        1, 1, List.of(), List.of(), List.of("opaque_dynamic")));

        List<ItemIdentity> items = List.of(
                new ItemIdentity("create:brass_ingot", "create", "brass_ingot", "黄铜锭", "", List.of(), true),
                new ItemIdentity("create:mechanical_mixer", "create", "mechanical_mixer", "动力搅拌器", "", List.of(), true),
                new ItemIdentity("create:brass_hand", "create", "brass_hand", "黄铜手部零件", "", List.of(), true),
                new ItemIdentity("create:incomplete_cast", "create", "incomplete_cast", "未完成铸模", "", List.of(), true),
                new ItemIdentity("minecraft:copper_ingot", "minecraft", "copper_ingot", "铜锭", "", List.of("c:ingots/copper"), true),
                new ItemIdentity("create:zinc_ingot", "create", "zinc_ingot", "锌锭", "", List.of("c:ingots/zinc"), true),
                new ItemIdentity("farmersdelight:iron_knife", "farmersdelight", "iron_knife", "铁刀", "", List.of("c:tools/knife"), true),
                new ItemIdentity("farmersdelight:cutting_board", "farmersdelight", "cutting_board", "砧板", "", List.of(), true),
                new ItemIdentity("minecraft:melon", "minecraft", "melon", "西瓜", "", List.of(), true),
                new ItemIdentity("minecraft:melon_slice", "minecraft", "melon_slice", "西瓜片", "", List.of(), true));

        LocalModpackKnowledgeService svc = newService(new RuntimeKnowledgeCapture(
                1L,
                1_765_800_000_000L,
                items,
                Map.of(
                        "c:ingots/copper", List.of("minecraft:copper_ingot"),
                        "c:ingots/zinc", List.of("create:zinc_ingot"),
                        "c:tools/knife", List.of("farmersdelight:iron_knife")),
                List.of(brassMixing, rotaryFluidToChem, cuttingBoard, deployingCatalyst, dynamicOpaque),
                List.of(),
                true,
                List.of()));

        assertEquals(0, svc.getMetrics().supportedRecipeCount());
        assertEquals(4, svc.getMetrics().partialRecipeCount());
        assertEquals(1, svc.getMetrics().unsupportedRecipeCount());

        // Preserves processMetadata and serializerId across normalizeRecipe
        RecipeRecord indexedBrass = svc.findRecipeById("create:mixing/brass_ingot");
        assertNotNull(indexedBrass);
        assertEquals(RecipeSupportLevel.PARTIAL, indexedBrass.supportLevel());
        assertEquals("create:mixing", indexedBrass.serializerId());
        assertEquals(RecipeProcessMetadata.HEAT_HEATED, indexedBrass.processMetadata().heatRequirement());
        assertEquals(100, indexedBrass.processMetadata().processingTimeTicks());

        // Preserves fluid/chemical outputs & exact amounts > 999 mB
        RecipeRecord indexedRotary = svc.findRecipeById("mekanism:rotary/water_vapor");
        assertNotNull(indexedRotary);
        assertEquals(RecipeSupportLevel.PARTIAL, indexedRotary.supportLevel());
        assertEquals(2500L, indexedRotary.inputs().get(0).exactAmount());
        assertTrue(indexedRotary.inputs().get(0).perTickUsage());
        assertEquals(RecipeOutputSpec.RESOURCE_CHEMICAL, indexedRotary.outputs().get(0).resourceKind());
        assertEquals(2500L, indexedRotary.outputs().get(0).amount());

        ModpackKnowledgePort.RecipeQueryResult chemOutQuery = svc.findRecipes("mekanism:steam", true, 4);
        assertEquals(1, chemOutQuery.recipes().size());

        // Indexes TOOL, CATALYST, FLUID, TRANSITIONAL_ITEM roles cleanly
        ModpackKnowledgePort.UsageQueryResult knifeUses = svc.findItemUses("farmersdelight:iron_knife", true, 4);
        assertEquals(1, knifeUses.usages().size());
        assertEquals("TOOL", knifeUses.usages().get(0).roleInRecipe());

        ModpackKnowledgePort.UsageQueryResult catalystUses = svc.findItemUses("create:brass_hand", true, 4);
        assertEquals(1, catalystUses.usages().size());
        assertEquals("CATALYST", catalystUses.usages().get(0).roleInRecipe());

        ModpackKnowledgePort.UsageQueryResult fluidUses = svc.findItemUses("minecraft:water", true, 4);
        assertEquals(1, fluidUses.usages().size());
        assertEquals("FLUID", fluidUses.usages().get(0).roleInRecipe());

        ModpackKnowledgePort.UsageQueryResult transitionalUses = svc.findItemUses("create:incomplete_cast", true, 4);
        assertEquals(1, transitionalUses.usages().size());
        assertEquals("TRANSITIONAL_ITEM", transitionalUses.usages().get(0).roleInRecipe());

        // Machine/process queries resolve via inverted indexes
        ModpackKnowledgePort.RecipeQueryResult mixerByItem =
                svc.findRecipesByMachineOrProcess("create:mechanical_mixer", true, 8);
        assertEquals(1, mixerByItem.recipes().size());
        assertEquals("create:mixing/brass_ingot", mixerByItem.recipes().get(0).recipeId());

        ModpackKnowledgePort.RecipeQueryResult mixerByZh =
                svc.findRecipesByMachineOrProcess("动力搅拌器", true, 8);
        assertEquals(1, mixerByZh.recipes().size());
        assertEquals("create:mixing/brass_ingot", mixerByZh.recipes().get(0).recipeId());

        ModpackKnowledgePort.RecipeQueryResult boardByName =
                svc.findRecipesByMachineOrProcess("cutting board", true, 8);
        assertEquals(1, boardByName.recipes().size());
        assertEquals("farmersdelight:cutting/melon", boardByName.recipes().get(0).recipeId());

        // Input & output summaries include mB, per-tick, tool/catalyst, and chance
        List<String> rotaryIn = svc.getRecipeInputsSummary(indexedRotary, 4);
        assertTrue(rotaryIn.get(0).contains("2500 mb") && rotaryIn.get(0).contains("/tick"));
        List<String> rotaryOut = svc.getRecipeOutputsSummary(indexedRotary, 4);
        assertTrue(rotaryOut.get(0).contains("2500 mb") && rotaryOut.get(0).contains("化学品"));

        List<String> cuttingIn = svc.getRecipeInputsSummary(cuttingBoard, 4);
        assertTrue(cuttingIn.stream().anyMatch(s -> s.contains("工具/不消耗")));
        List<String> cuttingOut = svc.getRecipeOutputsSummary(cuttingBoard, 4);
        assertTrue(cuttingOut.stream().anyMatch(s -> s.contains("概率 50%")));
    }

    private static RuntimeKnowledgeCapture sampleCapture(long generation) {
        List<ItemIdentity> items = List.of(
                new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of("c:ingots/iron"), true),
                new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板", "", List.of("minecraft:planks"), true),
                new ItemIdentity("minecraft:birch_planks", "minecraft", "birch_planks", "白桦木板", "", List.of("minecraft:planks"), true),
                new ItemIdentity("minecraft:stick", "minecraft", "stick", "木棍", "", List.of(), true),
                new ItemIdentity("minecraft:shield", "minecraft", "shield", "盾牌", "", List.of(), true),
                new ItemIdentity("create:mechanical_press", "create", "mechanical_press", "动力压路机", "", List.of(), true));

        RecipeRecord shield = new RecipeRecord(
                "minecraft:shield",
                "minecraft:crafting_shaped",
                "minecraft",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "minecraft:planks",
                                List.of(
                                        IngredientAlternative.of("minecraft:oak_planks", "橡木木板"),
                                        IngredientAlternative.of("minecraft:birch_planks", "白桦木板")),
                                6),
                        RecipeIngredientSpec.item(1, "minecraft:iron_ingot", "铁锭", 1)),
                List.of(RecipeOutputSpec.of("minecraft:shield", "盾牌", 1)),
                false,
                false,
                List.of(),
                "minecraft_recipe_manager");

        return new RuntimeKnowledgeCapture(
                generation,
                1_765_800_000_000L,
                items,
                Map.of("minecraft:planks", List.of("minecraft:oak_planks", "minecraft:birch_planks")),
                List.of(shield),
                List.of(),
                true,
                List.of());
    }
}
