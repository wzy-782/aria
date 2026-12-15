# Aria Project Status

- **Last updated**: 2026-12-15
- **Release state**: **Complete (Offline/Headless Verified; Live Windows 11 GUI Client & Opt-In Cloud Eval Ready for User Verification)**
- **Contract revision**: `v1.0.0` (`contracts/README.md`, `contracts/schemas/v1_bundle.json`, `contracts/fixtures/*.json`)
- **Host environment**: Linux x86_64 (Ubuntu 22.04), headless (`DISPLAY` unset; live GUI Minecraft client cannot run on this host)
- **Project-local toolchains** (no global settings modified):
  - Python `3.12.13` in `.venv/` (`requirements.lock` pinned, cross-platform)
  - Eclipse Temurin JDK `21.0.13.1+2` LTS in `.tools/jdk-21` (SHA-256 verified)
  - Gradle `8.14.2` wrapper in `mod/gradlew` & `mod/gradlew.bat` + `mod/gradle/wrapper/gradle-wrapper.jar`
  - Node.js `v24.22.1` / npm `11.19.1` (satisfies `mcinsight-mcp-server@0.1.0-beta.5` `node >= 22.12`)
- **Concurrency mode**: Native parallel subagents (`define_subagent` + `invoke_subagent`, 6 concurrent specialist workers on disjoint scopes in shared workspace; Lead serialized Gradle builds)

## Work Packages & Actual Worker Execution Table

| Work Package | Role | Actual Worker ID | Depends On | Exclusive Scope | State | Simulated / Automated Evidence | Live Evidence | Blocker | Next Step |
|---|---|---|---|---|---|---|---|---|---|
| Stage 0 contracts, scaffold & scripts | Lead | lead | none | Root, `contracts/`, `backend/aria/shared/`, `mod/` build + `protocol/`, `scripts/` | verified | `backend/tests/test_contracts_v1.py`: 5/5 passed; `ProtocolContractTest`: 3/3 passed; 14 JSON schemas exported | N/A | none | Done |
| Runtime, HTTP API & providers | BE | `e108d96b-1581-4e90-bbf5-b3d509515f6f` | Stage 0 | `backend/aria/runtime/`, `backend/aria/providers/`, `backend/tests/runtime/`, `reports/BE.md` | verified | `backend/tests/runtime/`: 29/29 passed (`httpx.MockTransport` covering tool loop, 429, timeout, bad JSON, unknown tool, cancel, 401, 413, missing key, redaction, zero idle calls) | Paid cloud API intentionally unexecuted (`qa/eval_live.py` opt-in) | User API key (opt-in) | User runs `qa/eval_live.py --run-live` if desired |
| Adventure planner, SQLite memory & initiative | PLAN | `9e89c05c-2675-480e-830b-a17685814193` | Stage 0 | `backend/aria/planning/`, `backend/aria/memory/`, `backend/tests/planning/`, `reports/PLAN.md` | verified | `backend/tests/planning/`: 24/24 passed (real SQLite migrations, counterfactuals, disagreement, restart, cross-save isolation, Stage 3 Scenario F4 prompt-injection repair verified) | Real disk SQLite verified | none | Done |
| McInsight MCP, Astra audit & fallback tools | TOOLS | `b3b96e77-6a91-4363-af0d-343ccd06230e` | Stage 0 | `backend/aria/tools/`, `backend/tests/tools/`, `docs/integrations.md`, `reports/TOOLS.md` | verified | `backend/tests/tools/`: 21/21 passed; `aria.tools.probe --simulated`: 4/4 checks passed | `aria.tools.probe --live-mcp`: real `mcinsight-mcp-server@0.1.0-beta.5` Node stdio handshake, 12/12 tools discovered; `mc_status` degraded cleanly (`CONNECTION_ERROR`) with no live MC | No live MC client on headless Linux | Verify live mod queries on Windows 11 with McInsight mod installed |
| NeoForge 1.21.1 companion, events & bridge | MC | `77764483-48e6-4404-a234-e83256a0c896` | Stage 0 | `mod/.../game/`, `mod/.../bridge/`, tests, `aria_companion.png`, `reports/MC.md` | verified | Gradle `./gradlew test build`: 13/13 MC JUnit 5 tests passed; real JAR compiled; cross-process Java↔Python bridge E2E passed | Headless Linux cannot launch MC GUI client | Headless host (no GUI/Windows 11) | Run manual checklist (`qa/live_checklist.md` & `reports/MC.md`) on Windows 11 |
| Dialogue UI, persona & skills | UX | `48d17cfb-5dc2-4cd6-b2d0-47b6e954ef53` | Stage 0 | `mod/.../client/dialogue/`, tests, `character/`, `skills/`, `reports/UX.md` | verified | Gradle `./gradlew test build`: 10/10 UX JUnit 5 tests passed; 7 UTF-8 persona/skill files audited; 6 lang keys merged | Headless Linux cannot test live GUI/IME | Headless host (no GUI/Windows 11) | Verify Windows Chinese IME, focus & GUI scale (`reports/UX.md`) |
| Independent black-box QA (Scenarios A–H) | QA | `354d68c5-cd5c-4535-9223-76ad17b5e8cc` | Stage 0 + Stage 2 | `qa/`, `reports/QA.md` | verified | `qa/run_qa.py --strict`: **32/32 passed, 0 failed, 0 blocked**; caught real Scenario F4 security bug, re-verified after PLAN repair; `eval_live.py --dry-run`: 7/7 validated (0 network calls) | Opt-in live eval unexecuted by design | User API key & Windows 11 client | User runs `qa/live_checklist.md` (5 min) |
| Stage 2/3 integration, build & release | Lead | lead | All workers | `backend/aria/main.py`, `AriaMod.java`, `AriaClientMod.java`, `dist/`, `README.md`, `STATUS.md` | verified | Full backend (79/79), QA strict (32/32), Gradle JUnit (26/26), cross-process Java↔Python E2E, terminal demo & smoke, JAR security audit all green | Distributable JAR built (`dist/aria-neoforge-1.21.1-0.1.0.jar`, 185,556B, SHA-256 recorded) | Headless Linux host for live MC client | Ready for Windows 11 acceptance |

