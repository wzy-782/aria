# Aria Team A — AI-Driven Open-Ended Adventure Planning Handoff (`a-planning/ai-driven-planning`)

- **Branch**: `a-planning/ai-driven-planning`
- **Integrated `origin/main` Base**: `8de35b958ad7bbf936426f1842ce06e7b7536b90` (Team B PR #10 Generic Perception + `BUG-ME-001` fix)
- **Integrated `a-planning/first-playable` Base**: `9dec175861ce3eee96fc0c600553cd0f2a6feb34` (merged cleanly at `5bf56e65377b27b066b166711cea9eb3ef93f022`)
- **Platform & Runtime**: Pure Java 21 (`21.0.13.1+2-LTS`), Gradle `8.14.2`, Minecraft `1.21.1` / NeoForge `21.1.268` (zero mandatory Python/Node/local service, zero paid API calls during verification)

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

All commands below were executed by the Coordinator after all edits with `env -u ARIA_LLM_API_KEY` and JDK `21.0.13.1+2-LTS`:

```bash
# 1. Toolchain verification, production JAR build, and full JUnit suite (49 classes / 480 tests)
cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=../.tools/jdk-21 ./gradlew verifyJavaToolchain jar test --rerun-tasks --no-daemon --console=plain

# 2. Real headless Minecraft 1.21.1 / NeoForge 21.1.268 GameTest server (20/20 tests, 22 live mods)
cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=../.tools/jdk-21 ./gradlew runGameTestServer --no-daemon --console=plain
git checkout -- reports/gametest

# 3. Team D frozen dataset validation & acceptance runner compatibility check (read-only)
PYTHONDONTWRITEBYTECODE=1 bash reports/d-planning/eval/run_validation.sh --strict-stage2
PYTHONDONTWRITEBYTECODE=1 python3 reports/d-acceptance/runner/acceptance_runner.py evaluate --run-dir reports/a-planning/run --out-json /tmp/aria_ai_coord_eval.json
rm -f /tmp/aria_ai_coord_eval.json
```

### Final Observed Results
- **JUnit 5 Suite**: **`49` classes / `480/480` passed, `0` failures, `0` errors, `0` skipped** (`+58` tests over `422`-test branch baseline).
- **Production JAR**: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` — Java 21 bytecode (`major=65`), `0` non-`com/aria/` classes, `0` test stubs (`FakeExternalKnowledgeRetrievalPort`, `AiDrivenPlanningAcceptanceTest`, `gametest`, `d-planning`, secrets).
- **Real Headless Minecraft GameTests**: **`20/20` PASS** (`22` loaded mods; `0` `[Server thread/ERROR]` / `RuntimeDistCleaner` failures), including live multi-round tool loop + novel AI route admission + natural selection + disk restart + recall + cancel (`j4AiDrivenOpenEndedMultiRoundToolLoopAndGoalLifecycle`).
- **Team D Compatibility**: `run_validation.sh --strict-stage2` **PASS**; `acceptance_runner.py evaluate` reports **`0` intake errors, `0` Critical Gate failures, `10/10` ZH/EN `EXACT_MATCH`, `0` non-`CONTRACT-ISSUE-01` mechanical errors** (`129` expected `contract_issue_01` slug items queued for review).
- **Explicitly Unverified (Honest Boundary)**: Live paid cloud LLM inference quality, Team F's unmerged production web/wiki retrieval adapter (`ExternalKnowledgeRetrievalPort.UNAVAILABLE` in production today), and interactive Minecraft client GUI playtesting.
