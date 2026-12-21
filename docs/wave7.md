# Wave 7 — Autonomous Modpack Research Agent Core

- **Base**: `ab74009` (`w6/integration`, post `v0.1.0-wave6-pre.1` / `5d6ac14`)
- **Branch**: `w7/integration` (local only; no release or push without explicit approval)
- **Target**: Minecraft Java 1.21.1 / NeoForge 21.1.268 / JDK 21, single pure-Java JAR

## 1. Goal

Replace Wave 6's fragile regex-gated, JSON-in-prose lookup path with a genuine, bounded, read-only
research agent loop connected to the live modded Minecraft instance. Aria, Ember, and Lyra share
identical investigation tools and intelligence; persona shapes tone, rhythm, and preferences without
restricting knowledge or forcing fluff onto short factual answers.

## 2. Scope & Acceptance Criteria

1. **Native tool-calling agent loop**: Send OpenAI-compatible `tools` / `tool_choice: "auto"` and
   replay ordered `assistant(tool_calls)` -> `tool(tool_call_id, content)` messages across rounds,
   with a single HTTP 400 compatibility fallback to explicit JSON `tool_requests` when an endpoint
   rejects native tools. Reserve the final round for synthesis (`finalRound = true`). Never end a
   turn on a dangling promise to check later (`"我查一下"` / `"I'll check"`) or silently drop
   `tool_calls` while returning a pending-lookup sentence.
2. **No brittle regex hijacking**: Remove false planning hijacks (such as bare `"which one"` on
   comparison questions), fix false crafting-recipe and `"it"` held-item bindings, and keep
   `main_hand_item` ownership plus `main_hand_changed_from` so swapping items between turns never
   looks like a misread.
3. **General knowledge + live pack truth**: Allow the model to combine verified live-pack evidence
   with general Minecraft/mod knowledge (with honest caveats when unverified locally). Live local
   recipes and state always win (`LOCAL_RUNTIME_WINS`). Remove refusal-training boilerplate.
4. **Full modpack & world awareness (23 reviewed read-only tools: 20 local, 3 external)**:
   - Full paginated modpack overview and search (300+ mods, content-ranked, safe fixed-file
     modpack identity from `config/bcc-common.toml`, `modrinth.index.json`, or `manifest.json`).
   - Registered dimensions (`DimensionType` traits; registered != unlocked) and registered entities
     (bilingual search, category, default attributes).
   - Bilingual item search and rich runtime `inspect_item` mechanics (tool tier, mining speed and
     harvestability probes, repair items, armor and `AnimalArmorItem` body type, equip slot, food,
     attributes, potions, tooltips, tags, ownership).
   - Searchable and paginated local public guides: fix prose false-positive bans, support real
     Patchouli metadata/macros/nested categories/common page types and module `flag` annotations
     while keeping structural `advancement` and `secret: true` gates closed, support Markdown
     guides, and index public `lang` tooltip/ponder/JEI/EMI/info descriptions.
   - Owning-mod public datapack JSON search/read (`data/<mod>/**/*.json`, excluding hidden
     advancements, chest loot, `aria`, `..`, saves, and configs).
   - Read-only, non-executing ASM bytecode behavior summary (`inspect_mod_behavior`) scoped strictly
     to the owning installed mod JAR (excluding `aria`, JDK, and unrelated classes).
   - Read-only `get_planning_snapshot` and compact carried-inventory summary (`query='summary'`).
   - Unchopped tool output via `PlanningToolResult.content` (up to 8,000 chars) and raised
     `PlanningLoopConfig` defaults (6 rounds, 16 tool calls, 4 external retrievals, 64 KiB context).
5. **External retrieval quality & attribution**: Extract GitHub Wiki `id="wiki-body"`, fill
   multi-paragraph/table excerpts up to `ExternalDocumentEvidence.MAX_EXCERPT_CHARS` (2,400),
   reject title-only/stub excerpts and generic `MOD`-level README matches on specific queries,
   surface `versionMismatchPossible` clearly, and preserve all `docs/integrations.md` §8.3
   denylists, `robots.txt`, SSRF/DNS-pinning, and privacy guards.
