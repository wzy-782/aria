# Wave 3 Team G Handoff — Combat Interaction Guard & Handoff Busy Gap

- **Branch**: `g-companion/combat-interaction-guard`
- **Base**: `origin/main` @ `9ab52bcc3a4366ea6175269cf7a400a836480fb5` (PR #26; verified ancestor, 0 newer commits on `origin/main` at fetch, 0 diff from merged `e-g/living-animation-and-voice` @ `57a6dbcc398758aaf27d64a4f6823ca7c94c1542`)
- **Target**: Minecraft 1.21.1, NeoForge 21.1.268, Java 21 (Eclipse Adoptium `21.0.13.1`, Gradle `8.14.2`), pure Java, integrated single-player, one active physical companion. Zero new dependencies, model calls, network packets, global listeners, debug flags, or client imports.
- **Sibling-branch overlap check** (read-only `git diff --name-only origin/main...<ref>`): `NO_OVERLAP` on `AriaCompanionEntity`, `W3Combat*`, or `reports/w3-combat-interaction/` against `origin/a-c/living-dialogue-brain` (`363e882` at start, `193eea2` at final fetch), `origin/b-perception/clean-target-evidence` (`e05b73c`), `origin/c-narrative/shared-life-pilot` (`5609144`), `origin/chore/retire-narrative-v1` (`fc38c2e`), `origin/d-eval/companion-continuity` (`0173f21`), and `origin/f-search/subject-first-evidence` (`51cb384`).
- **Workspace isolation**: Built in a fresh isolated clone (`w3b-combat-guard-repo`). `/home/wangziyi_google_com/aria`, root `STATUS.md`, `mod/build.gradle`, `McRegistrationHooks.java`, lang JSON, client UI/renderers, existing tests, and real saves were not modified.

## 1. Changed Files (Strict Allowlist — 4 Files)

1. `mod/src/main/java/com/aria/companion/game/AriaCompanionEntity.java` (`+30/-2`, zero import changes, zero new public or package-private API):
   - **`mobInteract(Player, InteractionHand)`**:
     - Returns `InteractionResult.PASS` when `player == null`, `hand == null`, or `player.isSpectator()`.
     - Returns `InteractionResult.PASS` on both sides and both hands (busy or calm) when `getOwnerUuid()` is present and does not equal `player.getUUID()` (no modal, claim, look/focus change, hint, or bystander item blocking).
     - On the logical server, calls `bindFakeOwnerIfApplicable(serverPlayer)` before `isBusyInCombat()` (no-op for real `ServerPlayer`s and unowned entities; ensures `resolveOnlineOwner()` is populated for an owned `FakePlayer`).
     - When `isBusyInCombat()` is `true`, emits **one** local action-bar message only when `this.level().isClientSide && hand == InteractionHand.MAIN_HAND` via `player.displayClientMessage(Component.translatableWithFallback("message.aria.companion_busy", "%s 正在战斗，顾不上说话。", getActiveCharacter().displayName()), true)`. Uses `getActiveCharacter().displayName()` (never untrusted custom name-tag text). `OFF_HAND` is silent; the server sends no message and does not broadcast. Returns `InteractionResult.CONSUME_PARTIAL` on both sides and both hands (`consumesAction() == true`, `shouldSwing() == false`, `indicateItemUse() == false` so `ServerGamePacketListenerImpl` passes `ItemStack.EMPTY` to `CriteriaTriggers.PLAYER_INTERACTED_WITH_ENTITY`). Does not open dialogue, claim an unowned companion, or alter `hasLookTarget()`, `lookAtOwnerUntilTick`, `LookControl`, or `isDialogueFocused()`.
     - When calm, returns `PASS` for `OFF_HAND` and preserves the existing `MAIN_HAND` path (`SUCCESS` + `McRegistrationHooks.triggerDialogueOpen()` on client; `CONSUME` + unowned claim into `AriaWorldData` with `bindFakeOwnerIfApplicable` + `clearLookTarget()` + `triggerLookAtPlayer(80)` + `getLookControl().setLookAt(serverPlayer, 30.0F, 30.0F)` on server).
   - **`computeServerBusyInCombat()`**: includes `hasActivePendingHandoff() && isTargetEngageable(this.pendingHandoffTargetRef.get())`. Performs no target selection, world scan, chunk load, or `entityData` write; does not extend the 10-tick `PENDING_HANDOFF_TICKS` deadline or clear the 60-tick `COMBAT_BUSY_LINGER_TICKS` damage linger. External `MOOD_ALERT` alone remains `false`.
   - **`setCompanionMode(AriaCompanionMode)`**: calls `refreshBusyInCombatData()` unconditionally at the end of the method (after `if (safe != FOLLOW)`), so `DATA_BUSY_IN_COMBAT` refreshes immediately on `STAY`, `IDLE` (including when the aborted pending target directly threatens the companion), and `IDLE -> FOLLOW` (when the pending target lies outside the 14-block owner leash).
   - `setTarget` victory logic, posture tuning, voice assets, safe landing, neutral/friendly protection, hostile `4.0F` hit cap, `summonOrRecall`, and `AriaClientKeybinds` are unchanged.
2. `mod/src/test/java/com/aria/companion/game/W3CombatInteractionTest.java` (new, 1,039 lines, 5 `@Test` methods; common-only `StubLevel`, `EntityType.IRON_GOLEM` for `DefaultAttributes`, zero `ClientLevel`, zero reflection).
3. `mod/src/gametest/java/com/aria/companion/gametest/W3CombatInteractionGameTests.java` (new, 2,151 lines, 7 `@GameTest` methods in batches `w3_combat_01`–`w3_combat_07`; real `ServerLevel` paired with a common-only `StubClientLevel` replica synced via `SynchedEntityData.packDirty()` / `getNonDefaultValues()` -> `assignValues()`, zero `ClientLevel`, zero reflection, no forced `setTarget(z2)`).
4. `reports/w3-combat-interaction/HANDOFF.md` (this file).

## 2. Before / After Evidence

New tests were written and executed on unmodified `9ab52bc` before editing `AriaCompanionEntity.java` (zero harness errors). After the first green run and independent read-only review, 4 small test-only edits were applied with all `@Test`/`@GameTest` method names kept identical and no assertion weakened: (a) gated `checkSingleBusyHint`'s literal Chinese check on `!Language.getInstance().has(BUSY_KEY)` so Team E's future `en_us.json` entry passes while still checking `key`, `fallback`, `args`, translated equality, `!= BUSY_KEY`, and `contains(expectedName)`; (b) corrected the `W3CombatInteractionTest:556` comment about `triggerDialogueOpen()` vs `OPEN_DIALOGUE_KEY`; (c) removed a tautological local lambda `.run()` check in `w3c07` (keeping the registered-hook check); (d) added `!companion.isBusyInCombat()` before rebind in `w3c01`, `unowned.resolveOnlineOwner() == claimer` in `w3c07`, and post-recall `isBusyInCombat()` + `distanceToSqr < distBeforeSqr` in `w3c07`.

| Suite / Test | Before (`9ab52bc`, unmodified) | After (final) |
| --- | --- | --- |
| `W3CombatInteractionTest.logicalClientMobInteractMatrix` | FAIL (24 sub-failures) | PASS |
| `W3CombatInteractionTest.busyActionBarMessageContractForAllCharactersAndUntrustedCustomName` | FAIL (4 sub-failures) | PASS |
| `W3CombatInteractionTest.busyActionBarComponentSerializationRoundTripAndLanguageOverride` | FAIL (expected `CONSUME_PARTIAL`, got `SUCCESS`) | PASS |
| `W3CombatInteractionTest.playerInteractOnWithHeldItemsAndQuickAskHookAfterBusy` | FAIL (3 sub-failures) | PASS |
| `W3CombatInteractionTest.externalMoodAlertAloneIsNotBusyAndStillOpensDialogue` | PASS (negative control) | PASS |
| `w3c01HandoffGapAndNaturalAcquisition` | FAIL (13: server & synced busy `false` at gap and `delay=3 elapsed=1 target=null`; click opened & cleared look; rebind click `CONSUME`) | PASS (natural `z2` acquisition, no duplicate `COMBAT_START`, final kill 18-tick nod + `COMBAT_DONE`, calm recovery) |
| `w3c02PendingHandoffTenTickExpiryUnderNoAi` | FAIL (20: server & synced busy `false` across `elapsed=0..9`) | PASS (exact boundary: `9` `true`, `10` `false`, `MOOD_CALM`, no victory) |
| `w3c03ThreatLossAndModeTransitionsClearBusy` | FAIL (6: gap busy `false` in `subA`/`subB`/`subD`/`subE`/`subF` + `subF` pre-tick synced) | PASS (`/aria stay` exact `nonce + 1` & 16-tick nod, direct `STAY` delta 0, `IDLE` direct-threat & `IDLE -> FOLLOW` immediate `false`, discard clears server immediately and synced on next `tick()`) |
| `w3c04ThirdHostileReplacementPreservesOriginalDeadline` | FAIL (19: busy `false` across `elapsed=0..9`) | PASS (`z2` discarded at `4`: server `false` / synced `true`; `z3` active `5..9`; expires at original `10`, not `14`) |
| `w3c05GenuineDamageLingerSurvivesStayAndIdleThenExpires` | FAIL (11: `linger+0` and `mid-linger` clicks returned `SUCCESS`/`CONSUME`, opened, 0 hints, cleared look) | PASS (`STAY`/`IDLE` preserve linger; blocked at `+0` and `delay=32`; clears at `delay=68` `>= 60` and recovers) |
| `w3c06NoDamageNeutralFriendlyAndExternalAlertNegativeControls` | PASS (negative control) | PASS |
| `w3c07PairedInteractionStaleMatrixOwnershipHandsAndRecall` | FAIL (108: `(T,T)`, `(F,T)`, `(T,F)`, other player, 5×2 held-item pairs, linger, unowned busy claim, second-player `PASS`) | PASS |

### Negative Controls Verified
- `0.0F` zombie hit, Resistance V (`amplifier = 4`) fully absorbed hit, and owner friendly-fire hit leave server and synced busy `false` and allow normal opening (`w3c06`).
- Calm untamed `Wolf`, non-angry `IronGolem`, and `Villager` are rejected as targets and leave busy `false` (`w3c06`).
- External `setMoodState(MOOD_ALERT)` alone leaves server and synced busy `false`, opens normally, and survives combat disengage and kill (`W3CombatInteractionTest`, `w3c06`).
- Non-owner player (busy and calm, both hands, both sides), spectator, `null` player, `null` hand, and calm `OFF_HAND` all return `PASS` with 0 opens and 0 hints.
- Untrusted custom name `"EvilName"` on `EMBER` still renders `"Ember 正在战斗，顾不上说话。"` (`W3CombatInteractionTest`).
- `Language.inject` override confirms a future `message.aria.companion_busy` translation replaces the fallback; `ComponentSerialization.CODEC` (`JsonOps`) and `TRUSTED_STREAM_CODEC` (`RegistryFriendlyByteBuf`) preserve `key`, `fallback`, and `args`.

## 3. Commands, Counts & JAR Audit

All runs used `JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21` (`ARIA_JDK21_HOME="$JAVA_HOME"`, prepended to `PATH`), `--offline`, and never set `-Daria.externalKnowledge.liveSmoke=true`. The isolated fixture in `mod/.gametest_mods/` holds 15 locally copied (0 symlinks, gitignored) third-party JARs, verified `15/15` SHA-256 matches against `reports/gametest/mod_inventory.json` (22 loaded mods total).

Single-shell full-suite command (run from the isolated repo root):
```bash
unset ARIA_LIVE_EVAL ARIA_LLM_API_KEY ARIA_EXTERNAL_LIVE_SMOKE ARIA_UPDATE_GOLDENS OPENAI_API_KEY DEEPSEEK_API_KEY; cd mod; ./gradlew verifyJavaToolchain test build --no-daemon --no-build-cache --offline && ./gradlew runGameTestServer --no-daemon --no-build-cache --offline
```

Focused before/after command (same `unset` and `cd mod`):
```bash
./gradlew test --tests "com.aria.companion.game.W3CombatInteractionTest" --no-daemon --no-build-cache --offline
```

| Run | Exit | JUnit (classes / tests / pass / fail / skip) | GameTestServer (pass / total, batches, mods) |
| --- | --- | --- | --- |
| Baseline (`9ab52bc`) | 0 | 81 / 771 / 769 / 0 / 2 (`1m 10s`) | 46 / 46 (`14.48 s`, `36s` task), 24 batches, 22 mods |
| Before-fix (`9ab52bc` + new tests) | 1 / 1 | focused: 1 / 5 / 1 / 4 / 0 (`12s`) | 47 / 53 (`13.34 s`, `31s` task; 6 failed: `w3c01`–`w3c05`, `w3c07`) |
| Post-fix (pre-review polish) | 0 | focused 5/5 (`12s`); full 82 / 776 / 774 / 0 / 2 (`57s`) | 53 / 53 (`14.02 s`, `32s` task), 31 batches, 22 mods |
| Final (after review polish) | 0 | 82 / 776 / 774 / 0 / 2 (`1m`) | 53 / 53 (`13.56 s`, `31s` task), 31 batches, 22 mods |

- **Count deltas vs baseline**: JUnit `+1` class (`W3CombatInteractionTest`), `+5` tests / `+5` passed, `0` change in skips. GameTestServer `+7` required tests (`w3c01`–`w3c07`), `+7` batches (`w3_combat_01`–`w3_combat_07`).
- **2 opt-in skips (unchanged)**: `ExternalKnowledgeLiveSmokeTest.liveAcceptanceSuite4aThrough4f` (gated on `-Daria.externalKnowledge.liveSmoke=true`) and `DPlanningLiveModelEvalExportTest.exportLiveModelDPlanningRunIfOptedIn` (gated on `ARIA_LIVE_EVAL=1` plus `ARIA_LIVE_EVAL_{BASE_URL,MODEL,API_KEY}`).
- **Final log scan**: `0` `aria` `WARN`/`ERROR` lines; `0` hits for `aria:voice`, `sounds.json`, missing sound/subtitle, or `Unable to play empty`. (The before-fix failure log contained vanilla `writable_book` >1024-char warnings solely from `GameTestServer` saving long failure strings to lectern books.)
- **JAR audit** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`): `1,946,917` bytes, SHA-256 `a8dbf06e5d388d56d7a7b192a194a731a0b5ff519f7b5c4c4222e7be678bfb5c`, `570` entries (`26` dirs, `537` classes, `7` resources: `MANIFEST.MF`, `neoforge.mods.toml`, `en_us.json`, `zh_cn.json`, `sounds.json`, `aria_companion.png`, `ember_field.png`). All `537` classes are major version `65` (Java 21). `36` client classes, `501` common classes. `0` test/GameTest classes, `0` nested JARs/ZIPs, `0` secrets/configs in resources (the 4 filename matches on `credential`/`secret` are pre-existing `CredentialStorePort`, `CredentialStorageMode`, `SecretRedactor`, `SessionCredentialStore`), and `0` common-side references (slash or dot) to `net/minecraft/client/`, `com/aria/companion/client/`, `net/neoforged/neoforge/client/`, `com/mojang/blaze3d/`, or `AriaClientMod`/`AriaCompanionClientRenderer`/`McClientHooks`/`UxClientHooks`. Confirmed `AriaCompanionEntity.class` contains `message.aria.companion_busy`, UTF-8 `%s 正在战斗，顾不上说话。`, and `CONSUME_PARTIAL`.
- Auto-rewritten tracked files under `reports/gametest/` (5 files) and `reports/a-planning/run/manifest.json` were restored before committing; logs stay outside Git in scratch.

## 4. Evidence Separation

- **Unit (executed)**: `W3CombatInteractionTest` (5/5) and the rest of the JUnit suite (774 passed, 2 skipped) on JDK 21 with `Bootstrap.bootStrap()` and common `StubLevel`.
- **Simulated / in-process loopback (executed)**: Existing JUnit loopback tests ran inside the 774 passed; no new HTTP server was added. In `W3Combat*`, the logical-client replica (`StubClientLevel` + `SynchedEntityData` copy) and the `MAIN_HAND -> OFF_HAND` loop mirroring `Minecraft.startUseItem` are in-process simulations, not a live `ClientLevel` or network socket.
- **Headless NeoForge (executed)**: `runGameTestServer` 53/53 on the isolated 22-mod fixture (`ServerLevel`, `RecordingFakePlayer`, real entity AI, `SynchedEntityData`, `/aria stay`, `summonOrRecall`).
- **Source-verified only (not executed live)**: `Minecraft.startUseItem` (1720–1785), `MultiPlayerGameMode.interact` (436–440), `ServerGamePacketListenerImpl.handleInteract` (1582–1628), `LocalPlayer.displayClientMessage` / `RemotePlayer` no-op (no broadcast; `bystander` in GameTests is an unregistered `FakePlayer`), `AriaClientKeybinds.OPEN_DIALOGUE_KEY` (`KEY_K`, `AriaClientKeybinds.java:49-51`, calls `openDialogueScreenOnClientThread` directly and bypasses `mobInteract`), `GameEvent.ENTITY_INTERACT` emission on `CONSUME_PARTIAL`, and 4-tick hold-click repeat (`ChatListener:193` `narrator.say`).
- **Graphical Minecraft client (NOT RUN)**: No display or GPU in this environment (`DISPLAY`, `WAYLAND_DISPLAY`, and `XDG_SESSION_TYPE` unset; no `Xvfb`, `xvfb-run`, `weston`, or `glxinfo`; `/dev/dri` absent). Headless results do not prove live GUI, overlay rendering, narrator, or input behavior.
- **Live model / external web (NOT RUN)**: This change performs 0 cloud calls; all 6 live/key env vars were unset, Gradle ran `--offline`, and both opt-in live tests were skipped.

## 5. Stale-Side Matrix, Actual Limits & Remaining Integration Work

### Stale `(clientBusy, serverBusy)` Boundary (owner, `MAIN_HAND`)
`mod/src/main/java/` has no `CustomPacketPayload`, `RegisterPayloadHandlersEvent`, `PacketDistributor`, or S2C dialogue open/close/ack hook. `ServerEntity` flushes dirty `SynchedEntityData` the same tick, leaving a 0–1 tick + RTT window. Emitting the hint only on the logical client matches modal suppression 1:1 without duplicating:

| `(clientBusy, serverBusy)` | Client modal | Server look / claim | Action-bar hints |
| --- | --- | --- | --- |
| `(false, false)` | Opens (`SUCCESS`) | Clears look target, looks at owner (`CONSUME`) | 0 |
| `(true, true)` | Blocked (`CONSUME_PARTIAL`) | Refused (`CONSUME_PARTIAL`) | 1 (client) |
| `(true, false)` | Blocked (`CONSUME_PARTIAL`) | Clears look target, looks at owner (`CONSUME`) | 1 (client) |
| `(false, true)` | Opens (`SUCCESS`, no S2C ack) | Refused (`CONSUME_PARTIAL`) | 0 |

Similarly, if a client still sees `DATA_OWNER_UUID` empty while the server is already owned by another player, the server returns `PASS` and never overwrites ownership; eliminating the `(false, true)` or stale-unowned client open would require a future S2C acknowledgment/close protocol (intentionally not invented here).

### Other Known Limits
- **Vanilla `final Mob.interact` hooks run before `mobInteract`**: a named `NameTagItem` still renames the companion even when busy or non-owner (unnamed passes through and is blocked); `SpawnEggItem` is asymmetric (client returns `CONSUME` before `mobInteract`, server enters `mobInteract` and emits 0 hints); an already-attached leash held by the player drops first (`canBeLeashed()` is `false`).
- **Held right-click & `GameEvent`**: holding right-click repeats `startUseItem` every 4 ticks, refreshing the action-bar overlay (and `narrator.say`); no throttle was added. `CONSUME_PARTIAL` still emits `GameEvent.ENTITY_INTERACT` from `Mob.interact:1259`.
- **Sub-tick & deferred-refresh boundaries**:
  - When pending `z2` is discarded while `z3` is alive (no hit linger), `isBusyInCombat()` returns `false` until the next `tick()` (no world scan in the getter) while `DATA_BUSY_IN_COMBAT` stays `true`; `reconcilePendingHandoff()` swaps to `z3` on `tick()` without extending `pendingHandoffUntilTick`.
  - `IDLE -> FOLLOW` with an out-of-leash pending target refreshes `DATA_BUSY_IN_COMBAT` to `false` immediately; `pendingHandoffTargetRef` and `MOOD_ALERT` reconcile on the next `tick()`.
  - `setOwnerUuid` and `clearFakeOwnerBinding` refresh synced `DATA_BUSY_IN_COMBAT` on the next `tick()`.
  - `mobInteract` rebinds a matching owned `FakePlayer` before `isBusyInCombat()`, including on calm `OFF_HAND` before returning `PASS` (no-op for real players).
  - Pre-existing (untouched): if `z1` dies and `setCompanionMode(STAY)` runs *without* a prior `setTarget(null)`, `setTarget` still fires the 18-tick victory nod + `COMBAT_DONE` (nonce `+2` under `applyAction(STAY)`).
  - `w3c05` verifies damage linger at `+0`, `delay=32`, and `delay=68` (`>= 60`), not the exact `59`/`60` tick boundary.
- **Locale fallback**: until Team E adds `message.aria.companion_busy`, `en_us` clients also see the Chinese fallback `"%s 正在战斗，顾不上说话。"`.

### Remaining Integration & Graphical Client Checks
- **Team E**: add `message.aria.companion_busy` (single `%s` argument for active character display name) to `assets/aria/lang/zh_cn.json` and `en_us.json`. `W3CombatInteractionGameTests` already accommodates a loaded `en_us.json` entry; `W3CombatInteractionTest` uses vanilla `Language.loadDefault()` and continues testing the fallback directly.
- **Team H**: no change required to `McRegistrationHooks.java`.
- **Owner / lead graphical client check** (once a display is available):
  1. Right-click the companion during active combat and during the 3-second post-hit linger (with empty hand, ender pearl/food in main hand, shield in off hand): no dialogue modal, no arm swing, no held-item use, and one action-bar hint `"<Name> 正在战斗，顾不上说话。"` (or translated text after Team E merges), including with `Ember` and `Lyra`.
  2. Confirm holding right-click feels acceptable (no unwanted chat-log spam; check narrator if enabled).
  3. After combat ends and linger expires, right-click once: dialogue opens once and the companion turns toward the player.
  4. Press `K` (`OPEN_DIALOGUE_KEY`) and `J` (`SUMMON_OR_CALL_KEY`) during combat: intentional quick-ask and recall still work.
