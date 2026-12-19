# Wave 3A Track 2 Handoff (Team E + Team G)

- **Branch**: `e-g/living-animation-and-voice` (continues `3edfd46f7ca92e4ccbe0f5ef8b622afd1042d1d0`, prior `fed7ab248bf642b8a01ad3aef510dc16f115d5ea`)
- **Base**: `origin/main` @ `efb9333fa5a2c6736ea4c4ee786d8d6b9224cfb9` (verified ancestor; zero newer commits on `origin/main` or feature ref; zero file overlap with `origin/a-c/living-dialogue-brain` @ `28dadf1`)
- **Target**: Minecraft 1.21.1, NeoForge 21.1.268, Java 21, pure Java. All animation, combat-state, and voice-cue behavior is local and reactive (0 cloud calls, no autonomous farming/mining/building). `McRegistrationHooks.java` stays strictly `+1/-0` vs `origin/main` (`AriaSounds.register(modEventBus);`).

## 1. Final Targeted Regression Fixes (on top of `3edfd46`)

Only 7 files changed in this commit (4 production, 2 test, and this handoff; `REVIEW.md` and all other files untouched):

- **Probe A — Combat handoff alert state** (`mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java`):
  - Added transient server-only `combatOwnedAlert`, `pendingHandoffTargetRef` (`WeakReference<LivingEntity>`), and `pendingHandoffUntilTick` (`PENDING_HANDOFF_TICKS = 10`, covering 5 `Mob.serverAiStep()` target-selector cycles).
  - Extracted `isTargetEngageable(LivingEntity)` from `isCurrentTargetEngageable()` with identical guards. Idle ticks perform a single null check (no per-tick world scan, never forces `CALM`).
  - When a tracked target clears and `selectCombatTarget()` finds a different candidate, `setTarget` records the pending handoff and keeps `MOOD_ALERT` without firing `GESTURE_NOD` or `COMBAT_DONE`. Completing the handoff suppresses duplicate `COMBAT_START`.
  - `setCompanionMode` aborts any pending handoff immediately on `STAY` or `IDLE` (when `getTarget() == null`) with no victory nod or `COMBAT_DONE`. Redundant `setTarget(null)` calls reconcile without aborting a valid `FOLLOW` handoff. If the queued candidate is lost before the deadline, `reconcilePendingHandoff()` runs one `selectCombatTarget()` without extending the deadline, or aborts. Switching to a different non-null invalid target (e.g. dead/removed) clears tracking and aborts.
  - External `setMoodState(...)` clears `combatOwnedAlert`; combat sets it only when mood is not already `MOOD_ALERT`, and combat exit restores `MOOD_CALM` only when combat owns the alert.
- **Probe B — Turned-head wave clearance** (`CompanionProceduralAnimator.java`, `AriaHumanoidCompanionModel.java`, `EmberCompanionModel.java` under `mod/src/main/java/com/aria/companion/client/render/`):
  - While an arm waves, non-wave `headRollDelta` (idle scan, `CURIOUS`, `HAPPY`, `WORRIED`, `clientThinking`) fades by `1 - smoothstep(0, 0.20, w)`, and wave head roll (`side * 6 deg`) gates by `smoothstep(0.85, 1.0, w)`. `head.xRot` and `head.yRot` are untouched. `WAVE_BELOW_GATE` shifted to `[HALF_PI - 0.42F, HALF_PI - 0.20F]`.
  - Extended package-private `gateWaveArmYaw` and `blendWaveArmRoll` with smooth head-aware outward clearance (headroom-preserving shift, strictly `0` when `headYaw == 0` and `headPitch <= 7 deg`, `sanitizeFinite`-guarded). Waving-arm `arm.yRot` clamp relaxed to `±50 deg`; non-waving clamps, `PoseDelta`, `CompanionClientPoseState`, meshes (61 cubes / 3868 UV texels / 22 parts), textures, armor hiding, held-item rendering, and Ember `0.9375F` scale are unchanged.
  - Added package-private `dampWaveOffArmPitch` to smoothly restrain the non-waving arm's sprint swing toward `±25 deg` (`smoothstep(0, 0.12, w)`) while the opposite arm waves and tilts head roll toward it. Resting, standing, and held-item (`-18 deg`) poses stay untouched.