6. **Reasoning & output budget**: Raise `CloudProviderConfig` defaults to `8,192` output tokens and
   `90,000` ms timeout (keeping the 5-component record and not overwriting existing
   `aria-cloud.json`). Scale `reasoning_effort` from `medium` to `low` when
   `maxOutputTokens <= 2048`, shrink the planning output schema, and perform at most one bounded
   recovery call on `finish_reason=length` empty/truncated output.
7. **Opt-in diagnostic turn trace**: Default-OFF, session-scoped, bounded, secret-redacted
   `TurnTraceRecorder` controlled via `/aria trace [status|on|off|export|clear]` and
   `-Daria.trace=true`. Writes to `.aria_runtime/exports/` only on explicit `export`.
8. **UX & Chinese IME**: Show live `onTurnStatus` progress in the dialogue pending banner; add
   `16384` token and `120s` timeout steps in Settings; audit `AriaDialogueScreen` focus/key
   ordering against vanilla `ChatScreen` and document the Windows exclusive-fullscreen LWJGL IME
   limitation honestly.

## 3. Non-Goals & Preserved Boundaries

- No changes to 3D models, textures, animations, legacy model fallback, `VISUAL_ARMOR_SUPPRESSED`,
  6-slot equipment, follow/stay single toggle, save schema, or narrative canon.
- No arbitrary shell, filesystem, URL, or Minecraft command execution; no paid API calls; no
  third-party mod/guide assets bundled into the repository or JAR; no hardcoded per-mod answers.
- `FOLLOW`/`STAY` remain gated on explicit player intent and blocked whenever external docs or
  untrusted local guide/datapack/bytecode content entered the turn.

## 4. Work Packages (Stage 0–3)

| Track | Scope | Status |
|---|---|---|
| Lead (Stage 0) | `protocol/*`, `PlanningToolRegistry`, `docs/wave7.md`, `STATUS.md` | Done (`86fb1a9`) |
| MC | `game/*` (except `McRegistrationHooks`), `bridge/*` | Done (`3985fb4`, merged `0b99fe7`) |
| TOOLS | `tools/*`, `client/LocalGuideReloadListener.java` | Done (`9a8e493`, merged `820588b`) |
| EXTERNAL | `external/*` | Done (`56a859c`, merged `bd329aa`) |
| PLAN | `planning/*` (except `PlanningToolRegistry`), `memory/*` | Done (`830c81d`, merged `1fa326d`) |
| BE | `providers/*`, `runtime/*` | Done (`f419c65`, merged `62ee4e0`) |
| UX | `client/dialogue/*` | Done (`294fdd2`, merged `11528b2`) |
| Lead (Stage 2–3) | `McRegistrationHooks`, lang parity (`161/161`), typed arg replay, QA/GameTest, 3-slice review & fixes, clean-archive gate | Done (`66bf372`, `9015eae`, fixes `ff2c20f`/`1ab65ec`/`4ce15b5` merged `a5eb1cd`, `45d8ed9`) |

## 5. Verification Evidence (Verified Code Commit `45d8ed9a1ab5c37306f8d5cf27340c194bfa3593`)

All automated checks ran from a clean `git archive 45d8ed9` on headless Linux with JDK 21 and all 7
opt-in / API-key environment variables unset (zero paid API calls, zero live LLM or external-wiki
requests). Note: NeoFormRuntime's `:downloadAssets` still logged fetching Mojang asset index
`17.json` despite `--offline`.

- **JUnit 5 + build** (`./gradlew verifyJavaToolchain test build --rerun-tasks --offline --no-build-cache --no-daemon --max-workers=5`):
  `145` suites, `1,414` total — **`1,411` passed**, `0` failed, `0` errors, `3` opt-in skipped
  (`strictContinuityAcceptanceGateIfOptedIn`, `exportLiveModelDPlanningRunIfOptedIn`,
  `liveAcceptanceSuite4aThrough4f`). Deprecated-API `Note:` messages emitted; no `warning:` lines.
