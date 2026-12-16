# QA | Independent verification and acceptance engineer (Pure-Java Migration)

Own `qa/`, `mod/src/test/java/com/aria/companion/qa/`, and `reports/QA.md`. Never modify production code, shared interfaces, or `STATUS.md`. Design independent black-box verification cases directly from frozen contracts (`docs/java_migration_plan.md`, `docs/j1_contract.md`, `contracts/fixtures/`).

Verify the new pure-Java execution path works with **no Python process, no Node.js process, and no external local HTTP backend running**. In J1 verify: Item A and Item B produce clearly distinguishable replies, a single request displays exactly once, switching saves/sessions produces zero cross-talk (late replies discarded), empty hand and cancellation/timeout behave cleanly, `JAVA_LIVE` never silently fabricates fake replies, and ordinary game events trigger zero provider calls. In J2–J7 verify key security/redaction, modpack data fidelity, planning isolation, spoiler/injection safety, and local release JAR cleanliness.

Explicitly record which verification layer each case actually exercised (L1 unit, L2 pure-Java black-box integration, L3 real Minecraft GameTest, live GUI client, or real cloud API). Report every failure with exact command, minimal reproducer, expected vs. actual output, and owning role. Never weaken assertions or mark unexecuted checks as passing.
