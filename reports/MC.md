# MC Role Report — Minecraft 1.21.1 NeoForge Game Layer & Async Bridge

- **Contract revision**: `1.0.0` (`contracts/README.md`, `contracts/schemas/v1_bundle.json`)
- **Target toolchain**: Java 21, Minecraft `1.21.1`, NeoForge `21.1.176` (Parchment `2024.11.17`)

## Changed Paths (Exclusive MC Scope)

### Bridge (`mod/src/main/java/com/aria/companion/bridge/`)
- `mod/src/main/java/com/aria/companion/bridge/AriaHttpClient.java` — Loopback-only JDK 21 `HttpClient`, `X-Aria-Token` header auth, 262,144-byte request/response cap, connect/request timeouts, exponential backoff (500ms–10s), secret redaction (`redactSecrets`).
- `mod/src/main/java/com/aria/companion/bridge/EventCoalescer.java` — Bounded thread-safe event queue (max 128 pending, max 64/batch, LRU 512 sent-dedup cache) collapsing repeated pickups within 10s buckets and dropping duplicate non-pickup events.
- `mod/src/main/java/com/aria/companion/bridge/GameThreadBridge.java` — Game-thread abstraction port between `bridge/` and `game/` enabling Minecraft-free JUnit 5 testing of threading, staleness, and action validation.
- `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java` — Implements `DialogueActionPort`; owns bounded off-thread executor (2 daemon threads, queue capacity 32, non-blocking reject), cancellation (`/v1/turns/{id}/cancel`), stale-session/save/request discard, double-checked `ActionAllowlist` + game-thread action revalidation, `ActionResultReport` submission, and offline-resilient direct local controls.

### Game (`mod/src/main/java/com/aria/companion/game/`)
- `mod/src/main/java/com/aria/companion/game/AriaCompanionMode.java` — `IDLE` / `FOLLOW` / `STAY` enum matching `NearbySummary.companion_mode` wire strings.
- `mod/src/main/java/com/aria/companion/game/AriaWorldData.java` — Overworld `SavedData` (`aria_world_identity`) persisting stable UUID `save_id` (never keyed by display name, seed, or dimension), owner-to-companion canonical UUID map + `resolveDuplicates(...)`, persisted companion modes, and bounded location bookmarks (max 64).
- `mod/src/main/java/com/aria/companion/game/AriaEntities.java` — Common-only `DeferredRegister<EntityType<?>>` registering `aria:companion` (`0.6x1.8`, eye `1.62`) + `EntityAttributeCreationEvent` listener. Zero `net.minecraft.client.*` imports.
- `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java` — Native `PathfinderMob` companion named `"Aria"`, persistent owner UUID + mode + overhead bubble in `SynchedEntityData` & NBT, vanilla `GoalSelector` AI (`FloatGoal`, `FollowOwnerGoal`, `LookAtOwnerGoal`, `LookAtPlayerGoal`, `SafeIdleGoal`), safe spawn/recall with cross-dimension teleport and duplicate guard, friendly-fire/hazard protection (while allowing `BYPASSES_INVULNERABILITY`), and right-click interaction hook delegating to UX dialogue opener.
- `mod/src/main/java/com/aria/companion/game/AriaCompanionClientRenderer.java` — `@OnlyIn(Dist.CLIENT)` slim `HumanoidMobRenderer` (`PlayerModel` + `ModelLayers.PLAYER_SLIM`) rendering `assets/aria/textures/entity/aria_companion.png` and an optional overhead speech bubble above Aria's nameplate.
- `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java` — Server-thread-guarded `WorldSnapshot` capture: equipment, carried inventory (kept strictly separate from observed containers), health/food/xp/combat/effects, dimension/biome/time/position, block/entity raycast target, nearby hostiles/entities/blocks/companion state, live `RecipeManager` crafting fallback (`mc_fallback`, max 64), and explicit `unknown_fields` reporting.
- `mod/src/main/java/com/aria/companion/game/GameEventCapture.java` — Server-side NeoForge event hooks (`ServerStartedEvent`, `ServerStoppingEvent`, `PlayerLoggedInEvent`, `PlayerLoggedOutEvent`, `PlayerChangedDimensionEvent`, `ItemEntityPickupEvent.Post`, `LivingDeathEvent` with real `DamageSource`, `PlayerContainerEvent.Open`/`Close` for observed chests & `MerchantMenu` trades, `ServerTickEvent.Post` non-blocking flush) and local `/aria` commands (`/aria summon`, `/aria follow`, `/aria stay`, `/aria bookmark <name>`, `/aria mute [on|off]`, `/aria status`) usable completely offline.
- `mod/src/main/java/com/aria/companion/game/McRegistrationHooks.java` — Common-safe registration entrypoints for Lead (`AriaMod.java`) and UX (`getActionPort`, `setUiCallback`, `setDialogueOpenHandler`, `setClientThreadExecutor`, `setClientBubbleListener`). Zero client imports.
- `mod/src/main/java/com/aria/companion/game/McClientHooks.java` — `@OnlyIn(Dist.CLIENT)` entrypoint registering `AriaCompanionClientRenderer::registerRenderers`, `Minecraft.getInstance()::execute`, and renderer overhead bubble forwarding.

