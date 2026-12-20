# Wave 3C (Team E) — Settings, Dialogue Controls & 20-Block Pin Reach Handoff

- **Branch**: `e-ux/wave3c-settings-and-pin-reach`
- **Base**: `origin/main` at `d8cbd1d164293a3a007dc0beeb96976848104242` (tree `ae3cd8b89585e7b2e061fd351077990d9d5329cb`)
- **Platform**: Minecraft 1.21.1, NeoForge 21.1.268, Java 21 (Eclipse Temurin 21.0.13.1+2-LTS), pure Java, zero new dependencies
- **Scope**: 17 files total across the branch (10 production/lang modified, 5 existing tests modified, 1 new test, 1 handoff report; follow-up addendum commit on top of `176e16c188d282c1281083f24a6d5f7881834a5d` touches 9 files). `SettingsViewStateTest.java`, `protocol/**`, `bridge/**`, `game/**`, `test/qa/**`, `gametest/**`, build files, and root `STATUS.md` are untouched. `AriaClientMod.java` modifies line 29 only.
- **Internal swarm**: `coordinator` (settings, hooks, lang, integration, audit, handoff), `w3c-ux` (dialogue layout/screen, 20-block pin raycast), `w3c-qa` (test updates, `W3cUxSettingsAndPinningTest`, independent review of all 9 production files).

## Summary of Changes

1. **Removed mute/detail buttons and merged follow/stay into `modeToggleButton` in `AriaDialogueScreen` (5.1 + addendum)**
   - `DialogueSplitLayout.java`: removed `muteButton` and `detailButton` plus the narrow-only second quick row (`gapBetweenQuickRows`, `quickRow2H`), and merged `followButton` + `stayButton` into `modeToggleButton` (25 record components remain). All widths now use one balanced 2-button quick row (`modeToggleButton`, `summonButton`: `(avail + 1) / 2` and remainder) and a 2-button action row (`cancel`, `send`: 50/50 when `compact || actionAvail <= 220`, right-aligned `72`/`76` when wide). Unframed center clearance and `Integer.MAX_VALUE` overflow safety are preserved.
   - `AriaDialogueScreen.java`: removed `muteButton`, `detailButton`, `followButton`, and `stayButton`; added `modeToggleButton` with tab order `modeToggle -> summon -> pinClear -> input -> cancel -> send`. `modeToggleButton` reads `companionSnapshot.modeId()` when `present()` and non-blank (`"follow"` -> `"跟随中"` / `"Following"`, tooltip `"点击切换为原地停留"` / `"Click to stay here"`, click sends `STAY`; `"stay"` -> `"停留中"` / `"Staying"`, `"idle"` -> `"待命中"` / `"Idle"`, unknown/absent -> `"跟随"` / `"Follow"` reusing `screen.aria.dialogue.follow_short`, all with tooltip `"点击切换为跟随"` / `"Click to follow"` and click sending `FOLLOW`). It never flips optimistically on click, caches tooltip text to avoid resetting hover timers on `tick()`, refreshes on `init()`/`tick()`/`viewState` updates, and keeps `active = (actionPort != null)`. `handleSend()` always calls `viewState.submitDraft(actionPort, false)`. Kept `syncSilentMode` on tick/init and the `silent_active_speaker` banner.
   - `DialogueViewState.java`: added `getLastVerifiedModeAction()` tracking the most recent verified `FOLLOW` or `STAY` reply (`reply.actionAppliedVerified == true`; ignores `LOOK_AT_PLAYER`, unverified, and `error`/`cancelled`/`silent` replies) as the fallback only when `companionSnapshot` is absent or has a blank `modeId`. Cleared on `onSessionChanged` and on companion switch (not restored on switch-back). Existing `issueLocalControl`, `submitDraft(port, detailRequested)`, `silentMode` tracking, and `java_live` verified-action receipt rendering (`0xFF8E9BAE`, height 10) remain unchanged.

