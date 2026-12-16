# Execution protocol

## Lead responsibilities

Own the architecture, integration code, shared contracts, build, reviews, fault triage and release. Inspect tool availability, project instructions, existing edits, Java, Gradle, Node, Python, network and display access. Record concrete constraints and the actual concurrency mode. Avoid requiring a specific IDE feature or a separate model subscription.

Create STATUS.md with one row per work package. Track role, actual worker ID if available, dependency, ownership, state, evidence, blocker and next step. States are queued, running, blocked, review, repair, verified and deferred. Record simulated and live verification separately. Keep each worker's task small enough to checkpoint. If the session resumes, validate prior evidence against the current tree and restart only unfinished work. Never promise that a terminated session will restart itself.

## Stage 0 | Establish a common contract

Before parallel implementation, inspect the repository and freeze a minimal v1 boundary. Create contracts/ with versioned schemas, example payloads, shared domain types and interface definitions. Write a short module map, exact paths, test commands and the selected build layout. Use the following defaults unless the existing repository dictates equivalents. Publish any remapping to all affected workers before edits.

- Lead owns root files, configuration, dependency manifests and locks, Gradle wrapper and build files, shared mod metadata and localization assembly, contracts/, backend/aria/main.py, backend/aria/shared/, the Java bootstrap, scripts/, docs/ except assigned subtrees, STATUS.md and release outputs.
- MC owns Java packages game/ and bridge/ under the chosen mod source root, corresponding Java tests and its own entity assets.
- BE owns backend/aria/runtime/, backend/aria/providers/ and backend/tests/runtime/.
- PLAN owns backend/aria/planning/, backend/aria/memory/, migrations within memory/ and backend/tests/planning/.
- TOOLS owns backend/aria/tools/, backend/tests/tools/ and docs/integrations/.
- UX owns Java package client/dialogue/, matching tests, UI assets, character/ and skills/.
- QA owns qa/ including black-box tests, synthetic worlds, evaluation rubrics, reproduction scripts and results.
- Each worker additionally owns reports/<ROLE>.md. No shared append-only scratchpad. The lead merges localization fragments, registrations and dependencies by request.

Define the game-to-service transport, authentication lifecycle, thread boundaries, schemas for chat, snapshots, events, replies, actions, cancellation and failures. Specify IDs, deduplication keys, schema version, time/units, optional fields, freshness, dimension and world scoping. Include a complete Chinese dialogue fixture, a stale-session fixture and an invalid-action fixture. Define ports for provider, tool registry, planner, memory store and UI callbacks. Pin who calls whom. BE runs the loop, PLAN selects context and validates plan changes, TOOLS returns sourced facts, MC owns game state, UX renders, lead wires the components. Keep the lead's contract small enough to prove with a round-trip test. Never wait on live services before releasing this baseline.

## Stage 1 | Dispatch and build in parallel

Use one lead plus up to six workers. With six slots launch MC, BE, PLAN, TOOLS, UX and QA together. With fewer slots prioritize the longest integration risks. For three slots start MC, BE and TOOLS, then assign PLAN, QA and UX as slots free. With one or two slots start MC then BE and pull remaining roles in order TOOLS, PLAN, QA, UX. The lead may take an unassigned role while others run after reserving its scope. Release a blocked worker's slot after a documented handoff. Every role must run, even if multiple roles share a worker over time. If delegation is unavailable, record the reason and execute the same briefs locally in dependency order. Never simulate worker IDs.

Give each worker this dispatch, filling every bracket and providing the actual files or their contents if context is isolated.

> You own [ROLE] for Aria. Read the common rules, SPEC.md, your role brief, the ownership map and contracts v[VERSION]. Implement [WORK PACKAGE] in [EXCLUSIVE PATHS]. Use [PORTS/FIXTURES]. Deliver [ACCEPTANCE TESTS]. Work independently, use explicit test doubles at unavailable boundaries, and send blockers to the lead with a proposed fix. No recursive delegation, shared-file edits or live paid calls. Return a concise handoff and write reports/[ROLE].md with paths, commands, outcomes, limitations and next integration step.

Use disjoint files in a shared workspace or separate worktrees if supported. For isolated workers, transfer patches or use the host's merge facility. Verify changes landed in the main workspace. Serialize tasks that mutate shared build outputs or use separate build directories, ports and databases. Never discard another worker's changes. Only the lead runs shared dependency updates and full release builds.