- **Strict W3 continuity gate** (`ARIA_W3_CONTINUITY_STRICT=true`): **`36/36` passed**
  (`W3ContinuityAcceptanceTest` `8/8`, `W3ContinuityScorerTest` `28/28`), **`13/13`** unique
  scenarios `PASS` (`w3c-01`–`w3c-13`).
- **Headless NeoForge `1.21.1` (`21.1.268`) GameTestServer** (`15/15` SHA-256-verified fixture JARs,
  `22` loaded mods, 2 consecutive cold-world runs):
  - Run 1: **`87/87` passed** in `22.36 s` (only expected first-boot missing `server.properties`
    `ERROR`, 2 `union:` `WARN`s, and 1 intentional `ar.me.shared` `WARN`).
  - Run 2: **`87/87` passed** in `21.99 s` (`0` `ERROR`s, 2 `union:` `WARN`s, 1 intentional
    `ar.me.shared` `WARN`).
  - New `Wave7ModpackAgentGameTests`: `w7_01` (`mods=22`, `content=8`, `dims=3`, `entities=142`),
    `w7_02` (`fdTags=39`, `create:wrench` ASM `1,524` chars, `farmersdelight:iron_knife` ASM `2,073`
    chars, `farmersdelight:stove` resolved to `StoveBlock`, and `artifacts` `abandoned_mineshaft`
    blocked under both `loot_table/` and `loot_modifiers/`), and `w7_03` (live native `tool_calls`
    1:1 replay, `onTurnStatus` `正在查看模组列表…` / `正在整理回答…`, and `/aria trace` round-trip
    with secret redaction).
- **Standalone validators**: `validate_letters.py --json` `PASS` (`17` merged: `11` base + `6`
  additions, `0` errors, `1` warning for absent `input/`); `d-planning` `run_validation.sh --strict-stage2`
  `19` tests `OK` (`ALL VALIDATION CHECKS PASSED`); `d-acceptance` `self-check`
  `overall_passed=True` (`failures=0`); `h-benchmark` `run_bench.sh --self-test` `7/7` passed;
  `bash -n scripts/run_tests.sh` passed.
- **JAR audit** (`mod/build/libs/aria-neoforge-1.21.1-0.1.0.jar`): `3,083,068` bytes, `789` zip
  entries, **`748` Java 21 classes** (`major=65`), **`14` non-class resources**, `3/3` embedded
  Blockbench atlases and `48` pose reports verified, zero `gametest`/third-party/secret/personal-path
  entries or common-side client leaks. SHA-256:
  `8191e3e67b846560d6ae879891a9c6703e487d6dc35cf1318e0afe9b579984fc`.
- **Disposable real-asset probe** (temporary copy of `45d8ed9`, deleted immediately; details and
  licenses in [docs/integrations.md](integrations.md) §11): `1,096` articles indexed in `1,579 ms`
  across Apotheosis (`334`), Create (`475`), Farmer's Delight (`69`), Artifacts (`40`, including
  `artifacts:umbrella` -> `雨伞`), Mekanism (`88`), and pinned Alex's Mobs `1.22.9` samples (`90`,
  matching `pupfish_locator`, `ghostly_pickaxe`/`underminer`, and bilingual `crow`); `5/5` pinned
  Dragon Mounts Remastered breed JSONs read verbatim (`redacted=false`).
- **Independent review & fixes**: Three read-only `ponytail-review` passes (`be_security`, `mc_ux`,
  `tools_ext_plan`) flagged 28 must-fix items plus high-value should-fix items (including
  off-thread modded `appendHoverText`, `Ingredient.itemStacks` race and empty-tag `barrier`
  placeholder, nested `loot_table/`/`loot_modifiers/` chest exclusions, `SecureJar` directory
  symlinks, `BlockItem` -> `Block` ASM resolution, `512 KiB` streamed JSON manifests, `20,000`-entry
  walk cap + `Page.scanTruncated`, Patchouli expansion/duplicate-key/frontmatter gates, split-tag
  injection filtering, two-pass real-guide-first indexing and lazy `Match` slicing, newline-preserving
  external table sanitization, reload freshness, coordinate scrubbing in `get_planning_snapshot`,
  `"which one first"` routing, dangling-promise FP/FN, untrusted fallback filtering, parent-symlink
  and non-`sk-` key trace redaction, two-parameter HTTP `400` caching, `finalRound` dropped
  `tool_calls` fallback, no consecutive `user` messages, and newest-first `Ctrl+Shift+C` copy). All
  28 must-fix items and the targeted should-fix items were fixed and covered by regression tests;
  `a5eb1cd` caught `loot_modifiers/inject/chests/abandoned_mineshaft.json` in `w7_02` (`86/87`),
  resolved in `45d8ed9` (`87/87` × 2).

