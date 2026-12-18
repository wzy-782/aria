# Aria Team A — AI-Driven Open-Ended Adventure Planning Handoff (`a-planning/ai-driven-planning`)

- **All-Wave Verification Summary**:
  - **Wave 1 (`a-planning/ai-driven-planning`, merged to `main` via PR #13)**
  - **Wave 2 Phase 1 (`a-planning/provider-split` @ `38ebf855b085b510095e8ae690800877fa627cc2`)**: Golden tests (`a9a6ac6d`) + behaviour-preserving 7-file split of `OpenAiCompatibleCloudProvider.java` (pushed to `origin` ahead of Phase 2 so Teams B & C are unblocked).
  - **Wave 2 Phase 2 (`a-planning/tools-for-questions`, branched from `38ebf855`)**: Unified bounded tool loop on ordinary questions, single per-turn deadline, external source attribution, companionId/speaker alignment, deterministic route seeds (5+1 fresh-JVM SHA-256 proof), 27-field `PlanningTurnBundle` preservation, Team D `MISSING_BYPASSED_STEPS` fix (`5 -> 0`), and opt-in real-model D-Planning export (`DPlanningLiveModelEvalExportTest`).
- **Base `origin/main` Verified**: `50ca4915a064ae6b47c52970953cfa0ef8d6304c` (PRs #11–#14 merged; reproduced baseline `53` classes / `509` unit tests + `26` GameTests all passing before edits).
- **Platform & Runtime**: Pure Java 21 (`21.0.13.1+2-LTS`), Gradle `8.14.2`, Minecraft `1.21.1` / NeoForge `21.1.268` (zero mandatory Python/Node/local service, zero paid API calls during verification).

---

## 1. Executive Summary & Architectural Transformation

Team A has transitioned Aria's adventure planning architecture from a **closed deterministic-template ranker** to an **evidence-grounded, open-ended AI-driven planning loop** while preserving every factual, safety, privacy, and persistence invariant:

- **Before (`first-playable`)**: Java (`RouteCandidateEngine`) generated a closed set of crafting/machine candidate routes; the LLM could only rank those predetermined IDs (`ranked_route_ids`), and `PlanningOutputVerifier` discarded any unknown `routeId` (`ignored_unknown_route_id`). Unseen magic, exploration, farming, or cross-mod mechanics without a Java template could not become grounded recommendations.
- **After (`ai-driven-planning`)**:
  1. **Java collects verified local facts** including Team B's newly merged `ExplorationObservationPort`, `PerceivedObjectSnapshot`, installed mod metadata (`ModpackKnowledgePort.listInstalledMods`), `ExternalKnowledgeLookupPort`, and generic cross-mod `#tag`/recipe links (`CrossModSynergyDiscovery`, zero hardcoded mod pairs).
  2. **The AI inspects facts and requests on-demand local/external knowledge** through a bounded multi-round async loop in `JavaTurnRuntime` (defaults: max `3` model rounds, max `6` tool calls, max `2` external retrievals, shared timeout/cancellation/stale-session fencing) backed by `DefaultPlanningToolExecutor` (`11` reviewed read-only tools: `8` local + `3` external behind Team F's replaceable `ExternalKnowledgeRetrievalPort` SPI).
  3. **The AI may propose novel gameplay routes** (`AiRouteProposal`, arbitrary `objectiveKind`: magic, exploration, farming, artifact investigation, cross-mod synergy, crafting, dimension prep, etc.) without any hardcoded Java template.
  4. **Java validates at the claim level** (`RouteProposalAdmissionValidator` + `ClaimVerificationEngine` + `ExternalDocumentSanitizer` + `PlanningOutputVerifier`): unknown `routeId` alone NEVER rejects a valid proposal; every claim is classified into `CONFIRMED_LOCAL_FACT`, `DOCUMENTED_EXTERNAL_FACT`, `REASONABLE_SUGGESTION`, `UNKNOWN_PREREQUISITE`, `CONTRADICTED_CLAIM`, or `UNAVAILABLE_OR_HIDDEN`; `LOCAL_RUNTIME_WINS` overrides stale external docs; Dinic max-flow prevents double-counting; hallucinated items, removed recipes, invented coordinates, hidden progression/unopened loot leaks, prompt injections, and explicit player-preference violations are hard-rejected.
  5. **Deterministic engine preserved**: `RouteCandidateEngine` remains active as an optional grounded seed source (`RouteOrigin.DETERMINISTIC_JAVA`, now non-industrial-aware and observation-aware) and safe offline fallback.
  6. **Backward-compatible goal persistence**: `FilePlanningMemoryStore` (`schema_version = 1`) safely persists novel AI-generated routes (`route_origin`, `objective_kind`, `external_evidence_refs`, `unknown_prerequisites`), supports natural ZH+EN follow-ups (`"就做第一个吧。"`, `"还是先去那个遗迹。"`, `"之前我们准备做什么来着？"`, `"现在材料够了吗？"`, `"算了，不做这个了。"`, `"Let's do the second one."`, `"What were we working on?"`, `"Do we have enough materials now?"`), enforces explicit player intent and save/player SHA-256 isolation, and keeps local selection/recall/cancel and all passive gameplay at **`0` cloud calls**.

---

## 2. Swarm Roles & Delivered Files

| Swarm Role | Exclusive Scope | Key Deliverables |
|---|---|---|
| `@coordinator` | Shared additive protocol contracts, runtime multi-round loop, cloud provider schema/serialization, NeoForge production wiring, live MC GameTest, final review & handoff | 11 new `protocol/*.java` types + 6 additive protocol updates; `AriaBridgeService`, `JavaTurnRuntime`, `OpenAiCompatibleCloudProvider`, `McRegistrationHooks`; `JavaTurnRuntimePlanningTest` (+3), `OpenAiCompatibleCloudProviderTest` (+1), `ProtocolContractTest` (+1); `J4AdventurePlanningGameTests.j4AiDrivenOpenEndedMultiRoundToolLoopAndGoalLifecycle`; `reports/a-ai-planning/{architecture,HANDOFF,REVIEW,remaining-limitations}.md` |
| `@planning-core` | Team B perception/exploration/mod-catalog ingestion, generic cross-mod synergy, non-industrial open-ended seeds, natural follow-up lifecycle | `CrossModSynergyDiscovery.java` (new), `AdventurePlanningService`, `LivePlanningSnapshotBuilder`, `PlanningEvidenceAnalyzer`, `PlanningIntentClassifier`, `RouteCandidateEngine`, `GoalLifecycleEvaluator`, `PlanningReplyFormatter`, `AiDrivenPlanningCoreTest` (7 tests) |
| `@evidence` | Claim-level route admission, external doc sanitizer, `LOCAL_RUNTIME_WINS`, Dinic conservation, verifier integration | `ExternalDocumentSanitizer.java`, `ClaimVerificationEngine.java`, `RouteProposalAdmissionValidator.java`, `PlanningOutputVerifier.java`, `RouteProposalAdmissionValidatorTest` (9 tests), `PlanningOutputVerifierTest` (+4 -> 10 tests), `reports/a-ai-planning/validation-policy.md` |
| `@tool-integration` | Bounded read-only tool catalog & executor, outbound privacy scrubbing, Team B consumption, Team F replaceable SPI & test double | `PlanningToolRegistry.java`, `DefaultPlanningToolExecutor.java`, `FakeExternalKnowledgeRetrievalPort.java` (`src/test` only), `DefaultPlanningToolExecutorTest` (16 tests), `reports/a-ai-planning/integration-contracts.md` |
| `@memory` | Backward-compatible v1 codec for AI routes, guard invariants, natural ZH/EN follow-up resolution & cancellation persistence | `PlanningMemoryCodec.java`, `PlanPersistenceGuard.java`, `ProposalSelectionResolver.java`, `FilePlanningMemoryStoreTest` (+4 -> 15 tests) |
| `@qa-ai` | Independent 12-scenario black-box acceptance suite, live-captured representative turns, JAR audit, GameTest & Team D verification | `AiDrivenPlanningAcceptanceTest.java` (13 tests covering S1–S12 + live sample capture), `reports/a-ai-planning/sample-planning-turns.json`, `reports/a-ai-planning/acceptance-results.md` |

---

## 3. Complete Deliverables Index (`reports/a-ai-planning/`)

1. `reports/a-ai-planning/architecture.md` — Audit of `first-playable` restrictions, frozen additive contracts, ownership boundaries, and execution flow.
2. `reports/a-ai-planning/integration-contracts.md` — 11-tool catalog, Team B wired ports, Team F replaceable `ExternalKnowledgeRetrievalPort` SPI + outbound privacy rules, Team D `1.0.0-run` compatibility.
3. `reports/a-ai-planning/validation-policy.md` — 6-status claim verification taxonomy, admission decisions, hard-rejection rules, `LOCAL_RUNTIME_WINS`, Dinic max-flow, and untrusted doc sanitization policy.
4. `reports/a-ai-planning/acceptance-results.md` — Full 12-scenario (§14) verification matrix, deterministic vs AI open-ended vs offline fallback comparison, build/JUnit/JAR/GameTest/Team D results, and §15 semantic evaluation proposal for Team D.
5. `reports/a-ai-planning/sample-planning-turns.json` — Machine-readable before/after representative planning turns captured directly from real execution (simulated loopback model boundary clearly labeled).
6. `reports/a-ai-planning/remaining-limitations.md` — Strict 5-column capability verification status matrix, known limitations, and recommended cross-team integration order.
7. `reports/a-ai-planning/REVIEW.md` — Independent Coordinator code review and the 4 integration defects caught & resolved prior to delivery.
8. `reports/a-ai-planning/HANDOFF.md` — This handoff summary.

---

## 4. Verification Summary & Exact Reproduction Commands

### Wave 1 Stabilization Pass (PR #11 Pre-Merge Blockers Resolved)
Two Tech Lead code-review blockers on `e57fdaf107e3dad68bd1f041cdfc93cad29110b3` were resolved surgically without touching unrelated modules:
1. **[P1] Prompt Tool-Availability Alignment**:
   - Added additive 27th component `boolean externalRetrievalAvailable` to `PlanningTurnBundle` (preserving backward-compatible 20-arg and 26-arg constructors defaulting `false`, adding `withExternalRetrievalAvailable(boolean)`, and preserving the flag across `withToolRoundResults(...)` and both `withVerifiedOutcome(...)` overloads).
   - Updated `AdventurePlanningService.planFromSnapshotInternal(...)` to read volatile `toolExecutorPort.isExternalRetrievalAvailable()` per turn and propagate it into every non-passthrough `PlanningTurnBundle`.
   - Updated `OpenAiCompatibleCloudProvider.buildPlanningSystemPrompt(PlanningTurnBundle)` to consume `PlanningToolRegistry.availableToolNames(externalAvailable)` and `PlanningToolRegistry.buildCompactPromptSchema(externalAvailable)` as the single source of truth: when `externalRetrievalAvailable == false` (current production default with `ExternalKnowledgeRetrievalPort.UNAVAILABLE`), ONLY the 8 local read-only tools are advertised and NONE of `lookup_mod_documentation`, `search_gameplay_knowledge`, or `retrieve_public_guide` appear in the system prompt; when `true`, all 11 tools are advertised consistently.
2. **[P2] Root `STATUS.md` Parity**:
   - Restored root `STATUS.md` verbatim to `origin/main` (`git checkout origin/main -- STATUS.md`; verified `git diff origin/main -- STATUS.md` is empty).

All commands below were executed by the Coordinator after all edits with `env -u ARIA_LLM_API_KEY` and JDK `21.0.13.1+2-LTS`:

```bash
# 1. Toolchain verification, full JUnit suite (49 classes / 484 tests), and production build/JAR
cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=../.tools/jdk-21 ./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon --console=plain

# 2. Real headless Minecraft 1.21.1 / NeoForge 21.1.268 GameTest server (20/20 tests, 22 live mods)
cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon --console=plain
git checkout -- reports/gametest

# 3. Root STATUS.md parity with origin/main
git diff origin/main -- STATUS.md
```

### Wave 2 Delivery Summary (Two Branches)

#### Phase 1 — `a-planning/provider-split` (`38ebf855b085b510095e8ae690800877fa627cc2`, pushed)
- **Commit 1 (`a9a6ac6d37fe49802bc9ff5885700c102a715232`)**: Added `OpenAiCompatibleCloudProviderGoldenTest.java` + 24 golden fixtures (`12` req/resp pairs covering ordinary rich evidence, planning with external retrieval available/unavailable, byte-cap trimming tiers, Round 1/2 tool loop, malformed JSON, fenced JSON, closed & unclosed `<think>`) generated against **untouched** `origin/main` (`50ca4915`).
- **Commit 2 (`38ebf855b085b510095e8ae690800877fa627cc2`)**: Pure behaviour-preserving split of `OpenAiCompatibleCloudProvider.java` into the 7 fixed classes (`OpenAiCompatibleCloudProvider`, `CloudReplyParser`, `CloudPromptAssembler`, `CompanionPersonaPrompt` [Team C], `PlanningContextSerializer`, `KnowledgeEvidenceSerializer` [Team B], `CloudTextSanitizer`) + expanded `providerSourceNeverReadsDotEnvOrRealApiKeyEnvVar` to cover all 10 provider files. Zero bytes changed in golden files; `519/519` JUnit (`54` suites), `26/26` GameTests, clean Java 21 JAR (`390` classes, `0` client refs from common code).

#### Phase 2 — `a-planning/tools-for-questions` (branched from `38ebf855`)
1. **2.1 Bounded Tool Loop on Ordinary Questions** (`TurnToolContext`, `NativeTurnRequest`, `JavaTurnRuntime`, `CloudPromptAssembler`, `CloudReplyParser`, `AriaBridgeService.dispatchTurnNative` [2 lines only, 0 import edits]):
   - Reuses the single `JavaTurnRuntime` bounded tool loop (3 rounds, 6 tool calls, 2 external retrievals) for ordinary typed questions when a tool executor is connected; replies without `tool_requests` still finish in `1` cloud call / `0` tool calls; direct local commands, local planning fast path, and passive/proactive events stay at `0` cloud calls / `0` tool calls.
   - Single per-turn deadline (`AriaConfig.DEFAULT_REQUEST_TIMEOUT_MS`, 28 s) applies to BOTH ordinary and planning turns: stops cleanly with the best grounded answer before launching another tool/model round that cannot finish in remaining time, while preserving hard timeout on hung Round 1.
   - Ordinary system prompt advertises ONLY actually available tools via `PlanningToolRegistry` (omitting external tools when unavailable) and keeps byte-for-byte Phase 1 golden compatibility when `toolContext == null` and `companionId == "aria"`.
   - Bounded `tool_context` serialization keeps requests `<= 65,536` B, trimming oldest tool results first with guard note `tool_context_trimmed_oldest_first`.
   - Measured representative ordinary-turn outbound HTTP request sizes: **Round 1 = `6,539` B**, **Round 2 = `7,840` B**, **Round 3 = `8,636` B** (live 22-mod GameTest `OrdinaryQuestionToolsGameTests`: **Round 1 = `8,978` B**, **Round 2 = `11,378` B**).
   - External source attribution: whenever `>0` external docs were retrieved, Java appends one short Simplified Chinese line (`参考来源（外部资料，未经本地验证）：《Title》（host）`) and mirrors unverified `EvidenceRef`s (`0` appended when `0` retrieved); `action.type` stays `NONE` and prompt injection is ignored.
   - Companion identity & `speaker` on ordinary turns resolve from saved `companionId` via `CompanionPersonaPrompt.identityOpeningLine(...)` (zero edits to `CompanionPersonaPrompt.java` or `KnowledgeEvidenceSerializer.java`).
2. **2.2 Correctness Fixes**:
   - **Deterministic route seeds**: Eliminated unordered `HashMap`/`HashSet`/`Map.copyOf`/`Set.copyOf` iteration in `PlanningEvidenceAnalyzer` and `RouteCandidateEngine`. Verified across **6 independent fresh-JVM runs** of `DPlanningEvalExportTest`: 100% identical 34-file SHA-256 digest (`054b014115771984c726894774d80410bac54901fc0a894f244e99d0768314e2`; `zh/dp-facts-06.json` = `01e85df6aeabc9a8abc76d44ee401ee02ace3aa124c4cc93f1220d1580f53b48`).
   - **`PlanningTurnBundle` 27-field preservation**: Added `withGoalActionAndMutation`, `withPendingMutation`, and `withMemoryMutationRejection` on `PlanningTurnBundle` and wired `JavaTurnRuntime.recordMemoryMutationRejection` + `PlanningOutputVerifier` so all 27 fields survive.
   - **Team D `MISSING_BYPASSED_STEPS` (`5 -> 0`)**: Generalized crafting `bypassedSteps` in `RouteCandidateEngine` to record confirmed partial stock (never counting historical unopened chests as confirmed). Team D evaluator (`acceptance_runner.py evaluate --run-dir reports/a-planning/run`) improved from `EVALUATED_FAIL` (`5` critical-gate failures) to `EVALUATED_SIMULATED_ONLY`, `overall_passed=True`, **`0` failures** (`structural_pass=true`, `zh={EQUIVALENT_CONFIRMED: 6, NOVEL: 18, FAIL: 0}`, `en={EQUIVALENT_CONFIRMED: 1, NOVEL: 9, FAIL: 0}`).
   - **`CloudProviderPreset` official model check (2026-12-18)**:
     - **DeepSeek** (`https://api-docs.deepseek.com/quick_start/pricing`): `deepseek-chat` IS retired (replaced by `deepseek-flash` / `deepseek-v4-pro`). **Not changed in this branch** because changing `CloudProviderPreset.DEEPSEEK` breaks `mod/src/test/java/com/aria/companion/client/dialogue/SettingsViewStateTest.java:189` (`assertEquals("deepseek-chat", state.getModelId())`), which lives under disallowed `client/**`. Reported cleanly for Tech Lead follow-up.
     - **OpenAI** (`https://platform.openai.com/docs/deprecations`): `gpt-4.1-mini` is deprecated (notice 2026-10-14) with shutdown scheduled **2027-01-14** (replacement `gpt-6-luna`); not yet retired on 2026-12-18, so left unchanged.
3. **2.3 Opt-in Real-Model D-Planning Export (`DPlanningLiveModelEvalExportTest`)**:
   - Runs ONLY when `ARIA_LIVE_EVAL=1` and `ARIA_LIVE_EVAL_BASE_URL`, `ARIA_LIVE_EVAL_MODEL`, `ARIA_LIVE_EVAL_API_KEY` are set (writes `j4_live_model`, `is_real_cloud_model=true` to `reports/a-planning/run-live/`); cleanly skipped otherwise.
   - Hard caps `ARIA_LIVE_EVAL_MAX_REQUESTS` (default `60`) and `ARIA_LIVE_EVAL_MAX_TOKENS` (default `600000`) stop cleanly and mark the run partial; verified skip, cap, and zero-key-leak behavior against an ephemeral loopback mock only.

### Verification Breakdown (Automated vs. Real MC Client vs. Real Cloud Model)
- **Verified by Automated Tests (`env -u ARIA_LLM_API_KEY`, JDK `21.0.13.1+2-LTS`)**:
  - `./gradlew verifyJavaToolchain test build --rerun-tasks --no-daemon`: **`58` suites, `542` total (`541` passed, `1` opt-in live-eval skipped, `0` failed, `0` errors)** — incl. `10/10` Phase 1 goldens, `11/11` `OrdinaryQuestionToolLoopTest`, `3/3` `OrdinaryQuestionBridgeTest`, `11/11` `PlanningOutputVerifierTest`, `4/4` `DeterministicRouteAndBypassedStepsTest`, `3/3` loopback + `1` skip `DPlanningLiveModelEvalExportTest`.
  - `./gradlew runGameTestServer --no-daemon`: **`27/27` real headless NeoForge 1.21.1 GameTests PASS** (26 baseline + `OrdinaryQuestionToolsGameTests`; `reports/gametest` restored).
  - Production JAR audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`): `391/391` Java 21 (`major=65`), `0` test/GameTest/golden entries, `0` `net/minecraft/client/` refs from common/server code (`javap -v -p`).
  - Team D `acceptance_runner.py evaluate`: **`0` failures** (`0` `MISSING_BYPASSED_STEPS`).
- **Verified in Real Interactive Minecraft Client**: **None** (only headless dedicated GameTest server executed; no LWJGL GUI window or manual client playtest).
- **Verified with a Real Cloud Model**: **None** (`ARIA_LLM_API_KEY` unset throughout; all multi-round & opt-in live-export tests used ephemeral `127.0.0.1` mock servers only).
