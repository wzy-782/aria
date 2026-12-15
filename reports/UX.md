# UX Specialist Report (`reports/UX.md`)

- **Role**: UX (Dialogue UI, Persona & Situational Skills)
- **Contract Revision**: `1.0.0` (`contracts/README.md`, `com.aria.companion.protocol.*`)
- **Gradle Serialization**: Did **not** run `./gradlew`; verified compilation and pure JUnit 5 tests using project-local JDK 21 (`javac` / `java`) against read-only cached artifacts into a scratch directory.

---

## 1. Changed Paths (Exclusive UX Scope Only)

### Java Client Dialogue Package (`mod/src/main/java/com/aria/companion/client/dialogue/`)
- `mod/src/main/java/com/aria/companion/client/dialogue/OverheadBubbleState.java` — Thread-safe, pure-Java overhead bubble holder (`<= 48` chars, strips `§` codes and newlines from untrusted text, deterministic TTL expiration via injectable clock).
- `mod/src/main/java/com/aria/companion/client/dialogue/DialogueViewState.java` — Pure-Java, Minecraft-independent state machine implementing `DialogueUiCallback`: bounded history (`DEFAULT_MAX_HISTORY = 80`), draft preservation across close/reopen and transient outages, active `requestId` / pending / cancellation tracking, session/save/player staleness guard, duplicate reply suppression, connection mode badge (`云端推理` / `离线演示` / `离线降级` / `离线` / `连接中…`), silent mode toggle, direct local controls (`FOLLOW`, `STAY`, mute) usable offline, and CJK-aware line wrapping (`wrapText` / `wrapCjkText`).
- `mod/src/main/java/com/aria/companion/client/dialogue/AriaDialogueScreen.java` — NeoForge 1.21.1 `Screen` private Chinese dialogue overlay: renders character name/title, mode badge pill, scissored scrollable wrapped history with scrollbar, IME/Unicode `EditBox` synced to `DialogueViewState.draftInput`, `发送`/`取消`/`关闭` buttons, always-active quick local buttons (`跟我来` / `在这里等我` / `先别主动说话`↔`允许提醒`), pending/offline/status banner, `isPauseScreen() == false` (Esc closes cleanly without freezing gameplay), zero calls to public chat APIs.
- `mod/src/main/java/com/aria/companion/client/dialogue/AriaClientKeybinds.java` — Client-only `RegisterKeyMappingsEvent` + `ClientTickEvent.Post` handler for configurable keys `K` (`key.aria.open_dialogue`) and `J` (`key.aria.summon_or_call`) scoped to `KeyConflictContext.IN_GAME`, plus thread-safe `openDialogueScreen()` callable from MC's right-click NPC interaction hook.
- `mod/src/main/java/com/aria/companion/client/dialogue/UxClientHooks.java` — Client-only registration and wiring facade (`registerClient`, `bindActionPort`, `getUiCallback`, `getViewState`, `getOverheadBubbleState`, `openDialogueScreen`, `summonOrCallCompanion`), marshaling all `DialogueUiCallback` updates onto `Minecraft.getInstance().execute(...)` and clearing stale world/bubble state on `ClientPlayerNetworkEvent.LoggingOut`.

### Java Unit Tests (`mod/src/test/java/com/aria/companion/client/dialogue/`)
- `mod/src/test/java/com/aria/companion/client/dialogue/DialogueViewStateTest.java` — 10 pure JUnit 5 tests covering initial state, Chinese Unicode send + official `chinese_dialogue_roundtrip.json` reply, long CJK + mixed item-ID wrapping, pending→cancel→late reply discard, save/session switch + official `stale_session.json` late reply discard, duplicate reply ID suppression, draft preservation across offline outage/reconnect/transient mid-request error, overhead bubble sanitization/truncation/TTL, direct local controls offline (and discussion non-movement), and bounded history eviction.

