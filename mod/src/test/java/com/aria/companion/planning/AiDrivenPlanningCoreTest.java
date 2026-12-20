package com.aria.companion.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.inventory.SaveScopedExplorationService;
import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.planning.tools.DefaultPlanningToolExecutor;
import com.aria.companion.planning.tools.FakeExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.ActiveCompanionPort;
import com.aria.companion.protocol.CancellationToken;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.ContainerIdentity;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.ExplorationObservation;
import com.aria.companion.protocol.ExternalKnowledgeLookupDescriptor;
import com.aria.companion.protocol.ExternalKnowledgeRetrievalPort;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.ItemIdentity;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.KnowledgeEvidenceBundle;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModOwnershipResolution;
import com.aria.companion.protocol.ObservedContainerRecord;
import com.aria.companion.protocol.OwnershipConfidence;
import com.aria.companion.protocol.PendingMemoryMutation;
import com.aria.companion.protocol.PerceivedObjectKind;
import com.aria.companion.protocol.PerceivedObjectSnapshot;
import com.aria.companion.protocol.PersistedGoalRecord;
import com.aria.companion.protocol.PlannedRouteCandidate;
import com.aria.companion.protocol.PlanningCompanionId;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningGoalStatus;
import com.aria.companion.protocol.PlanningMemoryPort;
import com.aria.companion.protocol.PlanningQueryBudget;
import com.aria.companion.protocol.PlanningToolExecutorPort;
import com.aria.companion.protocol.PlanningToolRequest;
import com.aria.companion.protocol.PlanningToolResult;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.PlayerPreferenceProfile;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeOutputSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RecipeSupportLevel;
import com.aria.companion.protocol.RouteAdmissionValidatorPort;
import com.aria.companion.protocol.RouteFeasibilityState;
import com.aria.companion.protocol.RouteOrigin;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.SessionProposalState;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.protocol.VisibilityLevel;
import com.aria.companion.tools.DefaultExternalKnowledgeLookupService;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import com.aria.companion.tools.LocalModpackKnowledgeService;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Unit tests for AI-driven planning core upgrades: Team B perception/exploration/mod-catalog
 * ingestion, generic {@link CrossModSynergyDiscovery}, non-industrial grounded seeds, natural
 * goal recall/material-check/cancellation follow-ups, and novel AI route goal persistence.
 */
class AiDrivenPlanningCoreTest {

    private static final long NOW_MS = 1_760_000_000_000L;
    private static final SessionContext SESSION = new SessionContext("sess-ai", "save-ai", "player-ai");

    @Test
    void teamBExplorationObservationsPerceivedObjectsInstalledModsAndLookupDescriptorsIngestedSafely() {
        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(() -> NOW_MS, vis);
        DefaultExternalKnowledgeLookupService lookupService = new DefaultExternalKnowledgeLookupService();
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);
        FilePlanningMemoryStore mem = FilePlanningMemoryStore.inMemory();

