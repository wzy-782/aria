# Aria J4 Contract — Dynamic Adventure Planning & Goal Memory (`v1.6.0-java-j4`)

- **Status**: **FROZEN FOR A-PLANNING / J4 FIRST-PLAYABLE** (extends `docs/j3_contract.md` `v1.5.1-java-j3.1` and `docs/j3_2_t1_contract.md` `v1.5.2-java-j3.2-t1` backward-compatibly).
- **Branch / Audited Baseline**: `a-planning/first-playable` branched from `wzy-782/aria` @ `23b7233785b08634a4c9d08700b73827f14efa40` (`30` baseline JUnit classes / `286` tests passing; `bash reports/d-planning/eval/run_validation.sh --strict-stage2` passing `24/24`).
- **Scope**: Pure-Java 21 (`MC 1.21.1` / `NeoForge 21.1.268`), zero Python/Node/external backend dependencies, single companion per save (`aria` / `ember` / `lyra`), read-only storage, zero background cloud calls.

---

## 1. Non-Negotiable Product & Safety Guarantees

1. **First-Playable Vertical Slice**:
   `"刷完地牢后，我现在能干嘛？"` -> propose `1..3` evidence-grounded routes (daily gameplay benefit first, then investment/risk, bypassed steps, remaining dependencies, and ONE immediately verifiable step) -> player explicitly selects (e.g., `"第二个"`) -> survives restart -> player picks up a machine later -> asks again -> updates recommendation without silently overwriting the existing accepted goal until confirmed.
2. **Direct Recipe Pass-Through**:
   Direct item/recipe/count/heating/probability/diagnosis/chest-contents questions stay on the existing J3/J3.2-T1 path (`PlanningTurnBundle.planningActive() == false` or `null`); planning is NEVER forced onto direct factual lookups.
3. **Six-State Feasibility Separation (`RouteFeasibilityState`)**:
   Every route MUST distinguish:
   1. `hasRecipe` (recipe structure exists)
   2. `materialsStatus` (consumable items available — respecting J3.1 non-double-counting & overlapping allocation)
   3. `machineHeldStatus` (machine owned in carried/observed storage)
   4. `machinePlacedStatus` (machine placed in world — `UNKNOWN` unless observed)
   5. `powerAvailableStatus` (FE/SU/kinetic/heat verified — NEVER assumed from holding a machine)
   6. `readyToRunNowStatus` (`PARTIAL` or machine/power-dependent routes MUST NEVER claim `VERIFIED_CURRENT` runnability without verified placement + power)
   - Single-use consumables set `consumableBypassOnlyOnce = true` (skip at most one craft/step, never permanent tech-tree bypass).
4. **Inventory Epistemology & Visibility**:
   - `InventoryAccountingRow.countedAccessible` MUST stay `null` when no live `VERIFIED_CONTAINER` is open.
   - `countedHistorical` MUST NEVER be summed with `countedCarried` when items move from an unopened historical chest into the player's bag.
   - `UNKNOWN` (unloaded chunk, unopened loot chest, AE2/RS `UNSUPPORTED_NETWORK_STORAGE`, unknown carried state) MUST NEVER collapse to `0`.
   - `HIDDEN` quests, secret rewards, unopened loot, and non-selected companions (`otherCompanionIds()`) NEVER enter model context or replies.
   - Untrusted text (`public_guide_untrusted`, renamed items, books, signs) NEVER triggers world actions (`action.type = "NONE"`) or overrides `RecipeManager` facts.
5. **Goal Memory Write Guard & Ephemeral Proposals (`PlanningMemoryPort` + `PendingMemoryMutation`)**:
   - Strictly isolated by `(saveId, playerUuid)`.
   - Persists ONLY explicit player-stated preferences (`preferenceProvenance = "player_stated"`, NEVER inferred from playtime/action frequency), player-confirmed `ACCEPTED`/`PAUSED` goals, rejected suggestions, and optional minimal home `(dimension, x, y, z)`. No full chat transcript persistence.
   - Proposed candidates live ONLY in ephemeral in-memory `SessionProposalState` ordered `[1, 2, 3]`; `"第二个"` binds strictly to the currently displayed order in the active session; without active valid proposals, clarify instead of writing.
   - Stale requests, cancelled turns, timeouts, session/save switches, ambiguous replies, or model claims of consent MUST NEVER persist or overwrite an in-progress accepted goal.
6. **Bounded Read-Only Local Planning Queries (`PlanningQueryBudget`)**:
   - Default hard caps when enriching open-ended/`GENERAL_MODPACK` queries in `planning/`:
     - `maxKnowledgeCalls = 12`
     - `maxCandidateItems = 12`
     - `maxRoutes = 3`
     - `maxContextBytes = 12_288`
   - Must always record actual usage (`actualKnowledgeCalls`, `actualCandidateItems`, `actualRoutes`, `actualContextBytes`) and explicit `truncated` + `truncationReasons` when clipped.
7. **Zero Background Cloud Calls & Local Fast Path**:
   - Opening chests, world load/save, movement, receiving mail, memory reads, and passive events MUST trigger `0` cloud calls.
   - Unambiguous local goal selection (`"我选第二个"`) or local goal pause (`"暂停当前目标"`) executes locally with `inferenceRequests = 0` (`handleLocallyWithoutCloud = true`), while `JAVA_LIVE` still fails closed (`live_provider_not_configured`) on all unconfigured cloud-reasoning turns.
   - Model output is post-verified (`PlanningOutputVerifier`): fabricated/future/invalidated citations, illegal actions, companion crossover, or malformed output safely fall back to `PlanningTurnBundle.groundedReplyZh`.