### 5.1 `pre.2` Follow-Up — Adaptive `/v1/responses` Hotfix (Verified Code Commit `49cd8e63f4d6c43b1b70e7bee8b8eb8f4e5fa5f5`)

During live `v0.1.0-wave7-pre.1` playtesting, `gpt-6-luna` returned HTTP `400` on
`POST /v1/chat/completions` when combining function `tools` with `reasoning_effort` (omitting
`reasoning_effort` on retry still defaulted to a non-`none` effort). Commits `02e72df` and
`49cd8e6` (6 files under `mod/src/{main,test}/java/com/aria/companion/providers/`, `+2,147 / -68`;
zero `protocol/`, golden, 3D model, texture, UI, or save-schema changes; zero hardcoded model
names) add adaptive stateless `POST {baseUrl}/responses` switching (`store: false`,
`include: ["reasoning.encrypted_content"]`, `strict: false`, verbatim atomic replay via
`OpenAiResponsesCodec`) for OpenAI-native endpoints and `reasoning_effort: "none"` (then
`useNativeTools = false`) fallback for compatible proxies or `/responses` `400`/`404`/`405`
downgrades, keeping the at-most-1-retry-per-call cap. See [docs/integrations.md](integrations.md)
§11 for the full protocol and upstream `openai/openai-python` `f8be693b` schema notes.

An independent read-only `ponytail-review` on `02e72df` (18 items: 8 must-fix, 7 should-fix, 3
nice-to-have) was addressed in `49cd8e6`: salted cache keys reusing
`SessionCredentialStore.computeSaltedDigest`, cache clearing with a generation guard on
`shutdown()` / `clearConfiguration()` (also clearing `capabilityCache`) / credential-mutating
`saveConfiguration()`, `call_id` hygiene and `putIfAbsent`, retry-cache convergence across
two-parameter and `reasoning_effort` `400`s, no `/responses` lockout or retry on prompt/context
`400`s (`context_length_exceeded`, `invalid_prompt`, `content_policy_violation`) or
`max_output_tokens` range errors, cached `/responses` `404`/`405` downgrade without retry,
empty-name stubs for truncated/`incomplete`/`in_progress` `function_call` items, `PROVIDER_ERROR`
for `cancelled`/`in_progress`/`queued`, `commentary` vs `final_answer` separation, 3-tier byte-cap
trimming (dropping cached verbatim `encrypted_content` before shrinking outputs or dropping whole
rounds, plus stripping `tools`/`tool_choice` when all rounds drop under `tool_choice: "none"`),
`256`-byte `/responses` envelope headroom, omitting `include` when `reasoning_effort` is empty, and
tightening `suggestsResponses` to `v1/responses`. A speculative tool-free Responses-only branch was
removed: `testConnectionAsync` and `generateAmbientReaction` remain tool-free on
`/chat/completions`, so strictly Responses-only models that reject even tool-free
`/chat/completions` are deferred.

Verified from a clean `git archive 49cd8e6` (JDK 21, all 7 opt-in/API-key env vars unset, zero paid
calls; `:downloadAssets` still logged fetching `17.json` despite `--offline`):

- **JUnit 5 + build**: `146` suites, `1,428` total — **`1,425` passed**, `0` failed, `0` errors, `3`
  opt-in skipped (including `OpenAiResponsesAdaptationTest` `14/14`). No `warning:` lines.