### Editable UTF-8 Persona & Situational Skills (`character/`, `skills/`)
- `character/SOUL.md` (938 chars) — Aria's voice, dry humor, personal opinions, 1–3 sentence casual Simplified Chinese, honesty about uncertainty, gentle disagreement, on-demand step-by-step detail, permission for silence, anti-robotic prohibitions.
- `character/LORE.md` (524 chars) — Compact fictional background with explicit hard boundary forbidding lore from being stated as fabricated shared history in the current save.
- `character/BEHAVIOR.md` (1,503 chars) — Grounding rules, untrusted text isolation (books/items/chat/web), no auto-accepted goals, no leaked chain-of-thought, explicit-intent movement gating, and 6 concise style-only examples.
- `skills/exploration.md` (470 chars) — Ruins, landmarks, provisions/risk checks, no spoilers for undiscovered structures/loot, respecting player travel refusals.
- `skills/equipment.md` (566 chars) — Live recipe overrides beating vanilla/stale wiki, carried vs previously observed chest distinction, villager trades, durability/missing counts.
- `skills/survival.md` (428 chars) — Short crisis guidance, no invented death causes/loot assumptions, combat quiet periods & mute compliance.
- `skills/progression.md` (589 chars) — Unfamiliar 1.21.1 vanilla & modded machines without forcing fixed quest order; explicit degradation when live modded data is unavailable.

Total prompt asset size: **5,018 chars** across all 7 files (`character/` = 2,965 chars always-loaded; each `skills/*.md` = 428–589 chars on demand), fitting comfortably within `AriaConfig.max_context_chars = 18_000`.

---

## 2. Exact Commands Run & Observed Outcomes

1. **NeoForge 21.1.176 API inspection (read-only)**:
   - Verified `Screen`, `EditBox`, `Button.Builder`, `GuiGraphics`, `Font`, `KeyMapping`, `InputConstants`, `KeyConflictContext`, `RegisterKeyMappingsEvent`, `ClientTickEvent.Post`, `ClientPlayerNetworkEvent.LoggingOut`, `NeoForge.EVENT_BUS`, `Minecraft.execute/isSameThread`, and `Screen.render`/`renderBackground` (1.21.1 single-blur rule) against `mod/build/moddev/artifacts/neoforge-21.1.176-merged.jar` and `neoforge-21.1.176-sources.jar`.
2. **JDK 21 strict compilation (read-only against jars, output to scratch dir)**:
   ```bash
   $PWD/.tools/jdk-21/bin/javac -encoding UTF-8 -proc:none -Xlint:all -cp "$CP" -d "$SCRATCH/main-classes" \
     mod/src/main/java/com/aria/companion/client/dialogue/*.java
   $PWD/.tools/jdk-21/bin/javac -encoding UTF-8 -proc:none -Xlint:all -cp "$SCRATCH/main-classes:$CP" -d "$SCRATCH/test-classes" \
     mod/src/test/java/com/aria/companion/client/dialogue/DialogueViewStateTest.java
   ```
   - **Outcome**: `MAIN COMPILE EXIT=0`, `TEST COMPILE EXIT=0` (0 errors, 0 warnings).
3. **Pure JUnit 5 test execution (`DialogueViewStateTest`) via JDK 21 (both from repo root and `cwd=mod`)**:
   - **Outcome**: `SUMMARY: passed=10 failed=0`
     - `initialStateIsCleanAndOffline` — PASS
     - `chineseUnicodeSendAndFixtureReplyRoundtripUpdatesHistoryAndBadges` — PASS
     - `wrapsLongChineseLinesAndMixedItemIdsCleanly` — PASS
     - `pendingCancelDiscardsLateReply` — PASS
     - `sessionSwitchClearsStaleRequestAndDiscardsLateReplyFromOldSave` — PASS
     - `duplicateReplyIdIsIgnored` — PASS
     - `draftInputIsPreservedAcrossOfflineOutageAndReconnect` — PASS
     - `overheadBubbleLifecycleSanitizesTruncatesAndExpires` — PASS
     - `directLocalControlsWorkWhileOfflineWithoutTriggeringOnDiscussion` — PASS
     - `historyStaysBoundedToConfiguredMax` — PASS
4. **Prompt UTF-8 + Lang key + Forbidden public-chat API audit**:
   ```bash
   .venv/bin/python ... # verified UTF-8 decode on all 7 .md files, lang key coverage, and zero sendChat/sendCommand/getChat/ChatComponent/sendSystemMessage calls
   ```
   - **Outcome**: Passed (0 forbidden public-chat API references; all 17 existing `zh_cn.json`/`en_us.json` keys matched).

---

## 3. Exact Integration Hooks for Lead & MC