2. **Moved mute and added output-token / timeout controls in `AriaSettingsScreen` (5.2)**
   - `AriaSettingsScreen.java`: added `AriaSettingsScreen(Screen, CloudConfigPort, DialogueActionPort)` and kept the 2-arg constructor delegating with `actionPort = null` (isolated from global `UxClientHooks`). Placed `maxOutputTokensButton` + `timeoutButton` (row 5) and `externalKnowledgeButton` + `silentModeButton` (row 6) as full-`innerW` self-labeled two-column rows (13 interactive widgets total), removing the row-6 left label so `silentModeButton` is not grouped under the docs label. Compact mode (`panelH < 256`) uses `rowHeight = 16`, `rowStep = 19`; standard uses `18` / `22`.
   - `silentModeButton`: reads `actionPort.isSilentMode()`, toggles immediately via `setSilentMode` with no Save click, no API key, and no network call, stays active while `testing == true`, refreshes on `tick()` if changed externally, and shows `silent_mode_unavailable` (disabled) when `actionPort == null` (or if `isSilentMode()` throws).
   - `UxClientHooks.java` & `AriaClientMod.java`: both `openSettingsScreen` and `IConfigScreenFactory` (line 29 only) pass `UxClientHooks.getActionPort()`. Added `UxClientHooks.syncSilentModeFromActionPort(sourcePort, silent)` guarded by `sourcePort == actionPort` so production toggles mirror immediately into `VIEW_STATE` without polluting global state in isolated unit tests.
   - `SettingsViewState.java`: added `getModelIdHint()` (selected preset's `defaultModelId()`, falling back to `CloudProviderPreset.OPENAI.defaultModelId()` when blank; refreshed in `AriaSettingsScreen` on preset cycle/clear/save, removing the hardcoded legacy literal), `cycleMaxOutputTokens()` (`{512, 1024, 2048, 4096, 8192}`), `cycleTimeoutMs()` (`{15_000, 30_000, 45_000, 60_000, 90_000}`), package-private `nextCycleStep`, and `formatTimeoutSeconds` (exact integer or stripped decimal seconds). Steps are filtered dynamically against `CloudProviderConfig` min/max constants; cycling preserves stored and unsaved API keys, fires `changeListener`, and is disabled/no-op while `testing == true`. Existing preset-cycling semantics and `getExternalKnowledgeToggleLabel*` stay unchanged.

3. **Ambient-observation copy & lang parity (5.3)**
   - `zh_cn.json` and `en_us.json`: **111 / 111** keys (exact 1:1 key, order, and `%s` placeholder parity; 98 existing keys kept, 6 updated, 13 added).
   - Updated: `key.aria.open_dialogue` (`"指物快问 / 打开对话"` / `"Quick Ask / Open Dialogue"`; default `V` and `G` keycodes unchanged), `screen.aria.settings.ambient_inference_note` (matches `SettingsViewState.AMBIENT_INFERENCE_DISCLOSURE_ZH` verbatim: event-driven, not periodic, structure/spawner/biome/dimension/unfamiliar-mod/post-combat triggers, 0 calls when idle/picking up/breaking vanilla blocks, no coordinates/inventory/chat, 100 s standard cooldown, 25 s high-priority after biome/weather notice, 18 calls/hour default cap, toggle above or `/aria mute`, independent of external docs), and self-labeled `screen.aria.settings.external_knowledge_{on,off,forced_off,forced_on}` (full `external_knowledge` name shown in tooltip).
   - Added: `screen.aria.settings.silent_mode_{on,off,unavailable,tooltip}`, `screen.aria.settings.max_output_tokens{,_tooltip}`, `screen.aria.settings.timeout{,_tooltip}`, and (addendum) `screen.aria.dialogue.mode_toggle_{following,staying,idle,to_stay_tooltip,to_follow_tooltip}` (reusing `screen.aria.dialogue.follow_short` for unknown/absent; `stay_short` kept for existing key-set parity).

4. **Extended `V`-key `CrosshairPinCapture` reach to `20.0D` blocks (5.4)**
   - Added `MAX_PIN_RAYCAST_BLOCKS = 20.0D` and package-private `raycastVisualTarget(Level, Player, double)` (clamps `maxDistance` to `20.0D`). `capture(Minecraft, long)` now raycasts from `getEyePosition(1.0F)` along normalized `getViewVector(1.0F)` and passes the winning hit into the unchanged `capture(Level, Player, HitResult, long)` (no `mc.hitResult` fallback; both guarded by `try/catch (RuntimeException)` returning `null`).
   - **Loaded-chunk safety**: in MC 1.21.1, `ClientLevel.hasChunk(int, int)` unconditionally returns `true` (verified via `javap`). `CrosshairPinCapture` therefore checks `level.isInWorldBounds(pos) && level.isLoaded(pos)` (which queries `ChunkSource.hasChunk`) via `BlockGetter.traverseBlocks` before calling `level.clip(ClipContext(OUTLINE, NONE, player))`, clamping and stepping back (with ray-slab fallback and traversal re-check) so `level.clip` never reads an unloaded or out-of-bounds block.
   - **Occlusion & `0.0D` guard**: `ProjectileUtil.getEntityHitResult` keeps alive, non-removed, non-spectator, pickable entities — including companions, other players, and invisible entities — so they act as foreground occluders rejected by `capture(...)`. Entity raycast is skipped when `maxDistSqr <= 0.0D` because vanilla `ProjectileUtil.getEntityHitResult` treats `0.0D` as unbounded along the segment.

## Key Headless Layout Metrics

| Resolution | Dialogue `panel` | Dialogue quick / action (px) | Dialogue `history.h` (F/F, F/T, T/F, T/T) | Settings `panel` / `halfW` / `infoH` |
| --- | --- | --- | --- | --- |
| 320x240 | 140x232 @ (176,4) | 65/65 · 65/65 | 119 / 101 / 81 / 63 (+16 vs prior) | 300x228 / 138 / 50 |
| 427x240 | 190x232 @ (233,4) | 88/88 · 87/88 | 105 / 87 / 70 / 52 | 403x228 / 189 / 50 |
| 480x270 | 214x258 @ (260,6) | 100/100 · 99/100 | 131 / 113 / 96 / 78 | 456x254 / 216 / 76 |
| 640x360 | 292x344 @ (340,8) | 136/136 · 72/76 | 207 / 186 / 171 / 150 | 456x340 / 216 / 142 |
| 960x540 | 384x524 @ (568,8) | 180/180 · 72/76 | 387 / 366 / 351 / 330 | 456x340 / 216 / 142 |

(`history.h` order is `showOnboarding/showPinChip`. At 320x240, all new/updated Settings half-width labels measure at most 102 px against 138 px in the headless 9/6 px font model.)

## Verification

Fixture check: 15/15 JARs in `mod/.gametest_mods` matched `reports/gametest/mod_inventory.json` SHA-256 (0 symlinks).

Final single-shell command (run on the final code/test tree before writing this `HANDOFF.md`, with project JDK 21 on `JAVA_HOME` and `PATH`):

```bash
unset ARIA_W3_CONTINUITY_STRICT ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY
export JAVA_HOME="<project-jdk-21>"
export PATH="$JAVA_HOME/bin:$PATH"
cd mod
./gradlew verifyJavaToolchain test build --offline --no-daemon --no-build-cache && ./gradlew runGameTestServer --offline --no-daemon --no-build-cache
```

| Check | Kind | Outcome |
| --- | --- | --- |
| `compileJava compileGametestJava` | Offline compile | Exit 0 (10 s) |
| Focused QA JUnit (11 suites) | Headless JUnit 5 | 107 passed (1st run 106/107 due to test-helper `SynchedEntityData` ID 0; fixed and re-run) |
| Initial `176e16c` full `--rerun-tasks` + GameTest | Headless JUnit 5 + NeoForge | 1,098 passed / 3 skipped (101 suites, 1 m 27 s); 65/65 GameTests (19.85 s) |
| Final `verifyJavaToolchain test build` (addendum) | Headless JUnit 5 + build | Exit 0 (1 m 19 s, `:downloadAssets UP-TO-DATE`); **101 suites, 1,102 total: 1,099 passed, 0 failed, 0 errors, 3 opt-in skipped** (+1 suite / +9 passed vs baseline 1,090 / 100; `W3cUxSettingsAndPinningTest` 9, `SettingsViewStateTest` 11) |
| Final `runGameTestServer` (addendum) | Headless NeoForge (22 mods, 38 batches) | Exit 0 (36 s); **65/65 required passed** in 17.25 s; 0 `RuntimeDistCleaner`, 0 `NoClassDefFoundError`, 0 Aria WARN/ERROR, 0 client UX mentions, 4 baseline third-party optional-mixin `ClassNotFoundException` |
| `w3c-ux` `CheckLayout` / `CheckRaycast` | Non-CI scratch diagnostics | 19,660 layouts and raycast boundary/fuzz checks passed |
| Graphical client & live LLM/web | Not run | Headless host (no display server or GPU); no real API keys or paid services used |

- **3 opt-in skips (unchanged)**: `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f(Path)`, `DPlanningLiveModelEvalExportTest#exportLiveModelDPlanningRunIfOptedIn()`, `W3ContinuityAcceptanceTest#strictContinuityAcceptanceGateIfOptedIn()`.
- **Note on `:downloadAssets`**: during `--rerun-tasks` (and the first focused run), ModDevGradle's `:downloadAssets` task logged fetching Minecraft asset index `17.json` into the shared Gradle cache despite `--offline`; no manual edits were made to the shared Gradle cache.
- **Auto-generated files restored**: `reports/a-planning/run/manifest.json` and 6 files under `reports/gametest/` were restored before staging.

## JAR Audit

- **Artifact**: `mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar` — **2,275,786 bytes**, SHA-256 `2838416e6434699bdfb13597ca71ba488815b3f327afca8958264875f00114e3`.
- **Contents**: 633 entries, 600 classes (550 common, 50 client, 34 in `client/dialogue`), all Java 21 (major 65), 7 expected non-class files, `zh_cn.json` / `en_us.json` 111/111 exact order match, `message.aria.companion_busy` unchanged (sole Java emitter `AriaCompanionEntity.java:98`).
- **Clean checks**: 0 `data/`, 0 test/GameTest classes, 0 nested JARs, 0 secret hits, 0 personal-path hits, 0 common-side client/`blaze3d`/`lwjgl` references, 0 MC/NeoForge/LWJGL/Mojang/`OnlyIn` references in the 6 pure-Java `client/dialogue` classes, 0 `sendChat`/`sendCommand`/`sendUnsignedCommand` in `UxClientHooks`/`AriaSettingsScreen`/`AriaDialogueScreen`, 0 hardcoded legacy model literal in `client/dialogue`, and `AriaClientMod.class` verified referencing the 3-arg `AriaSettingsScreen` constructor.

## Cross-Track Dependencies & Remaining Risks

- **Graphical & live playtesting pending**: headless tests and stubbed raycasts do **not** prove real OpenGL rendering, font glyph widths, tooltip placement, or live `V`-key raycasting in a modded world. Real graphical-client rendering/layout and live `V`-key raycasting await owner playtesting.
- **Team A+C merge**: `CloudProviderConfig` bounds/defaults are compile-time `static final int` constants; run a clean `--rerun-tasks` recompile after merging `a-c/wave3c-models-persona-actions` so `8192` unlocks when `MAX_MAX_OUTPUT_TOKENS` rises to `16_384`.
- **Team B+G merge**: `aria-preferences.json` mute persistence, server `TARGET_REACH_BLOCKS = 20.0D`, `java_live` `actionAppliedVerified = true` emission, structure/spawner triggers, and the `25 s` high-priority ambient cooldown (not yet present in base `d8cbd1d1`) live in concurrent Wave 3C tracks and were verified here only against stubs/mocks.
- **Minor review notes (non-blocking, from `w3c-qa`)**:
  - `ambient_inference_note` follows the Wave 3C spec trigger list (omitting weather/nightfall) while referencing "after a biome/weather notice" in the 25 s cooldown clause; confirm alignment once B+G's ambient trigger list lands.
  - `AriaSettingsScreen` missing-lang fallback for forced external-docs flags reads `"联网文档：已由启动参数禁用/启用"` (117 px, fits 138 px) vs `"联网文档：参数禁用/启用"` in `zh_cn.json` because `SettingsViewState.getExternalKnowledgeToggleLabelZh()` was kept unchanged for `SettingsViewStateTest`.
  - `CrosshairPinCapture` uses `Level.isLoaded`, so targets or eyes outside build height (e.g. above Y=319) return `null` (matching `GenericObjectPerceptionCapture`). Exact `20.0D` near-face hits are missed by vanilla strict `<` in `AABB.clipPoint` / `ProjectileUtil.getEntityHitResult` (`19.99D` hits, `20.01D` misses).
  - `UxClientHooks.syncSilentModeFromActionPort` checks `sourcePort == actionPort` before `runOnClientThread` (safe because its sole caller is on the client thread).
  - `W3cUxSettingsAndPinningTest` asserts exact lang size `111`; bump it in future PRs that add/remove lang keys.

## Manual Owner Playtest Checklist

1. Open NeoForge Mods menu -> Aria -> Config before joining a world; toggle「免打扰」and confirm it updates immediately (and persists after B+G merges), then check in-world via `/aria mute` and Settings.
2. In Settings at compact (e.g. GUI scale 4 / `320x240`–`427x240`) and normal (`640x360`+) sizes in ZH/EN, verify the 2-column `输出上限`/`超时` and `联网文档`/`免打扰` rows, scrollable `ambient_inference_note`, preset-cycling `Model ID` hint, and saving changed token/timeout values without losing a bound session key.
3. Open `AriaDialogueScreen` and confirm「免打扰」and「详答」are gone and the control row holds only the mode toggle (`跟随中`/`停留中`/`待命中`/`跟随`) + `呼唤` (balanced with `取消`/`发送`). Toggle follow/stay via the button, `/aria follow`, and `/aria stay` (confirming label/tooltip track the real synced state and do not lie when the companion is absent), verify the muted banner still appears when muted, and confirm a live verified `FOLLOW`/`STAY` reply shows the grey receipt line below Aria's reply.
4. Press `V` at a block and a mob ~10–18 blocks away (pins), >21 blocks away (no pin), behind a wall (pins the wall), and behind Aria (no pin through Aria); confirm right-click on Aria still opens without pinning.