- **Strict W3 continuity gate**: **`36/36` passed** (`13/13` unique scenarios `PASS`).
- **Headless NeoForge `1.21.1` (`21.1.268`) GameTestServer** (`15/15` SHA-256-verified fixture JARs,
  `22` loaded mods, 2 cold-world runs): **`87/87`** in `22.43 s` (only expected first-boot missing
  `server.properties` `ERROR`, 2 `union:` `WARN`s, 1 intentional `ar.me.shared` `WARN`) and
  **`87/87`** in `21.81 s` (`0` `ERROR`s, 2 `union:` `WARN`s, 1 intentional `ar.me.shared` `WARN`).
- **JAR audit**: `3,103,109` bytes, `793` zip entries, **`752` Java 21 classes** (`major=65`),
  **`14` non-class resources**, `3/3` embedded Blockbench atlases, `48` pose reports, SHA-256
  `7be8eeaf3c3cae26cc1416972561755c293d300c793da90ff31a1ccecae7d08c`.
- **Not re-run / unverified**: The 4 standalone Python/bash validators and the disposable real-asset
  probe were not re-run (their inputs were untouched since `45d8ed9`). Live OpenAI `/v1/responses`
  calls with `gpt-6-luna` remain unverified offline.

### Chinese IME Audit Findings

- **Fixed**: `AriaDialogueScreen.keyPressed` now dispatches `Ctrl+Shift+C` (`Cmd+Shift+C` on macOS)
  first, then gives the focused `EditBox` (on `ESC`) and `super.keyPressed` first chance before
  handling `ENTER`, `PAGEUP`, and `PAGEDOWN`, so IME mixins can consume composition keys.
- **Verified clean against NeoForge `21.1.268` `ChatScreen`**: `init()` does not toggle focus
  `false -> true`, `setDraftInput` does not trigger `notifyChanged()`, `tick()` does not reset focus
  or text, and there are no `grabMouse`/`glfwSetInputMode` calls.
- **Platform limitation (unverified on headless Linux)**: On Windows, **exclusive fullscreen
  (`F11`)** hides the native OS IME candidate window over LWJGL 3 OpenGL, identical to vanilla
  `ChatScreen`. Players should use windowed or borderless fullscreen, or install a client-side IME
  mod such as IngameIME or IMBlocker.

### Known Caveats & Deferred Items

- **Existing config**: `config/aria-cloud.json` is not overwritten; upgrading players should raise
  output tokens to `8192` and timeout to `90` seconds in Settings.
- **Prompt budget**: Ordinary system prompt UTF-8 sizes remain under the `11,000 B` cap (Aria
  `10,232` / `10,784` with pending observation, Ember `10,323` / `10,875`, Lyra `10,356` / `10,908`,
  `92 B` headroom).
- **Inspection & trace limits**: Event-injected `ItemAttributeModifierEvent` modifiers and modded
  `appendHoverText` are intentionally skipped off-thread (modded tooltips come from
  `DataComponents.LORE` and `LocalGuideIndex` `lang_info`). Overridden `isValidRepairItem` scans
  same-namespace plus `minecraft:` items (marking `repairScanPartial = true` when other namespaces
  are skipped or `24` items are hit). Mixed `(jar, dir)` `SecureJar` secondary paths cannot be
  enumerated under `securejarhandler-3.0.8` JPMS. `TurnTraceRecorder` skips zero-cloud local
  planning fast-path turns and matches custom non-`sk-` keys case-sensitively (parsed tool-argument
  keys are redacted before lowercasing). Live `onTurnStatus` strings are currently Simplified
  Chinese even under `en_us`.
- **Intentionally skipped**: GitHub `src/` crawling (covered locally by `search_mod_data` and
  `inspect_mod_behavior`), legacy `plan_next_step` removal (kept for `Wave6PlayerQuestionsTest`),
  `PlanningToolRegistry` description tweak for `search_entities` (returns `INVALID_ARGUMENTS` on
  blank filters without churning 12 goldens), `rawWikiUrl` cache pre-check, and non-functional
  cross-file dedup/splitting refactors.
- **Unverified**: Live Minecraft `1.21.1` graphical client, Windows/macOS interactive IME, live
  `gpt-6-luna` (or other cloud LLM) reasoning/voice quality and token cost, and live public-web
  retrieval in Better MC 5.
