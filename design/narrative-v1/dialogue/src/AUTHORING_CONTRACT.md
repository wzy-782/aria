# Dialogue Bank Source Authoring Contract (owner: @dialogue-designer)

Source files are plain Python data modules. `build_dialogue_bank.py` (owned by @dialogue-designer) turns them into schema-valid
`dialogue_event.schema.json` collections (`aria_lines.json`, `ember_lines.json`, `lyra_lines.json`, `multi_turn_scenes.json`).
Never hand-write JSON in `design/narrative-v1/dialogue/` — every `*.json` there is validated as a dialogue collection.

## File

`design/narrative-v1/dialogue/src/<companion>_src.py` (UTF-8), containing exactly one list:

```python
# -*- coding: utf-8 -*-
LINES = [
    dict(k="greeting_rain_camp", ctx="greeting", emo="quiet_companionable", intent="camp_routine",
         line="棚檐不漏雨，炒南瓜籽放桌角了。", when=["rain"]),
    dict(k="silence_hearth_watch", ctx="silence", emo="quiet_companionable", intent="quiet_presence",
         silence="不开口，只把炭火拨匀，往玩家那边推了推装南瓜籽的锡盒。"),
]
```

### Required keys
| key | meaning |
|---|---|
| `k` | id suffix, `^[a-z0-9_]+$`, ≤ 50 chars, unique in the file. Final id = `dlg.<companion>.<k>` |
| `ctx` | one of the context buckets below |
| `emo` | `calm, warm, curious, dry_amused, teasing, focused, cautious, stubborn, uneasy, frustrated, hurt, apologetic, awed, alarmed, grieving, relieved, tender, guarded, quiet_companionable, honestly_uncertain` |
| `intent` | `inform_fact, admit_uncertainty, gentle_disagreement, revise_plan, warm_banter, quiet_presence, quest_beat, lore_discussion, boundary_expression, apology_or_repair, affection_or_romance, friendship_affirmation, combat_callout, rescue_urgency, grief_or_memorial, camp_routine, player_interaction_reply` |
| `line` | exact Simplified Chinese line (omit when `silence` is given) |
| `silence` | Chinese stage direction for a wordless beat (2–120 chars). Use instead of `line`. |

### Optional keys
| key | meaning |
|---|---|
| `bubble` | ≤ 48 chars, single line overhead text. Required for `combat_callout` and `rescue` lines longer than 48 chars. |
| `stage` | gate on relationship stage: `stranger, acquaintance, field_partner, trusted_confidant, lifelong_friend, mutual_interest, committed_partner, estranged, reconciled` |
| `romance_state` | for `romance_private` only: `mutual_interest, committed_romance, reconciled_romance` (also `refused_enduring_friendship`, `disabled_by_player`, `separated`, `awkward_reunion` for boundary/aftermath lines) |
| `quest` | an EXISTING quest/prologue/party/romance/memorial id (see list in brief). Leave out if unsure. |
| `after_flag` | an existing flag the line requires, e.g. `flag.aria.corin_truth_faced`, `flag.ember.ch04_resolved`, `flag.save.local_anomaly_verified` |
| `when` | list of tags: `rain, thunder, snow, clear, dawn, day, dusk, night, midnight, nether, end` |
| `about` | `char.aria` / `char.ember` / `char.lyra` — the other companion a `pair_banter` or `grief` line is about |
| `scope` | `"private"` to force `pair_private` (romance_private and boundary are private by default) |
| `props` | list of registered prop ids the line physically uses |

## Context buckets and per-companion minimums (total ≥ 160 per companion)

| ctx | min | what it is |
|---|---|---|
| `greeting` | 8 | meeting/return/morning lines; vary across stages (use `stage`) |
| `camp_idle` | 10 | camp chores, food, own hobbies, things she does while player is busy |
| `travel_ambient` | 12 | walking, biomes, weather, caves, water, heights, night; no quest pushing |
| `humor` | 10 | jokes in her own humor style; land on a concrete detail |
| `awkward_pause` | 6 | fumbled moment, wrong guess, half-said thing, interrupted sentence |
| `apology` | 7 | honest apology: names the specific mistake + the concrete fix; no grovelling |
| `combat_callout` | 10 | short urgent barks (≤ 48 chars ideal), mob/hazard aware, no banter |
| `rescue` | 8 | downed teammate/player, being rescued, after rescue; urgent, clear, no guilt |
| `uncertainty` | 10 | unverified item / unknown mod machine / recipe not available in this world; never invent mechanics |
| `verified_fact` | 6 | answering a technical question with a fact verified in THIS save (`after_flag: flag.save.local_anomaly_verified` where relevant) or vanilla-safe common knowledge |
| `disagreement` | 8 | she disagrees with a plan, gives reason + leaves the decision with the player |
| `revise_plan` | 6 | she changes her plan after player input/evidence, without sulking |
| `player_refusal_grace` | 8 | player refuses travel/quest, wants to build, goes AFK, leaves mid-talk: zero guilt, graceful |
| `boundary` | 5 | her own line she won't cross / pace / privacy; calm, non-punitive |
| `friendship` | 8 | affection without clichés; friendship-complete warmth |
| `romance_private` | 5 | adult opt-in, `pair_private`, restrained, consent-aware (set `romance_state`) |
| `silence` | 8 | `silence=` beats: deliberate wordless responses where speaking would be wrong |
| `grief` | 5 | she (alive) grieves a permanently dead companion (`about`) or the player declines a ritual; never guilt |
| `lore` | 5 | public canon / disputed accounts only, framed honestly as rumor where disputed |
| `pair_banter` | 6 | about/with the other two companions (`about`), public facts only |
| `player_build` | 6 | reacting to the player's build/farm/machine; specific, not generic praise |
| `interaction_reply` | 6 | reply to a deliberate player action (gift, showing an item, invite to sit, wave, hand-warmer) |
| `memory_callback` | 5 | refers ONLY to events that happened in this save (always set `after_flag` or `quest`) |
| `slice` | 4–5 | mandatory keys: `slice_first_contact`, `slice_recruit_accept`, `slice_relic_unverified`, `slice_rescue_callout` (+ Aria: `slice_memory_callback`) |

## Hard writing rules
1. Natural Simplified Chinese, spoken register, usually 1–3 short sentences (≤ 70 chars typical, hard max 200).
2. No stage directions inside `line` (no `*叹气*`, no `（笑）`). Physical business goes into `silence`.
3. Player is `你`. Never `您`, never gendered address (兄弟/姐妹/小哥哥/小姐姐/他/她 for the player), never assume name/backstory.
4. Never invent shared history. Background lore is not "we did this together". In-save callbacks need `after_flag`/`quest`.
5. No `author_only` spoilers (Corin's falsified map, Ember's hometown conduit truth, Lyra = 13th observer, atlas failsafe, rift cause, sealer purge) unless gated with the matching reveal flag.
6. No guilt, no pushing the main quest, no "are you still there?", no begging. Refusal = graceful exit.
7. Uncertainty is honest and specific: what is unknown, what single cheap test would verify it. Never fake a recipe.
8. Banned assistant phrases (any companion): 很高兴为您服务 / 好的，我明白了 / 还有什么可以帮您 / 作为一个AI / 希望这对你有帮助 / 请随时告诉我 / 这是一个很好的问题 / 当然可以！ / 没问题！我来帮你 / 我理解你的感受 / 让我们一起加油 / 总而言之.
9. Every line must be distinct in wording AND situation. No parameter swaps (same sentence with a different mob/item name). No catchphrase more than 3× per companion.
10. Combat/rescue lines are short, imperative, specific; no jokes mid-danger.