### Entity Asset
- `mod/src/main/resources/assets/aria/textures/entity/aria_companion.png` — Original procedurally generated 64x64 RGBA slim player-format PNG (626 bytes; traveling cartographer palette: navy cloak, warm rust-amber scarf, leather & brass satchel; zero copyrighted assets).

### JUnit 5 Tests
- `mod/src/test/java/com/aria/companion/bridge/AriaHttpClientTest.java` (3 tests)
- `mod/src/test/java/com/aria/companion/bridge/AriaBridgeServiceTest.java` (6 tests)
- `mod/src/test/java/com/aria/companion/game/AriaWorldDataAndGuardTest.java` (4 tests)

## Commands Run & Outcomes

Per Lead serialization rules, `./gradlew` was **not** executed. Verification used read-only inspection of `mod/build/moddev/artifacts/neoforge-21.1.176-merged.jar` + `neoforge-21.1.176-sources.jar`, direct JDK 21 `javac` compilation to a scratch directory outside `mod/build/`, and direct execution of all 13 JUnit 5 test methods:

1. **API Verification**: `$PWD/.tools/jdk-21/bin/javap` & `unzip -p` against `mod/build/moddev/artifacts/neoforge-21.1.176-{merged,sources}.jar` confirmed exact 1.21.1 signatures (`SavedData.Factory`, `SynchedEntityData.Builder`, `ItemEntityPickupEvent.Post`, `HumanoidMobRenderer`, `PlayerModel`, `EntityAttachment.NAME_TAG`, `Entity.teleportTo(ServerLevel, ...)`, `DataComponents.ENCHANTMENTS`, `RecipeManager`, `Commands`).
2. **Texture Verification**: `.venv/bin/python` PNG header verification confirmed `64x64`, 8-bit RGBA (`color_type=6`), 626 bytes.
3. **Client-Isolation Static Check**: `grep` verified zero `net.minecraft.client` / `neoforge.client` imports across all common classes (`bridge/*`, `AriaCompanionMode`, `AriaWorldData`, `AriaEntities`, `AriaCompanionEntity`, `SnapshotCapture`, `GameEventCapture`, `McRegistrationHooks`).
4. **Java 21 Compile (`-Xlint:all,-serial`)**:
   - Compiled `AriaConfig.java`, `protocol/*.java`, `bridge/*.java`, `game/*.java`, and all MC test files against `neoforge-21.1.176-merged.jar` + cached Gradle dependency jars into scratch output.
   - **Result**: Exit code `0`, **0 errors, 0 warnings**.
5. **JUnit 5 Execution (13/13 PASSED, 0 failed)**:
   - `AriaHttpClientTest` (3/3): loopback `HttpServer` authenticated Chinese round-trip, oversized payload (>262,144B) rejection & secret redaction, HTTP 401 unauthorized & 5xx exponential backoff.
   - `AriaBridgeServiceTest` (6/6): `RUN_COMMAND` rejected as `rejected_invalid`, unrequested `FOLLOW` during discussion rejected as `rejected_unauthorized`, stale save/session replies discarded + `/cancel` request dispatched, repeated cobblestone pickups coalesced into single event with bounded queue, offline closed-port backend returns immediately without blocking caller thread while preserving direct local `FOLLOW`/`STAY`/summon/mute controls, valid `LOOK_AT_PLAYER` + overhead bubble applied and reported `applied` over loopback.
   - `AriaWorldDataAndGuardTest` (4/4): `save_id`/companion UUID/mode/bookmark NBT save & reload persistence, duplicate companion guard canonical preservation & extra discard, bookmark deduplication & 64-entry cap, mode/snapshot/importance helpers.