- **Tests**:
  - `mod/src/gametest/java/com/aria/companion/gametest/Wave3AAnimationAndVoiceGameTests.java`: removed forced `companion.setTarget(zombie2)` rescue in `w3a04`, asserted natural acquisition within 6 ticks and no duplicate `COMBAT_START`, and added `w3a07CombatHandoffGapStayLossAndExternalMood`.
  - `mod/src/test/java/com/aria/companion/client/render/CompanionProceduralAnimatorTest.java`: removed the `MOOD_HAPPY` exclusion from the front-facing rotated-head check (existing `-1e-4` assertions unchanged) and added `waveGestureTurnedHeadClearsRotatedHeadAcrossMoodsAndMotion` (explicit tolerance `MAX_EXCESS_PENETRATION_OVER_BASELINE = 0.05F` model units above the identical `NONE` baseline, inner arm surface `y = 2..10`, excluding natural shoulder socket `y < 2`, all 7 moods, 3 hand-occupancy combos, 2,352 cases/model).

## 2. Before / After Probe Results (Reproduced on `3edfd46` First)

| Probe | Before (`3edfd46`) | After (fixed) |
| --- | --- | --- |
| `w3a07` sub1 (`/aria stay` in gap + discard, +74 ticks) | `target=null busy=false mode=STAY mood=alert` (FAIL) | `target=null busy=false mode=STAY mood=calm`, `nonce=2->2`, `combatDone=false`, `moveDistSqr=0.0` |
| `w3a07` sub1b (`setCompanionMode(STAY)` in gap) | `mood=alert` (FAIL) | `mood=calm gesture=none combatDone=false` |
| `w3a07` sub2 (`FOLLOW` gap discard, +5 ticks) | `mood=alert` (FAIL) | `target=null mood=calm gesture=none combatDone=false` |
| `w3a07` sub3 (external mood) | `3a=calm`, `3b=calm`, `3c=curious` (FAIL) | `3a=alert`, `3b=alert`, `3c=curious` |
| `w3a04` (natural handoff, no forced `setTarget`) | Acquired `zombie2`, replayed `aria:voice.aria.combat_start` (FAIL) | Acquired `zombie2`, no duplicate `COMBAT_START`, final kill fires `NOD` + `CALM` + `COMBAT_DONE` |
| Front-facing `WAVE_3D` `raisedHeadRot` (`MOOD_HAPPY` included) | Aria `-0.0016`, Ember `-0.0009` (FAIL) | Aria `0.0000`, Ember `0.0000` (hand `X = [-10.54, -7.17]`, span `3.37`) |
| `min_yaw+30_bothFree` / `rightOnly` (Aria & Ember, base `0.0000`) | `0.4906` @ tick `15.4` (FAIL) | `0.0000` (`act=R`, `holdYaw=29.9`, `holdPitch=0.3`) |
| `min_yaw-30_leftOnly` (Aria & Ember, base `0.0000`) | `0.4999` @ tick `15.4` (FAIL) | `0.0000` (`act=L`, `holdYaw=-30.1`, `holdPitch=0.3`) |
| `walk_+30/+15` (bothFree & rightOnly, base `0.0000`) | Aria `1.0512` @ `18.9`, Ember `0.9652` @ `18.7` (FAIL) | Aria `0.0000`, Ember `0.0000` (`act=R`) |
| Turned matrix (2,352/model, tol `0.05` over `NONE`) | Aria `1187/2352` (`worstExcess=1.3148`), Ember `1172/2352` (`1.2704`) | Aria `0/2352` (`worstExcess=0.0010`, `worstBase=0.3851`), Ember `0/2352` (`0.0000`); all `2352` wave, `headFrozen=0` |

## 3. Wave 3B Integration Surface & Voice Resource Pack