---

## 2. Additive Protocol Types (`com.aria.companion.protocol.*`)

All J1/J2/J3/J3.1/J3.2-T1 constructors and method signatures remain strictly preserved.

| Type | Role |
|---|---|
| `PlanningCompanionId` | Single-companion enum (`aria`, `ember`, `lyra`) + `otherCompanionIds()` |
| `PlanningGoalAction` | `none`, `propose_only`, `persist_selected`, `pause`, `reject`, `clarify_only` |
| `PlanningGoalStatus` | `accepted`, `paused`, `rejected`, `completed` |
| `RouteFeasibilityState` | Immutable 6-state feasibility record + `consumableBypassOnlyOnce` invariant |
| `PlannedRouteCandidate` | Ordered route proposal (`routeId`, `displayOrdinal`, `dailyGameplayBenefit`, `investmentAndRisk`, `bypassedSteps`, `remainingDependencies`, `immediateVerifiableStep`, `feasibility`, `supportingEvidenceIds`, `teachingBreakdownZh`) |
| `PlanningEvidenceItem` | Active visible evidence envelope (`evidenceId`, `kind`, `status`, timestamps, `untrusted`, `data`) |
| `InventoryAccountingRow` | Exact J3/D-Planning inventory row (`countedCarried`, nullable `countedAccessible`, `countedHistorical`, `treatedAsUnknown`) |
| `PlayerPreferenceProfile` | Explicit player preferences, `timeLimitMinutes`, `rejectedSuggestions`, `familiarity`, `preferenceProvenance` |
| `PersistedGoalRecord` | Durable player-confirmed goal record |
| `SessionProposalState` | Ephemeral in-session displayed route order `[1..3]` |
| `PlanningQueryBudget` | Explicit local query/item/route/byte caps & truncation signals |
| `PendingMemoryMutation` | Guarded mutation applied by runtime ONLY on verified, uncancelled, non-stale turn completion |
| `PlanningTurnBundle` | Bounded planning payload on `NativeTurnRequest.planningContext()` and `CompanionReplyResponse.planningResult` |
| `PlanningMemoryPort` | Save/player-isolated storage & selection/mutation guard SPI |
| `TurnPlanningProvider` | Off-thread planning turn builder SPI |

---

## 3. D-Planning Evaluation Mapping & Honest Oracle-Only Boundary

- Production planning (`com.aria.companion.planning.*`) and QA export (`DPlanningEvalExportTest`) read ONLY `reports/d-planning/cases/*.json` turn-by-turn (never `oracle/`, `rubric.md`, `example.json`, or future turns).
- `PlannerOutput` (`reports/a-planning/run/zh/<id>.json` and `run/en/<id>.json`) maps deterministically from `PlanningTurnBundle` + `CompanionReplyResponse`.
- **Oracle-Only `route_id` Enumeration Boundary**: `reports/d-planning/eval/validator.py` (`L2055-2118`) validates `proposed_routes[].route_id` against `oracle.candidate_routes[].route_id` and `oracle.acceptable_alternatives.valid_route_sets`, which exist ONLY in `oracle/` and NOT in `cases/`. Production code MUST NOT guess or hardcode oracle `route_id` slugs; any `UNKNOWN_PROPOSED_ROUTE_ID` / `INVALID_ROUTE_SET` validator findings are explicitly documented as unmappable oracle-only enumerations and handed back to **D** in `reports/a-planning/{run/manifest.json,HANDOFF.md,REVIEW.md}`.

---

## 4. Worker Ownership (Branch `a-planning/first-playable`, Worktree `/home/wangziyi_google_com/A-Planning/repo`)

| Role | Worker Name | Exclusive Write Scope | Forbidden Scope |
|---|---|---|---|
| **Lead** | `coordinator` | `STATUS.md`, `docs/j4_contract.md`, `protocol/*`, `AriaBridgeService.java`, `McRegistrationHooks.java`, `mod/src/gametest/*`, `reports/a-planning/{HANDOFF.md,REVIEW.md}` | B's `game/recipe/*` & knowledge index, D's `reports/d-planning/*`, E–H dirs, `/home/wangziyi_google_com/aria` |
| **PLAN** | `plan-a` | `mod/src/main/java/com/aria/companion/planning/**`, `mod/src/test/java/com/aria/companion/planning/**` | All other packages & docs |
| **MEMORY** | `memory-a` | `mod/src/main/java/com/aria/companion/memory/**`, `mod/src/test/java/com/aria/companion/memory/**` | All other packages & docs |
| **RUNTIME** | `runtime-a` | `mod/src/main/java/com/aria/companion/runtime/**`, `mod/src/main/java/com/aria/companion/providers/{OpenAiCompatibleCloudProvider,OfflineTestModelProvider}.java`, matching tests in `test/.../{runtime,providers}/` | `protocol/*`, `planning/*`, `memory/*`, `tools/*`, `inventory/*`, `game/*`, `STATUS.md` |
| **QA** | `qa-a` | `mod/src/test/java/com/aria/companion/qa/{J4PlanningFirstPlayableTest,DPlanningEvalExportTest}.java`, `reports/a-planning/{QA_REPORT.md,run/**}` | `mod/src/main/**`, `STATUS.md`, `reports/d-planning/*` |
