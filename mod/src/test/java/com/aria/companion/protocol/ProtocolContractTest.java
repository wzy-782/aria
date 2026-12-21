package com.aria.companion.protocol;

import static org.junit.jupiter.api.Assertions.*;

import com.aria.companion.AriaConfig;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class ProtocolContractTest {

    private static Path fixturesDir() {
        return Path.of("..").resolve("contracts").resolve("fixtures").normalize();
    }

    @Test
    void parsesChineseDialogueRoundtripFixture() throws Exception {
        String raw = Files.readString(fixturesDir().resolve("chinese_dialogue_roundtrip.json"), StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(raw).getAsJsonObject();

        AriaProtocolModels.PlayerMessageRequest req = ProtocolConstants.GSON.fromJson(
                root.get("request"), AriaProtocolModels.PlayerMessageRequest.class);
        AriaProtocolModels.CompanionReplyResponse resp = ProtocolConstants.GSON.fromJson(
                root.get("response"), AriaProtocolModels.CompanionReplyResponse.class);

        assertEquals(ProtocolConstants.SCHEMA_VERSION, req.schemaVersion);
        assertEquals("我们接下来干嘛？", req.message);
        assertEquals("req-cn-001", resp.requestId);
        assertEquals("NONE", resp.action.type);
        assertFalse(resp.dialogue.isBlank());
        assertEquals(3, resp.evidence.size());
    }

    @Test
    void detectsStaleSessionAndRejectsInvalidActions() throws Exception {
        String staleRaw = Files.readString(fixturesDir().resolve("stale_session.json"), StandardCharsets.UTF_8);
        JsonObject staleRoot = JsonParser.parseString(staleRaw).getAsJsonObject();
        JsonObject activeObj = staleRoot.getAsJsonObject("active_client_context");
        SessionContext active = new SessionContext(
                activeObj.get("session_id").getAsString(),
                activeObj.get("save_id").getAsString(),
                activeObj.get("player_uuid").getAsString());
        AriaProtocolModels.CompanionReplyResponse late = ProtocolConstants.GSON.fromJson(
                staleRoot.get("late_reply"), AriaProtocolModels.CompanionReplyResponse.class);
        assertFalse(active.matches(late.sessionId, late.saveId, late.playerUuid));

        assertEquals(
                ActionAllowlist.ValidationResult.REJECTED_INVALID,
                ActionAllowlist.validate("RUN_COMMAND", "帮我刷装备", false));
        assertEquals(
                ActionAllowlist.ValidationResult.REJECTED_UNAUTHORIZED,
                ActionAllowlist.validate("FOLLOW", "我们在讨论要不要让你跟着下矿？", false));
        assertEquals(
                ActionAllowlist.ValidationResult.ALLOWED,
                ActionAllowlist.validate("FOLLOW", "跟我来", false));
        assertEquals(
                ActionAllowlist.ValidationResult.ALLOWED,
                ActionAllowlist.validate("STAY", "在这里等我", false));
        assertEquals(
                ActionAllowlist.ValidationResult.ALLOWED,
                ActionAllowlist.validate("FOLLOW", "", true));
    }

    @Test
    void enforcesLoopbackConfigOnly() {
        assertTrue(AriaConfig.isLoopback("127.0.0.1"));
        assertTrue(AriaConfig.isLoopback("localhost"));
        assertFalse(AriaConfig.isLoopback("0.0.0.0"));
        assertThrows(IllegalArgumentException.class,
                () -> new AriaConfig("0.0.0.0", 8765, Path.of("secret.token"), 5000));
    }

    @Test
    void validatesFrozenJ1NativeContractAndOfflineFixtures() throws Exception {
        String raw = Files.readString(fixturesDir().resolve("j1_offline_item_qa.json"), StandardCharsets.UTF_8);
        JsonObject root = JsonParser.parseString(raw).getAsJsonObject();
        assertEquals("1.3.0-java-j1", root.get("schema_version").getAsString());
        assertEquals(4, root.getAsJsonArray("cases").size());

        // Mode parsing keeps JAVA_LIVE as safe default.
        assertEquals(NativeRuntimeMode.JAVA_LIVE, NativeRuntimeMode.parseOrDefault("", NativeRuntimeMode.JAVA_LIVE));
        assertEquals(
                NativeRuntimeMode.JAVA_OFFLINE_TEST,
                NativeRuntimeMode.parseOrDefault("java_offline_test", NativeRuntimeMode.JAVA_LIVE));
        assertEquals(
                NativeRuntimeMode.LEGACY_PYTHON_HTTP,
                NativeRuntimeMode.parseOrDefault("legacy_python_http", NativeRuntimeMode.JAVA_LIVE));

        // HeldItemSnapshot deeply freezes mutable summary collections.
        AriaProtocolModels.ItemStackSummary summary = new AriaProtocolModels.ItemStackSummary();
        summary.itemId = "create:brass_hand";
        summary.displayName = "黄铜手部零件";
        summary.count = 2;
        summary.enchantments = new ArrayList<>(List.of("minecraft:unbreaking:1"));
        Map<String, Object> nested = new HashMap<>();
        nested.put("tier", "brass");
        summary.components = new HashMap<>();
        summary.components.put("meta", nested);

        HeldItemSnapshot snap = HeldItemSnapshot.fromSummary(summary);
        summary.enchantments.add("mutated");
        nested.put("tier", "mutated");

        assertFalse(snap.empty());
        assertEquals("create:brass_hand", snap.itemId());
        assertEquals(List.of("minecraft:unbreaking:1"), snap.enchantments());
        assertEquals("brass", ((Map<?, ?>) snap.components().get("meta")).get("tier"));
        assertThrows(UnsupportedOperationException.class, () -> snap.enchantments().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> snap.components().put("k", "v"));

        assertTrue(HeldItemSnapshot.fromSummary(null).empty());
        assertEquals(HeldItemSnapshot.emptyHand(), HeldItemSnapshot.of("minecraft:air", "空气", 1, 0, 0, List.of(), Map.of()));

        SessionContext sess = new SessionContext("sess-1", "save-1", "11111111-2222-3333-4444-555555555555");
        NativeTurnRequest req = NativeTurnRequest.fromCapture(
                "req-j1-1", sess, "这个有什么用？", false, MainHandCaptureResult.of(snap, "minecraft:overworld", 100L));
        assertEquals("req-j1-1", req.requestId());
        assertEquals(snap, req.mainHandItem());
    }

    @Test
    void validatesFrozenJ2CloudConfigAndErrorCategories() {
        CloudProviderConfig defaults = CloudProviderConfig.defaults();
        assertEquals(CloudProviderPreset.OPENAI, defaults.providerPreset());
        assertEquals("https://api.openai.com/v1", defaults.baseUrl());
        assertTrue(defaults.validateForLiveCall().isEmpty());

        // Loopback HTTP allowed for local mock/compatible endpoints; remote HTTP rejected.
        CloudProviderConfig localMock = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, "http://127.0.0.1:18080/v1/", "mock-model", 10_000, 256);
        assertEquals("http://127.0.0.1:18080/v1", localMock.baseUrl());
        assertTrue(localMock.validateForLiveCall().isEmpty());

        CloudProviderConfig remoteHttp = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, "http://example.com/v1", "gpt-4.1-mini", 10_000, 256);
        assertTrue(remoteHttp.validateForLiveCall().isPresent());

        // Embedded credentials, query strings, file:// scheme, and blank model IDs are rejected.
        CloudProviderConfig withUserInfo = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, "https://user:pass@api.openai.com/v1", "gpt-4.1-mini", 10_000, 256);
        assertTrue(withUserInfo.validateForLiveCall().isPresent());

        CloudProviderConfig fileScheme = new CloudProviderConfig(
                CloudProviderPreset.OPENAI_COMPATIBLE, "file:///etc/passwd", "gpt-4.1-mini", 10_000, 256);
        assertTrue(fileScheme.validateForLiveCall().isPresent());

        CloudProviderConfig blankModel = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, "https://api.openai.com/v1", "   ", 10_000, 256);
        assertTrue(blankModel.validateForLiveCall().isPresent());

        // Endpoint binding keys normalize default port/trailing slash and distinguish distinct hosts.
        assertEquals(
                CloudProviderConfig.normalizeEndpointBindingKey("https://API.OPENAI.COM:443/v1/"),
                CloudProviderConfig.normalizeEndpointBindingKey("https://api.openai.com/v1"));
        assertNotEquals(
                CloudProviderConfig.normalizeEndpointBindingKey("https://api.openai.com/v1"),
                CloudProviderConfig.normalizeEndpointBindingKey("https://evil.example.com/v1"));

        assertEquals(CloudErrorCategory.RATE_LIMITED, CloudErrorCategory.fromErrorCode("rate_limited"));
        assertEquals(CloudErrorCategory.MISSING_CREDENTIALS, CloudErrorCategory.fromErrorCode("missing_api_key"));
    }

    @Test
    void validatesWave3cCloudPresetOrderDefaultsAndConfigRecordBounds() {
        assertArrayEquals(
                new CloudProviderPreset[] {
                        CloudProviderPreset.OPENAI,
                        CloudProviderPreset.DEEPSEEK,
                        CloudProviderPreset.OPENAI_COMPATIBLE
                },
                CloudProviderPreset.values());
        assertEquals("gpt-6-luna", CloudProviderPreset.OPENAI.defaultModelId());
        assertEquals("https://api.openai.com/v1", CloudProviderPreset.OPENAI.defaultBaseUrl());
        assertEquals("deepseek-flash", CloudProviderPreset.DEEPSEEK.defaultModelId());
        assertEquals("https://api.deepseek.com/v1", CloudProviderPreset.DEEPSEEK.defaultBaseUrl());
        assertEquals("", CloudProviderPreset.OPENAI_COMPATIBLE.defaultModelId());
        assertEquals("", CloudProviderPreset.OPENAI_COMPATIBLE.defaultBaseUrl());

        var components = CloudProviderConfig.class.getRecordComponents();
        assertNotNull(components);
        assertEquals(5, components.length, "CloudProviderConfig must retain its exact 5-component record");
        assertEquals(CloudProviderPreset.class, components[0].getType());
        assertEquals(String.class, components[1].getType());
        assertEquals(String.class, components[2].getType());
        assertEquals(int.class, components[3].getType());
        assertEquals(int.class, components[4].getType());

        assertEquals(1_000, CloudProviderConfig.MIN_TIMEOUT_MS);
        assertEquals(120_000, CloudProviderConfig.MAX_TIMEOUT_MS);
        assertEquals(90_000, CloudProviderConfig.DEFAULT_TIMEOUT_MS);
        assertEquals(64, CloudProviderConfig.MIN_MAX_OUTPUT_TOKENS);
        assertEquals(16_384, CloudProviderConfig.MAX_MAX_OUTPUT_TOKENS);
        assertEquals(8_192, CloudProviderConfig.DEFAULT_MAX_OUTPUT_TOKENS);

        CloudProviderConfig defaults = CloudProviderConfig.defaults();
        assertEquals("gpt-6-luna", defaults.modelId());
        assertEquals(90_000, defaults.timeoutMs());
        assertEquals(8_192, defaults.maxOutputTokens());

        CloudProviderConfig zeroFallback = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, "https://api.openai.com/v1", "gpt-6-luna", 0, -5);
        assertEquals(90_000, zeroFallback.timeoutMs());
        assertEquals(8_192, zeroFallback.maxOutputTokens());

        CloudProviderConfig lowClamped = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, "https://api.openai.com/v1", "gpt-6-luna", 100, 10);
        assertEquals(1_000, lowClamped.timeoutMs());
        assertEquals(64, lowClamped.maxOutputTokens());

        CloudProviderConfig highClamped = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, "https://api.openai.com/v1", "gpt-6-luna", 999_999, 65_536);
        assertEquals(120_000, highClamped.timeoutMs());
        assertEquals(16_384, highClamped.maxOutputTokens());

        CloudProviderConfig exactMax = new CloudProviderConfig(
                CloudProviderPreset.OPENAI, "https://api.openai.com/v1", "gpt-6-luna", 45_000, 16_384);
        assertEquals(16_384, exactMax.maxOutputTokens());
        assertTrue(exactMax.validateForLiveCall().isEmpty());
    }

    @Test
    void validatesLoopbackLiteralsWithoutBlockingDnsAndDistinguishesMainHandStates() throws Exception {
        // Valid strict loopback literals for http://
        for (String okHost : List.of(
                "127.0.0.1", "127.0.1.1", "localhost", "LOCALHOST", "::1", "[::1]", "0:0:0:0:0:0:0:1", "[0:0:0:0:0:0:0:1]")) {
            assertTrue(CloudProviderConfig.isLoopbackHost(okHost), "Expected loopback: " + okHost);
        }
        // Non-loopback, obfuscated octal/integer IP, or arbitrary hostnames must be rejected instantly with zero DNS
        long startNanos = System.nanoTime();
        for (String badHost : List.of(
                "0.0.0.0",
                "192.168.1.1",
                "10.0.0.1",
                "0177.0.0.1",
                "2130706433",
                "127.1",
                "127.0.0.1.evil.com",
                "localhost.evil.com",
                "slow-nonexistent-dns-check.invalid",
                "[localhost]",
                "::",
                "fe80::1")) {
            assertFalse(CloudProviderConfig.isLoopbackHost(badHost), "Expected non-loopback: " + badHost);
        }
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000L;
        assertTrue(elapsedMs < 200L, "Loopback check must never perform slow DNS resolution, took " + elapsedMs + "ms");

        String cfgSource = Files.readString(
                Path.of("src/main/java/com/aria/companion/protocol/CloudProviderConfig.java"), StandardCharsets.UTF_8);
        assertFalse(cfgSource.contains("InetAddress"), "CloudProviderConfig must not call InetAddress.getByName");

        // Explicit PRESENT / EMPTY / UNKNOWN state distinction
        HeldItemSnapshot compass = HeldItemSnapshot.of("minecraft:compass", "指南针", 1, 0, 0, List.of(), Map.of());
        MainHandCaptureResult present = MainHandCaptureResult.of(compass, "minecraft:overworld", 100L);
        MainHandCaptureResult empty = MainHandCaptureResult.empty("minecraft:overworld", 100L);
        MainHandCaptureResult unknown = MainHandCaptureResult.unavailable("server_unavailable");

        assertEquals(MainHandState.PRESENT, present.captureState());
        assertEquals(MainHandState.EMPTY, empty.captureState());
        assertEquals(MainHandState.UNKNOWN, unknown.captureState());

        SessionContext sess = new SessionContext("sess-p0", "save-p0", "11111111-2222-3333-4444-555555555555");
        assertEquals(MainHandState.UNKNOWN,
                NativeTurnRequest.fromCapture("r1", sess, "我在拿什么？", false, unknown).mainHandState());
        assertEquals(MainHandState.EMPTY,
                NativeTurnRequest.fromCapture("r2", sess, "我在拿什么？", false, empty).mainHandState());
        assertEquals(MainHandState.PRESENT,
                NativeTurnRequest.fromCapture("r3", sess, "我在拿什么？", false, present).mainHandState());
    }

    @Test
    void validatesFrozenJ3ContractsImmutabilityFreshnessAndVisibilitySafety() {
        // 1. Double-chest ContainerIdentity canonicalizes identically from either half.
        ContainerIdentity leftOpen = ContainerIdentity.doubleChest(
                "save-1", "player-1", "minecraft:overworld", 10, 64, 20, 11, 64, 20, "minecraft:chest", "矿石箱");
        ContainerIdentity rightOpen = ContainerIdentity.doubleChest(
                "save-1", "player-1", "minecraft:overworld", 11, 64, 20, 10, 64, 20, "minecraft:chest", "矿石箱");
        assertEquals(leftOpen.canonicalKey(), rightOpen.canonicalKey());
        assertTrue(leftOpen.occupiesBlock("minecraft:overworld", 10, 64, 20));
        assertTrue(leftOpen.occupiesBlock("minecraft:overworld", 11, 64, 20));

        // 2. ObservedContainerRecord UNKNOWN clears stacks and preserves non-zero unknown reason.
        ObservedContainerRecord unknownChest = ObservedContainerRecord.unknown(
                leftOpen, 1_765_800_000_000L, "chunk_unloaded", List.of());
        assertEquals(EvidenceStatus.UNKNOWN, unknownChest.status());
        assertTrue(unknownChest.stacks().isEmpty());
        assertEquals("chunk_unloaded", unknownChest.unknownReason());

        // 3. ItemStackData distinguishes component-sensitive variants.
        ItemStackData healingPotion = ItemStackData.of(
                "minecraft:potion", "治疗药水", 1, 0, 0, List.of(), Map.of("potion", Map.of("potion_id", "minecraft:strong_healing")));
        ItemStackData poisonPotion = ItemStackData.of(
                "minecraft:potion", "剧毒药水", 1, 0, 0, List.of(), Map.of("potion", Map.of("potion_id", "minecraft:poison")));
        assertNotEquals(healingPotion.componentSignature(), poisonPotion.componentSignature());
        assertNotEquals(healingPotion.variantKey(), poisonPotion.variantKey());

        // 4. ProgressionEntry & KnowledgeEvidenceBundle strip HIDDEN/UNKNOWN spoilers defensively.
        ProgressionEntry hiddenAttempt = new ProgressionEntry(
                "q-secret", "ftbquests", "SECRET BOSS TITLE", "Secret summary",
                VisibilityLevel.HIDDEN, false, List.of("minecraft:nether_star"), List.of("Kill secret boss"), "");
        assertEquals("", hiddenAttempt.title());
        assertTrue(hiddenAttempt.visibleRewards().isEmpty());
        assertTrue(hiddenAttempt.visibleRequirements().isEmpty());

        ProgressionEntry publicQuest = ProgressionEntry.publicEntry(
                "q-1", "ftbquests", "入门机械动力", "制作水车并产生应力", false,
                List.of("create:wrench"), List.of("create:water_wheel"));
        ProgressionEntry unknownQuest = ProgressionEntry.unknown("q-2", "ftbquests", "dependency_missing");
        KnowledgeEvidenceBundle bundle = new KnowledgeEvidenceBundle(
                "CRAFTING_RECIPE",
                "create:water_wheel",
                DataFreshness.verifiedCurrent(1000L, "test"),
                CompletenessInfo.complete(1),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(publicQuest, hiddenAttempt, unknownQuest),
                false,
                List.of(),
                List.of(),
                List.of());
        assertEquals(1, bundle.publicProgression().size());
        assertEquals("q-1", bundle.publicProgression().get(0).entryId());
        assertTrue(bundle.hasUnknownVisibilityProgression());

        // 5. Unknown shortfall never silently becomes 0.
        MaterialShortfallEntry unknownShortfall = new MaterialShortfallEntry(
                "minecraft:shield", "minecraft:shield", 1, "铁锭", "minecraft:iron_ingot", 1,
                null, null, null, null, true, "carried_inventory_unknown");
        assertNull(unknownShortfall.verifiedCarriedCount());
        assertNull(unknownShortfall.missingFromCarried());

        // 6. J3.1 TagMembershipResolution separates empty resolved tags from unresolved/incomplete tags.
        ModpackKnowledgePort.TagMembershipResolution emptyTag =
                ModpackKnowledgePort.TagMembershipResolution.completeTag("#minecraft:empty_tag", Set.of());
        assertEquals("minecraft:empty_tag", emptyTag.tagId());
        assertTrue(emptyTag.resolved());
        assertTrue(emptyTag.complete());
        assertEquals(0, emptyTag.totalMemberCount());

        ModpackKnowledgePort.TagMembershipResolution unresolvedTag =
                ModpackKnowledgePort.TagMembershipResolution.unresolved("#aria:missing", "");
        assertFalse(unresolvedTag.resolved());
        assertFalse(unresolvedTag.complete());
        assertEquals("unresolved_tag:#aria:missing", unresolvedTag.unknownReason());
    }

    @Test
    void validatesFrozenJ32T1BackwardCompatAndFluidChemicalProbabilityMetadata() {
        RecipeIngredientSpec fluidIn = RecipeIngredientSpec.fluid(
                0, "minecraft:water", false, List.of(), 2000L, true, "Water 2000 mb");
        assertEquals(RecipeIngredientSpec.KIND_FLUID, fluidIn.kind());
        assertEquals(2000L, fluidIn.exactAmount());
        assertEquals(2000, fluidIn.count());
        assertEquals(RecipeIngredientSpec.UNIT_MILLIBUCKET, fluidIn.unit());
        assertTrue(fluidIn.perTickUsage());
        assertTrue(fluidIn.isFluidOrChemical());
        assertFalse(fluidIn.isConsumableItem());

        RecipeIngredientSpec chemIn = RecipeIngredientSpec.chemical(
                1, "mekanism:redstone", true, List.of(), 10L, false, "#mekanism:redstone 10 mb");
        assertEquals(RecipeIngredientSpec.KIND_CHEMICAL, chemIn.kind());
        assertEquals("mekanism:redstone", chemIn.tagId());
        assertEquals(10L, chemIn.exactAmount());
        assertTrue(chemIn.isFluidOrChemical());

        RecipeIngredientSpec toolIn = RecipeIngredientSpec.tag(
                        2, "#c:tools/knife", List.of(), 1)
                .withRole(RecipeIngredientSpec.ROLE_TOOL);
        assertEquals(RecipeIngredientSpec.ROLE_TOOL, toolIn.ingredientRole());
        assertTrue(toolIn.isToolOrCatalyst());
        assertFalse(toolIn.isConsumableItem());

        RecipeOutputSpec fluidOut = RecipeOutputSpec.fluid("minecraft:lava", "Lava", 1000L);
        assertEquals(RecipeOutputSpec.RESOURCE_FLUID, fluidOut.resourceKind());
        assertEquals(1000L, fluidOut.amount());
        assertTrue(fluidOut.isFluidOrChemical());
        assertTrue(fluidOut.isGuaranteed());
        assertFalse(fluidOut.isItemOutput());

        RecipeOutputSpec chanceOut = RecipeOutputSpec.chanceItem(
                "create:experience_nugget", "Experience Nugget", 1, Map.of(), 0.75d, RecipeOutputSpec.PROB_CHANCE);
        assertFalse(chanceOut.isGuaranteed());
        assertEquals(0.75d, chanceOut.chance(), 1e-6);
        assertEquals(RecipeOutputSpec.PROB_CHANCE, chanceOut.probabilityKind());

        RecipeStageSpec stage = new RecipeStageSpec(
                0, "create:deploying", "create:incomplete_precision_mechanism", List.of(), "", 0, List.of("step 1"));
        RecipeProcessMetadata meta = new RecipeProcessMetadata(
                RecipeProcessMetadata.METHOD_CODEC_JSON,
                "create:sequenced_assembly",
                400,
                RecipeProcessMetadata.HEAT_HEATED,
                Boolean.FALSE,
                5,
                5,
                List.of(stage),
                List.of("heat:heated", "kinetic_rotation_required"),
                List.of("machine_ownership_unknown"));
        assertTrue(meta.requiresHeating());
        assertTrue(meta.isMultiStage());
        assertTrue(meta.hasUnknownRequirements());

        // Legacy 11-arg RecipeRecord keeps clean defaults.
        RecipeRecord legacy = new RecipeRecord(
                "minecraft:shield",
                "minecraft:crafting",
                "minecraft",
                "crafting",
                RecipeSupportLevel.SUPPORTED,
                List.of(),
                List.of(RecipeOutputSpec.of("minecraft:shield", "盾牌", 1)),
                false,
                false,
                List.of(),
                "vanilla");
        assertEquals("", legacy.serializerId());
        assertEquals(RecipeProcessMetadata.NONE, legacy.processMetadata());
    }

    @Test
    void validatesFrozenJ4PlanningContractsAndSixStateInvariants() {
        // 1. Six-state feasibility guard: PARTIAL or unplaced/unpowered machine NEVER becomes VERIFIED_CURRENT ready.
        RouteFeasibilityState attemptedOverclaim = new RouteFeasibilityState(
                true,
                RecipeSupportLevel.PARTIAL,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.VERIFIED_CURRENT,
                EvidenceStatus.UNKNOWN,
                EvidenceStatus.UNKNOWN,
                EvidenceStatus.VERIFIED_CURRENT,
                true,
                true,
                true);
        assertNotEquals(EvidenceStatus.VERIFIED_CURRENT, attemptedOverclaim.readyToRunNowStatus());
        assertTrue(attemptedOverclaim.consumableBypassOnlyOnce());

        // 2. Non-persisting GoalAction enforces persistedGoalId == null.
        PlanningTurnBundle proposeOnly = new PlanningTurnBundle(
                true,
                "ember",
                "OPEN_LOOT_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                "should-be-cleared",
                false,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.empty("ember"),
                "先开箱核对铁锭数量",
                List.of(),
                "建议先看两条路线",
                "有两条候选路线",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null);
        assertNull(proposeOnly.persistedGoalId());
        assertEquals("ember", proposeOnly.companionId());
        assertEquals(List.of("aria", "lyra"), PlanningCompanionId.EMBER.otherCompanionIds());

        // 3. InventoryAccountingRow keeps countedAccessible null when no verified container is open.
        AggregatedItemCount count = new AggregatedItemCount(
                "minecraft:iron_ingot", "铁锭", "plain", false, 4, 0, 5, false, List.of(), 1_000L);
        InventoryAccountingRow row = InventoryAccountingRow.fromAggregatedCount(count, false);
        assertEquals(4, row.countedCarried());
        assertNull(row.countedAccessible());
        assertEquals(5, row.countedHistorical());

        // 4. NativeTurnRequest backward-compat + additive withPlanningContext.
        SessionContext session = new SessionContext("s-j4", "save-j4", "player-j4");
        NativeTurnRequest req = NativeTurnRequest.fromCapture(
                        "req-j4-1",
                        session,
                        "刷完地牢后，我现在能干嘛？",
                        false,
                        MainHandCaptureResult.of(HeldItemSnapshot.emptyHand(), "minecraft:overworld", 1_000L))
                .withPlanningContext(proposeOnly);
        assertNotNull(req.planningContext());
        assertTrue(req.planningContext().planningActive());
    }

    @Test
    void aiDrivenPlanningContractsEnforceUntrustedDocsOriginAndLoopBounds() {
        ExternalDocumentEvidence doc = new ExternalDocumentEvidence(
                "ext-doc-1",
                "ModWiki",
                "file:///etc/passwd",
                "Astral Obelisk",
                "StarMagic",
                "1.2.0",
                "1.21.1",
                "Place the crystal near an altar.",
                false,
                false,
                false,
                100L);
        assertTrue(doc.untrusted(), "External documents must unconditionally remain untrusted");
        assertEquals("", doc.sourceUrl(), "Non-HTTP(S) URLs must be stripped");
        assertEquals("starmagic", doc.modId());

        ExternalKnowledgeRetrievalPort.RetrievalResponse unavail = ExternalKnowledgeRetrievalPort.UNAVAILABLE.retrieve(
                new ExternalKnowledgeRetrievalPort.RetrievalRequest(
                        ExternalKnowledgeRetrievalPort.OperationKind.LOOKUP_MOD_DOCUMENTATION,
                        "starmagic:lunar_crystal",
                        null,
                        "1.2.0",
                        "1.21.1",
                        2),
                CancellationToken.NONE);
        assertFalse(ExternalKnowledgeRetrievalPort.UNAVAILABLE.isAvailable());
        assertEquals(ExternalKnowledgeRetrievalPort.RetrievalStatus.UNAVAILABLE, unavail.status());
        assertTrue(unavail.documents().isEmpty());

        PlanningToolExecutorPort.PlanningLoopConfig defaults = PlanningToolExecutorPort.PlanningLoopConfig.defaults();
        assertEquals(6, defaults.maxModelRounds());
        assertEquals(16, defaults.maxToolCalls());
        assertEquals(4, defaults.maxExternalRetrievals());
        assertEquals(48, defaults.maxEvidenceItems());
        assertEquals(65_536, defaults.maxContextBytes());
        PlanningToolExecutorPort.PlanningLoopConfig clamped =
                new PlanningToolExecutorPort.PlanningLoopConfig(99, 99, 99, 99, 999_999);
        assertEquals(10, clamped.maxModelRounds());
        assertEquals(24, clamped.maxToolCalls());
        assertEquals(8, clamped.maxExternalRetrievals());
        assertEquals(64, clamped.maxEvidenceItems());
        assertEquals(131_072, clamped.maxContextBytes());
        assertEquals(2_400, ExternalDocumentEvidence.MAX_EXCERPT_CHARS);

        PlanningToolResult rich = new PlanningToolResult(
                "call_1", "search_mods", true, false, "OK", "short", List.of(), List.of(), List.of())
                .withContent("full payload", false)
                .withCallId("call_2");
        assertEquals("call_2", rich.callId());
        assertEquals("full payload", rich.effectiveContent());
        assertFalse(rich.untrustedDocument());

        TurnToolContext ctx = TurnToolContext.initial(true, false)
                .withRoundResults(List.of(), List.of(), List.of(rich.withContent("json", true)), 1, 0, List.of());
        assertFalse(ctx.hasGuideText());
        assertTrue(ctx.hasUntrustedLocalData());

        ConversationHistoryEntry userSwap = new ConversationHistoryEntry(
                ConversationHistoryEntry.ROLE_USER, "Player", "hi", null, 10L, "", "minecraft:bread");
        assertEquals("minecraft:bread", userSwap.observedMainHandId());
        ConversationHistoryEntry userEmpty = new ConversationHistoryEntry(
                ConversationHistoryEntry.ROLE_USER, "Player", "hi", null, 11L, "", "empty");
        assertEquals("empty", userEmpty.observedMainHandId());
        ConversationHistoryEntry userBad = new ConversationHistoryEntry(
                ConversationHistoryEntry.ROLE_USER, "Player", "hi", null, 12L, "", "My Custom Sword");
        assertEquals("", userBad.observedMainHandId());

        ModpackInspectionPort.Page<String> page = ModpackInspectionPort.Page.slice(List.of("a", "b", "c"), 1, 1);
        assertEquals(List.of("b"), page.items());
        assertEquals(3, page.totalMatched());
        assertTrue(page.hasMore());
        assertFalse(page.scanTruncated());
        ModpackInspectionPort.Page<String> truncPage =
                ModpackInspectionPort.Page.slice(List.of("a"), 0, 10, true);
        assertFalse(truncPage.hasMore());
        assertTrue(truncPage.scanTruncated());

        // 9-arg PlanningToolResult carrying untrusted local evidence & rounds-only TurnToolContext.
        PlanningEvidenceItem untrustedEv = new PlanningEvidenceItem(
                "ev-u", "custom_note", EvidenceStatus.INCOMPLETE, null, null, "src", "txt", true, "", Map.of());
        PlanningToolResult untrusted9 = new PlanningToolResult(
                "call_u", "read_local_guide", true, false, "OK", "s", List.of(untrustedEv), List.of(), List.of());
        assertTrue(untrusted9.untrustedDocument());
        TurnToolContext roundsOnly = TurnToolContext.initial(true, false)
                .withAppendedRound(new TurnToolContext.ToolRound("", List.of(), List.of(untrusted9), true));
        assertTrue(roundsOnly.hasUntrustedLocalData());

        // Argument key cap (64) & surrogate-safe value truncation.
        String longKey = "k".repeat(100);
        String splitEmoji = "a".repeat(PlanningToolRequest.MAX_ARG_VALUE_CHARS - 1) + "\uD83D\uDD25";
        PlanningToolRequest boundedReq = new PlanningToolRequest("c", "search_mods", Map.of(longKey, splitEmoji), "");
        String storedKey = boundedReq.arguments().keySet().iterator().next();
        assertEquals(PlanningToolRequest.MAX_ARG_KEY_CHARS, storedKey.length());
        assertEquals(PlanningToolRequest.MAX_ARG_VALUE_CHARS - 1, boundedReq.arguments().get(storedKey).length());

        // Record clamping flips hasMore/truncated to true.
        assertTrue(new ModpackInspectionPort.ModDataRead(
                true, "m", "data/m/a.json", "x".repeat(ModpackInspectionPort.MAX_DATA_READ_CHARS + 10),
                0, 7000, false, "OK", "").hasMore());
        assertTrue(new ModpackInspectionPort.ModBehaviorSummary(
                true, "m", "m:a", "com.m.A", "x".repeat(ModpackInspectionPort.MAX_BEHAVIOR_CHARS + 10),
                false, "OK", "").truncated());
        assertTrue(new LocalGuidePort.GuideArticlePage(
                true, "m", "a", "t", "manual", false, "x".repeat(LocalGuidePort.MAX_READ_CHARS + 10),
                0, 5000, false, "").hasMore());

        PlannedRouteCandidate legacy = new PlannedRouteCandidate(
                "legacy-route",
                1,
                "Legacy",
                "explore",
                "Benefit",
                "Low risk",
                List.of(),
                List.of(),
                List.of(),
                "Check compass",
                RouteFeasibilityState.equipOrExploreVerified(),
                List.of("ev-1"),
                5,
                true,
                "");
        assertEquals(RouteOrigin.DETERMINISTIC_JAVA, legacy.routeOrigin());
        assertEquals("explore", legacy.objectiveKind());

        AiRouteProposal novel = new AiRouteProposal(
                "Investigate Starlight Ruin!",
                "探索星光遗迹并测试月光水晶",
                "magic",
                RouteOrigin.AI_COMBINED,
                "利用刚捡到的月光水晶探索先前路过的遗迹",
                "带上火把与月光水晶返回先前发现的遗迹入口观察反应",
                List.of("ev-obs-ruin"),
                List.of("ext-doc-1"),
                List.of("starmagic:lunar_crystal"),
                List.of(),
                List.of("遗迹内部结构与激活条件尚未实地确认"),
                List.of("基础防身装备"),
                List.of(),
                List.of(),
                List.of("starmagic:starlight_ruin"),
                "conditional",
                15);
        assertEquals("investigate-starlight-ruin", novel.routeId());
        assertTrue(novel.proposedOrigin().isAiGenerated());
    }

    @Test
    void planningTurnBundleDefaultsAndPreservesExternalRetrievalAvailableAcrossRoundAndOutcomeTransitions() {
        // Legacy 20-arg constructor, 26-arg constructor, and passthrough default externalRetrievalAvailable to false.
        assertFalse(PlanningTurnBundle.passthrough("aria").externalRetrievalAvailable());

        PlanningTurnBundle legacy20 = new PlanningTurnBundle(
                true,
                "aria",
                "OPEN_ADVENTURE_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.empty("aria"),
                "先查看当前手头物品",
                List.of(),
                "建议先确认材料。",
                "确认材料",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null);
        assertFalse(legacy20.externalRetrievalAvailable());

        PlanningTurnBundle legacy26 = new PlanningTurnBundle(
                true,
                "aria",
                "OPEN_ADVENTURE_PLANNING",
                PlanningGoalAction.PROPOSE_ONLY,
                null,
                false,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                PlayerPreferenceProfile.empty("aria"),
                "先查看当前手头物品",
                List.of(),
                "建议先确认材料。",
                "确认材料",
                PlanningQueryBudget.empty(),
                1,
                List.of(),
                null,
                List.of(),
                List.of(),
                0,
                0,
                false,
                false);
        assertFalse(legacy26.externalRetrievalAvailable());

        // Fluent toggle preserves all other fields and updates externalRetrievalAvailable cleanly.
        PlanningTurnBundle externalOn = legacy20.withExternalRetrievalAvailable(true);
        assertTrue(externalOn.externalRetrievalAvailable());
        assertEquals("aria", externalOn.companionId());
        assertEquals("OPEN_ADVENTURE_PLANNING", externalOn.planningIntent());
        assertFalse(externalOn.withExternalRetrievalAvailable(false).externalRetrievalAvailable());

        // withToolRoundResults(...) MUST preserve externalRetrievalAvailable == true across tool rounds.
        ExternalDocumentEvidence doc = new ExternalDocumentEvidence(
                "ext-doc-preserve-1",
                "ModWiki",
                "https://docs.example.test/mod/guide",
                "Guide",
                "starmagic",
                "1.0.0",
                "1.21.1",
                "Place crystal at night.",
                true,
                false,
                false,
                1000L);
        PlanningToolResult toolRes = new PlanningToolResult(
                "call-1", "lookup_mod_documentation", true, true, "OK", "Found guide",
                List.of(), List.of(doc), List.of());
        PlanningTurnBundle afterRound = externalOn.withToolRoundResults(
                List.of(), List.of(doc), List.of(toolRes), 1, 1, List.of("round_1_ok"));
        assertTrue(afterRound.externalRetrievalAvailable(),
                "withToolRoundResults must preserve externalRetrievalAvailable=true");
        assertEquals(1, afterRound.planningRoundsExecuted());
        assertEquals(1, afterRound.externalRetrievalsExecuted());
        assertEquals(1, afterRound.externalDocuments().size());
        assertEquals(1, afterRound.toolHistory().size());

        PlanningTurnBundle afterRoundFalse = legacy20.withToolRoundResults(
                List.of(), List.of(), List.of(), 1, 0, List.of());
        assertFalse(afterRoundFalse.externalRetrievalAvailable(),
                "withToolRoundResults must preserve externalRetrievalAvailable=false");

        // Both withVerifiedOutcome(...) overloads (8-arg and 12-arg) MUST preserve externalRetrievalAvailable.
        PlanningTurnBundle verified8 = afterRound.withVerifiedOutcome(
                List.of(),
                List.of(),
                "已结合工具结果完成规划。",
                "规划已更新",
                "前往遗迹确认结构",
                List.of("遗迹内部结构未知"),
                2,
                List.of("verified_8"));
        assertTrue(verified8.externalRetrievalAvailable(),
                "8-arg withVerifiedOutcome must preserve externalRetrievalAvailable=true");

        PlanningTurnBundle verified12 = afterRound.withVerifiedOutcome(
                List.of(),
                List.of(),
                "已结合工具结果完成规划。",
                "规划已更新",
                "前往遗迹确认结构",
                List.of("遗迹内部结构未知"),
                2,
                List.of("verified_12"),
                2,
                1,
                true,
                false);
        assertTrue(verified12.externalRetrievalAvailable(),
                "12-arg withVerifiedOutcome must preserve externalRetrievalAvailable=true");
        assertTrue(verified12.aiDrivenRoutesAdmitted());

        PlanningTurnBundle verifiedFalse12 = legacy20.withVerifiedOutcome(
                List.of(), List.of(), "ok", "ok", "step", List.of(), 1, List.of(), 1, 0, false, false);
        assertFalse(verifiedFalse12.externalRetrievalAvailable(),
                "withVerifiedOutcome must preserve externalRetrievalAvailable=false");
    }
}