- **Common-safe `AriaCompanionEntity` API** (10 transient `SynchedEntityData` fields, not saved to NBT):
  - Gestures: `none`, `nod`, `head_tilt`, `wave`, `look_target`, `alert_stance`. Moods: `calm`, `curious`, `happy`, `worried`, `alert`, `surprised`, `focused`.
  - Server setters: `triggerGesture(id, durationTicks)` (clamped `[4, 200]`, monotonic nonce; early `"none"` fades out over `5.0F` ticks on client), `setMoodState(id)`, `lookAtWorldPoint(x, y, z, durationTicks)` / `lookAtEntityBriefly(entity, durationTicks)` / `clearLookTarget()` (clamped `[10, 240]`, bounds `|x|,|z| <= 30_000_000`, `|y| <= 20_000_000`, exact `double` via `EntityDataSerializers.LONG`; auto-cleared on recall, relocate, `LOOK_AT_PLAYER`, and server `mobInteract`), `setDialogueFocused(boolean)` (auto-clears on disconnect/death/dimension change/`> 16` blocks).
  - Dual-side getters: `isBusyInCombat()` (live hostile target or within `60` ticks of actual-damage hostile combat; 0-damage/friendly-fire/i-frame ignored), `getActiveGestureId()`, `getGestureTriggerNonce()`, `getGestureDurationTicks()`, `getActiveMoodId()`, `hasLookTarget()`, `getLookTargetX/Y/Z()`, `isDialogueFocused()`.
  - Clean sounds: `getAmbientSound() == null`, `getHurtSound == PLAYER_HURT`, `getDeathSound == PLAYER_DEATH`, `getSoundSource == NEUTRAL`.
- **Client thinking hook (Wave 3B Track 3 action required)**: toggle via `AriaCompanionClientRenderer.setClientThinking(boolean)` (or `CompanionClientPoseState.setClientThinking(boolean)`). Call `CompanionClientPoseState.clear()` (UUID-keyed 64-entry LRU; also resets `clientThinking = false`) in `UxClientHooks.onClientLoggingOut`, and scope `clientThinking` to the local owner's companion.
- **Voice cues & drop-in resource pack**: `AriaSounds` registers 24 events (`aria:voice.{aria,ember,lyra}.{greet,curious,confirm,alert,worried,combat_start,combat_done,hurt}`). `CompanionVoiceDispatcher.playCue(companion, cue)` enforces `3500 ms` global / `6000 ms` combat / `10000–12000 ms` per-cue cooldowns (256-entry LRU, monotonic `nanoTime` clock), mute flags, and `/aria mute` silent mode (`0.85F` volume, `0.97F–1.03F` pitch). Bundled `assets/aria/sounds.json` maps all 24 keys to `{"sounds": []}` with no `subtitle` (0 startup warnings; `SoundEngine.play` stays silent and logs `Unable to play empty soundEvent` at most once per event per reload via `ONLY_WARN_ONCE`). To add voices with zero code changes, place mono Vorbis `.ogg` files in a `pack_format: 34` resource pack at `assets/aria/sounds/voice/{aria,ember,lyra}/{cue}.ogg` and override entries in `assets/aria/sounds.json` with `{"replace": true, "sounds": ["aria:voice/aria/greet"]}` (optional `subtitle` + lang files).

## 4. Verification Executed (Isolated 22-Mod Fixture, JDK 21.0.13.1+2-LTS)

- **Before (`3edfd46`, test-only edits)**:
  - `./gradlew test --tests "com.aria.companion.client.render.CompanionProceduralAnimatorTest" --no-daemon --no-build-cache` -> exit 1 (`18` tests, `16` passed, `2` failed).
  - `./gradlew runGameTestServer --no-daemon --no-build-cache` -> exit 1 (`46` tests, `44` passed, `2` failed: `w3a04`, `w3a07`).