While workers implement, build bootstrap wiring, configuration, project-local setup/start/stop scripts and a fixture-driven smoke runner. Resolve dependencies and review completed changes immediately. Keep active work moving. If an interface is missing, the requester supplies a minimal example and proposed signature. The lead decides, changes the contract and fixture, increments the revision and notifies affected owners. Retest both sides. No private protocol forks.

## Stage 2 | Integrate progressively

1. Connect BE + PLAN + TOOLS in a terminal demo. Verify a tool request, evidence return, plan, rejection and revised plan. Reopen the database and switch saves.
2. Connect MC + UX to the same protocol. Verify a fixture round trip, cancellation, reconnect and an offline service. Compile the real mod. Test a client only in an isolated world if available.
3. Connect the game to the real backend. Probe actual McInsight capabilities where available. Test the basic fallback separately. QA runs the scenario matrix against the integrated build. A missing live dependency blocks only that assertion.
4. Lead reviews each diff for contract drift, game-thread stalls, secret exposure, world leakage, unsupported factual claims and paths that only work with mocks. QA independently checks user-visible behavior. If no separate reviewer is available, do a fresh review pass and label it accordingly.

## Stage 3 | Repair, verify and hand off

For each failure capture a minimal reproducer, expected and actual results, severity and owner. Assign the fix to the original owner when available. QA preserves the failing example and retests the integrated fix. The lead resolves cross-module faults and runs regression checks. After two failed attempts at the same fault, reassess the assumption, inspect primary sources and try a smaller viable design. Continue other tracks. Never weaken assertions, delete failing tests or hide an unimplemented path behind a successful fixture.

A worker handoff is ready for review only with changed paths, contract revision, exact commands, outcomes, evidence, limits and integration instructions. A worker saying “done” does not close a milestone. Inspect and rerun. Reassign abandoned work only after its previous owner stops writing.

Release when the core loop passes all feasible checks and remaining blockers are documented. Deliver the SPEC.md artifacts, six role reports and a status table with actual execution mode, test counts, build output, live checks and blocked checks. Distinguish a working offline demo from verified gameplay and model quality. Provide exact PowerShell commands for first launch, a five-minute manual acceptance route and any missing user-only steps. If incomplete, label the release partial and name the first failing step.

---

## Pure-Java Migration Addendum (`J0–J7`)

Beginning with batch `J0`, Aria transitions from a local Python HTTP sidecar to a **pure-Java single-player NeoForge mod** (`com.aria.companion.*`) with zero Python, Node.js, external MCP, or local HTTP server prerequisites for players. The legacy Python implementation (`backend/`, `eval/`, `scripts/`) is preserved strictly as a migration reference and developer benchmark tool.

- **Authoritative Roadmap & Queue**: `docs/java_migration_plan.md` (`J0–J7` scope, product boundaries, baseline record, and acceptance criteria).
- **Frozen J1 Contract**: `docs/j1_contract.md` and `contracts/fixtures/j1_offline_item_qa.json`.
- **Pure-Java Exclusive Ownership** (under `mod/src/main/java/com/aria/companion/` + matching tests under `mod/src/test/java/com/aria/companion/`):
  - **Lead**: Root files, `docs/`, `roles/`, `contracts/`, `STATUS.md`, Gradle build & metadata, `AriaMod`, `AriaClientMod`, `AriaConfig`, `protocol/*`, `game/McRegistrationHooks`, `mod/src/gametest/`, release artifacts.
  - **MC**: `game/*` (except `McRegistrationHooks`), `bridge/*`, matching tests, entity textures, `reports/MC.md`.
  - **BE**: `runtime/*`, `providers/*`, matching tests, `reports/BE.md`.
  - **PLAN** (`J4+`): `planning/*`, `memory/*`, matching tests, `reports/PLAN.md`.
  - **TOOLS** (`J3/J5+`): `tools/*`, matching tests, assigned `docs/integrations/`, `reports/TOOLS.md`.
  - **UX** (`J2/J6+`): `client/dialogue/*`, UI assets, `character/`, `skills/`, matching tests, `reports/UX.md`.
  - **QA**: `qa/`, `mod/src/test/java/com/aria/companion/qa/`, `reports/QA.md` (independent verification; never edits production logic).
- **Dispatch & Verification Rules**: Spawn only the roles needed for the active `J` batch. Lead freezes shared contracts first, resolves cross-module dependencies, performs full Gradle integration builds (`verifyJavaToolchain`, `test`, `runGameTestServer`, `build`), and solely updates `STATUS.md`. Historical `Stage 0–3` "Complete" status never implies `J0–J7` pure-Java targets are complete.
