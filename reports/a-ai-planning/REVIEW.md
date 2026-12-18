# Aria Team A — Independent Coordinator Code Review (`a-planning/ai-driven-planning`)

- **Branch**: `a-planning/ai-driven-planning`
- **Reviewer**: `@coordinator` (independent end-to-end integration & security review across all 5 worker deliverables + Coordinator runtime/provider/NeoForge wiring)
- **Base Integration**: `origin/main @ 8de35b958ad7bbf936426f1842ce06e7b7536b90` merged with `a-planning/first-playable @ 9dec175861ce3eee96fc0c600553cd0f2a6feb34` (`5bf56e6`)

---

## 1. Review Scope & Checklist

Reviewed all production changes (`mod/src/main/java/com/aria/companion/...`), GameTest additions (`mod/src/gametest/...`), unit/black-box tests (`mod/src/test/...`), and documentation (`reports/a-ai-planning/...`) against every requirement in the Team A AI-Driven Adventure Planning specification:

| Review Axis | Verdict | Evidence / Notes |
|---|---|---|
| **Architectural Goal (§3 & Acceptance Criterion)**: Previously unseen gameplay mechanic can become an evidence-grounded recommendation without hardcoded Java planning templates | **PASS** | `PlanningOutputVerifier` delegates `proposedAiRoutes` to `RouteProposalAdmissionValidator` regardless of `routeId`; verified in S1 (`starweave:astral_shard` magic ritual), S2 (`veridian_ruins:sunken_sanctum`), S3 (`emberforge` -> `#c:ingots/solar_alloy` -> `celestial_loom`), S12 (20-mod unseen pack), and live MC GameTest (`ai_live_revisit_ruin`). |
| **Pure Java 21 / MC 1.21.1 / NeoForge 21.1.268 Constraints (§13)** | **PASS** | `100%` Java 21 bytecode (`major=65`), zero Python/Node/local backend, zero third-party JARs bundled, zero web scraping or search-provider credentials in Team A (`ExternalKnowledgeRetrievalPort.UNAVAILABLE` default), zero `net.minecraft.*`/`net.neoforged.*` leaks into `planning/*`, `memory/*`, `tools/*`, `runtime/*`, `providers/*`. |
| **Claim-Level Verification & `LOCAL_RUNTIME_WINS` (§7, §12)** | **PASS** | All 6 `ClaimVerificationStatus` states implemented (`CONFIRMED_LOCAL_FACT`, `DOCUMENTED_EXTERNAL_FACT`, `REASONABLE_SUGGESTION`, `UNKNOWN_PREREQUISITE`, `CONTRADICTED_CLAIM`, `UNAVAILABLE_OR_HIDDEN`); Dinic max-flow prevents double-counting; `resolveCompleteTagMembership` prevents tag truncation; datapack overrides downgrade conflicting external docs to `ADMITTED_CORRECTED`; removed recipes hard-reject. |
| **Bounded Tool-Call Loop & Cancellation/Timeout Safety (§8, §13)** | **PASS** | `JavaTurnRuntime` enforces configurable `PlanningLoopConfig` defaults (`maxModelRounds=3`, `maxToolCalls=6`, `maxExternalRetrievals=2`), checks `isTerminal()` / `cancellationToken.isCancelled()` / `isStaleForSession()` before & after each tool call, falls back safely on round exhaustion, and performs `0` memory writes on cancel/timeout/session switch. |
| **Privacy, Hidden Progression & Prompt-Injection Defense (§12)** | **PASS** | Outbound `DefaultPlanningToolExecutor.scrubExternalQuery` strips UUIDs, session/save IDs, coordinates, seeds, filesystem paths, API keys/tokens, player names, and SNBT/inventory dumps (`0` leaks on `auditOutboundPrivacyViolations`). Inbound `ExternalDocumentEvidence` unconditionally enforces `untrusted=true` and passes two defense-in-depth prompt-injection sanitizers (`DefaultPlanningToolExecutor` + `ExternalDocumentSanitizer`). `PlanningOutputVerifier` clamps `action.type = "NONE"` unconditionally. |
| **Goal Memory Backward Compatibility & Explicit Intent (§11)** | **PASS** | `PlanningMemoryCodec` keeps `schema_version = 1` strictly backward-compatible with legacy JSON while adding 4 optional fields (`route_origin`, `objective_kind`, `external_evidence_refs`, `unknown_prerequisites`). `PlanPersistenceGuard` blocks unconfirmed/blank/stale writes; `ProposalSelectionResolver` handles natural ZH+EN selections while rejecting ambiguity/questions/negations; cancelled goals persist as `REJECTED` across reload. |
| **Cross-Team Ownership & Anti-Cheating Hygiene (§8, §15)** | **PASS** | Zero edits to Team B's perception/recipe/inventory classes, Team D's `reports/d-planning/**` & `reports/d-acceptance/**`, or `/home/wangziyi_google_com/aria`; zero reads of `oracle/**` or `blind_oracle/**`; `FakeExternalKnowledgeRetrievalPort` strictly isolated under `src/test/java` (`0` occurrences in production JAR). |

