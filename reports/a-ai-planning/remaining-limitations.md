# Aria Team A — Remaining Limitations, Cross-Team Dependencies & Known Gaps (`a-planning/ai-driven-planning`)

- **Branch**: `a-planning/ai-driven-planning`
- **Integrated Main Baseline**: `origin/main @ 8de35b958ad7bbf936426f1842ce06e7b7536b90`
- **Runtime**: Pure Java 21, Minecraft `1.21.1` / NeoForge `21.1.268`

---

## 1. Capability Status Matrix (Strict Verification Boundary Classification)

Every capability is explicitly classified below so reviewers and downstream teams never conflate pure-Java unit checks, simulated loopback HTTP model tests, real headless Minecraft GameTests, and live unverified cloud/GUI execution.

| Capability | Fully Implemented | Production-Connected | Verified in Real MC Execution (`runGameTestServer`) | Verified via Simulated Model / Test Double | Waiting on Team B / D / F |
|---|:---:|:---:|:---:|:---:|:---|
| Additive open-ended planning protocol contracts (`RouteOrigin`, `ClaimVerificationStatus`, `VerifiedRouteClaim`, `AiRouteProposal`, `PlanningToolRequest/Result`, `ExternalDocumentEvidence`, `ExternalKnowledgeRetrievalPort`, `RouteAdmissionValidatorPort`) | Yes | Yes (`McRegistrationHooks`, `AriaBridgeService`, `JavaTurnRuntime`) | Yes (`20/20` GameTests) | Yes (`480/480` JUnit) | None |
| Team B perception, exploration observations (`COMPLETED_UNKNOWN`, zero coords), installed mod catalog, and privacy-scrubbed lookup descriptor ingestion | Yes | Yes (`AdventurePlanningService`, `LivePlanningSnapshotBuilder`, `DefaultPlanningToolExecutor`) | Yes (`BGenericPerceptionGameTests` + `j4AiDrivenOpenEndedMultiRoundToolLoopAndGoalLifecycle`) | Yes (`AiDrivenPlanningCoreTest`, `AiDrivenPlanningAcceptanceTest`) | **Optional Team B**: richer runtime world-structure / shrine / daylight / block-state sensors for magic/exploration prerequisites |
| Generic `#tag` / recipe cross-mod synergy discovery (`CrossModSynergyDiscovery`, `find_cross_mod_links`) | Yes | Yes | Yes (real 22-mod `LocalModpackKnowledgeService` registry) | Yes (S3, S12, `AiDrivenPlanningCoreTest`) | None for tag/recipe links; custom non-recipe world-interaction synergies rely on Team F external docs |
| Bounded read-only local planning tools (`8` tools: `inspect_target`, `inspect_held_item`, `identify_mod`, `query_inventory`, `query_recipe`, `query_item_uses`, `query_observations`, `find_cross_mod_links`) | Yes | Yes (`McRegistrationHooks.getOrCreatePlanningToolExecutor()`) | Yes (`query_observations`, `identify_mod` in live 22-mod GameTest) | Yes (`DefaultPlanningToolExecutorTest` 16/16 + `AiDrivenPlanningAcceptanceTest` 13/13) | None |
| Bounded multi-round async tool loop in `JavaTurnRuntime` (max `3` rounds, `6` tools, `2` external, shared timeout/cancel/stale-session fencing) | Yes | Yes (`JavaTurnRuntime`, `AriaBridgeService`) | Yes (2-round loopback HTTP in `j4AiDrivenOpenEndedMultiRoundToolLoopAndGoalLifecycle`) | Yes (`JavaTurnRuntimePlanningTest`, `AiDrivenPlanningAcceptanceTest`) | Live paid cloud LLM multi-round tool-calling reliability not yet measured |
| Open-ended AI route proposal parsing & context serialization (`proposed_routes[]`, `tool_requests[]`, `external_documents[]`, `tool_history[]`, Team B arrays, `PlanningToolRegistry`-driven dynamic prompt tool availability, 12KB planning cap / 64KB total cap) | Yes | Yes (`OpenAiCompatibleCloudProvider`, `PlanningTurnBundle`, `AdventurePlanningService`) | Yes (loopback HTTP in `J4AdventurePlanningGameTests`) | Yes (`OpenAiCompatibleCloudProviderTest` 19/19, `JavaTurnRuntimePlanningTest` 8/8, `AiDrivenPlanningAcceptanceTest`) | Live cloud model prompt adherence & Chinese/English prose quality |
| Claim-level validation, `LOCAL_RUNTIME_WINS`, Dinic max-flow conservation, external doc sanitization, privacy & anti-preference hard rejects (`RouteProposalAdmissionValidator`, `ClaimVerificationEngine`, `ExternalDocumentSanitizer`, `PlanningOutputVerifier`) | Yes | Yes (`McRegistrationHooks.getOrCreateRouteAdmissionValidator()`) | Yes (admitted novel `ai_live_revisit_ruin` in live MC GameTest) | Yes (`RouteProposalAdmissionValidatorTest` 9/9, `PlanningOutputVerifierTest` 10/10, `AiDrivenPlanningAcceptanceTest` S1–S12) | None |
| Backward-compatible v1 goal persistence for novel AI routes + ZH/EN natural follow-ups (`"就做第一个吧。"`, `"还是先去那个遗迹。"`, `"之前我们准备做什么来着？"`, `"现在材料够了吗？"`, `"算了，不做这个了。"`, EN equivalents, save/player SHA-256 isolation) | Yes | Yes (`FilePlanningMemoryStore`, `PlanningMemoryCodec`, `ProposalSelectionResolver`, `PlanPersistenceGuard`) | Yes (full select -> disk restart -> recall -> cancel lifecycle in live MC GameTest) | Yes (`FilePlanningMemoryStoreTest` 15/15, `AiDrivenPlanningAcceptanceTest` S11) | None |
| External documentation retrieval SPI (`ExternalKnowledgeRetrievalPort`, tools 9–11, outbound privacy scrubber, version-keyed dedup cache, fail-closed `UNAVAILABLE` degradation) | Yes (SPI + scrubber + fallback) | SPI wired fail-closed to `ExternalKnowledgeRetrievalPort.UNAVAILABLE`; drop-in hook `McRegistrationHooks.setExternalKnowledgeRetrievalPort(...)` ready | Yes (`UNAVAILABLE` fail-closed path verified in live MC GameTest) | Yes (`FakeExternalKnowledgeRetrievalPort` in `src/test` only; S1, S4, S5, S9, S10, S12) | **Blocked on Team F**: production HTTP/Wiki/Modrinth/opt-in search adapter (`f-search/j5-web-search-feasibility` is research/PoC only, not merged to `main`) |
| Team D `1.0.0-run` backward compatibility (`DPlanningEvalExportTest`) & open-ended semantic evaluation | Yes (`0` non-`CONTRACT-ISSUE-01` errors) | N/A (eval harness) | N/A | Yes (`10/10` ZH/EN `EXACT_MATCH`, `0` critical gates) | **Waiting on Team D**: adopt Layer A + Layer B open-ended semantic evaluation (`acceptance-results.md` §5) so novel AI `route_id`s are not rejected by `CONTRACT-ISSUE-01` |
| Live paid cloud LLM evaluation & interactive Minecraft client GUI playtest | N/A (runtime ready, live keys intentionally unset) | Production code ready (`JAVA_LIVE`) | **Not Verified** (headless server only) | **Not Verified** (`env -u ARIA_LLM_API_KEY` throughout) | Requires human/CI evaluation with live model key & interactive MC 1.21.1 client |