## Verified vs Simulated / Live-Client Limits

- **Verified (Observed in automated tests)**:
  - Compilation with zero warnings against actual NeoForge `21.1.176` / Minecraft `1.21.1` bytecode.
  - Real loopback HTTP transport (`127.0.0.1`) against JDK `com.sun.net.httpserver.HttpServer` stub, including auth header, size caps, backoff, redaction, Chinese UTF-8 JSON round-trip, and cancellation.
  - `AriaBridgeService` staleness discarding, `ActionAllowlist` rejection of malformed/unauthorized actions, `EventCoalescer` pickup coalescing & bounds, non-blocking offline degradation, and direct local controls.
  - `AriaWorldData` NBT serialization/deserialization (`CompoundTag`) and duplicate-companion resolution logic.
- **Simulated / Not Yet Live-Client Verified**:
  - `GameThreadBridge` in unit tests uses `RecordingGameBridge` (explicit test double).
  - Full Gradle build (`cd mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test build`) is deferred to Lead Stage 2.
  - Live NeoForge client rendering of `aria_companion.png` on `PlayerModel(PLAYER_SLIM)`, overhead bubble readability in 3D space, `FollowOwnerGoal` pathfinding around real terrain/water, right-click dialogue opening, and real world save/reconnect lifecycle have **not** yet been observed in a running Minecraft GUI client.

## Exact Integration Hooks for Lead (`AriaMod.java`)

No changes to `mod/build.gradle`, `contracts/`, or localization files (`zh_cn.json`/`en_us.json`) are required — MC uses existing keys (`entity.aria.companion`, `message.aria.*`) and already-present NeoForge/JDK 21 APIs.

Wire into `AriaMod.java` constructor:

```java
import com.aria.companion.game.McClientHooks;
import com.aria.companion.game.McRegistrationHooks;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;

// Inside AriaMod(IEventBus modEventBus, ModContainer modContainer):
McRegistrationHooks.registerCommon(modEventBus, NeoForge.EVENT_BUS);
if (FMLEnvironment.dist.isClient()) {
    McClientHooks.registerClient(modEventBus);
    // Wire UX hooks here in Stage 2:
    // DialogueActionPort actionPort = McRegistrationHooks.getActionPort();
    // McRegistrationHooks.setUiCallback(uxDialogueCallback);
    // McRegistrationHooks.setDialogueOpenHandler(uxOpenDialogueRunnable);
}
```

> **Note**: Keep `McClientHooks.registerClient(modEventBus)` strictly guarded behind `FMLEnvironment.dist.isClient()` (or a dedicated `@EventBusSubscriber(modid = MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)` class) so dedicated servers never load client classes.

## Manual Live-Client Acceptance Checklist (Join -> Summon -> Follow -> Stay -> Reconnect)

Run in an isolated NeoForge 1.21.1 development world (both with backend offline and with local Python backend running):

1. **Join (First Load)**:
   - Create a fresh isolated singleplayer world and enter it.
   - Verify **exactly one** entity named `"Aria"` appears near the player with the cartographer skin (navy cloak, warm scarf, brass satchel) and visible `"Aria"` nameplate.
   - Run `/aria status`: confirm private system message shows `实体:在场`, `模式:idle`, and a non-empty `save-...` ID.
2. **Summon & Duplicate Prevention**:
   - Walk 25 blocks away and run `/aria summon` (or press the summon keybind).
   - Verify Aria teleports safely near the player without spawning a second copy, and private chat prints `message.aria.moved_to_player`.
3. **Follow (Offline & Online)**:
   - With Python backend **stopped**, run `/aria follow` or click “跟我来” in dialogue UI.
   - Walk 15–30 blocks across terrain; verify Aria pathfinds smoothly toward you and stops ~2–3 blocks away without freezing ticks.
   - Send a planning question while backend is offline; verify UI stays responsive, shows offline notice, and local controls still work.
4. **Stay**:
   - Run `/aria stay` or send `"在这里等我"`.
   - Walk 15 blocks away; verify Aria stays anchored in place and turns to look when you approach.
   - Discuss following (e.g., `"我们在讨论要不要让你跟着下矿？"`) with backend running; verify Aria does **not** move.
5. **Right-Click Dialogue, Bookmark & Overhead Bubble**:
   - Right-click Aria: verify private Chinese dialogue panel opens (nothing printed in public chat).
   - Run `/aria bookmark 河对岸高塔`: verify private confirmation and bookmark count increment in `/aria status`.
   - Ask `"我们接下来干嘛？"` with backend running: verify Chinese reply appears in panel and a short overhead bubble renders above Aria's nameplate.