### A. Lead Client Bootstrap (`AriaMod.java` or a client-only `@Mod(value = ProtocolConstants.MOD_ID, dist = Dist.CLIENT)` class)
Strictly guard client classloading so dedicated servers **never** load `com.aria.companion.client.dialogue.*`:

```java
// Inside a @Mod(value = ProtocolConstants.MOD_ID, dist = Dist.CLIENT) entrypoint
// OR inside a Dist.CLIENT-guarded client-only helper class:
UxClientHooks.registerClient(modEventBus);
```

When MC/Bridge creates its `DialogueActionPort` implementation:
```java
// Wire UX -> MC/Bridge:
UxClientHooks.bindActionPort(bridgeActionPort);

// Wire MC/Bridge -> UX (thread-safe; automatically marshals via Minecraft.getInstance().execute(...)):
DialogueUiCallback uiCallback = UxClientHooks.getUiCallback();
```

### B. MC Integration Hooks
1. **Right-click NPC interaction (client side)**:
   - Call `UxClientHooks.openDialogueScreen();` (or `AriaClientKeybinds.openDialogueScreen();`). Safe from any thread; opens `AriaDialogueScreen` on the client thread without pausing the game.
2. **Entity overhead bubble renderer (client render thread)**:
   - Poll `UxClientHooks.getOverheadBubbleState().getActiveText()` (returns `Optional<String>`, `<= 48` chars, single-line, formatting-code-stripped, auto-expiring after TTL) or `getActiveBubble()` for remaining time / fade-out.

### C. Optional Additional Lang Keys for Lead to Merge (`zh_cn.json` / `en_us.json`)
All 6 keys below already use `Component.translatableWithFallback(...)` so they render properly in Simplified Chinese even before merging; adding them to `zh_cn.json` and `en_us.json` enables full localization:

**Proposed additions for `mod/src/main/resources/assets/aria/lang/zh_cn.json`**:
```json
  "screen.aria.dialogue.mode_connecting": "连接中…",
  "screen.aria.dialogue.mode_disconnected": "离线",
  "screen.aria.dialogue.empty_hint_primary": "私密对话面板：这里的内容不会发送到公共聊天。",
  "screen.aria.dialogue.empty_hint_secondary": "试试问 Aria「我们接下来干嘛？」，或直接用下方本地按钮。",
  "screen.aria.dialogue.silent_active": "免打扰模式已开启：Aria 仅回复你的主动提问。",
  "screen.aria.dialogue.footer_tip": "Esc 关闭面板（不暂停游戏）· Enter 发送"
```

**Proposed additions for `mod/src/main/resources/assets/aria/lang/en_us.json`**:
```json
  "screen.aria.dialogue.mode_connecting": "Connecting...",
  "screen.aria.dialogue.mode_disconnected": "Offline",
  "screen.aria.dialogue.empty_hint_primary": "Private dialogue panel: messages here are never sent to public chat.",
  "screen.aria.dialogue.empty_hint_secondary": "Try asking Aria what to do next, or use the local controls below.",
  "screen.aria.dialogue.silent_active": "Quiet mode active: Aria will only respond when you speak first.",
  "screen.aria.dialogue.footer_tip": "Esc to close (no pause) · Enter to send"
```

---

## 4. Persona & Tone Review (`character/` & `skills/`)

Reviewed all 7 markdown files against `SPEC.md` and `roles/UX.md`:
- **No robotic / customer-service phrasing**: Explicitly bans "很高兴为您服务", "好的，我明白了", constant trailing questions, status reports, lectures, and `*stage-action*` roleplay tropes.
- **No fabricated world facts**: `LORE.md` draws an explicit hard boundary separating fictional background from per-world observed facts; `BEHAVIOR.md` marks every sample dialogue as style-only and forbids reusing sample items/landmarks as live save facts.
- **Balanced companion voice**: Demonstrates curiosity about ruins and odd machinery, dry humor, gentle pushback with concrete reasons, natural acceptance of player constraints, and graceful silence.
- **Security & contract alignment**: Explicitly treats book/item/sign/container/web text as untrusted data, keeps goal proposals non-auto-accepted, keeps private reasoning out of dialogue, and requires explicit player intent for movement.

---

## 5. Verified vs Simulated / Unverified Limits

