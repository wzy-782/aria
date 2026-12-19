# Wave 3 UX Handoff — In-World Split View & Onboarding (Team E)

- **Branch**: `e-ux/in-world-dialogue-layout` (isolated clone: `/home/wangziyi_google_com/E-Art/scratch/w3_ux_repo`)
- **Base / starting SHA**: `origin/main` @ `9ab52bcc3a4366ea6175269cf7a400a836480fb5` (PR #26; verified ancestor; `origin/main` unchanged via `git ls-remote`; `e-ux/in-world-dialogue-layout` did not previously exist on remote)
- **Cross-branch check**: `origin/a-c/living-dialogue-brain` @ `363e882` is **not** part of this base and has **0** overlapping files with our allowlist (only `reports/w3-dialogue-brain/HANDOFF.md` matched a `w3-dialogue` grep). Other inspected remote refs: `origin/e-g/living-animation-and-voice` (`57a6dbc`), `origin/a-planning/{character-deadline-external-handoff,first-playable}`, `origin/b-compatibility/{generic-perception,j3.2-research,perception-wire-serialization}`, `origin/f-search/{j5-web-search-feasibility,production-retrieval}`, `origin/g-companion/{pending-feedback-damage-cap,production-behavior-fixes}`, `origin/h-benchmark/main-baseline-optimization`.
- **Target**: Minecraft 1.21.1, NeoForge 21.1.268, Java 21 (Eclipse Temurin 21.0.13.1+2-LTS), integrated single-player, pure Java, zero new dependencies.
- **Scope note**: This PR ships strictly as an early independent layout, onboarding, reversible-framing, and thinking-pose lifecycle improvement on the pre-A+C two-argument `sendMessage(text, detailRequested)` port. It is **not** proof of full pinned/ambient gameplay.

## 1. Changed Files (15 total, strictly within allowlist)

Modified (6):
- `mod/src/main/java/com/aria/companion/client/dialogue/AriaClientKeybinds.java` (`@OnlyIn(Dist.CLIENT)`, origin separation; K/J defaults, key IDs, `KeyConflictContext.IN_GAME`, and user overrides preserved)
- `mod/src/main/java/com/aria/companion/client/dialogue/AriaDialogueScreen.java` (`@OnlyIn(Dist.CLIENT)` on class and `RenderedLine`; right-docked split view, no blur/scrim, speaker/status, onboarding strip, `summon`/`detail` buttons, Enter dedup, in-place layout updates, dynamic `getTitle()`, lifecycle hooks)
- `mod/src/main/java/com/aria/companion/client/dialogue/DialogueViewState.java` (remains pure Java, no `@OnlyIn`/MC/NeoForge imports; `OnboardingState`, `clearChangeListener`, `setPendingStateListener`, `isExplicitQuestionPending`, `activeSpeakerName`, `detailRequested`, removed fallback bubble synthesis, `terminalEventSeq` sync-termination guard, `sessionEnded` guard, honest wording)
- `mod/src/main/java/com/aria/companion/client/dialogue/UxClientHooks.java` (`@OnlyIn(Dist.CLIENT)` on class and `ClientThreadUiCallback`; in-person routing, camera/thinking/world-unload/clone/logout/render-scoping listeners, zero-scan idle tick, speaker-aware `summonOrCallCompanion`)
- `mod/src/main/resources/assets/aria/lang/zh_cn.json` (58 -> 89 keys: +31 added, 1 updated `screen.aria.dialogue.unmute`)
- `mod/src/main/resources/assets/aria/lang/en_us.json` (58 -> 89 keys: +31 added, 1 updated `screen.aria.dialogue.unmute`)

Added (9):
- `mod/src/main/java/com/aria/companion/client/dialogue/DialogueOpenOrigin.java` (pure Java enum: `IN_PERSON`, `KEYBOARD`)
- `mod/src/main/java/com/aria/companion/client/dialogue/CompanionHudSnapshot.java` (pure Java immutable synced-status record)
- `mod/src/main/java/com/aria/companion/client/dialogue/DialogueCameraController.java` (`@OnlyIn(Dist.CLIENT)` incl. nested records; pure `computeFraming` + `ViewportEvent.ComputeCameraAngles` session)
- `mod/src/main/java/com/aria/companion/client/dialogue/CompanionClientSync.java` (`@OnlyIn(Dist.CLIENT)`; owner-scoped lookup, thinking-pose scoping, `RenderLivingEvent.Pre`/`Post`, world-unload/logout cleanup)
- `mod/src/main/java/com/aria/companion/client/dialogue/DialogueSplitLayout.java` (pure Java deterministic geometry solver)
- `mod/src/test/java/com/aria/companion/client/dialogue/W3UxDialogueLayoutTest.java` (9 `@Test` methods)
- `mod/src/test/java/com/aria/companion/client/dialogue/W3UxCameraAndLifecycleTest.java` (8 `@Test` methods)
- `mod/src/test/java/com/aria/companion/client/dialogue/W3UxDialogueBehaviorAndIsolationTest.java` (8 `@Test` methods)
- `reports/w3-dialogue-layout/HANDOFF.md` (this file)

Untouched: `AriaClientMod.java` (lines 22 and 26 already wire `UxClientHooks.registerClient` and `McRegistrationHooks.setDialogueOpenHandler(UxClientHooks::openDialogueScreen)`), `AriaSettingsScreen.java`, `SettingsViewState.java`, `OverheadBubbleState.java`, `protocol/**`, `game/**` (incl. `McRegistrationHooks.java` and `AriaCompanionEntity.java`), `client/render/**`, `runtime/**`, `bridge/**`, `providers/**`, `mod/build.gradle`, root `STATUS.md`, existing tests/GameTests, and `/home/wangziyi_google_com/aria` (verified clean at `99b617d671b6fc3a4cbd31bc10644af860eacd73`).

## 2. Before / After Summary

| Area | Before (`9ab52bc`) | After (`e-ux/in-world-dialogue-layout`) |
| --- | --- | --- |
| Entry-point origin | `UxClientHooks.openDialogueScreen()` and key `K` both called `openDialogueScreenOnClientThread(mc)` with no origin | `UxClientHooks.openDialogueScreen()` routes `IN_PERSON` (same-thread only; off-thread degrades to `KEYBOARD`); `K` and `AriaClientKeybinds.openDialogueScreen()` route `KEYBOARD` (never frames); no second interaction listener |
| Layout & backdrop | Centered modal (up to `460x312`) + full-screen `0x55000000` scrim | Right-docked split panel (`>= 40%` left `worldViewport` clear); `renderBackground` draws strictly inside `panel` (no blur, no full-screen scrim); `isPauseScreen() == false` |
| Camera framing | None | Subtle reversible `ViewportEvent.ComputeCameraAngles` yaw/pitch offset only for verified same-thread owner interaction with a real, alive, nearby, non-busy, visible companion; reads `player.getEyePosition(partialTick)` (since `Camera.setup` fires the event before `setPosition`); never mutates `player` rotation, `GameRenderer.pick` ray authority, `Options`/FOV, roll, or server state |
| Speaker & status | Hardcoded `"Aria"` in title, pending, hints, mute, and summon failure; no status strip | Dynamic active speaker (incl. `Screen.getTitle()` for narrator); compact synced status (HP via `Math.ceil`, mode, mood only when available; absent notice with no fabricated stats; `ActiveCompanionRegistry` fallback for speaker when absent) |
| Controls | Follow, stay, mute, send, cancel, close, settings; no in-screen summon; `detailRequested` hardcoded `false` | Adds explicit `summon` (failure-only notice, no fake receipt) and `detail` toggle (2-arg `sendMessage`); full-width `EditBox`; `enterHeld` dedup + headless-safe `Shift+Enter`; in-place bounds update on onboarding toggle preserves `EditBox` identity/cursor/IME; `settings` always active; `actionPort == null` disables port-bound actions |
| Onboarding & consent | Small header `设置` button only; no unconfigured session-only callout | Honest onboarding strip (`UNCONFIGURED_SESSION_KEY`, `CONFIGURED_DEGRADED`, `LEGACY_OFFLINE`, hidden for `NONE`) with direct `配置 API` / `API Setup` button and full-text tooltip; `mode_degraded` (`云端降级` / `Degraded`) badge when configured yet degraded; never calls `testConnectionAsync`/`saveConfiguration`/`clearConfiguration`/`maskedCredentialPreview`/`currentStatusDetail`; external-doc consent remains a separate toggle in `AriaSettingsScreen` |
| Bubbles & honesty | `DialogueViewState` synthesized a fallback bubble from `reply.dialogue` when `overheadBubble` was null/blank; unmute said `"已恢复适度提醒。"` | Fallback bubble branch removed; formatting-only bubbles (e.g. `"§a"`) do not clear an active bubble; unmute states replies happen only on explicit questions (no ambient dialogue active); stale `"本地后端"` notices updated |
| Thinking pose & lifecycle | `CompanionClientPoseState.setClientThinking` and `clear()` were not wired from UX; single `changeListener` cleared on screen close | `isExplicitQuestionPending()` drives `CompanionClientPoseState` via a persistent `pendingStateListener` (survives screen close); scoped to local owner's companion UUID/character + `RenderLivingEvent.Pre` (`LOWEST`)/`Post`; cleared on all terminal paths (incl. sync `sendMessage` failure); `CompanionClientPoseState.clear()` called on logout, client `LevelEvent.Unload` (incl. portals), `observeWorld` transitions, and `ClientPlayerNetworkEvent.Clone` (dimension change/death) |
| `message.aria.companion_busy` | Absent | Added strictly to `zh_cn.json` (`"%s 正在战斗，顾不上说话。"`) and `en_us.json` (`"%s is busy fighting."`), single `%s`; **0** references in `mod/src/main/java/` (Team G emits it) |
| JUnit (22-mod repo) | `81` classes, `771` tests (`769` passed, `2` skipped) | `84` classes, `796` tests (`794` passed, `2` skipped) — `+3` classes / `+25` tests |
| Headless GameTest | `46/46` required passed (`24` batches, `22` mods) | `46/46` required passed (`24` batches, `22` mods) |
| Built JAR | `1,946,508` bytes, `570` entries, `537` classes (`501` common, `36` client) | `1,998,469` bytes, `581` entries, `548` classes (`501` common, `47` client) |

### Verified Split-Layout Dimensions (`onboardingStrip` height `32` when shown)

| Logical size | Compact | Left `worldViewport` | `panel` | `history` (onboarding on / off) |
| --- | --- | --- | --- | --- |
| `320x240` | Yes | `136` (42.5%) | `180x232 @ (136, 4)` | `168x70` / `168x105` |
| `480x270` | No | `238` (49.6%) | `236x258 @ (238, 6)` | `220x85` / `220x121` |
| `640x360` | No | `340` (53.1%) | `292x344 @ (340, 8)` | `276x171` / `276x207` |
| `854x480` | No | `480` (56.2%) | `366x464 @ (480, 8)` | `346x291` / `346x327` |
| `1280x720` | No | `886` (69.2%) | `384x700 @ (886, 10)` | `364x527` / `364x563` |

## 3. Commands, Fixture, and Exact Counts

- **Isolated fixture**: Copied (not symlinked) 15 third-party JARs into gitignored `mod/.gametest_mods/`; verified **15/15 SHA-256 hashes** against `reports/gametest/mod_inventory.json`. `GameTestServer` loaded **22 mods** (15 cached JARs plus `aria`, `aria_gametest`, `minecraft`, `neoforge`, and bundled mods).
- **Single-shell full verification command** (from `/home/wangziyi_google_com/E-Art/scratch/w3_ux_repo`, with `JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21`, `ARIA_JDK21_HOME="$JAVA_HOME"`, `PATH="$JAVA_HOME/bin:$PATH"`, and **without** `-Daria.externalKnowledge.liveSmoke=true`):
  ```bash
  unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_EXTERNAL_LIVE_SMOKE ARIA_UPDATE_GOLDENS OPENAI_API_KEY DEEPSEEK_API_KEY
  cd mod
  ./gradlew verifyJavaToolchain test build --no-daemon --no-build-cache --offline && ./gradlew runGameTestServer --no-daemon --no-build-cache --offline
  ```
- **Baseline (`9ab52bc`, `w3_baseline.log`)**: exit `0`. `verifyJavaToolchain test build`: `BUILD SUCCESSFUL in 1m 8s`, `81` classes / `771` tests (`769` passed, `0` failed, `0` errors, `2` skipped). `runGameTestServer`: `BUILD SUCCESSFUL in 33s`, `46/46` required tests passed in `13.42 s` (`24` batches, `22` mods).
- **Focused checks (run before full suite)**:
  - `./gradlew compileJava compileGametestJava test --tests 'com.aria.companion.client.dialogue.*' --tests 'com.aria.companion.client.render.ClientRenderDistIsolationTest' --no-daemon --no-build-cache --offline` -> exit `0` (`32` tests: `DialogueViewStateTest` 11, `DialogueViewStateHonestFeedbackTest` 6, `SettingsViewStateTest` 11, `ClientRenderDistIsolationTest` 4).
  - `./gradlew test --tests 'com.aria.companion.client.dialogue.*' --no-daemon --no-build-cache --offline` (after adding `W3Ux*Test`, before the 5 QA-review fixes) -> exit `0` (`53` tests: 28 existing + 25 new).
- **Full run after production + QA-review fixes (`w3_final.log`)**: exit `0`. `verifyJavaToolchain test build`: `BUILD SUCCESSFUL in 1m 2s`, `84` classes / `796` tests (`794` passed, `0` failed, `0` errors, `2` skipped). `runGameTestServer`: `BUILD SUCCESSFUL in 32s`, `46/46` required tests passed in `14.65 s` (`24` batches, `22` mods).
- **Final full run after test-only cross-team scoping edits (`w3_final2.log`)**: exit `0`. `verifyJavaToolchain test build`: `BUILD SUCCESSFUL in 1m`, `84` classes / `796` tests (`794` passed, `0` failed, `0` errors, `2` skipped). `runGameTestServer`: `BUILD SUCCESSFUL in 33s`, `46/46` required tests passed in `14.17 s` (`24` batches, `22` mods, `0` `RuntimeDistCleaner`, `0` `NoClassDefFoundError`, `4` baseline-identical third-party `ClassNotFoundException`, `0` `aria` `WARN`/`ERROR`).
- **Count delta explanation**: `+3` test classes / `+25` passed tests = `W3UxDialogueLayoutTest` (`9`) + `W3UxCameraAndLifecycleTest` (`8`) + `W3UxDialogueBehaviorAndIsolationTest` (`8`). Zero existing tests were modified, skipped, or weakened. Both skips are the unchanged opt-in tests:
  - `com.aria.companion.external.ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)` (gated on `-Daria.externalKnowledge.liveSmoke=true`)
  - `com.aria.companion.qa.DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()` (gated on `ARIA_LIVE_EVAL=1`)
- **JAR audit** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`, `1,998,469` bytes): `581` entries, `548` classes (all major version `65` / Java 21), `501` common (unchanged), `47` client (`+11`: `DialogueOpenOrigin`, `CompanionHudSnapshot`, `CompanionClientSync`, `DialogueCameraController` + `SessionAnchor`/`FramingAngles`/`FramingInput`, `DialogueSplitLayout` + `Rect`/`PanelMetrics`, `DialogueViewState$OnboardingState`), `7` expected non-class resources (`MANIFEST.MF`, `neoforge.mods.toml`, `en_us.json`, `zh_cn.json`, `sounds.json`, `aria_companion.png`, `ember_field.png`). `0` test/GameTest classes, `0` nested JARs, `0` secret matches, `0` common-side client constant-pool references (`net/minecraft/client/`, `com/aria/companion/client/`, `net/neoforged/neoforge/client/`, slash and dot).
- **Log scan**: `0` `RuntimeDistCleaner` hits, `0` `NoClassDefFoundError`, `0` `aria` `WARN`/`ERROR` lines, `0` mentions of `AriaDialogueScreen`/`UxClientHooks`/`DialogueCameraController`/`CompanionClientSync` on the headless server. The `4` `ClassNotFoundException` lines are identical to baseline (third-party optional mixin warnings for `quark` ×2, `arsnouveau`, and `org.jetbrains.annotations.ApiStatus$ScheduledForRemoval`).
- **Generated files restored**: `runGameTestServer` / test runs rewrote tracked files under `reports/gametest/` and `reports/a-planning/run/manifest.json`; all were restored via `git checkout --` before staging.

## 4. Evidence by Layer

1. **Unit / headless JUnit (executed)**: `794` passed, `2` opt-in skipped. Covers `DialogueSplitLayout`, headless `AriaDialogueScreen` and `AriaSettingsScreen` (`Font`/`FontSet` stub with `9F` CJK / `6F` ASCII advances, `RecordingGuiGraphics` for `renderBackground` and panel text with `renderables` detached, reflective `Unsafe.allocateInstance` for `GuiGraphics`/`ComputeCameraAngles`/stub `Minecraft`), `DialogueCameraController` math (cross-checked against `Camera.setRotation`) and 10-trigger lifecycle, `CompanionClientSync` and `CompanionClientPoseState`, `IEventBus` registration, `DialogueViewState`, strict `CloudConfigPort` proxy, lang parity, and `Dist.CLIENT`/bytecode isolation.
2. **Simulated loopback (executed via existing JUnit suites only)**: Existing J1/J2/J3/bridge/QA loopback and mock-boundary tests ran inside the `794` passed JUnit tests; no new loopback server was added by this slice (new `W3Ux*Test` suites use in-process stubs and synthetic non-secret strings only).
3. **Headless NeoForge (executed)**: `runGameTestServer` passed `46/46` required tests across `24` batches with `22` loaded mods, confirming dedicated-server boot, `RuntimeDistCleaner` safety, and that pure-Java `DialogueViewState`/`OverheadBubbleState` still load where existing GameTests import them.
4. **Graphical client (NOT executed)**: Unavailable on this host (`DISPLAY` and `WAYLAND_DISPLAY` unset; `Xvfb`, `xvfb-run`, `glxinfo`, and `weston` missing; no `/dev/dri`). No OpenGL rendering, GLFW input, or live GUI frame was observed.
5. **Live-model / live-web (NOT executed)**: No real API keys, paid inference, or live web evaluation were used; all 6 provider/live env vars were unset and both opt-in live tests remained skipped.

## 5. Negative Controls Verified

- **Origin & interaction gating**: `KEYBOARD` origin, off-thread `IN_PERSON` call, `screenOpened == false`, dead/spectator player, dead/busy companion, different level, unowned (`Optional.empty()`), other-owner UUID, `null` UUID, distance `< 1.0` or `> min(6.0, interactionRange + 1.0)`, `interactionRange <= 0`, and `NaN`/infinite values all decline camera framing.
- **Camera framing gates**: Every boolean gate in `FramingInput`, `null` input, `|basePitch| > 70°`, off-angle yaw (`> 65°`) / pitch (`> 45°`), `horizDist < 0.75`, bad FOV (`<= 0`, `>= 179`, non-finite), `worldViewportWidth < 80` or `>= screenWidth`, occlusion, third-person/detached camera, and non-finite coordinates return `unchanged`. `onScreenClosed` ignores unrelated screen tokens; same-size `resize` keeps framing; `onComputeCameraAngles` leaves yaw/pitch/roll untouched when inactive or `mc == null`.
- **Thinking pose & lifecycle**: Unsolicited `onPendingChanged(true, "ambient-1")`, local controls (`FOLLOW`/`STAY`/mute), offline/empty/throwing `sendMessage`, synchronously terminated `sendMessage` returning a `requestId` (matching `AriaBridgeService.java:521-526`), `sessionEnded` (`onPendingChanged` and `submitDraft`), absent/dead/null-UUID companion, and non-owned/different-UUID/unowned entities during `beforeRenderCompanion` do not activate thinking. `companion_absent` and stale `requestId` errors do not clear an active request. Server-side `LevelEvent.Unload` (`isClientSide() == false`) does **not** clear camera framing or `CompanionClientPoseState`. Same-dimension alive `onPlayerClone` is a no-op.
- **UI, onboarding & honesty**: `mouseScrolled` outside `history` is ignored; `Shift+Enter`, held-Enter repeats, and `ALREADY_PENDING` do not double-submit; `onClose()` -> `onSessionChanged(null)` -> `removed()` does not resurrect a cleared draft; `null`, `""`, `"   "`, and `"§a"` `overheadBubble` values neither synthesize a bubble from `dialogue` nor overwrite/clear an active bubble; strict `CloudConfigPort` proxy throws if any forbidden method is touched; `ExternalKnowledgeSettings` is unchanged by opening dialogue/settings or saving API config; `summon` returning `true` emits no fake receipt; `actionPort == null` disables port-bound buttons while keeping `settings`/`close`/shown `onboardingButton` active.

## 6. Independent QA Review Resolution

- **Fixed in this branch**: (1) `AriaDialogueScreen.getTitle()` now returns the dynamic speaker title for narrator parity; (2) `DialogueViewState.submitDraft` now guards `sessionEnded`, trims `requestId`, and uses `terminalEventSeq` so a synchronously terminated `sendMessage` returning `requestId` cannot leave `pending`/thinking stuck; (3) `AriaDialogueScreen.resize` checks `this.attached` before persisting draft; (4) `UxClientHooks` uses null-safe `dimensionIdOf` and refreshes/resets `currentSnapshot` in `ClientThreadUiCallback.onSessionChanged`; (5) added `@OnlyIn(Dist.CLIENT)` on nested `RenderedLine` and `ClientThreadUiCallback`, and normalized `reply.overheadBubble` before calling `show`.
- **Cross-team test scoping**: `W3UxDialogueBehaviorAndIsolationTest` checks `companion_busy` absence inside UX-owned files (`client/dialogue/**` and `AriaClientMod.java`) and `zh.size() >= 89` (with exact key-set parity and all 31 new keys) so Team G's upcoming `game/` emission and future lang additions will not break it. `W3UxCameraAndLifecycleTest` scopes the `PlayerInteractEvent`/`EntityInteract` check to `client/**` and `AriaClientMod.java`. (A full-tree `grep` on this branch confirmed `0` hits for both across all of `mod/src/main/java/`.)

## 7. Actual Limits & Unverified Items

- **Global thinking flag (`client/render/**` off-limits)**: `CompanionClientPoseState.clientThinking` is a single global `volatile boolean`. `CompanionClientSync` scopes it via `RenderLivingEvent.Pre` (`LOWEST`) / `Post`. If another mod cancels `Pre` at `LOWEST` after our listener, `Post` is skipped until the next companion render or client tick; re-entrant rendering restores `thinkingActive`.
- **Interaction entry without entity parameter (`game/**` off-limits)**: `AriaCompanionEntity.mobInteract` calls `McRegistrationHooks.triggerDialogueOpen()` with no entity argument, so `resolveInteractedOwnedCompanion` inspects `mc.hitResult` synchronously on the client thread. A first-ever right-click on an unowned companion (before the server syncs `DATA_OWNER_UUID`) intentionally opens with a static undistorted view.
- **Explicit-question tracking**: `DialogueViewState.isExplicitQuestionPending()` tracks turns submitted via `DialogueViewState.submitDraft` (currently the sole caller of `sendMessage` in `mod/src/main/`).
- **Upstream pre-A+C bubble derivation (`runtime/**` off-limits)**: `JavaTurnRuntime.java:853-854`, `1180`, and `1439` still call `deriveShortBubble(reply.dialogue)` on `9ab52bc` (`AriaBridgeService` and `CloudReplyParser` already guard missing `overhead_bubble`).
- **Minor UI/pre-existing limits**: At `320x240` (and `480x270` in `en_us` at fixed `6px` ASCII), `onboarding_unconfigured` wraps past 3 lines and truncates with `…` (full text is shown on the `onboardingButton` tooltip). `isOffline()` keeps banner priority over `statusNotice` (pre-existing). `LEGACY_PYTHON_HTTP` + `DEGRADED` still renders `mode_offline`. Untouched `AriaSettingsScreen.java` lacks `@OnlyIn(Dist.CLIENT)` and has hardcoded Chinese in `getHeaderStatusBadgeText()`. `onRequestCancelled()`, `onSettingsOpened()`, and dimension-changing `resize()` clear camera framing for the rest of that open (static undistorted view until a fresh in-person interaction).
- **Unverified graphical Minecraft 1.21.1 client checks** (animation internals were **not** modified):
  1. Real in-person camera framing vs keyboard `K` aim (no player rotation/FOV/cursor drift) and visual comfort of the `<= 24°` left bias at `320x240`, `480x270`, `640x360`, and larger.
  2. Live camera and cursor restoration on Esc, close, cancel, settings roundtrip, resize, character switch, world unload, portal/dimension change, death, and disconnect.
  3. Live CJK IME composition/candidate window inside the right-hand `EditBox`, `Enter` confirmation vs submit, and real `zh_cn`/`en_us` glyph widths (including `onboardingButton` tooltip).
  4. Real Ember and slim (Aria/Lyra) poses (including `clientThinking` head tilt while waiting for a reply and overhead bubble clearance).
  5. **Side-looking / sprint wave silhouette** and **Ember shoulder contact** (carried over from PR #26 `reports/w3-animation-voice/HANDOFF.md` §5: shoulder socket `y < 2` overlap with `body_base` / `bp_top_flap` and turned-head/mid-sprint wave silhouette at 60fps).

## 8. Remaining Integration Work

- **Team G**: Emit `message.aria.companion_busy` (single `%s` = active name) when gating right-click in combat.
- **Team H / Wave 3B**: `McRegistrationHooks` updates, `V`/`G` key migration, immutable pinned crosshair target and pinned chip, new dialogue-focus port (`setDialogueFocused`), and 3B callbacks. (If `setDialogueOpenHandler` later passes the interacted entity, replace the `mc.hitResult` lookup.)
- **Team A+C (`a-c/living-dialogue-brain`)**: Merge upstream bubble-suppression/runtime changes (`JavaTurnRuntime.deriveShortBubble`) and ambient-dialogue callbacks; keep `isExplicitQuestionPending()` aligned if any non-`DialogueViewState` caller invokes `sendMessage`.
- **Track 4**: Definitive companion presence check (this slice keeps settings and explicit summon accessible without adding a remote chat shortcut or client-only send block).
- **Optional follow-up**: Move `CompanionClientPoseState.clientThinking` to a per-UUID field if multi-companion/multiplayer rendering requires it, and add `@OnlyIn(Dist.CLIENT)` / localized header badge to `AriaSettingsScreen.java`.