6. **Reconnect & World Isolation**:
   - Save and quit to title, then rejoin the **same** world.
   - Verify `/aria status` shows the **exact same** `save_id`, persisted `stay` mode, persisted bookmark count, and **still only one** Aria entity (no duplicate spawn).
   - Switch to a **second** isolated world: verify a **different** `save_id` is generated and no reply/memory from World 1 leaks into World 2.


---

# J1 Pure-Java Migration Report — Minecraft Main-Hand Capture & Native Bridge (`v1.3.0-java-j1`)

- **Date**: 2026-12-16
- **Baseline**: `main` @ `cb66a258b075270d0d17092d3285e07d8dd279f2` + Lead frozen J1 contract (`docs/j1_contract.md`, `contracts/fixtures/j1_offline_item_qa.json`)
- **Target toolchain**: JDK 21 (`.tools/jdk-21`), Minecraft `1.21.1`, NeoForge `21.1.268`

## Changed Paths (Exclusive MC J1 Scope)

### Production Sources
- `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java`
  - Added `public static HeldItemSnapshot summarizeMainHand(ItemStack stack)` reusing `summarizeItemStack` and freezing into deeply immutable `HeldItemSnapshot` (null / empty / `minecraft:air` -> `HeldItemSnapshot.emptyHand()`).
  - Added `public static MainHandCaptureResult captureMainHandOnServerThread(ServerPlayer player)` enforcing `server.isSameThread()`, reading `player.getMainHandItem()`, current dimension, and timestamp into immutable `MainHandCaptureResult`.
- `mod/src/main/java/com/aria/companion/bridge/GameThreadBridge.java`
  - Added backward-compatible `default CompletableFuture<MainHandCaptureResult> captureMainHandAsync(SessionContext session)` delegating to `captureSnapshotAsync(session)`.
  - Overrode `captureMainHandAsync` on `GameThreadBridge.NO_OP` to return `MainHandCaptureResult.unavailable("server_unavailable")`.
- `mod/src/main/java/com/aria/companion/game/GameEventCapture.java`
  - Overrode `LiveGameThreadBridge.captureMainHandAsync(SessionContext session)` using `server.submit(...)` to revalidate `isSessionStillCurrent(session)` and online `ServerPlayer` state on the server thread (returning `MainHandCaptureResult.unavailable("session_stale" / "player_offline" / "server_unavailable" / "main_hand_capture_error")` safely without throwing or blocking the game thread) before calling `SnapshotCapture.captureMainHandOnServerThread(player)`.
  - Guarded ordinary game-event hooks (`onPlayerChangedDimension`, `onItemPickupPost`, `onLivingDeath`, `executeBookmark`, `onServerTickPost`) so native pure-Java mode (`bridgeService.isNativeJavaMode()`) performs zero `NativeTurnRuntimePort` inference and zero HTTP event flushes.
- `mod/src/main/java/com/aria/companion/bridge/AriaBridgeService.java`
  - Preserved all legacy `AriaHttpClient` constructors and `LEGACY_PYTHON_HTTP` path intact (`AriaBridgeServiceTest` and `AriaHttpClientTest` zero regression).
  - Added native pure-Java constructors:
    - `public AriaBridgeService(NativeTurnRuntimePort nativeRuntime)`
    - `public AriaBridgeService(NativeTurnRuntimePort nativeRuntime, GameThreadBridge gameBridge, Executor uiExecutor)`
    - Plus `isNativeJavaMode()` / `getRuntimeMode()` inspection helpers; rejects `LEGACY_PYTHON_HTTP` in native constructors.
  - Enforced zero `AriaHttpClient` / zero HTTP / zero network calls in native modes (`httpClient == null`; skips `fetchHealth`, `postTurnAsync`, `postCancel`, `postEvents`, `postActionResult`).
  - Wired session lifecycle (`onSessionStarted` -> cancel old turn, `nativeRuntime.onSessionChanged(newSession)`, `cb.onSessionChanged(newSession)`, `CONNECTED_FAKE` for `JAVA_OFFLINE_TEST` / `DEGRADED` for `JAVA_LIVE`; `onSessionEnded` -> cancel turn, clear session, `nativeRuntime.onSessionChanged(null)`, `cb.onSessionChanged(null)`, `DISCONNECTED`).
  - Migrated `sendMessage` on native path: keeps direct local commands (`FOLLOW`/`STAY`) immediate with zero provider calls; captures main hand via `gameBridge.captureMainHandAsync(session)`; drops stale/cancelled/superseded captures before `nativeRuntime.submitTurn(NativeTurnRequest.fromCapture(...))`; dispatches `submitTurn` off the caller/server thread; cancels `handle.cancel(reason)` before `future.cancel(true)` + `nativeRuntime.cancel(...)` so exact domain cancel reasons (`player_cancelled`, `session_rotated`, `session_ended`, `superseded_by_new_message`, `shutdown`) reach `JavaTurnRuntime`; enforces single delivery (`activeTurn.compareAndSet` + per-turn `terminalDelivered`); sanitizes actions via `ActionAllowlist`; surfaces typed `NativeTurnException` (`live_provider_not_configured`, `timeout`, `provider_error`) cleanly via `cb.onError` without fabricating replies; makes `flushEventsAsync()` a no-op and calls `nativeRuntime.shutdown()` in `shutdown()`.

