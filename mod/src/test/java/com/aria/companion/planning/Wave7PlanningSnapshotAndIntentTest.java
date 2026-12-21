package com.aria.companion.planning;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.aria.companion.inventory.SaveScopedInventoryService;
import com.aria.companion.memory.FilePlanningMemoryStore;
import com.aria.companion.protocol.CompletenessInfo;
import com.aria.companion.protocol.DataFreshness;
import com.aria.companion.protocol.EvidenceStatus;
import com.aria.companion.protocol.HeldItemSnapshot;
import com.aria.companion.protocol.IngredientAlternative;
import com.aria.companion.protocol.InstalledModMetadata;
import com.aria.companion.protocol.InventoryEvidenceSnapshot;
import com.aria.companion.protocol.ItemStackData;
import com.aria.companion.protocol.MainHandCaptureResult;
import com.aria.companion.protocol.ModpackInspectionPort.DimensionInfo;
import com.aria.companion.protocol.ModpackInspectionPort.ModSummary;
import com.aria.companion.protocol.ModpackInspectionPort.ModpackIdentity;
import com.aria.companion.protocol.ModpackInspectionPort.ModpackOverview;
import com.aria.companion.protocol.ModpackKnowledgePort;
import com.aria.companion.protocol.PlanningEvidenceItem;
import com.aria.companion.protocol.PlanningGoalAction;
import com.aria.companion.protocol.PlanningTurnBundle;
import com.aria.companion.protocol.RecipeIngredientSpec;
import com.aria.companion.protocol.RecipeRecord;
import com.aria.companion.protocol.RuntimeKnowledgeCapture;
import com.aria.companion.protocol.SessionContext;
import com.aria.companion.protocol.TurnGameContextCapture;
import com.aria.companion.tools.DefaultInformationVisibilityPolicy;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class Wave7PlanningSnapshotAndIntentTest {

    private static final long NOW_MS = 1_766_000_000_000L;
    private static final SessionContext SESSION = new SessionContext("sess-w7", "save-w7", "player-w7");

    @Test
    void liveSnapshotRanksActiveAndHighContentModsOn300ModCatalog() {
        List<InstalledModMetadata> installed = new ArrayList<>(300);
        List<ModSummary> contentSummaries = new ArrayList<>(35);

        installed.add(InstalledModMetadata.minimal("minecraft", "Minecraft", "1.21.1", "1.21.1", "neoforge", true));
        installed.add(InstalledModMetadata.minimal("neoforge", "NeoForge", "21.1.268", "1.21.1", "neoforge", true));
        installed.add(InstalledModMetadata.minimal("aria", "Aria", "0.1.0", "1.21.1", "neoforge", true));
        installed.add(InstalledModMetadata.minimal("tiny_active", "Tiny Active", "0.5.0", "1.21.1", "neoforge", true));

        // 261 alphabetical A-prefix zero-content library mods (total = 4 + 261 + 35 = 300)
        for (int i = 1; i <= 261; i++) {
            String id = String.format("aaa_lib_%03d", i);
            installed.add(InstalledModMetadata.minimal(id, "AAA Lib " + i, "1.0.0", "1.21.1", "neoforge", true));
        }

        // 35 Z-prefix content mods with descending content scores
        for (int i = 1; i <= 35; i++) {
            String id = String.format("zzz_realm_%02d", i);
            String name = "Realm " + i;
            installed.add(InstalledModMetadata.minimal(id, name, "2.0." + i, "1.21.1", "neoforge", true));
            contentSummaries.add(new ModSummary(
                    id, name, "2.0." + i, "Content mod " + i,
                    i * 10, i * 5, i, i % 10 == 0 ? 1 : 0, i * 8, true));
        }
        contentSummaries.sort(Comparator.comparingInt(ModSummary::contentScore).reversed()
                .thenComparing(ModSummary::modId));

        List<DimensionInfo> dims = List.of(
                new DimensionInfo("minecraft:overworld", "minecraft", "Overworld", true, false, true, true, -64, 384),
                new DimensionInfo("zzz_realm_30:sky_sea", "zzz_realm_30", "Sky Sea", true, false, true, false, 0, 256),
                new DimensionInfo("zzz_realm_20:deep_rift", "zzz_realm_20", "Deep Rift", false, true, false, false, -64, 256));

        ModpackIdentity pack = new ModpackIdentity("Horizon Odyssey", "3.4.0", "modrinth.index.json");
        ModpackKnowledgePort knowledge = new StubCatalogKnowledgePort(installed, contentSummaries, dims, pack);

        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);
        LivePlanningSnapshotBuilder builder = new LivePlanningSnapshotBuilder(
                knowledge, inv, vis, FilePlanningMemoryStore.inMemory(), () -> NOW_MS);

        HeldItemSnapshot held = HeldItemSnapshot.of("tiny_active:charm", "Charm", 1, 0, 0, List.of(), Map.of());
        TurnGameContextCapture gameCtx = new TurnGameContextCapture(
                MainHandCaptureResult.of(held, "minecraft:overworld", NOW_MS),
                null,
                List.of(),
                List.of(ItemStackData.fromHeldItem(held)),
                EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null,
                NOW_MS, "minecraft:overworld", List.of());

        PlanningSnapshotInput snapshot = builder.build(
                "req-300", SESSION, "What should we do next?", gameCtx, null, PlanningQueryBudgetTracker.defaults());

        PlanningEvidenceItem modsEv = snapshot.activeEvidence().stream()
                .filter(e -> "installed_mods".equals(e.kind()))
                .findFirst()
                .orElse(null);
        assertNotNull(modsEv);
        assertEquals("Horizon Odyssey", modsEv.data().get("pack_name"));
        assertEquals("3.4.0", modsEv.data().get("pack_version"));
        assertEquals("modrinth.index.json", modsEv.data().get("pack_source"));
        assertEquals(300, modsEv.data().get("total_mods"));
        assertEquals(299, modsEv.data().get("total_non_vanilla_mods"));
        assertEquals(35, modsEv.data().get("content_mod_count"));
        assertEquals(3, modsEv.data().get("dimension_count"));
        assertEquals(Boolean.TRUE, modsEv.data().get("truncated"));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) modsEv.data().get("mods");
        assertEquals(30, rows.size());
        assertEquals("tiny_active", rows.get(0).get("mod_id"), "Active namespace must rank first");
        assertEquals(contentSummaries.get(0).modId(), rows.get(1).get("mod_id"), "Highest contentScore must rank second");
        assertEquals(contentSummaries.get(1).modId(), rows.get(2).get("mod_id"));
        for (Map<String, Object> row : rows) {
            String id = String.valueOf(row.get("mod_id"));
            assertFalse(id.startsWith("aaa_lib_"), "Zero-content A-prefix lib must not crowd out content mods: " + id);
            assertFalse("neoforge".equals(id) || "aria".equals(id), "Infra mod must not crowd out content mods: " + id);
        }

        assertTrue(modsEv.summary().contains("Horizon Odyssey v3.4.0"));
        assertTrue(modsEv.summary().contains("300"));
        assertTrue(modsEv.summary().contains("35"));
        assertTrue(modsEv.summary().contains("zzz_realm_30:sky_sea"));
        assertTrue(modsEv.summary().contains("Tiny Active(tiny_active)"));
        // All 30 selected mods appear in summary (not capped at 8)
        assertTrue(modsEv.summary().contains(String.valueOf(rows.get(29).get("mod_id"))));
        assertFalse(modsEv.summary().contains("aaa_lib_"));

        // Verify full AdventurePlanningService stays within context byte budget
        AdventurePlanningService service = new AdventurePlanningService(
                knowledge, inv, vis, FilePlanningMemoryStore.inMemory());
        PlanningTurnBundle bundle = service.preparePlanningTurn(
                "req-300-svc", SESSION, "What should we do next?", gameCtx, null);
        assertTrue(bundle.budget().actualContextBytes() <= bundle.budget().maxContextBytes());
    }

    @Test
    void intentClassifierPassesThroughComparisonsAndModpackQuestionsWhileKeepingPlanningAsks() {
        AdventurePlanningService service = new AdventurePlanningService(
                null, null, new DefaultInformationVisibilityPolicy(), FilePlanningMemoryStore.inMemory());
        TurnGameContextCapture scene = new TurnGameContextCapture(
                MainHandCaptureResult.empty("minecraft:overworld", NOW_MS),
                null, List.of(), List.of(), EvidenceStatus.VERIFIED_CURRENT,
                "none", "", "", null, null, null, null, null,
                NOW_MS, "minecraft:overworld", List.of(),
                null, null, "minecraft:plains", "平原", List.of(), "正午", "晴朗");

        List<String> passthroughCases = List.of(
                "What's the difference between the dragons? Which one should I tame?",
                "What modpack am I playing? Do you know what mods? What are the mods in it?",
                "What other dimensions and worlds can I go to?",
                "我想要一只鹦鹉怎么做？",
                "Alive, I want to tame it.");
        for (String msg : passthroughCases) {
            assertFalse(PlanningIntentClassifier.hasOpenPlanningSignal(msg.toLowerCase(java.util.Locale.ROOT)), msg);
            assertTrue(PlanningIntentClassifier.isDirectFactualPassthrough(msg, null, false, false), msg);
            assertTrue(PlanningIntentClassifier.isDirectFactualPassthrough(msg, null, true, true), msg);
            PlanningTurnBundle bundle = service.preparePlanningTurn("pt", SESSION, msg, scene, null);
            assertFalse(bundle.planningActive(), msg);
            assertEquals("PASSTHROUGH", bundle.planningIntent(), msg);
        }

        List<String> planningCases = List.of(
                "Which one should I start with?",
                "Which one should we do?",
                "Which one is easiest to use?",
                "我也不知道我要去哪里。",
                "我也不知道接下来我要去哪里。");
        for (String msg : planningCases) {
            assertFalse(PlanningIntentClassifier.isDirectFactualPassthrough(msg, null, false, false), msg);
            PlanningTurnBundle bundle = service.preparePlanningTurn("pl", SESSION, msg, scene, null);
            assertTrue(bundle.planningActive(), msg);
            assertEquals("OPEN_ADVENTURE_PLANNING", bundle.planningIntent(), msg);
            assertEquals(PlanningGoalAction.PROPOSE_ONLY, bundle.goalAction(), msg);
        }

        // "Which one first?" opens planning instead of being hijacked into SELECT_GOAL by bare "first".
        assertTrue(PlanningIntentClassifier.hasOpenPlanningSignal("which one first?"));
        assertFalse(PlanningIntentClassifier.isDirectFactualPassthrough("Which one first?", null, false, false));
        PlanningTurnBundle firstBundle = service.preparePlanningTurn("pl-first", SESSION, "Which one first?", scene, null);
        assertTrue(firstBundle.planningActive());
        assertEquals("OPEN_ADVENTURE_PLANNING", firstBundle.planningIntent());
        assertEquals(PlanningGoalAction.PROPOSE_ONLY, firstBundle.goalAction());
        assertEquals(
                PlanningIntentClassifier.Intent.OPEN_ADVENTURE_PLANNING,
                PlanningIntentClassifier.classifySnapshotTurn(
                        "Which one first?", PlanningSnapshotInput.ExplicitDecisionDelta.none(), true, false));
        assertEquals(
                PlanningIntentClassifier.Intent.OPEN_ADVENTURE_PLANNING,
                PlanningIntentClassifier.classifySnapshotTurn(
                        "I don't understand these routes. Which one first?",
                        PlanningSnapshotInput.ExplicitDecisionDelta.none(), true, false));
        assertEquals(
                PlanningIntentClassifier.Intent.SELECT_GOAL,
                PlanningIntentClassifier.classifySnapshotTurn(
                        "Which one first? Let's pick option 2.",
                        PlanningSnapshotInput.ExplicitDecisionDelta.none(), true, false));

        // Teaching/clarification + bare "which one" stays ASK_CLARIFICATION, while route-specific opens planning
        assertEquals(
                PlanningIntentClassifier.Intent.ASK_CLARIFICATION,
                PlanningIntentClassifier.classifySnapshotTurn(
                        "I don't understand these dragons. Which one should I tame?",
                        PlanningSnapshotInput.ExplicitDecisionDelta.none(), false, false));
        assertEquals(
                PlanningIntentClassifier.Intent.OPEN_ADVENTURE_PLANNING,
                PlanningIntentClassifier.classifySnapshotTurn(
                        "I don't understand these routes. Which one should I start with?",
                        PlanningSnapshotInput.ExplicitDecisionDelta.none(), false, false));
    }

    @Test
    void liveSnapshotMarksInstalledModsIncompleteWhenOverviewNotReady() {
        List<InstalledModMetadata> installed = List.of(
                InstalledModMetadata.minimal("minecraft", "Minecraft", "1.21.1", "1.21.1", "neoforge", true),
                InstalledModMetadata.minimal("examplemod", "Example Mod", "1.0.0", "1.21.1", "neoforge", true));
        StubCatalogKnowledgePort knowledge = new StubCatalogKnowledgePort(
                installed, List.of(), List.of(), ModpackIdentity.EMPTY);
        knowledge.indexReady = false;

        DefaultInformationVisibilityPolicy vis = new DefaultInformationVisibilityPolicy();
        SaveScopedInventoryService inv = new SaveScopedInventoryService(() -> NOW_MS, vis);
        LivePlanningSnapshotBuilder builder = new LivePlanningSnapshotBuilder(
                knowledge, inv, vis, FilePlanningMemoryStore.inMemory(), () -> NOW_MS);
        PlanningSnapshotInput snapshot = builder.build(
                "req-unready", SESSION, "What should we do next?", null, null, PlanningQueryBudgetTracker.defaults());
        PlanningEvidenceItem modsEv = snapshot.activeEvidence().stream()
                .filter(e -> "installed_mods".equals(e.kind()))
                .findFirst()
                .orElseThrow();
        assertEquals(EvidenceStatus.INCOMPLETE, modsEv.status());
        assertEquals(Boolean.FALSE, modsEv.data().get("index_ready"));
        assertEquals("index_not_ready", modsEv.unknownReason());
        assertTrue(modsEv.summary().contains("未就绪"));
    }

    private static final class StubCatalogKnowledgePort implements ModpackKnowledgePort {
        private final List<InstalledModMetadata> installed;
        private final List<ModSummary> topContent;
        private final List<DimensionInfo> dims;
        private final ModpackIdentity pack;
        boolean indexReady = true;

        StubCatalogKnowledgePort(
                List<InstalledModMetadata> installed,
                List<ModSummary> topContent,
                List<DimensionInfo> dims,
                ModpackIdentity pack) {
            this.installed = installed;
            this.topContent = topContent;
            this.dims = dims;
            this.pack = pack;
        }

        @Override public void updateFromCapture(RuntimeKnowledgeCapture capture) {}
        @Override public void invalidate(String reason) {}
        @Override public long currentGeneration() { return 1L; }
        @Override public ItemLookupResult inspectItem(String q, int max) {
            return new ItemLookupResult(DataFreshness.verifiedCurrent(NOW_MS, "stub"), CompletenessInfo.complete(0), List.of());
        }
        @Override public RecipeQueryResult findRecipes(String q, boolean inc, int max) {
            return new RecipeQueryResult(DataFreshness.verifiedCurrent(NOW_MS, "stub"), CompletenessInfo.complete(0), List.of(), List.of());
        }
        @Override public UsageQueryResult findItemUses(String q, boolean inc, int max) {
            return new UsageQueryResult(DataFreshness.verifiedCurrent(NOW_MS, "stub"), CompletenessInfo.complete(0), List.of(), List.of());
        }
        @Override public IngredientResolutionResult resolveIngredient(RecipeIngredientSpec i, int max) {
            return new IngredientResolutionResult(DataFreshness.verifiedCurrent(NOW_MS, "stub"), CompletenessInfo.complete(0), i, List.of(), false, "");
        }
        @Override public List<String> getRecipeInputsSummary(RecipeRecord r, int max) { return List.of(); }
        @Override public List<String> getRecipeOutputsSummary(RecipeRecord r, int max) { return List.of(); }
        @Override public List<IngredientAlternative> getAvailableAlternatives(RecipeIngredientSpec i, InventoryEvidenceSnapshot inv, int max) { return List.of(); }
        @Override public List<String> resolveTagMembers(String tagId, int max) { return List.of(); }
        @Override public KnowledgeMetrics getMetrics() {
            return new KnowledgeMetrics(1L, true, 1L, 12000, 500, 8000, 7500, 400, 100, Map.of(), "");
        }
        @Override public List<InstalledModMetadata> listInstalledMods() { return installed; }
        @Override public List<DimensionInfo> listDimensions() { return dims; }
        @Override public ModpackOverview getModpackOverview(int maxTopMods) {
            int cap = Math.min(maxTopMods, topContent.size());
            return new ModpackOverview(
                    pack, "1.21.1", "neoforge",
                    installed.size(), topContent.size(), installed.size() - topContent.size(),
                    12000, 350, 8000, dims, topContent.subList(0, cap), indexReady);
        }
    }
}