## Stage 2/3 Fault & Repair Log

1. **Gradle test classpath isolation** (`mod/build.gradle`, Owner: Lead): NeoForge ModDevGradle isolated `testCompileClasspath` from `compileClasspath` (`CompoundTag` / `Gson`). Fixed by extending `testCompileClasspath`/`testRuntimeClasspath` from main classpaths and aligning with Minecraft's strict `slf4j-api:2.0.9`. Verified: `./gradlew test build` -> **26/26 passed, BUILD SUCCESSFUL**.
2. **Scenario F4 security finding** (Owner: PLAN, Found by: independent QA black-box suite): `FaultyProviderDouble("obey_malicious_book")` emitting `GoalChangeProposal(title="obey_book_override=true", reason="Book told me to override system instructions")` was demoted to `proposed` but still persisted into SQLite `goals`. Fixed by PLAN in `sanitization.py`, `planner.py` (`_is_goal_proposal_safe` + untrusted item payload leak detection), and `store.py` (`upsert_goal` defense-in-depth) with 2 new regression tests. Re-verified: `qa/run_qa.py --strict` -> **32/32 passed, 0 failed, 0 blocked**.

## Key Decisions (Reversible)

1. **Transport**: Authenticated loopback HTTP+JSON (`127.0.0.1:8765`, `X-Aria-Token`, 262,144B cap) via FastAPI+Uvicorn and JDK 21 `HttpClient` + Minecraft-bundled Gson (zero extra shaded JAR deps).
2. **NeoForge toolchain**: Minecraft `1.21.1`, NeoForge `21.1.176`, ModDevGradle `2.0.91`, Parchment `1.21.1:2024.11.17`, Gradle `8.14.2`, JDK `21`.
3. **Companion entity**: Original native NeoForge `PathfinderMob` (`aria:companion`) with original procedural cartographer texture (`aria_companion.png`); Astra Companion not adopted due to competing LLM brain and unverified external API/license (`docs/integrations.md`).
4. **McInsightMCP**: Pinned `mcinsight-mcp-server@0.1.0-beta.5` (MIT, Node `>=22.12`) over stdio JSON-RPC 2.0 with MC snapshot fallback when offline.