### JUnit 5 Tests (New & Retained)
- `mod/src/test/java/com/aria/companion/game/MainHandCaptureTest.java` (5 tests)
- `mod/src/test/java/com/aria/companion/bridge/AriaBridgeServiceNativeTest.java` (6 tests)
- Retained and verified green: `AriaBridgeServiceTest` (6), `AriaHttpClientTest` (3), `AriaWorldDataAndGuardTest` (4), `SnapshotCaptureFidelityTest` (5)

## Wiring Points for Lead (`McRegistrationHooks.getOrCreateBridgeService()`)

```java
AriaConfig config = AriaConfig.fromEnvironment();
if (config.runtimeMode().isNativeJava()) {
    NativeTurnRuntimePort runtime = JavaTurnRuntime.fromMode(
            config.runtimeMode(), config.requestTimeoutMs());
    bridgeService = new AriaBridgeService(runtime);
} else {
    AriaHttpClient httpClient = new AriaHttpClient(config);
    bridgeService = new AriaBridgeService(httpClient);
}
```
- `GameEventCapture` attaches `LiveGameThreadBridge` on `ServerStartedEvent` via `bridgeService.setGameBridge(...)` unchanged.
- `McRegistrationHooks.setUiCallback(...)` and `setClientThreadExecutor(...)` remain unchanged.

## Commands Executed & Outcomes

1. **Client Isolation Check**:
   - `grep -rn "net\.minecraft\.client\|neoforge\.client" mod/src/main/java/com/aria/companion/bridge/ mod/src/main/java/com/aria/companion/game/SnapshotCapture.java mod/src/main/java/com/aria/companion/game/GameEventCapture.java`
   - Outcome: `CLIENT_ISOLATION_OK` (0 matches).
2. **Locked Gradle JUnit 5 Suite (Clean Rerun)**:
   - `flock /tmp/aria_j1_gradle.lock bash -c 'cd /home/wangziyi_google_com/aria/mod && JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test --tests "com.aria.companion.bridge.*" --tests "com.aria.companion.game.*" --tests "com.aria.companion.fidelity.*" --rerun-tasks --no-daemon'`
   - Outcome: **`BUILD SUCCESSFUL in 15s`**, **29/29 PASSED (0 failed, 0 skipped)**:
     - `AriaBridgeServiceNativeTest`: 6/6
     - `AriaBridgeServiceTest`: 6/6
     - `AriaHttpClientTest`: 3/3
     - `MainHandCaptureTest`: 5/5
     - `AriaWorldDataAndGuardTest`: 4/4
     - `SnapshotCaptureFidelityTest`: 5/5

## Unverified Items & Interface Gaps

- **Unverified (left for Lead integration / QA / live client)**:
  - Lead wiring in `McRegistrationHooks.java`, full `./gradlew test build`, and `runGameTestServer` with live `ServerPlayer` / `MinecraftServer.submit(...)` execution of `captureMainHandOnServerThread(player)`.
  - Interactive Windows/OpenGL Minecraft client dialogue GUI rendering and Chinese IME input.
- **Interface gaps**: None — all frozen J1 `com.aria.companion.protocol.*` types (`HeldItemSnapshot`, `MainHandCaptureResult`, `NativeTurnRequest`, `NativeTurnRuntimePort`, `NativeTurnHandle`, `NativeTurnException`, `NativeRuntimeMode`) matched cleanly with zero changes needed.