        // Populate 22 non-vanilla mods to verify bounded <= 16 cap (never dumps all registries!)
        List<InstalledModMetadata> manyMods = new ArrayList<>();
        manyMods.add(InstalledModMetadata.minimal("astral_magic", "Astral Magic", "2.1.0", "1.21.1", "neoforge", true));
        manyMods.add(InstalledModMetadata.minimal("ancient_ruins", "Ancient Ruins", "1.4.0", "1.21.1", "neoforge", true));
        for (int i = 1; i <= 20; i++) {
            manyMods.add(InstalledModMetadata.minimal("extra_mod_" + i, "Extra Mod " + i, "1.0.0", "1.21.1", "neoforge", true));
        }

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L,
                NOW_MS,
                List.of(new ItemIdentity(
                        "astral_magic:resonance_crystal", "astral_magic", "resonance_crystal",
                        "共鸣水晶", "", List.of("c:magic_crystals"), true)),
                Map.of("c:magic_crystals", List.of("astral_magic:resonance_crystal")),
                List.of(),
                List.of(),
                true,
                List.of(),
                manyMods));

        // Record a public ruin with COMPLETED_UNKNOWN and a HIDDEN structure that must NEVER leak
        exploration.recordObservation(SESSION, new ExplorationObservation(
                ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED,
                "ancient_ruins:sunken_shrine",
                "沉没神殿遗迹",
                "ancient_ruins",
                "minecraft:overworld",
                "minecraft:swamp",
                ExplorationObservation.EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC,
                NOW_MS - 300_000L,
                NOW_MS - 60_000L,
                2,
                "saw mossy archway"));
        exploration.recordObservation(SESSION, new ExplorationObservation(
                ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED,
                "ancient_ruins:secret_vault",
                "隐藏秘库",
                "ancient_ruins",
                "minecraft:overworld",
                "minecraft:swamp",
                ExplorationObservation.EncounterState.OBSERVED,
                VisibilityLevel.HIDDEN,
                NOW_MS - 60_000L,
                NOW_MS - 60_000L,
                1,
                "unexplored_structure"));

        PerceivedObjectSnapshot crystalPerception = new PerceivedObjectSnapshot(
                PerceivedObjectKind.ITEM,
                "astral_magic:resonance_crystal",
                "astral_magic",
                "共鸣水晶",
                "item.astral_magic.resonance_crystal",
                new ModOwnershipResolution(
                        "astral_magic", "Astral Magic", "2.1.0", "1.21.1", "neoforge",
                        List.of("https://example.org/astral-magic"), OwnershipConfidence.CONFIRMED, List.of(), "exact"),
                List.of("c:magic_crystals"),
                1, 0, 0, List.of(), Map.of(), "", "Right-click near an altar",
                null, null, "", EvidenceStatus.VERIFIED_CURRENT, 1, List.of());

        PlanningToolExecutorPort customToolPort = new PlanningToolExecutorPort() {
            @Override public PlanningLoopConfig loopConfig() { return PlanningLoopConfig.defaults(); }
            @Override public List<String> availableToolNames() { return List.of("inspect_target"); }
            @Override public boolean isExternalRetrievalAvailable() { return false; }
            @Override public PlanningToolResult executeTool(PlanningToolRequest req, ExecutionContext c, CancellationToken t) {
                return PlanningToolResult.rejected("id", "inspect_target", "NOOP", "noop", List.of());
            }
        };
        RouteAdmissionValidatorPort customValidator = (p, a, g, k, d) -> RouteAdmissionValidatorPort.AdmissionBatch.empty();

        AdventurePlanningService service = new AdventurePlanningService(
                knowledge, inv, vis, mem, exploration, lookupService, customToolPort, customValidator);
        assertSame(customToolPort, service.toolExecutorPort());
        assertSame(customValidator, service.routeAdmissionValidator());

        // Also test wiring setters on legacy 4-arg constructor
        AdventurePlanningService legacyService = new AdventurePlanningService(knowledge, inv, vis, mem);
        assertSame(PlanningToolExecutorPort.NONE, legacyService.toolExecutorPort());
        assertSame(RouteAdmissionValidatorPort.NONE, legacyService.routeAdmissionValidator());
        legacyService.setExplorationObservationPort(exploration);
        legacyService.setExternalKnowledgeLookupPort(lookupService);
        legacyService.setToolExecutorPort(customToolPort);
        legacyService.setRouteAdmissionValidator(customValidator);
        assertSame(customToolPort, legacyService.toolExecutorPort());
        assertSame(customValidator, legacyService.routeAdmissionValidator());

        TurnGameContextCapture gameCtx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        new HeldItemSnapshot(false, "astral_magic:resonance_crystal", "共鸣水晶", 1, 0, 0, List.of(), Map.of()),
                        "minecraft:overworld", NOW_MS),
                null,
                List.of(),
                List.of(ItemStackData.of("astral_magic:resonance_crystal", "共鸣水晶", 1, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, NOW_MS, "minecraft:overworld", List.of(),
                crystalPerception, null, "minecraft:swamp");

        KnowledgeEvidenceBundle kb = emptyBundle("GENERAL_MODPACK");
        PlanningTurnBundle bundle = service.preparePlanningTurn(
                "req-teamb-1", SESSION, "Should we explore that ruin again?", gameCtx, kb);

        assertTrue(bundle.planningActive());
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, bundle.goalAction());
        assertNull(bundle.persistedGoalId());

        // Verify exploration observation ingested (public only; hidden filtered!)
        PlanningEvidenceItem expEv = bundle.activeEvidence().stream()
                .filter(e -> "exploration_observation".equals(e.kind()))
                .findFirst()
                .orElse(null);
        assertNotNull(expEv, "Exploration observation evidence must be present");
        assertTrue(expEv.summary().contains("沉没神殿遗迹"));
        assertFalse(expEv.summary().contains("隐藏秘库"), "HIDDEN observations must never leak");
        assertEquals(Boolean.FALSE, expEv.data().get("coordinates_present"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> obsRows = (List<Map<String, Object>>) expEv.data().get("observations");
        assertTrue(obsRows.stream().anyMatch(m ->
                "ancient_ruins:sunken_shrine".equals(m.get("registry_id"))
                        && "COMPLETED_UNKNOWN".equals(m.get("encounter_state"))));
        assertTrue(obsRows.stream().noneMatch(m -> "ancient_ruins:secret_vault".equals(m.get("registry_id"))));

        // Verify perceived object & sanitized lookup descriptor ingested
        assertTrue(bundle.activeEvidence().stream().anyMatch(e -> "perceived_object".equals(e.kind())));
        assertTrue(bundle.activeEvidence().stream().anyMatch(e -> "external_lookup_descriptor".equals(e.kind())));

        // Verify installed mods summary bounded <= 16 and prioritizes relevant mods
        PlanningEvidenceItem modsEv = bundle.activeEvidence().stream()
                .filter(e -> "installed_mods".equals(e.kind()))
                .findFirst()
                .orElse(null);
        assertNotNull(modsEv, "Installed mods summary must be present");
        assertEquals(Boolean.TRUE, modsEv.data().get("truncated"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> modRows = (List<Map<String, Object>>) modsEv.data().get("mods");
        assertEquals(16, modRows.size(), "Installed mods summary must be capped at <= 16");
        assertTrue(modRows.stream().anyMatch(m -> "astral_magic".equals(m.get("mod_id"))));
        assertTrue(modRows.stream().anyMatch(m -> "ancient_ruins".equals(m.get("mod_id"))));

        // Verify grounded non-crafting exploration seed respects COMPLETED_UNKNOWN & invents zero coords
        assertTrue(bundle.proposedRoutes().stream().anyMatch(r ->
                "exploration".equals(r.objectiveKind())
                        && r.targetItemsOrDevices().contains("ancient_ruins:sunken_shrine")
                        && !r.unknownPrerequisites().isEmpty()));
        assertFalse(bundle.groundedReplyZh().matches("(?s).*x\\s*=\\s*-?\\d+.*"));
        assertFalse(bundle.groundedReplyZh().contains("COMPLETED_UNKNOWN"),
                "Raw enum token COMPLETED_UNKNOWN must not leak into player-facing Chinese reply");
    }

    @Test
    void genericCrossModSynergyDiscoveryAcrossUnseenSyntheticNamespacesWithoutNameGuessing() {
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();

        // Synthetic unseen mods: mod_a -> #c:magic_catalysts -> mod_b:ritual_lens
        RecipeRecord modBRecipe = new RecipeRecord(
                "mod_b:ritual_lens_recipe",
                "minecraft:crafting_shaped",
                "mod_b",
                "Crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.tag(0, "c:magic_catalysts",
                                List.of(IngredientAlternative.of("mod_a:sun_petal", "日光花瓣")), 1),
                        RecipeIngredientSpec.item(1, "minecraft:glass", "玻璃", 2)),
                List.of(new RecipeOutputSpec("mod_b:ritual_lens", "仪式透镜", 1, Map.of(), false)),
                false, false, List.of(), "test");

        // Farming mod -> cooking mod tag link: mod_farm:golden_berry -> #c:crops/sweet -> mod_cook:hearty_tart
        RecipeRecord modCookRecipe = new RecipeRecord(
                "mod_cook:hearty_tart_recipe",
                "minecraft:crafting_shapeless",
                "mod_cook",
                "Crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.tag(0, "c:crops/sweet",
                        List.of(IngredientAlternative.of("mod_farm:golden_berry", "金浆果")), 2)),
                List.of(new RecipeOutputSpec("mod_cook:hearty_tart", "丰盛果挞", 1, Map.of(), false)),
                false, false, List.of(), "test");

        // Observed item from mod_obs used by mod_art recipe
        RecipeRecord modArtRecipe = new RecipeRecord(
                "mod_art:star_prism_recipe",
                "minecraft:crafting_shaped",
                "mod_art",
                "Crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "mod_obs:ancient_dust", "远古星尘", 1)),
                List.of(new RecipeOutputSpec("mod_art:star_prism", "星芒棱镜", 1, Map.of(), false)),
                false, false, List.of(), "test");

        // Pack-modified alternative path bridging mod_a into vanilla minecraft:compass
        RecipeRecord packModRecipe = new RecipeRecord(
                "pack_tweaks:alt_compass",
                "minecraft:crafting_shaped",
                "pack_tweaks",
                "Crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.tag(0, "c:magic_catalysts",
                        List.of(IngredientAlternative.of("mod_a:sun_petal", "日光花瓣")), 1)),
                List.of(new RecipeOutputSpec("minecraft:compass", "指南针", 1, Map.of(), false)),
                true, true, List.of(), "datapack");

        // Similar-named UNRELATED items in mod_x and mod_y with ZERO shared tag or recipe!
        RecipeRecord modYUnrelated = new RecipeRecord(
                "mod_y:crystal_block",
                "minecraft:crafting_shaped",
                "mod_y",
                "Crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.item(0, "mod_y:arcane_crystal_shard", "奥术水晶碎片", 4)),
                List.of(new RecipeOutputSpec("mod_y:arcane_crystal_block", "奥术水晶块", 1, Map.of(), false)),
                false, false, List.of(), "test");

        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L,
                NOW_MS,
                List.of(
                        new ItemIdentity("mod_a:sun_petal", "mod_a", "sun_petal", "日光花瓣", "", List.of("c:magic_catalysts"), true),
                        new ItemIdentity("mod_b:ritual_lens", "mod_b", "ritual_lens", "仪式透镜", "", List.of(), true),
                        new ItemIdentity("mod_farm:golden_berry", "mod_farm", "golden_berry", "金浆果", "", List.of("c:crops/sweet"), true),
                        new ItemIdentity("mod_cook:hearty_tart", "mod_cook", "hearty_tart", "丰盛果挞", "", List.of(), true),
                        new ItemIdentity("mod_obs:ancient_dust", "mod_obs", "ancient_dust", "远古星尘", "", List.of(), true),
                        new ItemIdentity("mod_art:star_prism", "mod_art", "star_prism", "星芒棱镜", "", List.of(), true),
                        new ItemIdentity("mod_x:arcane_crystal", "mod_x", "arcane_crystal", "奥术水晶", "", List.of("mod_x:only_x"), true),
                        new ItemIdentity("mod_y:arcane_crystal_shard", "mod_y", "arcane_crystal_shard", "奥术水晶碎片", "", List.of("mod_y:only_y"), true)),
                Map.of(
                        "c:magic_catalysts", List.of("mod_a:sun_petal"),
                        "c:crops/sweet", List.of("mod_farm:golden_berry")),
                List.of(modBRecipe, modCookRecipe, modArtRecipe, packModRecipe, modYUnrelated),
                List.of(),
                true,
                List.of(),
                List.of(
                        InstalledModMetadata.minimal("mod_a", "Mod A", "1.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("mod_b", "Mod B", "1.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("mod_farm", "Mod Farm", "1.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("mod_cook", "Mod Cook", "1.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("mod_x", "Mod X", "1.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("mod_y", "Mod Y", "1.0", "1.21.1", "neoforge", true))));

        List<ItemStackData> stacks = List.of(
                ItemStackData.of("mod_a:sun_petal", "日光花瓣", 3, 0, 0, List.of(), Map.of()),
                ItemStackData.of("mod_farm:golden_berry", "金浆果", 4, 0, 0, List.of(), Map.of()),
                ItemStackData.of("mod_x:arcane_crystal", "奥术水晶", 5, 0, 0, List.of(), Map.of()));

        List<ExplorationObservation> observations = List.of(
                new ExplorationObservation(
                        ExplorationObservation.ObservationKind.ITEM_OBSERVED,
                        "mod_obs:ancient_dust", "远古星尘", "mod_obs", "minecraft:overworld",
                        "minecraft:plains", ExplorationObservation.EncounterState.OBSERVED,
                        VisibilityLevel.PUBLIC, NOW_MS - 10_000L, NOW_MS, 1, "seen in ruin"),
                new ExplorationObservation(
                        ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED,
                        "mod_a:sun_altar", "日光祭坛遗迹", "mod_a", "minecraft:overworld",
                        "minecraft:plains", ExplorationObservation.EncounterState.COMPLETED_UNKNOWN,
                        VisibilityLevel.PUBLIC, NOW_MS - 20_000L, NOW_MS, 1, "visited"));

        List<PlanningEvidenceItem> synergies = CrossModSynergyDiscovery.discover(
                knowledge,
                stacks,
                Map.of(
                        modBRecipe.recipeId(), modBRecipe,
                        modCookRecipe.recipeId(), modCookRecipe,
                        packModRecipe.recipeId(), packModRecipe,
                        modYUnrelated.recipeId(), modYUnrelated),
                Map.of(
                        "c:magic_catalysts", Set.of("mod_a:sun_petal"),
                        "c:crops/sweet", Set.of("mod_farm:golden_berry")),
                observations,
                List.of(),
                knowledge.listInstalledMods(),
                NOW_MS);

        assertFalse(synergies.isEmpty());
        assertTrue(synergies.size() <= CrossModSynergyDiscovery.MAX_SYNERGIES);
        assertTrue(synergies.stream().allMatch(s ->
                "cross_mod_synergy".equals(s.kind()) && s.status() == EvidenceStatus.VERIFIED_CURRENT));

        // mod_a -> #c:magic_catalysts -> mod_b:ritual_lens (with related mod_a:sun_altar observation!)
        assertTrue(synergies.stream().anyMatch(s ->
                "mod_a:sun_petal".equals(s.data().get("source_item_id"))
                        && "#c:magic_catalysts".equals(s.data().get("via_tag"))
                        && "mod_b:ritual_lens_recipe".equals(s.data().get("recipe_id"))
                        && "mod_a:sun_altar".equals(s.data().get("related_observation_id"))));

        // mod_farm -> #c:crops/sweet -> mod_cook:hearty_tart
        assertTrue(synergies.stream().anyMatch(s ->
                "mod_farm:golden_berry".equals(s.data().get("source_item_id"))
                        && "#c:crops/sweet".equals(s.data().get("via_tag"))
                        && "mod_cook:hearty_tart_recipe".equals(s.data().get("recipe_id"))));

        // Observed mod_obs:ancient_dust -> mod_art:star_prism
        assertTrue(synergies.stream().anyMatch(s ->
                "mod_obs:ancient_dust".equals(s.data().get("source_item_id"))
                        && "mod_art:star_prism_recipe".equals(s.data().get("recipe_id"))));

        // Pack-modified alternative path
        assertTrue(synergies.stream().anyMatch(s ->
                Boolean.TRUE.equals(s.data().get("pack_modified"))
                        && "pack_tweaks:alt_compass".equals(s.data().get("recipe_id"))));

        // ZERO false synergy between similar-named mod_x:arcane_crystal and mod_y:arcane_crystal_shard!
        assertTrue(synergies.stream().noneMatch(s ->
                "mod_x".equals(s.data().get("source_namespace"))
                        || "mod_y".equals(s.data().get("target_namespace"))),
                "Must NEVER assume cross-mod compatibility merely from similar item names");
    }

    @Test
    void zeroIndustrialSuggestionsWhenModpackHasNoIndustrialMods() {
        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(() -> NOW_MS, vis);
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);
        FilePlanningMemoryStore mem = FilePlanningMemoryStore.inMemory();

        RecipeRecord ritualRecipe = new RecipeRecord(
                "astral_magic:star_wand_ritual",
                "astral_magic:ritual_infusion",
                "astral_magic",
                "Ritual",
                RecipeSupportLevel.PARTIAL,
                List.of(RecipeIngredientSpec.item(0, "astral_magic:star_shard", "星光碎片", 2)),
                List.of(new RecipeOutputSpec("astral_magic:star_wand", "星辉魔杖", 1, Map.of(), false)),
                false, false, List.of("altar_multiblock"), "astral_magic");

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L,
                NOW_MS,
                List.of(
                        new ItemIdentity("astral_magic:star_shard", "astral_magic", "star_shard", "星光碎片", "", List.of(), true),
                        new ItemIdentity("astral_magic:star_wand", "astral_magic", "star_wand", "星辉魔杖", "", List.of(), true),
                        new ItemIdentity("botanical_farm:sun_seed", "botanical_farm", "sun_seed", "向日草种", "", List.of(), true)),
                Map.of(),
                List.of(ritualRecipe),
                List.of(),
                true,
                List.of(),
                List.of(
                        InstalledModMetadata.minimal("astral_magic", "Astral Magic", "1.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("ancient_ruins", "Ancient Ruins", "1.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("botanical_farm", "Botanical Farm", "1.0", "1.21.1", "neoforge", true))));

        exploration.recordObservation(SESSION, new ExplorationObservation(
                ExplorationObservation.ObservationKind.STRUCTURE_OBSERVED,
                "ancient_ruins:moonlit_tower", "月光高塔遗迹", "ancient_ruins",
                "minecraft:overworld", "minecraft:forest",
                ExplorationObservation.EncounterState.COMPLETED_UNKNOWN,
                VisibilityLevel.PUBLIC, NOW_MS - 120_000L, NOW_MS - 60_000L, 1, "observed"));

        AdventurePlanningService service = new AdventurePlanningService(
                knowledge, inv, vis, mem, exploration, new DefaultExternalKnowledgeLookupService(),
                PlanningToolExecutorPort.NONE, RouteAdmissionValidatorPort.NONE);

        TurnGameContextCapture ctx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        new HeldItemSnapshot(false, "astral_magic:star_shard", "星光碎片", 2, 0, 0, List.of(), Map.of()),
                        "minecraft:overworld", NOW_MS),
                null,
                List.of(),
                List.of(
                        ItemStackData.of("astral_magic:star_shard", "星光碎片", 2, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("botanical_farm:sun_seed", "向日草种", 4, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, NOW_MS, "minecraft:overworld", List.of());

        PlanningTurnBundle bundle = service.preparePlanningTurn(
                "req-no-ind", SESSION, "Can we start learning magic?", ctx, emptyBundle("GENERAL_MODPACK"));

        assertTrue(bundle.planningActive());
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, bundle.goalAction());
        assertFalse(bundle.proposedRoutes().isEmpty());
        // ZERO industrial / factory / machine recommendations!
        assertTrue(bundle.proposedRoutes().stream().noneMatch(r ->
                "industry".equalsIgnoreCase(r.orientation())
                        || "processing".equalsIgnoreCase(r.orientation())
                        || r.title().contains("工厂")
                        || r.title().contains("产线")
                        || r.title().contains("加工机器")),
                "Non-industrial modpack must generate ZERO industrial/machine recommendations");
        // Must include grounded magic / exploration routes!
        assertTrue(bundle.proposedRoutes().stream().anyMatch(r -> "magic".equals(r.objectiveKind())));
        assertTrue(bundle.proposedRoutes().stream().anyMatch(r -> "exploration".equals(r.objectiveKind())));
    }

    @Test
    void broadOpenEndedQuestionsActivatePlanningWhileDirectFactualQueriesStayPassthrough() {
        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);
        FilePlanningMemoryStore mem = FilePlanningMemoryStore.inMemory();
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L, NOW_MS,
                List.of(new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of(), true)),
                Map.of(), List.of(), List.of(), true, List.of(), List.of()));
        AdventurePlanningService service = new AdventurePlanningService(knowledge, inv, vis, mem);

        TurnGameContextCapture ctx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        new HeldItemSnapshot(false, "minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                        "minecraft:overworld", NOW_MS),
                null, List.of(),
                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, NOW_MS, "minecraft:overworld", List.of());

        // Broad & specific open-ended triggers (ZH + EN) MUST activate planning
        for (String openPrompt : List.of(
                "我现在该干什么？",
                "What should I do next?",
                "What is this crystal for?",
                "Can we do something with all this loot?",
                "Should we explore that ruin again?",
                "Can we start learning magic?",
                "I don't want to build machines. What else can we do?")) {
            String simulatedKind = openPrompt.contains("crystal") ? "HELD_ITEM" : "GENERAL_MODPACK";
            PlanningTurnBundle res = service.preparePlanningTurn(
                    "req-open", SESSION, openPrompt, ctx, emptyBundle(simulatedKind));
            assertTrue(res.planningActive(), "Expected planning active for: " + openPrompt);
        }

        // Anti-machine prompt specifically routes to REJECT with anti-factory preference honored
        PlanningTurnBundle antiMachine = service.preparePlanningTurn(
                "req-anti", SESSION, "I don't want to build machines. What else can we do?",
                ctx, emptyBundle("GENERAL_MODPACK"));
        assertEquals(PlanningGoalAction.REJECT, antiMachine.goalAction());
        assertTrue(antiMachine.proposedRoutes().stream().noneMatch(r -> "industry".equals(r.orientation())));

        // Direct J3 / J3.2 / Team B factual lookups MUST stay passthrough
        KnowledgeEvidenceBundle matchedMixerBundle = new KnowledgeEvidenceBundle(
                "MACHINE_PROCESSING", "create:mechanical_mixer",
                DataFreshness.verifiedCurrent(NOW_MS, "test"), CompletenessInfo.complete(1),
                List.of(new ItemIdentity("create:mechanical_mixer", "create", "mechanical_mixer", "动力搅拌器", "", List.of(), true)),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                false, List.of(), List.of(), List.of());
        assertFalse(service.preparePlanningTurn(
                "req-p1", SESSION, "铁镐怎么合成？", ctx, emptyBundle("CRAFTING_RECIPE")).planningActive());
        assertFalse(service.preparePlanningTurn(
                "req-p2", SESSION, "动力搅拌器能做什么？", ctx, matchedMixerBundle).planningActive());
        assertFalse(service.preparePlanningTurn(
                "req-p3", SESSION, "我背包里有几个铁锭？", ctx, emptyBundle("ITEM_COUNT")).planningActive());
        assertFalse(service.preparePlanningTurn(
                "req-p4", SESSION, "What is this?", ctx, emptyBundle("HELD_ITEM")).planningActive());
        assertFalse(service.preparePlanningTurn(
                "req-p5", SESSION, "What is this creature?", ctx, emptyBundle("HELD_ITEM")).planningActive());
        assertFalse(service.preparePlanningTurn(
                "req-p6", SESSION, "What is this item used for?", ctx, emptyBundle("ITEM_USES")).planningActive());
    }

    @Test
    void naturalGoalRecallMaterialCheckAndCancellationLifecycle(@TempDir Path tempDir) {
        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir);
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);

        RecipeRecord shieldRecipe = new RecipeRecord(
                "minecraft:shield",
                "minecraft:crafting_shaped",
                "minecraft",
                "Crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(
                        RecipeIngredientSpec.item(0, "minecraft:iron_ingot", "铁锭", 1),
                        RecipeIngredientSpec.tag(1, "minecraft:planks",
                                List.of(IngredientAlternative.of("minecraft:oak_planks", "橡木木板")), 6)),
                List.of(new RecipeOutputSpec("minecraft:shield", "盾牌", 1, Map.of(), false)),
                false, false, List.of(), "vanilla");

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L, NOW_MS,
                List.of(
                        new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of(), true),
                        new ItemIdentity("minecraft:oak_planks", "minecraft", "oak_planks", "橡木木板", "", List.of("minecraft:planks"), true),
                        new ItemIdentity("minecraft:shield", "minecraft", "shield", "盾牌", "", List.of(), true)),
                Map.of("minecraft:planks", List.of("minecraft:oak_planks")),
                List.of(shieldRecipe), List.of(), true, List.of(), List.of()));

        // Persist an active accepted goal + a paused goal
        PersistedGoalRecord activeGoal = new PersistedGoalRecord(
                "craft-shield", "craft-shield", "合成盾牌",
                PlanningGoalStatus.ACCEPTED, true, "格挡保命",
                List.of("ev-bag"), List.of("铁锭 x1"), List.of("缺少橡木木板 x4"),
                "收集木板后在工作台合成盾牌", "", NOW_MS - 60_000L, NOW_MS - 60_000L,
                RouteOrigin.DETERMINISTIC_JAVA, "survival", List.of(), List.of());
        assertTrue(store.applyGuardedMutation(
                SESSION,
                com.aria.companion.protocol.PendingMemoryMutation.confirmSelectedGoal(SESSION, "req-init", activeGoal, true),
                true).applied());

        AdventurePlanningService service = new AdventurePlanningService(knowledge, inv, vis, store, () -> NOW_MS, 12, 12, 3, 12_288);

        // Historical chest has extra planks (unopened!), carried only has 1 iron + 2 planks (short 4 planks)
        inv.recordContainerObservation(SESSION, ObservedContainerRecord.historical(
                ContainerIdentity.single(SESSION.saveId(), SESSION.playerUuid(), "minecraft:overworld", 10, 64, 10, "chest", "营地箱子"),
                NOW_MS - 300_000L,
                List.of(ItemStackData.of("minecraft:oak_planks", "橡木木板", 10, 0, 0, List.of(), Map.of()))));

        TurnGameContextCapture shortCtx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        new HeldItemSnapshot(false, "minecraft:iron_ingot", "铁锭", 1, 0, 0, List.of(), Map.of()),
                        "minecraft:overworld", NOW_MS),
                null, List.of(),
                List.of(
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 1, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 2, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, NOW_MS, "minecraft:overworld", List.of());

        // 1. Active goal recall (ZH & EN) -> local zero-cloud fast path, never overwrites goal!
        for (String recallQ : List.of(
                "之前我们准备做什么来着？",
                "我们之前定的目标是什么？",
                "What were we working on?",
                "What's my current goal?")) {
            PlanningTurnBundle recall = service.preparePlanningTurn(
                    "req-recall", SESSION, recallQ, shortCtx, emptyBundle("GENERAL_MODPACK"));
            assertTrue(recall.planningActive(), "Recall must activate planning: " + recallQ);
            assertEquals(PlanningGoalAction.NONE, recall.goalAction());
            assertTrue(recall.handleLocallyWithoutCloud(), "Pure recall must use 0-cloud local path");
            assertEquals(0, recall.turnCloudCallsExpected());
            assertNull(recall.pendingMutation(), "Recall must never overwrite persisted goals");
            assertTrue(recall.groundedReplyZh().contains("合成盾牌"), "Recall must report active goal truthfully");
        }

        // 2. Material check (ZH & EN) with shortfall + unopened historical chest -> does NOT mark complete or double-count!
        for (String matQ : List.of("现在材料够了吗？", "Do we have enough materials now?")) {
            PlanningTurnBundle matCheck = service.preparePlanningTurn(
                    "req-mat-short", SESSION, matQ, shortCtx, emptyBundle("MATERIAL_SHORTFALL"));
            assertTrue(matCheck.planningActive(), "Material check with active goal must activate planning: " + matQ);
            assertNull(matCheck.persistedGoalId(), "Material check must never overwrite or complete goal");
            assertTrue(matCheck.groundedReplyZh().contains("合成盾牌"));
            assertTrue(matCheck.groundedReplyZh().contains("不足") || matCheck.groundedReplyZh().contains("缺少"),
                    "Must honestly report carried shortfall vs unreopened historical chest: " + matCheck.groundedReplyZh());
        }

        // 2b. Material check when carried inventory actually has all required materials -> reports ready WITHOUT auto-completing!
        TurnGameContextCapture enoughCtx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        new HeldItemSnapshot(false, "minecraft:iron_ingot", "铁锭", 1, 0, 0, List.of(), Map.of()),
                        "minecraft:overworld", NOW_MS),
                null, List.of(),
                List.of(
                        ItemStackData.of("minecraft:iron_ingot", "铁锭", 1, 0, 0, List.of(), Map.of()),
                        ItemStackData.of("minecraft:oak_planks", "橡木木板", 6, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, NOW_MS, "minecraft:overworld", List.of());
        PlanningTurnBundle matReady = service.preparePlanningTurn(
                "req-mat-ready", SESSION, "现在材料够了吗？", enoughCtx, emptyBundle("MATERIAL_SHORTFALL"));
        assertTrue(matReady.planningActive());
        assertNull(matReady.persistedGoalId());
        assertTrue(matReady.groundedReplyZh().contains("齐全"),
                "Should confirm verified carried materials are ready: " + matReady.groundedReplyZh());
        assertTrue(matReady.groundedReplyZh().contains("不会在未确认前自动标记完成"),
                "Must explicitly state it never auto-completes without player confirmation");
        assertEquals(PlanningGoalStatus.ACCEPTED, store.loadSnapshot(SESSION).activeAcceptedGoals().get(0).status());

        // 2c. Material check when carried inventory is UNKNOWN -> never claims ready or complete!
        TurnGameContextCapture unknownCtx = new TurnGameContextCapture(
                MainHandCaptureResult.unavailable("inventory_unavailable"),
                null, List.of(), List.of(), EvidenceStatus.UNKNOWN,
                "none", "", "", null, null, null, null, null, NOW_MS, "minecraft:overworld", List.of("carried_unknown"));
        PlanningTurnBundle matUnk = service.preparePlanningTurn(
                "req-mat-unk", SESSION, "Do we have enough materials now?", unknownCtx, emptyBundle("MATERIAL_SHORTFALL"));
        assertTrue(matUnk.planningActive());
        assertTrue(matUnk.groundedReplyZh().contains("待核实") || matUnk.groundedReplyZh().contains("未知"));

        // 3. Natural cancellation ("算了，不做这个了。") -> CANCEL_GOAL -> REJECTED, survives reload!
        PlanningTurnBundle cancel = service.preparePlanningTurn(
                "req-cancel-natural", SESSION, "算了，不做这个了。", shortCtx, emptyBundle("GENERAL_MODPACK"));
        assertTrue(cancel.planningActive());
        assertEquals("CANCEL_GOAL", cancel.planningIntent());
        assertEquals(PlanningGoalAction.REJECT, cancel.goalAction());
        assertNull(cancel.persistedGoalId());
        assertTrue(cancel.handleLocallyWithoutCloud());
        assertNotNull(cancel.pendingMutation());
        assertTrue(store.applyGuardedMutation(SESSION, cancel.pendingMutation(), true).applied());

        // Reload from fresh store -> cancelled goal MUST NOT return as active!
        FilePlanningMemoryStore reloaded = new FilePlanningMemoryStore(tempDir);
        PlanningMemoryPort.SavePlayerPlanningSnapshot afterReload = reloaded.loadSnapshot(SESSION);
        assertTrue(afterReload.activeAcceptedGoals().isEmpty(), "Cancelled goal must never silently return across reload");

        // Also check other natural cancellation phrasings classify to CANCEL_GOAL
        for (String phrase : List.of("算了不做这个了", "不打算做了", "drop this goal", "forget that plan")) {
            assertEquals(
                    PlanningIntentClassifier.Intent.CANCEL_GOAL,
                    PlanningIntentClassifier.classifySnapshotTurn(phrase, PlanningSnapshotInput.ExplicitDecisionDelta.none(), false, true, false),
                    "Expected CANCEL_GOAL for: " + phrase);
        }
    }

    @Test
    void novelAiRouteSelectionPersistsFullMetadataAndNeverRefusedByCompanionPersonality(@TempDir Path tempDir) {
        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        FilePlanningMemoryStore store = new FilePlanningMemoryStore(tempDir);
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();

        PlannedRouteCandidate aiMagicRoute = new PlannedRouteCandidate(
                "ai-astral-ritual-lens",
                1,
                "借助星辉祭坛合成仪式透镜",
                "magic",
                "开启 Astral Magic 初期法术共鸣，大幅提升夜间探索视野与续航。",
                "祭坛露天与星光充能条件需实地验证。",
                List.of("mod_b:ritual_lens"),
                List.of("随身已有 mod_a:sun_petal 可跨模组满足 #c:magic_catalysts"),
                List.of("确认露天祭坛方块摆放"),
                "在空地摆放祭坛核心并放入日光花瓣试启动。",
                RouteFeasibilityState.equipOrExploreVerified(),
                List.of("ev-synergy-1"),
                15,
                false,
                "",
                RouteOrigin.AI_COMBINED,
                "magic",
                List.of("ext-doc-astral-1"),
                List.of("mod_a:sun_petal x2"),
                List.of("minecraft:glass x2"),
                List.of("需确认夜间露天祭坛光照条件"),
                List.of(),
                "ai_combined");

        PlannedRouteCandidate aiRuinRoute = new PlannedRouteCandidate(
                "ai-revisit-sunken-shrine",
                2,
                "重访沉没神殿遗迹排查未探索密室",
                "exploration",
                "沿先前发现的遗迹继续探索未知区域。",
                "内部完成度未知且无精确坐标。",
                List.of("ancient_ruins:sunken_shrine"),
                List.of("已观测过该遗迹"),
                List.of("准备照明与食物"),
                "携带火把沿先前路线回到遗迹周边勘察。",
                RouteFeasibilityState.equipOrExploreVerified(),
                List.of("ev-live-exploration"),
                15,
                true,
                "",
                RouteOrigin.AI_LOCAL_GROUNDED,
                "exploration",
                List.of(),
                List.of(),
                List.of(),
                List.of("该遗迹探索完成度目前未知"),
                List.of(),
                "ai_local_grounded");

        // Verify ALL 3 companion personalities accept valid player selections without refusal
        for (String companion : List.of("aria", "ember", "lyra")) {
            FilePlanningMemoryStore compStore = FilePlanningMemoryStore.inMemory();
            compStore.recordSessionProposals(SESSION, companion, new SessionProposalState(
                    SESSION.sessionId(), SESSION.saveId(), SESSION.playerUuid(),
                    "req-prop-" + companion, NOW_MS, List.of(aiMagicRoute, aiRuinRoute)));
            AdventurePlanningService svc = new AdventurePlanningService(knowledge, inv, vis, compStore);

            PlanningTurnBundle select = svc.planFromSnapshot(new PlanningSnapshotInput(
                    "req-sel-" + companion, SESSION, "就做第一个吧。", companion,
                    PlayerPreferenceProfile.empty(companion),
                    "player_spent_80_percent_time_in_factories_telemetry_ignored",
                    List.of(), List.of(), false, EvidenceStatus.VERIFIED_CURRENT,
                    List.of(), List.of(), PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                    List.of(), NOW_MS, PlanningQueryBudget.empty()));

            assertEquals(PlanningGoalAction.PERSIST_SELECTED, select.goalAction(),
                    "Companion " + companion + " must never refuse a valid player decision");
            assertEquals("ai-astral-ritual-lens", select.persistedGoalId());
            assertNotNull(select.pendingMutation());
            PersistedGoalRecord rec = select.pendingMutation().goalToUpsert();
            assertNotNull(rec);
            assertEquals(RouteOrigin.AI_COMBINED, rec.routeOrigin());
            assertEquals("magic", rec.objectiveKind());
            assertEquals(List.of("ext-doc-astral-1"), rec.externalEvidenceRefs());
            assertEquals(List.of("需确认夜间露天祭坛光照条件"), rec.unknownPrerequisites());
            assertTrue(select.guardNotes().contains("ignored_play_frequency_telemetry"),
                    "Play-frequency telemetry must be explicitly ignored");
        }

        // Verify natural topic choice ("还是先去那个遗迹。") resolves & persists onto real disk store!
        store.recordSessionProposals(SESSION, new SessionProposalState(
                SESSION.sessionId(), SESSION.saveId(), SESSION.playerUuid(),
                "req-prop-disk", NOW_MS, List.of(aiMagicRoute, aiRuinRoute)));
        AdventurePlanningService diskService = new AdventurePlanningService(knowledge, inv, vis, store, () -> NOW_MS, 12, 12, 3, 12_288);

        PlanningTurnBundle ruinSelect = diskService.planFromSnapshot(new PlanningSnapshotInput(
                "req-sel-ruin", SESSION, "还是先去那个遗迹。", "aria",
                PlayerPreferenceProfile.empty("aria"), "", List.of(), List.of(),
                false, EvidenceStatus.VERIFIED_CURRENT, List.of(), List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(), List.of(), NOW_MS, PlanningQueryBudget.empty()));
        assertEquals("SELECT_GOAL", ruinSelect.planningIntent());
        assertEquals(PlanningGoalAction.PERSIST_SELECTED, ruinSelect.goalAction());
        assertEquals("ai-revisit-sunken-shrine", ruinSelect.persistedGoalId());
        assertNotNull(ruinSelect.pendingMutation());
        assertTrue(store.applyGuardedMutation(SESSION, ruinSelect.pendingMutation(), true).applied());

        // Reload from disk and verify AI route provenance survived cleanly
        FilePlanningMemoryStore reloadedStore = new FilePlanningMemoryStore(tempDir);
        List<PersistedGoalRecord> activeAfterReload = reloadedStore.loadSnapshot(SESSION).activeAcceptedGoals();
        assertEquals(1, activeAfterReload.size());
        assertEquals("ai-revisit-sunken-shrine", activeAfterReload.get(0).routeId());
        assertEquals(RouteOrigin.AI_LOCAL_GROUNDED, activeAfterReload.get(0).routeOrigin());
        assertEquals("exploration", activeAfterReload.get(0).objectiveKind());
        assertEquals(List.of("该遗迹探索完成度目前未知"), activeAfterReload.get(0).unknownPrerequisites());

        // Verify EN natural selection ("Let's do the second one.") also selects ordinal #2 cleanly
        FilePlanningMemoryStore enStore = FilePlanningMemoryStore.inMemory();
        enStore.recordSessionProposals(SESSION, new SessionProposalState(
                SESSION.sessionId(), SESSION.saveId(), SESSION.playerUuid(),
                "req-prop-en", NOW_MS, List.of(aiMagicRoute, aiRuinRoute)));
        AdventurePlanningService enSvc = new AdventurePlanningService(knowledge, inv, vis, enStore);
        PlanningTurnBundle enSelect = enSvc.planFromSnapshot(new PlanningSnapshotInput(
                "req-sel-en", SESSION, "Let's do the second one.", "aria",
                PlayerPreferenceProfile.empty("aria"), "", List.of(), List.of(),
                false, EvidenceStatus.VERIFIED_CURRENT, List.of(), List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(), List.of(), NOW_MS, PlanningQueryBudget.empty()));
        assertEquals(PlanningGoalAction.PERSIST_SELECTED, enSelect.goalAction());
        assertEquals("ai-revisit-sunken-shrine", enSelect.persistedGoalId());
    }

    @Test
    void livePreparePlanningTurnIntegratesCrossModSynergyDiscoveryEndToEnd() {
        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(() -> NOW_MS, vis);
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);
        FilePlanningMemoryStore mem = FilePlanningMemoryStore.inMemory();

        RecipeRecord ritualLens = new RecipeRecord(
                "mod_b:ritual_lens_recipe",
                "minecraft:crafting_shaped",
                "mod_b",
                "Crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(RecipeIngredientSpec.tag(0, "c:magic_catalysts",
                        List.of(IngredientAlternative.of("mod_a:sun_petal", "日光花瓣")), 1)),
                List.of(new RecipeOutputSpec("mod_b:ritual_lens", "仪式透镜", 1, Map.of(), false)),
                false, false, List.of(), "mod_b");

        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L, NOW_MS,
                List.of(
                        new ItemIdentity("mod_a:sun_petal", "mod_a", "sun_petal", "日光花瓣", "", List.of("c:magic_catalysts"), true),
                        new ItemIdentity("mod_b:ritual_lens", "mod_b", "ritual_lens", "仪式透镜", "", List.of(), true)),
                Map.of("c:magic_catalysts", List.of("mod_a:sun_petal")),
                List.of(ritualLens), List.of(), true, List.of(),
                List.of(
                        InstalledModMetadata.minimal("mod_a", "Mod A", "1.0", "1.21.1", "neoforge", true),
                        InstalledModMetadata.minimal("mod_b", "Mod B", "1.0", "1.21.1", "neoforge", true))));

        AdventurePlanningService service = new AdventurePlanningService(
                knowledge, inv, vis, mem, exploration, new DefaultExternalKnowledgeLookupService(),
                PlanningToolExecutorPort.NONE, RouteAdmissionValidatorPort.NONE);

        TurnGameContextCapture ctx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        new HeldItemSnapshot(false, "mod_a:sun_petal", "日光花瓣", 2, 0, 0, List.of(), Map.of()),
                        "minecraft:overworld", NOW_MS),
                null, List.of(),
                List.of(ItemStackData.of("mod_a:sun_petal", "日光花瓣", 2, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null, NOW_MS, "minecraft:overworld", List.of());

        PlanningTurnBundle bundle = service.preparePlanningTurn(
                "req-e2e-syn", SESSION, "Can we do something with all this loot?", ctx, emptyBundle("GENERAL_MODPACK"));

        assertTrue(bundle.planningActive());
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, bundle.goalAction());
        assertTrue(bundle.activeEvidence().stream().anyMatch(e ->
                "cross_mod_synergy".equals(e.kind())
                        && e.status() == EvidenceStatus.VERIFIED_CURRENT
                        && "#c:magic_catalysts".equals(e.data().get("via_tag"))
                        && "mod_b:ritual_lens_recipe".equals(e.data().get("recipe_id"))),
                "Live planning turn must emit verified cross_mod_synergy evidence");
        assertTrue(bundle.citedEvidenceIds().stream().anyMatch(id -> id.startsWith("ev-synergy-")),
                "Cross-mod synergy evidence ID must be cited on the turn bundle");
    }

    @Test
    void propagatesExternalRetrievalAvailabilityFromToolExecutorAndReflectsDynamicSetter() {
        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(() -> NOW_MS, vis);
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);
        DefaultExternalKnowledgeLookupService lookupService = new DefaultExternalKnowledgeLookupService();
        FilePlanningMemoryStore mem = FilePlanningMemoryStore.inMemory();
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L,
                NOW_MS,
                List.of(new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of(), true)),
                Map.of(),
                List.of(),
                List.of(),
                true,
                List.of(),
                List.of()));

        TurnGameContextCapture ctx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        new HeldItemSnapshot(false, "minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                        "minecraft:overworld",
                        NOW_MS),
                null,
                List.of(),
                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                NOW_MS,
                "minecraft:overworld",
                List.of());

        PlanningSnapshotInput snapshotInput = new PlanningSnapshotInput(
                "req-ext-flag-snap",
                SESSION,
                "我现在该干什么？",
                "aria",
                PlayerPreferenceProfile.empty("aria"),
                "",
                List.of(),
                List.of(),
                false,
                EvidenceStatus.VERIFIED_CURRENT,
                List.of(),
                List.of(),
                PlanningSnapshotInput.ExplicitDecisionDelta.none(),
                List.of(),
                NOW_MS,
                PlanningQueryBudget.empty());

        DefaultPlanningToolExecutor unavailableExecutor = new DefaultPlanningToolExecutor(
                knowledge,
                inv,
                exploration,
                lookupService,
                vis,
                ExternalKnowledgeRetrievalPort.UNAVAILABLE,
                PlanningToolExecutorPort.PlanningLoopConfig.defaults(),
                () -> NOW_MS);
        FakeExternalKnowledgeRetrievalPort fakeExternalPort = FakeExternalKnowledgeRetrievalPort.available();
        DefaultPlanningToolExecutor availableExecutor = new DefaultPlanningToolExecutor(
                knowledge,
                inv,
                exploration,
                lookupService,
                vis,
                fakeExternalPort,
                PlanningToolExecutorPort.PlanningLoopConfig.defaults(),
                () -> NOW_MS);

        // 1) 8-arg constructor with ExternalKnowledgeRetrievalPort.UNAVAILABLE -> externalRetrievalAvailable == false
        AdventurePlanningService unavailableService = new AdventurePlanningService(
                knowledge,
                inv,
                vis,
                mem,
                exploration,
                lookupService,
                unavailableExecutor,
                RouteAdmissionValidatorPort.NONE);
        PlanningTurnBundle unavailLive = unavailableService.preparePlanningTurn(
                "req-ext-unavail-live", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK"));
        assertTrue(unavailLive.planningActive());
        assertFalse(unavailLive.externalRetrievalAvailable());
        PlanningTurnBundle unavailSnap = unavailableService.planFromSnapshot(snapshotInput);
        assertTrue(unavailSnap.planningActive());
        assertFalse(unavailSnap.externalRetrievalAvailable());

        // 2) 8-arg constructor with FakeExternalKnowledgeRetrievalPort (available) -> externalRetrievalAvailable == true
        AdventurePlanningService availableService = new AdventurePlanningService(
                knowledge,
                inv,
                vis,
                mem,
                exploration,
                lookupService,
                availableExecutor,
                RouteAdmissionValidatorPort.NONE);
        PlanningTurnBundle availLive = availableService.preparePlanningTurn(
                "req-ext-avail-live", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK"));
        assertTrue(availLive.planningActive());
        assertTrue(availLive.externalRetrievalAvailable());
        PlanningTurnBundle availSnap = availableService.planFromSnapshot(snapshotInput);
        assertTrue(availSnap.planningActive());
        assertTrue(availSnap.externalRetrievalAvailable());

        // Passthrough direct factual query stays inactive & false even when external retrieval is connected
        PlanningTurnBundle passthrough = availableService.preparePlanningTurn(
                "req-ext-pass", SESSION, "铁锭有什么用？", ctx, emptyBundle("ITEM_USES"));
        assertFalse(passthrough.planningActive());
        assertFalse(passthrough.externalRetrievalAvailable());

        // 3) Dynamic setToolExecutorPort(...) updates live externalRetrievalAvailable immediately (and null -> NONE/false)
        AdventurePlanningService dynamicService = new AdventurePlanningService(knowledge, inv, vis, mem);
        assertFalse(dynamicService.preparePlanningTurn(
                "req-dyn-0", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK")).externalRetrievalAvailable());

        dynamicService.setToolExecutorPort(availableExecutor);
        assertTrue(dynamicService.preparePlanningTurn(
                "req-dyn-1", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK")).externalRetrievalAvailable());
        assertTrue(dynamicService.planFromSnapshot(snapshotInput).externalRetrievalAvailable());

        // Live toggle on the underlying FakeExternalKnowledgeRetrievalPort is reflected immediately per turn
        fakeExternalPort.setAvailable(false);
        assertFalse(dynamicService.preparePlanningTurn(
                "req-dyn-2", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK")).externalRetrievalAvailable());
        fakeExternalPort.setAvailable(true);
        assertTrue(dynamicService.preparePlanningTurn(
                "req-dyn-3", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK")).externalRetrievalAvailable());

        dynamicService.setToolExecutorPort(unavailableExecutor);
        assertFalse(dynamicService.preparePlanningTurn(
                "req-dyn-4", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK")).externalRetrievalAvailable());

        dynamicService.setToolExecutorPort(null);
        assertSame(PlanningToolExecutorPort.NONE, dynamicService.toolExecutorPort());
        assertFalse(dynamicService.preparePlanningTurn(
                "req-dyn-5", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK")).externalRetrievalAvailable());
    }

    @Test
    void activeCompanionPortOverridesStaleMemoryOnPlanningAndPassthroughTurnsWhileNullPreservesLegacyMemory() {
        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        SaveScopedExplorationService exploration = new SaveScopedExplorationService(() -> NOW_MS, vis);
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);
        DefaultExternalKnowledgeLookupService lookupService = new DefaultExternalKnowledgeLookupService();
        FilePlanningMemoryStore mem = FilePlanningMemoryStore.inMemory();
        LocalModpackKnowledgeService knowledge = new LocalModpackKnowledgeService();
        knowledge.updateFromCapture(new RuntimeKnowledgeCapture(
                1L,
                NOW_MS,
                List.of(new ItemIdentity("minecraft:iron_ingot", "minecraft", "iron_ingot", "铁锭", "", List.of(), true)),
                Map.of(),
                List.of(),
                List.of(),
                true,
                List.of(),
                List.of()));

        // Seed stale "ember" companionId in FilePlanningMemoryStore.
        assertTrue(mem.applyGuardedMutation(
                SESSION,
                new PendingMemoryMutation(
                        SESSION.sessionId(),
                        SESSION.saveId(),
                        SESSION.playerUuid(),
                        "req-seed-stale-ember",
                        false,
                        null,
                        PlanningGoalAction.NONE,
                        null,
                        false,
                        "",
                        "",
                        null,
                        new PlayerPreferenceProfile(
                                "ember",
                                null,
                                List.of(),
                                List.of(),
                                List.of(),
                                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED),
                        true),
                true).applied());
        assertEquals("ember", mem.loadSnapshot(SESSION).preferences().companionId());

        TurnGameContextCapture ctx = new TurnGameContextCapture(
                MainHandCaptureResult.of(
                        new HeldItemSnapshot(false, "minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of()),
                        "minecraft:overworld",
                        NOW_MS),
                null,
                List.of(),
                List.of(ItemStackData.of("minecraft:iron_ingot", "铁锭", 4, 0, 0, List.of(), Map.of())),
                EvidenceStatus.VERIFIED_CURRENT,
                "none",
                "",
                "",
                null,
                null,
                null,
                null,
                null,
                NOW_MS,
                "minecraft:overworld",
                List.of());

        AtomicReference<PlanningCompanionId> activeRef = new AtomicReference<>(PlanningCompanionId.ARIA);
        ActiveCompanionPort activePort = session -> activeRef.get();

        // 1) Wired via 9-arg constructor: ARIA -> EMBER -> LYRA -> ARIA updates BOTH planning and passthrough turns,
        //    overriding stale FilePlanningMemoryStore("ember") including switching back to ARIA!
        AdventurePlanningService wiredService = new AdventurePlanningService(
                knowledge,
                inv,
                vis,
                mem,
                exploration,
                lookupService,
                PlanningToolExecutorPort.NONE,
                RouteAdmissionValidatorPort.NONE,
                activePort);
        assertSame(activePort, wiredService.activeCompanionPort());

        List<PlanningCompanionId> transitions = List.of(
                PlanningCompanionId.ARIA,
                PlanningCompanionId.EMBER,
                PlanningCompanionId.LYRA,
                PlanningCompanionId.ARIA);
        for (int i = 0; i < transitions.size(); i++) {
            PlanningCompanionId expected = transitions.get(i);
            activeRef.set(expected);

            PlanningTurnBundle planningBundle = wiredService.preparePlanningTurn(
                    "req-active-plan-" + i, SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK"));
            assertTrue(planningBundle.planningActive(), "Step " + i + " planning turn should be active");
            assertEquals(expected.id(), planningBundle.companionId(),
                    "Step " + i + " planning companionId must match ActiveCompanionPort=" + expected);
            assertEquals(expected.id(), planningBundle.preferences().companionId(),
                    "Step " + i + " effectivePreferences.companionId must match ActiveCompanionPort=" + expected);

            PlanningTurnBundle passthroughBundle = wiredService.preparePlanningTurn(
                    "req-active-pass-" + i, SESSION, "铁镐怎么合成？", ctx, emptyBundle("CRAFTING_RECIPE"));
            assertFalse(passthroughBundle.planningActive(), "Step " + i + " factual turn should stay passthrough");
            assertEquals(expected.id(), passthroughBundle.companionId(),
                    "Step " + i + " passthrough companionId must match ActiveCompanionPort=" + expected);
        }

        // Also seed stale "lyra" in memory and verify switching ActiveCompanionPort back to ARIA still wins.
        assertTrue(mem.applyGuardedMutation(
                SESSION,
                new PendingMemoryMutation(
                        SESSION.sessionId(),
                        SESSION.saveId(),
                        SESSION.playerUuid(),
                        "req-seed-stale-lyra",
                        false,
                        null,
                        PlanningGoalAction.NONE,
                        null,
                        false,
                        "",
                        "",
                        null,
                        new PlayerPreferenceProfile(
                                "lyra",
                                null,
                                List.of(),
                                List.of(),
                                List.of(),
                                PlayerPreferenceProfile.PROVENANCE_PLAYER_STATED),
                        true),
                true).applied());
        assertEquals("lyra", mem.loadSnapshot(SESSION).preferences().companionId());
        activeRef.set(PlanningCompanionId.ARIA);
        PlanningTurnBundle backToAriaPlan = wiredService.preparePlanningTurn(
                "req-back-aria-plan", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK"));
        PlanningTurnBundle backToAriaPass = wiredService.preparePlanningTurn(
                "req-back-aria-pass", SESSION, "铁镐怎么合成？", ctx, emptyBundle("CRAFTING_RECIPE"));
        assertTrue(backToAriaPlan.planningActive());
        assertEquals("aria", backToAriaPlan.companionId());
        assertEquals("aria", backToAriaPlan.preferences().companionId());
        assertFalse(backToAriaPass.planningActive());
        assertEquals("aria", backToAriaPass.companionId());

        // Null return from ActiveCompanionPort safely falls back to ARIA (still overriding stale memory).
        activeRef.set(null);
        assertEquals("aria", wiredService.preparePlanningTurn(
                "req-null-return-plan", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK")).companionId());
        assertEquals("aria", wiredService.preparePlanningTurn(
                "req-null-return-pass", SESSION, "铁镐怎么合成？", ctx, emptyBundle("CRAFTING_RECIPE")).companionId());

        // 2) Unwired (null ActiveCompanionPort): preserves legacy FilePlanningMemoryStore behavior!
        AdventurePlanningService legacyService = new AdventurePlanningService(knowledge, inv, vis, mem);
        assertNull(legacyService.activeCompanionPort());
        PlanningTurnBundle legacyPlan = legacyService.preparePlanningTurn(
                "req-legacy-plan", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK"));
        PlanningTurnBundle legacyPass = legacyService.preparePlanningTurn(
                "req-legacy-pass", SESSION, "铁镐怎么合成？", ctx, emptyBundle("CRAFTING_RECIPE"));
        assertTrue(legacyPlan.planningActive());
        assertEquals("lyra", legacyPlan.companionId(),
                "Unwired service must preserve legacy FilePlanningMemoryStore companionId on planning turns");
        assertEquals("lyra", legacyPlan.preferences().companionId());
        assertFalse(legacyPass.planningActive());
        assertEquals("lyra", legacyPass.companionId(),
                "Unwired service must preserve legacy FilePlanningMemoryStore companionId on passthrough turns");

        // Dynamic setter setActiveCompanionPort(port) / setActiveCompanionPort(null) switches behavior live.
        activeRef.set(PlanningCompanionId.EMBER);
        legacyService.setActiveCompanionPort(activePort);
        assertEquals("ember", legacyService.preparePlanningTurn(
                "req-dyn-wired-plan", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK")).companionId());
        assertEquals("ember", legacyService.preparePlanningTurn(
                "req-dyn-wired-pass", SESSION, "铁镐怎么合成？", ctx, emptyBundle("CRAFTING_RECIPE")).companionId());

        legacyService.setActiveCompanionPort(null);
        assertEquals("lyra", legacyService.preparePlanningTurn(
                "req-dyn-unwired-plan", SESSION, "我现在该干什么？", ctx, emptyBundle("GENERAL_MODPACK")).companionId());
        assertEquals("lyra", legacyService.preparePlanningTurn(
                "req-dyn-unwired-pass", SESSION, "铁镐怎么合成？", ctx, emptyBundle("CRAFTING_RECIPE")).companionId());
    }

    private static KnowledgeEvidenceBundle emptyBundle(String queryKind) {
        return new KnowledgeEvidenceBundle(
                queryKind,
                "",
                DataFreshness.verifiedCurrent(NOW_MS, "test"),
                CompletenessInfo.complete(0),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                false,
                List.of(),
                List.of(),
                List.of());
    }
}