- **After (single shell from repo root)**:
  ```bash
  unset ARIA_LLM_API_KEY ARIA_UPDATE_GOLDENS ARIA_EXTERNAL_LIVE_SMOKE OPENAI_API_KEY DEEPSEEK_API_KEY; cd mod; ./gradlew verifyJavaToolchain test build --no-daemon --no-build-cache && ./gradlew runGameTestServer --no-daemon --no-build-cache
  ```
  - JUnit + build: `BUILD SUCCESSFUL` (1m). `81` classes, `771` tests: `769` passed, `2` skipped, `0` failed, `0` errors (`CompanionProceduralAnimatorTest` 18/18, `AriaSoundsAndVoiceDispatcherTest` 7/7, `EmberCompanionRendererTest` 9/9, `ClientRenderDistIsolationTest` 4/4).
  - Both skips are opt-in: `ExternalKnowledgeLiveSmokeTest.liveAcceptanceSuite4aThrough4f` (gated on `-Daria.externalKnowledge.liveSmoke=true`) and `DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn` (gated on `ARIA_LIVE_EVAL=1`).
  - GameTestServer: `BUILD SUCCESSFUL` (32s). `46/46` required tests passed in `14.42 s` across `24` batches (`39` existing + `w3a01`–`w3a07`), `22` loaded mods (`15` JARs in `mod/.gametest_mods` plus bundled/platform mods). Log scan: `0` hits for `aria:voice`, `sounds.json`, missing sound, or missing subtitle; `0` `aria` `WARN`/`ERROR` lines.
  - JAR audit (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`): `1,946,508` bytes, `570` entries, `537` classes (all major `65` / Java 21), `7` expected non-class resources (incl. `assets/aria/sounds.json`), `0` test/gametest/secret/config/benchmark/nested-JAR leaks, `0` `net/minecraft/client/` or `com/aria/companion/client/` references (slash or dot) across all `501` common/server classes (`36` client classes).
  - Auto-rewritten `reports/gametest/` and `reports/a-planning/run/` files were restored before committing; `git diff --check` is clean.

## 5. Known Limitations & Remaining Live Visual/Audio Checks

Headless JUnit geometry checks and `GameTestServer` do **not** prove 60fps visual smoothness, audible voices, or resource-pack playback.

- **Known minor geometry/state limits**:
  - Natural shoulder socket cap (`y < 2`) still overlaps `body_base` (`-1.43` px) and, at `yaw != 0` during `lift = 1.0..1.2`, dips `~-0.18` px into Ember's `bp_top_flap` (from Python SAT; `yaw = 0` stays `+0.1050` px).
  - In Python SAT, synthetic `clientThinking` (`+11.5 deg` roll) at `sy = 4 deg, hx = 35 deg, bx = -1.0, w = 0.03` reached `+0.0651` px excess.
  - Pre-combat non-alert moods (e.g. `CURIOUS` before entering combat) still exit to `MOOD_CALM`; only `MOOD_ALERT` ownership and mid-combat overrides are preserved.
  - `PoseDelta.blinkAmount()` computes blink timing (3–6 s interval, ~0.14 s) only; no eyelid mesh or PNG texture was changed.
- **Remaining graphical Minecraft 1.21.1 client checks**:
  1. Turned-head wave silhouette at 60fps for both Aria/Lyra and Ember (standing and walking, `yaw = ±30°/±45°`, especially steep downward `pitch = +25°` where the hand waves lower/wider near shoulder height, and mid-wave head turns).
  2. Mid-sprint wave start with the arm already swung forward and head turned (`wGate` ramps `extraYaw` over ~0.67 ticks at duration 22), plus non-waving off-arm `±25°` swing damping and riding/held-item waves.
  3. Wave head-roll transition (non-wave mood roll fading out over `w = 0..0.20`, wave `6°` tilt easing in over `w = 0.85..1.0`), early-`"none"` 5-tick fade-out, Ember's 5 loose hair tufts/antenna rod sway, and swim/elytra head pitch.
  4. Audible `PLAYER_HURT` / `PLAYER_DEATH` (no monster sounds), silent startup/playback without a voice pack, and 3D positional playback after loading a sample `.ogg` resource pack.