---

## 2. Defects Caught & Resolved During Integration Review

Four genuine integration issues were caught during Coordinator review and automated verification, and ALL four were fixed cleanly with regression tests before final acceptance:

1. **Defect #1 (Critical Logic Gap — Zero-Seed `CLARIFY_ONLY` Blocked Novel AI Route Admission in Scenario 1)**:
   - *Finding*: When an unseen mod had zero deterministic Java templates in `RouteCandidateEngine`, `GoalLifecycleEvaluator.handleOpenPlanning` emitted `goalAction = CLARIFY_ONLY` with `pendingMutation = null` (while `handleLocallyWithoutCloud = false`). However, `PlanningOutputVerifier.java` initially restricted `eligibleForAiRouteAdmission` to `PROPOSE_ONLY || REJECT`, which would have silently blocked novel AI routes on exactly the unseen-mod cases where deterministic Java had 0 seeds!
   - *Fix*: Coordinated with `@evidence` (#87/#88) to allow AI route admission on `CLARIFY_ONLY` strictly for open-ended planning intents (`OPEN_ADVENTURE_PLANNING`, `REPLAN_WITH_GOALS`) — while keeping `SELECT_GOAL`, `PAUSE_GOAL`, `CANCEL_GOAL`, `RECALL_GOAL`, and `ASK_CLARIFICATION` strictly blocked — promoting `goalAction` from `CLARIFY_ONLY -> PROPOSE_ONLY` (never `PERSIST_SELECTED`) and emitting `PendingMemoryMutation.sessionProposalsOnly(...)` so natural follow-ups bind cleanly on the next turn.
   - *Regression Coverage*: `PlanningOutputVerifierTest.promotesZeroSeedClarifyOnlyOpenPlanningToProposeOnlyOnAdmittedAiRouteButBlocksSelectGoalClarify` + `AiDrivenPlanningAcceptanceTest` Scenario 1.

2. **Defect #2 (Regression Caught by J1 Suite — `JAVA_OFFLINE_TEST` `inferenceRequests` Inflated to `1`)**:
   - *Finding*: `JavaTurnRuntime.mergeRoundUsage` and `validateAndComplete` unconditionally clamped `inferenceRequests >= roundsExecuted` (`1`) even when `provider.isTestProvider() == true` (`OfflineTestModelProvider`), breaking `J1NativeJavaBlackBoxTest.scenario1_runsPureJavaWithoutPythonNodeOrLocalHttpPort8765` (`expected 0, got 1`).
   - *Fix*: Gated the `roundsExecuted` floor in `JavaTurnRuntime` behind `isLiveNonTestProvider` (`provider != null && !provider.isTestProvider()`) and preserved `0` when `latest.inferenceRequests == 0` in `mergeRoundUsage`.
   - *Regression Coverage*: Full `J1NativeJavaBlackBoxTest` + `JavaTurnRuntimePlanningTest` passing `100%`.

3. **Defect #3 (Fallback Metadata Propagation on Round-Budget Exhaustion)**:
   - *Finding*: When a greedy model exhausted `maxModelRounds = 3` emitting only tool requests, `JavaTurnRuntime` substituted `groundedReplyZh` onto `reply.dialogue` and `reply.planningResult`, but passed the un-updated `authoritative` bundle into `PlanningOutputVerifier.verify`, which reads `authoritative.offlineFallbackUsed()`.
   - *Fix*: Propagated `budgetFallback` (`offlineFallbackUsed = true`, guard note `"planning_loop_budget_reached_fallback"`) onto `finalRoundRequest` before invoking `PlanningOutputVerifier.verify`.
   - *Regression Coverage*: `JavaTurnRuntimePlanningTest.stopsToolLoopGracefullyWhenRoundBudgetExhausted`.

4. **Defect #4 (Compile & Planning Context Budget Alignment in `OpenAiCompatibleCloudProvider`)**:
   - *Finding*: (a) `ExternalKnowledgeLookupDescriptor.objectType()` returns `String` rather than an enum (`d.objectType().name()` flagged during cross-worker compile); (b) `MAX_PLANNING_CONTEXT_BYTES` had been temporarily bumped to `16_384`, diverging from the existing `12_288`-byte (`PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES`) cap asserted by `OpenAiCompatibleCloudProviderTest`.
   - *Fix*: Serialized `sanitizeSingleLine(d.objectType(), 32)` and restored `MAX_PLANNING_CONTEXT_BYTES = PlanningQueryBudget.DEFAULT_MAX_CONTEXT_BYTES` (`12_288`), keeping outbound payloads strictly within both the 12KB planning context cap and 64KB total request cap even with `external_documents[]` and `tool_history[]`.
   - *Regression Coverage*: `OpenAiCompatibleCloudProviderTest` (`18/18` passing, including `boundsOversizedPlanningContextWithin12KBPlanningBudgetAnd64KBRequestCap` and `parsesToolRequestsAndProposedAiRoutesAndSerializesExternalDocsAndTeamBContext`).

---

## 3. Residual Review Observations (Non-Blocking)

- `DefaultPlanningToolExecutor` (2,998 lines) is self-contained, thoroughly tested (`16/16`), and has zero external dependencies; if additional Team F tool categories are added in future milestones, splitting local tool handlers vs external retrieval/privacy helpers into package-private collaborators would keep individual file sizes smaller. Left untouched now to preserve stability and surgical diff discipline.
- `reports/a-planning/run/` regenerated cleanly during `DPlanningEvalExportTest` with updated `planner_commit` / integrated `origin/main` SHA (`8de35b95...`) and `0` non-`CONTRACT-ISSUE-01` errors; kept in sync so Team D's `1.0.0-run` export reflects the latest integrated codebase.

---

## 4. Wave 1 Stabilization Pass Review (`e57fdaf` -> PR #11 Ready)

Independent code review by `@qa-reviewer` and `@coordinator` verified both Tech Lead pre-merge blockers are cleanly resolved within the strict Wave 1 allowed file list:

1. **[P1] Prompt Tool-Availability Mismatch Fixed (`PlanningTurnBundle.java`, `AdventurePlanningService.java`, `OpenAiCompatibleCloudProvider.java`)**:
   - `PlanningTurnBundle` carries additive 27th component `boolean externalRetrievalAvailable`, preserves backward-compatible 20-arg & 26-arg constructors (defaulting `false`), adds `withExternalRetrievalAvailable(boolean)`, and preserves `this.externalRetrievalAvailable` across `withToolRoundResults(...)` and both `withVerifiedOutcome(...)` overloads.
   - `AdventurePlanningService.planFromSnapshotInternal(...)` reads volatile `toolExecutorPort.isExternalRetrievalAvailable()` per turn so live toggling (including `McRegistrationHooks.setExternalKnowledgeRetrievalPort(...)`) takes effect immediately without restart.
   - `OpenAiCompatibleCloudProvider.buildPlanningSystemPrompt(PlanningTurnBundle)` uses `PlanningToolRegistry.availableToolNames(externalAvailable)` and `PlanningToolRegistry.buildCompactPromptSchema(externalAvailable)` as the single source of truth; when `false`, external tool names (`lookup_mod_documentation`, `search_gameplay_knowledge`, `retrieve_public_guide`) are completely absent from the outbound prompt; `MAX_PLANNING_CONTEXT_BYTES = 12_288` and `MAX_REQUEST_BYTES = 65_536` are strictly preserved.
   - Covered by 4 new targeted regression tests (`OpenAiCompatibleCloudProviderTest`, `ProtocolContractTest`, `JavaTurnRuntimePlanningTest` multi-round Round 1 -> Round 2 wire test, `AiDrivenPlanningCoreTest`).
2. **[P2] Root `STATUS.md` Parity Restored**:
   - Restored verbatim via `git checkout origin/main -- STATUS.md`; verified `git diff origin/main -- STATUS.md` is empty (`0` lines).
3. **Non-Blocking Post-Inference Audit Notes (Out of Wave 1 Allowed File Scope)**:
   - `PlanningOutputVerifier.java:842` (`withGoalActionAndMutation`) and `JavaTurnRuntime.java:831` (`recordMemoryMutationRejection`) construct post-inference `PlanningTurnBundle` instances via the 26-arg / 20-arg backward-compatible constructors (defaulting `externalRetrievalAvailable = false`). Because both run strictly *after* all model rounds complete, they have **zero impact** on Round 1–3 outbound system prompts; preserving the diagnostic flag on post-turn bundles can be cleaned up in a follow-up pass when those files are touched.
4. **Verification Boundary Statement**:
   - Automated verification (`484/484` JUnit tests including loopback HTTP mock multi-round tests, `20/20` headless NeoForge 1.21.1 GameTests across 22 live mods, clean Java 21 JAR hygiene audit, empty `STATUS.md` diff vs `origin/main`) **PASSES 100%**.
   - Live paid cloud-model inference (`ARIA_LLM_API_KEY` intentionally unset) and interactive Minecraft client GUI playtesting remain **explicitly unverified** in this offline pass.

---

## 5. Sign-Off

All automated verification gates (JUnit `484/484`, real headless MC 1.21.1 / NeoForge 21.1.268 GameTests `20/20`, clean production JAR hygiene audit, zero `STATUS.md` diff vs `origin/main`, and Team D `1.0.0-run` backward compatibility) pass with zero failures and zero regressions. Ready for PR #11 merge to `main` to unblock Wave 2 (Teams F, B, C, H).