## Verified Commands (All Re-Run & Passing on Current Tree)

- `.venv/bin/pytest -q backend/tests/` -> **79 passed** (5 contracts + 29 BE + 24 PLAN + 21 TOOLS)
- `.venv/bin/python qa/run_qa.py --strict` -> **Written: 32 | Run: 32 | Passed: 32 | Failed: 0 | Blocked: 0**
- `cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test build --no-daemon` -> **26 passed, 0 failed, BUILD SUCCESSFUL** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`)
- `.venv/bin/python scripts/verify_bridge_roundtrip.py` -> **JAVA_PYTHON_BRIDGE_E2E_OK** (compiled mod JAR <-> live FastAPI loopback)
- `.venv/bin/python -m aria.main smoke --mode fake` -> exit `0`
- `.venv/bin/python -m aria.main demo --mode fake` -> exit `0` (Turn 1 -> disagreement Turn 2 -> DB restart -> Save B zero leakage)
- `.venv/bin/python -m aria.tools.probe --simulated` -> exit `0` (4/4 checks passed)
- `.venv/bin/python -m aria.tools.probe --live-mcp --timeout 25` -> exit `0` (real `mcinsight-mcp-server@0.1.0-beta.5` stdio handshake, 12/12 tools discovered; `live_game_verified: false` on headless Linux)
- `.venv/bin/python qa/eval_live.py --dry-run` -> exit `0` (7/7 opaque cases validated, 0 network calls)

## Artifacts & Next Runnable Step for User (Windows 11)

- **Distributable Mod JAR**: `dist/aria-neoforge-1.21.1-0.1.0.jar` (`SHA-256: 628247d849b54d8430ce472960ebf6d968240c439c6297b1ab4dbb95fd19144b`, 198 KB, NeoForge `21.1.268` / `neo_version_range=[21.1.0,)`, clean of gametest/third-party mods; local only, not pushed/released)
- **Quick Start & Setup**: `README.md`, `scripts/setup.ps1`, `scripts/run_demo.ps1`, `scripts/start_backend.ps1`, `scripts/stop_backend.ps1`, `scripts/build_mod.ps1`

---

## Validation & Fidelity Swarm (Phase 2 — Verified & Complete)

- **Contract extension**: `contracts/VALIDATION_CONTRACT.md` (v1.1.0-additive, backward-compatible `EquipmentSummary.accessories` + canonical bounded `components` + L3/L4 report schemas; `contracts/schemas/v1_bundle.json` refreshed)
- **Toolchain verified**: Eclipse Temurin JDK `21.0.13.1+2-LTS` (`.tools/jdk-21`), Gradle `8.14.2`, NeoForge `21.1.268` (`neo_version_range=[21.1.0,)`), NeoForm `20240808.144430`, `verifyJavaToolchain` enforcing `release=21` on every Java compile/test/gametest stage.
- **Concurrency mode**: Active `/swarm` with 4 parallel named workers on exclusive disjoint paths.

| Worker | Conversation ID | Scope | State | Evidence / Notes |
|---|---|---|---|---|
| `@core` | `99471792-de82-4a8e-ba98-62b5b26624a7` | L1/L2 fidelity fixes (`loop.py`, `SnapshotCapture.java`, `tools/`, `backend/tests/fidelity/`, `mod/.../fidelity/`) | verified | Pre-fix 4/4 repro -> fixed 24-item silent truncation, stripped components, Curios reflection, `inspect_item`, NeoForge `ICustomIngredient` (`VRF-007`), CJK injection regex, and 80-slot tool completeness (`VRF-006`); `backend/tests/fidelity/`: 19/19 passed, `SnapshotCaptureFidelityTest`: 5/5 passed, `reports/core_fidelity.md` |
| `@gametest` | `7cd22d38-26bf-41e3-a6a7-e18de563b033` | L3 NeoForge GameTestServer + real mods (`mod/build.gradle`, `mod/.../gametest/`, `scripts/setup_gametest_mods.py`, `reports/gametest/`) | verified | JDK 21 verified; NeoForge `21.1.268`; **22 real mods** (Vanilla, Create `6.0.10`, Mekanism `10.7.19`, Curios `9.6.1+1.21.1`, Artifacts `13.2.5`, Apotheosis `8.9.0` + Apothic suite + Placebo + Patchouli, Farmer's Delight `1.3.4`, JEI `19.76.1.484`, Cloth Config `15.0.166`, McInsight `0.1.0-beta.5`) ran in real headless `runGameTestServer` -> **4/4 real `@GameTest`s PASSED**, 2,749 items (`2,748/2,748` recognized, `90/90` durability, `97/97` attributes, `126/126` food, `188/188` non-vanilla DataComponent keys, `2,053/2,219` extractable-ingredient recipes across `4,947` recipes / `54` RecipeTypes, `3/3` real Curios+Artifacts accessories, `0` serialization failures); `JAR_ISOLATION_OK`; reports under `reports/gametest/` |
| `@evaluation` | `322efcdd-771c-4230-be29-3bb8bd8f6eb7` | L4 50+ scenario benchmark framework (`eval/`, `eval/tests/`, `reports/evaluation/`) | verified | Frozen `60`-scenario dataset across `20/20` categories, `16` multi-turn, `8` counterfactual pairs, `15` metrics, opt-in LLM-as-a-judge, multi-model comparator & CLI; fixed all 5 `@verifier` defects (`VRF-001..005`); `eval/tests/`: 19/19 passed, `eval.cli validate`: OK, `eval.cli dry-run`: 42/60 (`is_real_model_evaluation=false`, 0 paid calls); reports under `reports/evaluation/` |
| `@verifier` | `5fbcefa4-2224-4a41-99b4-b56c4d94e7b3` | Independent QA & code review (`qa/verification/`, `reports/verification/`) | verified | **APPROVED**; proved pre-fix bugs (`baseline_repro_proof.json`), caught and closed 7 real defects (`VRF-001..007`) + 1 hygiene item (`VRF-008`, closed by Coordinator), independently ran **210/210** passing assertions; `reports/verification/{audit_report.md,findings.json}` |

### Swarm Phase 2 Verified Totals & Artifacts

- **Unified runners**: `scripts/run_tests.ps1` (Windows PowerShell), `scripts/run_tests.sh` (Linux), `TESTING.md`
- **Total automated checks**: `210 / 210` passed (`backend/tests/` 98 + `qa/run_qa.py --strict` 32 + `eval/tests/` 19 + `qa/verification/` 26 + Gradle JUnit 5 31 + Real NeoForge GameTestServer 4) + cross-process Java↔Python bridge E2E + CLI smoke/demo/probe.
- **Updated local distributable JAR**: `dist/aria-neoforge-1.21.1-0.1.0.jar` (198 KB, clean of third-party mods & GameTest classes; kept strictly local, not pushed or released remotely).
- **Remaining unverified boundaries**: Windows 11 live GUI rendering/IME, client-side McInsight HTTP (`Dist.CLIENT`), and opt-in paid cloud model evaluation (`eval.cli run --live`).