### Verified (Observed in this environment)
- Strict JDK 21 compilation of all 5 client dialogue Java classes and `DialogueViewStateTest` against NeoForge 21.1.176 artifacts (`0` errors, `0` warnings).
- Pure JUnit 5 state-machine tests (`10/10` passed) using deterministic fake clock, stub `DialogueActionPort`, and frozen v1.0.0 contract JSON fixtures (`chinese_dialogue_roundtrip.json`, `stale_session.json`).
- Static verification that zero public chat APIs are called and all prompt assets are valid UTF-8 within context budget.

### Simulated / Unverified (Requires Real Gradle Build + Windows/GUI Client)
- Full `./gradlew test build` (deferred to Lead's serialized Stage 2 Gradle build).
- Live rendering, mouse/keyboard interaction, Windows IME composition, and GUI scaling inside an actual Minecraft 1.21.1 NeoForge client window (headless Linux worker has no live Minecraft client window).

---

## 6. Real-Client Manual UI Verification Checklist (Windows 11 / NeoForge 1.21.1)

Run this checklist once Lead builds the JAR and launches an isolated dev client:

1. **Keybinds & NPC Right-Click**:
   - Press `K` in-world -> `AriaDialogueScreen` opens with `EditBox` immediately focused; world does **not** pause (entities/clouds keep moving).
   - Rebind `key.aria.open_dialogue` and `key.aria.summon_or_call` in Options → Controls (`Aria 同伴` category) and verify new bindings trigger properly.
   - Right-click Aria NPC -> opens `AriaDialogueScreen` cleanly without duplicating screens.
   - Verify typing `k` or `j` inside `EditBox`, vanilla chat, or a sign does **not** re-trigger Aria keybinds (`KeyConflictContext.IN_GAME`).
2. **Chinese Unicode & Windows IME Input**:
   - Switch to Windows Microsoft Pinyin (and optionally Rime/Sogou) IME.
   - Type `我们接下来干嘛？` with candidate selection via Space/Enter/number keys.
   - **Critical IME check**: Confirm pressing Enter to commit an active IME composition does **not** prematurely send half-composed pinyin before the Hanzi lands in `EditBox`; pressing Enter again on committed text sends the message cleanly.
   - Verify CJK glyphs, full-width punctuation (`，。！？`), and mixed item IDs (`minecraft:iron_ingot`) render cleanly with Minecraft's Unicode font and wrap without clipping past the right border or scrollbar.
3. **Keyboard Focus, Scrolling & Esc Close**:
   - Click `跟我来`, `在这里等我`, `先别主动说话`, and `取消` -> verify focus returns to `EditBox` so typing continues seamlessly.
   - Generate >10 messages -> verify mouse wheel and `PageUp`/`PageDown` scroll smoothly inside the scissored box, scrollbar thumb tracks position, and new replies auto-scroll only when anchored near the bottom.
   - Press `Esc` -> screen closes immediately without freezing gameplay; reopen with `K` and confirm unsent draft text is still present in `EditBox`.
4. **Offline Outage, Cancellation & Mode Badge**:
   - Stop the Python backend while in-game -> badge switches to `离线`, amber offline banner appears, typing a message and clicking `发送` preserves the draft text, while `跟我来` / `在这里等我` / `先别主动说话` still work immediately.
   - Restart backend -> badge transitions to `云端推理` or `离线演示`; preserved draft sends cleanly.
   - During a slow response -> pending animation shows `Aria 正在翻笔记想一想… ·/··/···`, `取消` button activates, clicking `取消` immediately clears pending and discards any late reply.
5. **GUI Scale & Resolution Matrix**:
   - Test at GUI Scale `1`, `2`, `3`, `4`, and `Auto` on `1280×720` and `1920×1080` (plus a narrow resized window ~`854×480`): confirm header title never collides with the mode badge pill, quick control labels (`跟我来`, `在这里等我`, `先别主动说话`) remain legible without clipping, and bottom input + `发送`/`取消`/`关闭` buttons stay inside panel bounds.
6. **Private Chat & Overhead Bubble Verification**:
   - Send several private messages and check Minecraft's HUD chat box (press `T`): confirm **zero** private Aria messages leaked into public chat.
   - Confirm short overhead bubble appears above Aria (via MC renderer polling `UxClientHooks.getOverheadBubbleState()`), stays `<= 48` chars on a single line, and disappears after TTL or world exit.