---

# J3 Pure-Java Migration Report — Modpack Registry/Recipe Capture & Inventory Context (`v1.5.0-java-j3`)

- **Date**: 2026-12-16
- **Contract revision**: `v1.5.0-java-j3` (`docs/j3_contract.md`, Coordinator rulings #7/#10, TOOLS alignment #12)
- **Target toolchain**: JDK 21 (`.tools/jdk-21`), Minecraft `1.21.1`, NeoForge `21.1.268`

## Changed Paths (Exclusive MC J3 Scope)

### Production Sources
- `mod/src/main/java/com/aria/companion/game/RuntimeRegistryAndRecipeCapture.java` *(NEW)*
  - Server-thread-guarded (`server.isSameThread()`) extractor producing deeply immutable `RuntimeKnowledgeCapture` snapshots with zero `net.minecraft.client.*` imports.
  - Captures all `BuiltInRegistries.ITEM` entries (`itemId`, `namespace`, `path`, sanitized `displayName`, common-safe `description` via guarded `Item.appendHoverText` + `DataComponents.LORE` + food/durability summary, `Holder` tags) and deterministic `tagToItemIds` map.
  - Captures all loaded runtime recipes from `RecipeManager.getRecipes()` (`ShapedRecipe`, `ShapelessRecipe`, `AbstractCookingRecipe`, `StonecutterRecipe`, `SmithingTransformRecipe` via `Recipe.CODEC`/safe fallback, `SmithingTrimRecipe`, `CustomRecipe`, and modded recipes):
    - Preserves `#tag` ingredients (`RecipeIngredientSpec.tag`) while filtering NeoForge's synthetic `minecraft:barrier` (`"Empty Tag: ..."`) placeholder so empty tags remain `alternatives = []` instead of fabricating barrier inputs.
    - Preserves multi-alternative ingredients (`KIND_ALTERNATIVES`), NeoForge `CompoundIngredient` / `DataComponentIngredient`, component-sensitive `IngredientAlternative.requiredComponents` and `RecipeOutputSpec.components` (via `SnapshotCapture.summarizeStackComponentsForRecipe`), and collapses repeated identical ingredient slots into compact counts.
    - Inspects `ResourceManager` (`FileToIdConverter.json("recipe").listMatchingResourceStacks(...)`) and `PackSource` (`PackSource.WORLD`, `PackSource.SERVER`, `"vanilla"`, `"mod/"`) to mark `datapackModifiedOrAdded`, `overridesVanilla`, and `source` accurately; reload captures reflect datapack removals/replacements cleanly.
    - Classifies `RecipeSupportLevel` honestly: vanilla standard crafting/cooking/stonecutting/smithing transform -> `SUPPORTED`; modded machine recipes with extractable item inputs (plus safe probes for fluids, heat, tools, chance outputs) -> `PARTIAL` with explicit `unsupportedMechanics`; `CustomRecipe`/`isSpecial()`, `SmithingTrimRecipe`, dynamic/empty outputs, unextractable custom ingredients, and opaque modded machine recipes (e.g. Mekanism custom-input recipes) -> `UNSUPPORTED` with explicit reasons.
- `mod/src/main/java/com/aria/companion/game/SnapshotCapture.java` *(MODIFIED)*
  - Added `summarizeItemStackData(ItemStack)` and `summarizeStackComponentsForRecipe(ItemStack)` (returns empty map when matching default item components; extracts sanitized differences without leaking raw `custom_data` values or book bodies).
  - Added server-thread `captureTurnContextOnServerThread(ServerPlayer, SessionContext)` returning `TurnGameContextCapture`: `MainHandCaptureResult`, disjoint `offHandItem` and `equipmentAndAccessories` (armor + optional Curios), all 36 `player.getInventory().items` slots (`carriedStatus = VERIFIED_CURRENT`), raycast target (`clipLoadedBlocksOnly` checking `level.isLoaded(pos)` before every block/BE access so chunks are NEVER force-loaded), `targetContainerIdentity` (single or double chest, never inspecting `RandomizableContainer` slots when `getLootTable() != null`), and live `openContainerNow` via shared `captureOpenContainerOnServerThread`.
  - Added `captureOpenContainerOnServerThread(...)`, `resolveContainerIdentityAt(...)`, `probeRestrictedOrUnloadedContainerAt(...)`, `isUnopenedLootContainer(...)`, `buildDeterministicDoubleIdentity(...)`, and `isPlayerOrTransientSlot(...)`:
    - Resolves double chests deterministically via `CompoundContainer.contains(Container)` + `ChestBlock.TYPE` / `ChestBlock.getConnectedDirection` (plus loaded horizontal neighbor fallback) into `ContainerIdentity.doubleChest(...)` regardless of which half is opened.
    - Excludes player carried inventory slots (`slot.container == player.getInventory()`, `PlayerInvWrapper`, `PlayerMainInvWrapper`, `PlayerArmorInvWrapper`, `PlayerOffhandInvWrapper`, `InvWrapper(player.getInventory())`) and transient crafting/result/workstation UIs.
    - Refuses unopened loot containers (`RandomizableContainer.getLootTable() != null`) BEFORE touching `slot.getItem()` / `isEmpty()`, returning `ObservedContainerRecord.unknown(..., "unopened_loot_container_restricted", ...)`.
    - Marks unloaded chunks (`!level.isLoaded(pos)`) as `ObservedContainerRecord.unknown(..., "chunk_unloaded", ...)` without force-loading, and flags unsupported storage networks (`ae2`, `appeng`, `refinedstorage`, `toms_storage`, `storagenetwork`).
  - Added `level.isLoaded(...)` checks in legacy `captureTarget` and `captureNearbySummary`.
- `mod/src/main/java/com/aria/companion/game/GameEventCapture.java` *(MODIFIED)*
  - Overrode `LiveGameThreadBridge.captureTurnContextAsync(SessionContext)` returning `TurnGameContextCapture` on the server thread (with `session_null`, `server_unavailable`, `session_stale`, `player_offline`, `turn_context_capture_error` -> `MainHandState.UNKNOWN` + `EvidenceStatus.UNKNOWN`), syncing live open container / unopened loot restriction / unloaded target state to optional `InventoryAwarenessPort`.
  - Upgraded `PlayerContainerEvent.Open` / `Close` via `SnapshotCapture.captureOpenContainerOnServerThread` (`VERIFIED_CURRENT` on open, `HISTORICAL_OBSERVATION` on close, guarding `be.isRemoved()` so destroyed chests are never re-recorded on close), dispatching to optional `InventoryAwarenessPort` and deduplicating overlapping single-chest entries in legacy `observedContainersByPlayer`.
  - Added `BlockEvent.BreakEvent` (`EventPriority.LOWEST`) container invalidation removing matching single/double entries via `ContainerIdentity.occupiesBlock(...)` and calling `inventoryAwarenessPort.invalidateContainerAt(..., "container_destroyed")`.
  - Added `ServerStartedEvent`, `OnDatapackSyncEvent` (`getPlayer() == null` reload path, skipping per-player login sync unless uninitialized), `TagsUpdatedEvent` (`UpdateCause.SERVER_DATA_LOAD`, deduplicated on same tick/RecipeManager), and `ServerStoppingEvent` lifecycle hooks bumping `knowledgeGeneration` and notifying optional `ModpackKnowledgePort` / `Consumer<RuntimeKnowledgeCapture>` with zero per-tick scanning and zero cloud calls.
  - Added optional Lead wiring setters/accessors: `setInventoryAwarenessPort`, `getInventoryAwarenessPort`, `setModpackKnowledgePort`, `getModpackKnowledgePort`, `setKnowledgeCaptureListener`, `getKnowledgeGeneration`, `getLatestKnowledgeCapture`, `recaptureKnowledgeAsync`.

### JUnit 5 Tests
- `mod/src/test/java/com/aria/companion/game/RuntimeRegistryAndRecipeCaptureTest.java` *(NEW)* — zero client import check, full `BuiltInRegistries.ITEM` + tag + `tagToItemIds` + `appendHoverText` description check, recipe classification (`SUPPORTED` shaped/shapeless/smelting/stonecutting/smithing transform, `PARTIAL` modded machine & empty-tag barrier-placeholder filtering, `UNSUPPORTED` special/armor-trim/opaque fluid/Mekanism custom input), component-sensitive `DataComponentIngredient` & potion output, and datapack override/addition/removal across generations.
- `mod/src/test/java/com/aria/companion/game/TurnContextAndContainerCaptureTest.java` *(NEW)* — `LiveGameThreadBridge` & `NO_OP` unavailable/null `captureTurnContextAsync`, double-chest left/right canonical symmetry, unopened loot chest non-unpacking guard, player/wrapper slot exclusion, component signature & sanitization, and reload/break hook dispatch with zero cloud calls.

## Verification & Honest Boundaries

- **Verified locally (including `OBS-J3-001` dedicated-server dist guard)**:
  1. **OBS-J3-001 Fix**: `RuntimeRegistryAndRecipeCapture.shouldInvokeAppendHoverText(itemNamespace, isDedicatedServerDist())` skips `item.appendHoverText(...)` for non-`minecraft` third-party items when `FMLEnvironment.dist.isDedicatedServer()` is true (avoiding `RuntimeDistCleaner/DISTXFORM` `LocalPlayer` `ERROR` logs on `Dist.DEDICATED_SERVER` / `GameTestServer`), while preserving vanilla `minecraft` `appendHoverText` tooltips and `DataComponents.LORE` / `FoodProperties` / durability extraction across all items.
  2. **Client-isolation grep**: verified 0 non-comment `net.minecraft.client.*` imports/references in `RuntimeRegistryAndRecipeCapture.java`, `SnapshotCapture.java`, and `GameEventCapture.java`.
  3. **Targeted Gradle JUnit 5 suite (`com.aria.companion.game.*`)**:
     - `cd mod && env -u ARIA_LLM_API_KEY JAVA_HOME=$PWD/../.tools/jdk-21 ./gradlew test --tests "com.aria.companion.game.*" --no-daemon`
     - **Outcome**: `BUILD SUCCESSFUL in 13s`, **20/20 PASSED (0 skipped, 0 failures, 0 errors)**:
       - `AriaWorldDataAndGuardTest`: `4/4`
       - `MainHandCaptureTest`: `5/5`
       - `RuntimeRegistryAndRecipeCaptureTest`: `5/5` (includes new `dedicatedServerSkipsModdedAppendHoverTextWhileKeepingVanillaTooltips`)
       - `TurnContextAndContainerCaptureTest`: `6/6`
- **Deferred to QA Stage B**:
  - Full integrated `./gradlew verifyJavaToolchain test`, `runGameTestServer` re-run confirming zero `RuntimeDistCleaner/DISTXFORM` errors in server logs after `OBS-J3-001`, and `./gradlew build` JAR verification.

## Integration Hooks for Lead (`McRegistrationHooks.java` / `AriaBridgeService.java`)

1. **Wire J3 ports onto `GameEventCapture` inside `McRegistrationHooks.registerCommon(...)`**:
   ```java
   GameEventCapture capture = new GameEventCapture(service);
   capture.setInventoryAwarenessPort(inventoryPort);       // SaveScopedInventoryService
   capture.setModpackKnowledgePort(modpackKnowledgePort);  // LocalModpackKnowledgeService
   // Optional direct capture listener:
   // capture.setKnowledgeCaptureListener(cap -> ...);
   capture.register(gameEventBus);
   ```
   - `setModpackKnowledgePort` / `setKnowledgeCaptureListener` automatically replay `latestKnowledgeCapture` if called after `ServerStartedEvent`, and `ServerStoppingEvent` calls `modpackKnowledgePort.invalidate("server_stopping")` and `inventoryAwarenessPort.onSessionEnded(...)`.
2. **`AriaBridgeService.sendMessageNative`**:
   - Switch from `bridge.captureMainHandAsync(session)` to `bridge.captureTurnContextAsync(session)` (returning `TurnGameContextCapture`, which includes `mainHand()`, `offHandItem()`, `equipmentAndAccessories()`, 36-slot `carriedInventory()`, `carriedStatus()`, `targetContainerIdentity()`, and `openContainerNow()`), then pass `TurnGameContextCapture` into `TurnEvidenceProvider.resolveEvidence(session, playerMessage, gameContext)` off-thread to attach `KnowledgeEvidenceBundle` to `NativeTurnRequest`.
3. **Important semantic notes**:
   - `TurnGameContextCapture.carriedInventory()` contains all 36 `player.getInventory().items` slots (matching `SnapshotCapture`); `offHandItem()` and `equipmentAndAccessories()` (armor + Curios) are strictly disjoint. `InventoryAwarenessPort` must not double-add `mainHand` on top of `carriedInventory` (Coordinator ruling #10).
   - `OnDatapackSyncEvent` ignores per-player login syncs (`event.getPlayer() != null`) and only captures on full datapack reload (`getPlayer() == null`), deduplicated with `TagsUpdatedEvent(SERVER_DATA_LOAD)` on the same tick/RecipeManager.

