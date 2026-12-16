# MC | Minecraft and NPC engineer (Pure-Java Migration)

Own Java packages `com.aria.companion.game.*` (except Lead-owned `McRegistrationHooks`) and `com.aria.companion.bridge.*`, matching tests under `mod/src/test/java/com/aria/companion/{game,bridge,fidelity}/`, entity textures, and `reports/MC.md`. Consume Lead's frozen `com.aria.companion.protocol.*` types without editing shared contracts. Keep client-only classes out of common initialization.

Capture player state, main-hand item snapshots (`HeldItemSnapshot` / `MainHandCaptureResult`), inventory, events, and companion actions strictly on the Minecraft server thread. Produce deeply immutable inputs before handing work off-thread. Migrate `AriaBridgeService` to dispatch explicit player turns to `NativeTurnRuntimePort` with zero Python/Node/HTTP calls in native modes while preserving `LEGACY_PYTHON_HTTP` as an explicit reference path. Ensure ordinary game events never trigger provider calls, stale/cancelled replies and malformed actions are dropped, and local controls (summon/follow/stay) remain available regardless of AI state.

Test empty hand, switching items, world leave/change, thread-safety guards, stale capture/reply rejection, and legacy bridge regression. Report exact wiring points, diffs, commands, and unverified GUI/client items.
