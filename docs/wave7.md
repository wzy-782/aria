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
| Lead (Stage 0) | `protocol/*`, `PlanningToolRegistry`, `docs/wave7.md`, `STATUS.md` | Frozen |
| MC | `game/*` (except `McRegistrationHooks`), `bridge/*` | Pending |
| TOOLS | `tools/*`, `client/LocalGuideReloadListener.java` | Pending |
| EXTERNAL | `external/*` | Pending |
| PLAN | `planning/*` (except `PlanningToolRegistry`), `memory/*` | Pending |
| BE | `providers/*`, `runtime/*` | Pending |
| UX | `client/dialogue/*` | Pending |
| Lead (Stage 2–3) | `McRegistrationHooks`, lang parity, review, QA/GameTest, clean-archive gate | Pending |

## 5. Verification Evidence

_Pending Stage 3 clean-archive run._