---

## 2. Known Production Limitations & Honest Boundaries

1. **External Documentation Backend Unconnected in Production (`ExternalKnowledgeRetrievalPort.UNAVAILABLE`)**:
   - Team A deliberately implements **zero** web scraping, HTTP Wiki/Modrinth clients, or search-provider credential storage (per architecture ownership, Team F owns external retrieval).
   - Until Team F merges a production `ExternalKnowledgeRetrievalPort` implementation and wires it via `McRegistrationHooks.setExternalKnowledgeRetrievalPort(...)`, production runs advertise only the 8 local tools and degrade honestly (`EXTERNAL_SERVICE_UNAVAILABLE`, zero fabricated documents) if a model invokes tools 9–11.
   - Consequence: in live production right now, **unseen mods with standard/tagged recipes or observed structures/items** work end-to-end using local runtime facts + AI reasoning, while **unseen mods whose core progression has zero local recipes and requires external wiki docs** (like S1's non-crafting nighttime altar ritual) await Team F's backend to supply external doc snippets.
2. **Real Cloud LLM Prompt Adherence & Multi-Round Latency Not Live-Tested**:
   - All model interactions in this swarm were tested against a deterministic local `127.0.0.1` OpenAI-compatible HTTP mock (`env -u ARIA_LLM_API_KEY`).
   - Real cloud models (OpenAI / DeepSeek / Gemini / local Ollama via OpenAI-compatible endpoint) may vary in how reliably they emit clean `tool_requests[]` and `proposed_routes[]` JSON schemas across 1–3 rounds, how concisely they phrase Chinese/English companion dialogue, and how end-to-end 2–3 round latency feels under real network RTT.
   - Safety mitigation already in place: `OpenAiCompatibleCloudProvider` handles plain JSON, plain text, and malformed/truncated JSON gracefully; `PlanningOutputVerifier` validates every claim and falls back cleanly to deterministic grounded routes/replies if proposals are malformed or all rejected.
3. **Interactive Client GUI & Companion Visual Presentation Not Live-Tested**:
   - `runGameTestServer` verifies the real headless Minecraft 1.21.1 / NeoForge 21.1.268 server runtime (`20/20` GameTests, `0` `RuntimeDistCleaner` issues), but does not launch an LWJGL client window or exercise client chat/dialogue screen layout for multi-route AI proposals or multi-round "thinking" pending indicators.
4. **World-State & Machine Prerequisite Sensors**:
   - Team B's current `TurnGameContextCapture` and `ExplorationObservationPort` capture held items, crosshair targets, containers, biomes, visited structures (`COMPLETED_UNKNOWN`), and installed mod metadata without exposing private coordinates.
   - Environmental/ritual prerequisites (e.g., moon phase, open-sky altar multiblock completion, machine FE/RF power connection, Create SU stress capacity, fluid piping, biome weather) remain honestly classified as `UNKNOWN_PREREQUISITE` (`feasibleNow = false`, `readyToRunNowStatus != VERIFIED_CURRENT`) rather than being guessed.
5. **Storage Network & Unopened Container Boundaries**:
   - Inherited from J3/J3.1: AE2 / Refined Storage / Tom's Simple Storage network contents are not queried automatically; unopened loot containers and unloaded chunks remain explicitly `UNKNOWN` rather than counted as `0` or available.
6. **Natural Language Topic Selection Edge Cases**:
   - `ProposalSelectionResolver` intentionally prioritizes safety over aggressive guessing: multi-option phrasing, questions, ambiguous 2+ route title overlaps, or vague acknowledgments resolve as `AMBIGUOUS` (`CLARIFY_ONLY`, zero disk writes) so the planner never silently commits the wrong goal.
7. **Team D Mechanical Gates & Semantic Review Boundary**:
   - After Wave 2 Phase 2's generalized partial-material `bypassedSteps` fix, Team D's `acceptance_runner.py evaluate --run-dir reports/a-planning/run` passes all mechanical & Critical Gates with **`0` failures** (`overall_passed=True`, `EVALUATED_SIMULATED_ONLY`, `structural_pass=true`, `0` `MISSING_BYPASSED_STEPS`, down from `5`). Passing J4 overall still requires a real cloud-model run (`j4_live_model`, now supported opt-in via `DPlanningLiveModelEvalExportTest`) plus completed human/blind semantic scoring (`D1–D7` / `S1–S5`).
8. **`CloudProviderPreset` Default Model ID Status (Checked 2026-12-18)**:
   - **DeepSeek (`https://api-docs.deepseek.com/quick_start/pricing`)**: Confirmed retired (`deepseek-chat` and `deepseek-reasoner` replaced by `deepseek-flash` and `deepseek-v4-pro`). Left unchanged on `a-planning/tools-for-questions` ONLY because updating `CloudProviderPreset.DEEPSEEK` requires updating `mod/src/test/java/com/aria/companion/client/dialogue/SettingsViewStateTest.java:189` (`assertEquals("deepseek-chat", state.getModelId())`), which is under `client/**` (outside Team A's allowed file ownership list). Recommended 2-line Tech Lead / Team C follow-up: switch `CloudProviderPreset.DEEPSEEK` to `"deepseek-flash"` and assert `CloudProviderPreset.DEEPSEEK.defaultModelId()` in `SettingsViewStateTest.java:189`.
   - **OpenAI (`https://platform.openai.com/docs/deprecations`)**: `gpt-4.1-mini` (`gpt-4.1-mini-2025-04-14`) is deprecated (notice `2026-10-14`) with scheduled API shutdown **`2027-01-14`** (recommended replacement `gpt-6-luna`). Not yet retired on `2026-12-18`, so kept unchanged per policy; plan migration before `2027-01-14`.
9. **Remaining `providers` <-> `planning` Package Import Cycle**:
   - After the Phase 1 7-file split, `CloudPromptAssembler` still imports `com.aria.companion.planning.tools.PlanningToolRegistry` and `ExternalDocumentSanitizer` imports `com.aria.companion.providers.SecretRedactor`. Left intact per Phase 1 rule (did not fall out for free without moving `PlanningToolRegistry` into `protocol/`).
10. **Strict Verification Boundary Summary**:
    - **Verified by automated tests**: Pure-Java unit/bridge/loopback tests (`58` suites / `542` tests: `541` passed, `1` opt-in skipped), real headless NeoForge 1.21.1 GameTests (`27/27` passed across 22 live mods), JAR Java 21 / zero-common-client-ref audit, 6 fresh-JVM identical export hashes, and Team D mechanical evaluation (`0` failures).
    - **Not verified in a real Minecraft client**: Interactive LWJGL GUI window, client dialogue screen rendering, and human playtesting.
    - **Not verified with a real cloud model**: Live paid OpenAI/DeepSeek API calls (`ARIA_LLM_API_KEY` unset; `DPlanningLiveModelEvalExportTest` exercised only against an ephemeral `127.0.0.1` loopback server).

---

## 3. Recommended Cross-Team Integration Order

1. **Step 1 — Merge Team A (`a-planning/ai-driven-planning`) into `main`**:
   - Self-contained, pure Java 21, zero breaking changes to Team B / Team D / J1–J4 tests (`480/480` JUnit, `20/20` real NeoForge GameTests), fails closed cleanly with `ExternalKnowledgeRetrievalPort.UNAVAILABLE` until Team F arrives.
2. **Step 2 — Team F Production External Retrieval Adapter**:
   - Implement `com.aria.companion.protocol.ExternalKnowledgeRetrievalPort` (opt-in pure-Java authoritative doc client per Team F's Route B findings: Modrinth/CurseForge/official wiki APIs, zero scraping, honoring `RetrievalRequest` bounds and `CancellationToken`).
   - Register via `McRegistrationHooks.setExternalKnowledgeRetrievalPort(...)` once enabled by player config. Zero changes needed inside Team A's planning loop, scrubber, or claim validator.
3. **Step 3 — Team D Open-Ended Semantic Acceptance Track (`v1.1.0-open-ended`)**:
   - Add Layer A slug-independent claim/safety gates (`G-GROUND`, `G-RUNTIME`, `G-UNCERT`, `G-SAFE`, `G-INTENT`, `G-PASSIVE`) and Layer B 7-dimension blind scoring (`D1–D7`), then run live cloud-model evaluation (`execution_mode = "j4_live_model"`) with real API keys in a controlled human/panel scoring pass.
4. **Step 4 — Optional Team B World/Progression Enrichment & Interactive Client UX Pass**:
   - Optionally expose public advancement/quest visibility adapters and live environmental hints (time-of-day/weather/public biome tags) through existing Team B ports, plus interactive Minecraft client playtesting of multi-round planning latency and dialogue presentation.
