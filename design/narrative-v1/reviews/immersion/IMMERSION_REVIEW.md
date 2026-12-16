# Wave 5 Independent Immersion Review (`IMMERSION_REVIEW.md`)

- **Reviewer**: `@immersion-reviewer` (Wave 5 — Independent Critique, strictly **READ-ONLY** on production files)
- **Scope Inspected**: Full `narrative-v1` corpus (`design/narrative-v1/`): `CANON.md`, `DECISIONS.md`, `narrative-swarm/Aria-Trio.png`, `world/` (`LORE_BIBLE.md`, `world_lore.json`), `characters/{aria,ember,lyra}/` (`CHARACTER_BIBLE.md`, `SCENES_AND_ARCS.md`, `character_profile.json`, `prompts/{SOUL,LORE,BEHAVIOR}.md`, `personal_chapters.json`, `side_quests.json`), `prologue/`, `quests/world/`, `relationships/`, `romance/`, `mortality/`, `party/`, `survival/`, `interactions/`, `animations/`, `life/`, `dialogue/` (including `src/build_dialogue_bank.py`), `dynamic/`, `audio/`, and `slice/PLAYABLE_SLICE.md`.
- **Honesty & Methodology Disclosure**: Zero human playtesting or live NeoForge 1.21.1 execution occurred. This review is a **disciplined three-persona paper walkthrough** combined with direct visual inspection of `narrative-swarm/Aria-Trio.png` and deterministic structural/predicate auditing across all authored files.

---

## Executive Summary

Overall craft quality across the corpus is genuinely thoughtful where individual authors focused on restraint: `companion_life.json` contains **68/117** silent routines with zero block/storage mutation and zero `muted == false` locks; `survival_behavior.json` protects paused/lagging rescues without LLM latency; `multi_turn_scenes.json` Beats 5–7 read like grounded, non-performative companionship; and `world_lore.json` cleanly isolates `author_only` secrets from `public_canon`.

However, cross-file walkthroughs across the three player personas expose **10 concrete immersion defects** (`4 Critical`, `4 High`, `2 Medium`) that break mute/offline play, enable posthumous or absent-companion telepathy, lock Beat 1 solo contacts, hallucinate outpost architecture on portable returning saves, create impossible `at_camp && party_contains` memory predicates, expose a major NPC name collision (`老巴伦` vs Ember's father), leak 4th-wall Minecraft/modpack jargon and designer rules into spoken lines/prompts, leave `pair_private` gates without co-present party exclusion, and violate `Aria-Trio.png` prop/hand continuity.

| Severity | Count | Defect IDs |
|---|---:|---|
| **Critical** | 4 | `IMM-001`, `IMM-002`, `IMM-003`, `IMM-004` |
| **High** | 4 | `IMM-005`, `IMM-006`, `IMM-007`, `IMM-008` |
| **Medium** | 2 | `IMM-009`, `IMM-010` |
| **Total** | **10** | *(Paired machine ledger in `findings.json`, status: `"open"`)* |

*(Coordination note: `@narrative-qa` #76 already flagged `rom.boundary.no_pressure`'s 75 broken cross-references, and `@coordinator` issued `DEC-008` in #77. This review avoids duplicating that schema-reference ticket and focuses on epistemic, experiential, gating, and visual continuity bugs.)*

---

## Three-Persona Paper Walkthrough Transcript

### Persona 1: Quiet Explorer
*Profile: Plays silently, ignores main quest hooks indefinitely, takes long AFK/pause breaks, plays with `muted: true`, refuses risky travel, and declines memorial rituals.*

1. **Opening & Prologue Avoidance (`pro.node.invitation` -> `pro.node.crystal_contact` -> `pro.node.direct_selection` / `pro.ending.skipped_direct`)**
   - *Walkthrough*: Player inspects the wax letter and immediately chooses `observe_quietly_before_acting` or `walk_away_to_direct_select` -> `pro.ending.skipped_direct`, or chooses `sit_quietly_with_aria` in `pro.ending.first_evening_aria`.
   - *Result*: **[KEEP]** Pacing and tone here are exemplary. `observe_quietly_before_acting` (`offline_reply_zh: null`) and `pro.ending.first_evening_*` silent tea/meal/stargazing options cleanly allow non-verbal participation with zero lecturing or guilt.
   - *Failure*: If Aria/Ember/Lyra is approached at Beat 1 via the individual dialogue bank (`dlg.{aria,ember,lyra}.slice_first_contact`), all three lines require `party_contains(char.<c>) == true`, which is impossible before recruitment (`IMM-004`).

2. **Muted Play (`muted: true`) Across Camp, Refusals, Q&A & Grief (`dialogue/{aria,ember,lyra}_lines.json`, `life/companion_life.json`, `dynamic/memory_callbacks.json`)**
   - *Walkthrough*: Player enables mute mode (`muted: true`) so they can build peacefully with clean single-line subtitles (`<=48` chars per `DIALOGUE_BANK_GUIDE.md:289`). Player hands Aria an unfamiliar item (`dlg.aria.unc_strange_gears`), refuses a quest (`dlg.aria.refusal_*`), expresses a boundary (`dlg.aria.bnd_*`), or returns to camp after losing Ember (`dlg.aria.grief_*`, `dyn.mem.quiet_camp_zero_cloud_recall`).
   - *Result*: **[KEEP]** `companion_life.json` (`0` `muted == false` gates) and `multi_turn_scenes.json` (`0` `muted == false` gates) respect muted mode cleanly—actions play silently or degrade to short visual subtitles.
   - *Failure*: **[FIX — `IMM-001`]** `dialogue/src/build_dialogue_bank.py:393-394` injects `{"op": "muted", "expected": false}` on **every** `live_speech` record (`448/536`: 149 Aria, 148 Ember, 151 Lyra). As a result, a muted player is locked out of `uncertainty` Q&A (`unc_*`), `verified_fact` (`fact_*`), `apology_*`, `refusal_*`, `bnd_*`, `grief_*`, `mem_*`, `slice_recruit_accept`, `slice_relic_unverified`, and `slice_memory_callback`. Likewise, `dyn.mem.quiet_camp_zero_cloud_recall` requires `muted == false` despite being cited in `PLAYABLE_SLICE.md` Beat 7 (`IMM-003`).

3. **Hours of Side Building, AFK & Refusing Travel (`life.afk.*`, `inter.leave.*`, `inter.refusal.travel_disagreement_refuse`, `dlg.multi.slice_travel_refusal_revised_plan`)**
   - *Walkthrough*: Player stands still 5–15 minutes (`life.afk.breathing_room_zero_cloud`, `life.afk.very_long_own_chores`), opens chests (`life.home.aria_chest_turn_away`), hits `Esc` mid-conversation (`inter.leave.graceful_mid_chat_pause`), or shuts down Aria's travel proposal (`dlg.multi.slice_travel_refusal_revised_plan`).
   - *Result*: **[KEEP]** Zero nagging, zero relationship decay (`rel.rule.afk_break_non_punitive`), zero `"去哪了"` guilt lines. Turn 1–9 of `dlg.multi.slice_travel_refusal_revised_plan` handles the player's `"这几天我只想把房子修完"` with rare maturity (`"路一直在那儿，晚几天它也不会自己跑掉"`).
   - *Failure*: **[FIX — `IMM-002` / `IMM-003`]**
     - `build_dialogue_bank.py:348` skips `party_contains` on `greeting`, `camp_idle`, `silence`, `grief`, `romance_private`, and `boundary` (`130` records total) without substituting a recruited/camp-present check—allowing an **unrecruited** or `correspondence_only` companion to qualify for `camp_*` / `greeting_*` / `bnd_*` lines.
     - `dyn.mem.travel_refusal_plan_revised` requires `party_contains(char.aria, true)`, whereas `dyn.mem.quiet_camp_zero_cloud_recall` on the exact same quiet camp evening requires `companion_state_is(char.aria, "at_camp")` (`benched`), making it unreachable for a 1-companion follower (`IMM-003`).

4. **Declining Grief Rituals & Post-Loss Camp Nights (`mort.memorial.*`, `dlg.*.grief_*`, `dyn.mem.grief_ritual_declined_respected`)**
   - *Walkthrough*: Ember falls permanently (`permanently_dead`) while Aria is waiting back at camp (not present at the cave battle). Player declines the cairn ritual (`flag.mort.ember.ritual_opted_out: true`), OR actually *accepts* the cairn ritual (`ritual_opted_out: false`), then returns to camp.
   - *Result*: **[KEEP]** `mort.memorial.*` and `dlg.multi.silence_after_companion_loss` properly check witness flags (`flag.mort.ember.witnessed_by_aria`) and keep zero dead-speaker fabrication.
   - *Failure*: **[FIX — `IMM-002` / `IMM-003`]**
     - All **15** `dlg.{aria,ember,lyra}.grief_*` solo lines check only `alive(speaker) && companion_state_is(dead, permanently_dead)`—with **no** `witnessed_by_<speaker>`, **no** `flag.disclosure.*`, and **no** `flag.dyn.pref.grief_callbacks_opted_out == false`. An un-informed companion left at camp telepathically remarks `"今天的炖肉我多盛了一碗"` or `"艾姆柏的灯我擦过了"`.
     - All **3** ritual-declined comfort lines (`dlg.aria.grief_ritual_declined`, `dlg.ember.grief_ritual_declined`, `dlg.lyra.grief_ritual_declined_ok`) lack `flag.mort.<dead>.ritual_opted_out == true`, so companions thank/comfort the player for skipping the cairn even when the player attended it!
     - `dyn.mem.grief_ritual_declined_respected` listens for `event.save.player_opted_out_memorial` while `mortality_system.json` writes `flag.mort.<c>.ritual_opted_out`.
     - `dyn.mem.lantern_memorial_anniversary` and `dyn.mem.empty_seat_at_fire` are tagged `offline_authored_only` yet set `fallback_line_zh: null`, leaving offline anniversary callbacks blank.

---

### Persona 2: Returning Player
*Profile: Loads an existing pre-Aria modpack world, deploys the portable beacon instead of an outpost, brings unfamiliar modded items, tests honest uncertainty, runs zero-cloud offline mode, swaps partners mid-quest, and hits the interrupted Adventure rescue.*

1. **Old-Save Entry via Portable Beacon (`pro.node.portable_camp_fallback` -> `pro.node.crystal_contact` -> `pro.puzzle.*`)**
   - *Walkthrough*: Player loads an established base with no outpost structure and selects `pro.node.portable_camp_fallback`, whose line `dlg.pro.portable_camp_setup` reassures them: `"你并未改动脚下一砖一瓦，却已经接上了折光台的观测回波"`. Then player transitions to `pro.node.crystal_contact` and Beat 1 (`dlg.multi.slice_first_contact_crystal`).
   - *Failure*: **[FIX — `IMM-004`]** The moment `pro.node.crystal_contact` opens, all three companions hallucinate a physical observation outpost around the player's home camp: Aria checks `"南侧退路与松动地砖，校准北侧测绘标杆"`, Ember complains `"光听西边中继器那两拍一卡的响动"`, Lyra describes `"东侧晶柱底座十三槽"`, and `dlg.multi.slice_first_contact_crystal` cites `"哨站那台转盘"` and `"只读过这座哨站的旧记录"`. Even `pro.puzzle.*` never branches on `flag.pro.portable_fallback_used == true`. Recommended **[FIX]**: branch `pro.node.crystal_contact` & `dlg.multi.slice_first_contact_crystal` for `portable_fallback_used` so companions calibrate the portable 3x3 tripod/hand-relay/charcoal ring instead of imaginary ruins.

2. **Unfamiliar Modpack Item & Recipe Verification (`inter.show.unexpected_relic_check`, `inter.show.verify_unknown_mod_recipe`, `dlg.*.unc_*`, `dlg.*.slice_relic_unverified`, `dyn.tpl.unavailable_recipe_honesty`)**
   - *Walkthrough*: Player holds out an unfamiliar modded machine/relic and asks for crafting/behavior guidance.
   - *Result*: **[KEEP]** The core design principle ("only claim verified local facts; mark unknown items unverified; never alter travel recommendations based on guesses") is honored across Beat 4 (`dlg.multi.slice_relic_verification` T2–T7 is standout dialogue).
   - *Failure*: **[CUT / REWRITE — `IMM-006`]** The illusion shatters on **4th-wall gaming jargon**:
     - `dlg.ember.tech_unknown_mod_honest`: `"咱们这个存档里也没测过它吃什么... 先别往主线上接"`
     - `dlg.ember.slice_relic_unverified`: `"咱们这个存档里还没人试过"`
     - `dlg.lyra.fact_water_lava_obsidian`: `"这是原版常识，可以照着做"`
     - `inter.show.verify_unknown_mod_recipe`: `"如果缺了前置模组，这行配方本档真没有"`
     - `dyn.tpl.unavailable_recipe_honesty`: `"可能这个整合包没有"`
     - `dyn.tpl.hearth_cooking_rotation`: `"开玩笑的，原版不用切"`
     - `dyn.tpl.relic_unexpected_find_verify`: inserts `{relic_item_id}` raw in Chinese prose (risks printing `unknownmod:flux_coil` unless localized display-name resolution is guaranteed).

3. **Zero-Cloud Offline Mode & Interrupted Adventure Rescue (`PLAYABLE_SLICE.md` Beats 4–8, Variants A & B)**
   - *Walkthrough*: Running `offline_mode: true`, player runs Beat 3 (Aria joins; Ember/Lyra `correspondence_only`), Beat 4 (unknown relic), Beat 5 (refuses far travel), Beat 6 (Adventure rescue interrupted at 2.1s, then pause/lag guard), Beat 7 (quiet camp), Beat 8 (callback).
   - *Result*: **[KEEP]** `surv.recovery.pause_freeze`, `surv.recovery.lag_spike_guard`, and Beat 6's `dlg.multi.slice_interrupted_rescue` (`"被打断了，不怪你。再来一次，我挡你右边"` -> `"谢了。……下回我先喊‘退’，再逞强"`) are emotionally pitch-perfect and free of player-blaming.
   - *Failure*: **[FIX — `IMM-003` & `IMM-004`]**
     - **Roster discontinuity in Slice**: Beat 3 leaves Ember and Lyra `correspondence_only`, yet Beat 4 (`dlg.multi.slice_relic_verification`) and Beat 6 (`dlg.multi.slice_interrupted_rescue`) demand `party_contains == true` for **all 3** companions with zero interim recruitment, before Beat 5/7/8 revert to solo Aria.
     - **Impossible `at_camp` callbacks**: Beat 7 (`dyn.mem.quiet_camp_zero_cloud_recall`, plus `muted: false` & `fallback_line_zh: null`) and Beat 8 (`dyn.mem.interrupted_rescue_witnessed`) require `companion_state_is(char.aria, "at_camp")` — impossible while Aria is the sole `active_follower`! Worse, **3** camp memories (`dyn.mem.camp_built_together_echo`, `dyn.mem.lyra_lent_manual_reading`, `dyn.mem.book_claim_reconsidered`) simultaneously require `at_camp` AND `party_contains == true`, which are mutually exclusive states.
     - **Beat 8 false-shared-memory bug**: In `PLAYABLE_SLICE.md` Beat 8, `dlg.multi.slice_memory_callback` explicitly records `"那天你没跟来，所以这一格我标的是‘单人测’，不写‘我们’"`, yet co-listed `dlg.aria.slice_memory_callback` contradicts it verbatim (`"还记得那段河岸吗？咱们踩实以后，我把它描成了实线。这本图里，那是第一条咱俩一起认过的路"`). And `inter.show.field_memory_evidence` triggers off a 13-notch stone rubbing (labeled `"Beat 9"`) rather than Beat 5's travel refusal.

---

### Persona 3: Lore Enthusiast
*Profile: Cross-checks `world/LORE_BIBLE.md` and `world_lore.json` against character bibles, live LLM prompts, prologue, dialogue, romance/privacy gates, memorials, and visual continuity (`CANON.md` + `Aria-Trio.png`).*

1. **Epistemic Matrix & World-Bible Cross-Check (`LORE_BIBLE.md`, `world_lore.json`, `dialogue/*`, `prompts/*`)**
   - *Walkthrough*: Check whether any `author_only` secrets (`world.secret.rift_true_cause`, `sealer_faction_purge`, `aria_father_redaction`, `ember_hometown_conduit`, `lyra_thirteenth_observer`, `atlas_blindspot_failsafe`) leak into `public_canon`, early rumors, memorials, or character prompts.
   - *Result*: **[KEEP]** In `dialogue/*_lines.json`, `world_lore.json`, and `mort.memorial.*`, secrets are well-sealed: rumors like `dlg.lyra.lore_thirteenth_star_rhyme` and `dlg.aria.lore_thirteen_notch_rumor` stay strictly within `disputed_account` folklore, and `mort.memorial.*` enforces `journal_secret_leak_forbidden: true` with zero posthumous confession leaks.
   - *Failure*:
     - **[FIX — `IMM-006`]** `characters/lyra/prompts/BEHAVIOR.md:41` writes `"立刻透露第十三观测员秘密"` verbatim inside Lyra's live system prompt injection example, alongside `"当前整合包"` (`SOUL.md:25`), `"世界切片"` (`LORE.md:15`), `"原版漏斗结构"` (`ember/BEHAVIOR.md:41`), and `"存档/本档/模组"` across all 9 prompt files.
     - **[FIX — `IMM-005`]** **Major Cast Name Collision**: World lore (`world_lore.json:2098`), World Spine (`world_chapters.json`), and Aria's chapters (`aria/personal_chapters.json`) establish **老巴伦** (`东境乡老会引路人 / 渡口老船夫`) as the East-Sector guide tied to Corin's false map and Little Martin. Meanwhile, `ember/{CHARACTER_BIBLE.md,SCENES_AND_ARCS.md,personal_chapters.json,side_quests.json}` ALSO name Ember's Pit-3 winchman father **老巴伦（Barren）** — placing two unrelated `老巴伦`s alongside 梅姨 in the exact same storyline!
     - **[FIX — `IMM-010`]** `world/LORE_BIBLE.md:43` calls the cliffside HQ `折光台（Ashport Observatory）`, conflicting with `Refraction Terrace` at `LORE_BIBLE.md:80,145` and `CANON.md:96`.
     - **[FIX — `IMM-002`]** `dlg.aria.bnd_father_not_today` lacks a post-Ch.4 completion exclusion, letting Aria say `"我父亲的事，今天先别问了"` even after resolving her father's ledger with the player.
     - **[CUT/REWRITE — `IMM-009`]** `aria` and `ember` `personal_chapters.json` still contain designer rules inside `cast_replacements[].replacement_line_zh` (`"绝不代演"`, `"不代演艾姆柏心路收束"`, `"世界线"`), and `world_chapters.json` `quest.world.ending.{aria_ember,aria_lyra,ember_lyra}.choices[*].offline_reply_zh` use third-person summary text (`"两人..."`) while `quest.world.ch04_drift_strata_check` says `"外溢模组"`, and `pro.node.reconverge_select` exposes `"观测回传已稳态入库...本档...（若为平局...）"`.

2. **Privacy Firewalls & Adult Consent Architecture (`romance_routes.json`, `multi_turn_scenes.json`, `player_interactions.json`)**
   - *Walkthrough*: Check whether `pair_private` confessions, breakups, touch boundaries, and mid-run romance opt-outs can fire in front of other party members or after disabling romance.
   - *Failure*: **[FIX — `IMM-007`]**
     - `33` `rom.scene.*` records in `romance_routes.json`, `2` `pair_private` scenes in `multi_turn_scenes.json` (`dlg.multi.lyra_privacy_pace`, `dlg.multi.aria_private_evening_checkin`), and `18` `pair_private` interactions in `player_interactions.json` all omit `party_contains(<other>, false)` exclusion predicates — meaning another follower standing beside the fire isn't filtered out by runtime state predicates.
     - `rom.route.{aria,ember,lyra}.legal_transitions` omit `separated -> disabled_by_player`, `awkward_reunion -> disabled_by_player`, and `refused_enduring_friendship -> disabled_by_player` (documented in `ROMANCE_AND_FRIENDSHIP.md:71,76,82`), and `rom.scene.{aria,ember,lyra}.awkward_reunion` lack `{"op": "romance_enabled", "expected": true}`.

3. **Visual & Prop Continuity Audit (`CANON.md` & `narrative-swarm/Aria-Trio.png` vs `animations.json`, `player_interactions.json`, `characters/lyra/*`)**
   - *Walkthrough*: Cross-check every anatomical hand, shoulder, hip, belt, sleeve, clasp, lantern, map, satchel, compass, atlas, hat, and crystal against `Aria-Trio.png` (`[A] Aria | [B] Ember | [C] Lyra`).
   - *Observed Ground Truth in `Aria-Trio.png`*:
     - **Aria**: braid over **HER right shoulder**, hip satchel with spare scroll on **HER right hip**, map held in **both hands**, throat **star clasp**.
     - **Ember**: brass **goggles** on forehead, **star pin** on **HER left** overall strap, **tool pouch** on **HER right hip**, **brass ring** center-right front belt, **thigh strap** on **HER left thigh**, boxy **lantern** held by bail in **HER left hand**.
     - **Lyra**: bent pointed **hat** with **star emblem on right-front band**, elbow-length/rolled **cream sleeves (bare forearms)**, **star-embossed atlas** on **HER right hip**, **levitating cyan cube crystal** above **HER left palm**.
   - *Failures Found (`IMM-008`)*:
     1. `animations.json[37]` (`anim.shared.mine_marker_torch_check`): puts **Lyra's star crystal in her RIGHT hand** (`艾莉娅与莉拉右手火把或星晶`).
     2. `animations.json[24]` (`anim.ember.dialogue_animated_gestures`): places Ember's fallback hand on a nonexistent **left-hip belt ring** (`无提灯时左手顺势叉在工装左胯腰带环上`).
     3. `animations.json[61]` (`anim.lyra.stitch_notebook_firelight` / `ANIMATION_DIRECTION.md:202`): binds `prop.prop_id: "prop.camp_lantern"` with `hand_occupancy: "both_hands"` while the animation & audio (`parchment_smooth`) depict sewing a blank notebook/cloak hem!
     4. `interactions/player_interactions.json` (`inter.gaze.aria_terrain_line_of_sight`): writes `"左手把麻花辫拨至胸前压稳图边，右手弹开黄铜罗盘"`, inverting both Aria's right-shoulder braid sweep and `anim.aria.check_compass`'s `off_hand` (left-hand) compass assignment.
     5. `characters/lyra/character_profile.json` & `CHARACTER_BIBLE.md:23-24`: specify `"米白色长袖短衫"` (vs elbow/rolled sleeves with bare forearms in `Aria-Trio.png`) and `"帽带正中缀着一枚四芒金星徽"` (vs right-front side placement in `Aria-Trio.png`).

---

## Ranked Defect Ledger (`IMM-001` .. `IMM-010`)

### `IMM-001` — Systemic Mute Lockout (`muted: false`) on 448/536 Solo Dialogue Records
- **Severity**: `Critical`
- **Owner**: `@dialogue-designer`
- **Target IDs / Files**:
  - `design/narrative-v1/dialogue/src/build_dialogue_bank.py:386-395`
  - `design/narrative-v1/dialogue/aria_lines.json` (`149/178` records), `ember_lines.json` (`148/178` records), `lyra_lines.json` (`151/180` records)
  - Conflicts with `design/narrative-v1/dialogue/DIALOGUE_BANK_GUIDE.md:289` and `design/narrative-v1/slice/PLAYABLE_SLICE.md` Beat 7 / Variant B.
- **Defect & Evidence**: `build_dialogue_bank.py:393-394` appends `{"op": "muted", "expected": False}` to every `live_speech` record. In `aria_lines.json`, `ember_lines.json`, and `lyra_lines.json`, this blocks player-initiated `uncertainty`, `verified_fact`, `interaction_reply`, `player_refusal_grace`, `revise_plan`, `apology`, `boundary`, `grief`, `memory_callback`, `slice_recruit_accept`, `slice_relic_unverified`, and `slice_memory_callback` whenever `muted: true`, directly violating `DIALOGUE_BANK_GUIDE.md:289` (which stipulates muted subtitles use concise `<=48`-char `overhead_bubble_zh`).
- **Recommended Cut or Fix**: Stop gating `live_speech` lines on `muted == false` in `build_dialogue_bank.py` (leave audio suppression to the sound renderer while keeping `overhead_bubble_zh` available for muted players, or restrict `muted == false` strictly to unsolicited ambient idle chatter).

### `IMM-002` — Posthumous Grief Telepathy, Unconditional Ritual-Declined Comfort & Unrecruited Ambient Leakage
- **Severity**: `Critical`
- **Owner**: `@dialogue-designer`
- **Target IDs / Files**:
  - `design/narrative-v1/dialogue/aria_lines.json`: `dlg.aria.grief_{ember_lantern_polished,lyra_stars_left_blank,ritual_declined,ember_extra_bowl,lyra_mint_habit}`, `dlg.aria.bnd_father_not_today`
  - `design/narrative-v1/dialogue/ember_lines.json`: `dlg.ember.grief_{aria_waiting,lyra_unfinished_stories,ritual_declined,aria_satchel_buckle,lyra_open_question}`
  - `design/narrative-v1/dialogue/lyra_lines.json`: `dlg.lyra.grief_{aria_compass_stone,ember_even_fire,ritual_declined_ok,aria_crossroad_habit,ember_peeled_chestnuts}`
  - `design/narrative-v1/dialogue/src/build_dialogue_bank.py:348` (`130` records omitting `party_contains`: `43` Aria, `43` Ember, `44` Lyra)
- **Defect & Evidence**:
  1. All 15 `dlg.*.grief_*` records trigger solely on `alive(speaker) && companion_state_is(dead, permanently_dead)` with zero witness/disclosure predicate (`flag.mort.<dead>.witnessed_by_<speaker>` or `flag.disclosure.*`) and zero `flag.dyn.pref.grief_callbacks_opted_out == false` guard.
  2. All 3 `grief_ritual_declined*` records lack `flag.mort.<dead>.ritual_opted_out == true`, so companions praise the player for declining a memorial even when they held one.
  3. `build_dialogue_bank.py:348` exempts `camp_idle`, `silence`, `grief`, `romance_private`, `boundary`, `greeting` from `party_contains` without requiring `active_follower` or `at_camp`, letting `unrecruited` / `correspondence_only` characters pass local predicates.
  4. `dlg.aria.bnd_father_not_today` has no post-Ch.4 exclusion gate (`not(flag.aria.corin_truth_faced)` / `ch04_resolved`).
- **Recommended Cut or Fix**: Add `any(flag.mort.<dead>.witnessed_by_<speaker>, flag.disclosure.*)` + `grief_callbacks_opted_out == false` to all 15 `grief_*` lines; require `flag.mort.<dead>.ritual_opted_out == true` on the 3 `grief_ritual_declined*` lines; require local co-presence (`any(party_contains == true, companion_state_is == "at_camp")`) for exempt contexts in `build_dialogue_bank.py:348`; gate `dlg.aria.bnd_father_not_today` before Aria faces her father's truth.

### `IMM-003` — Contradictory `at_camp && party_contains` Predicates & Unreachable 1-Companion Camp Memories
- **Severity**: `Critical`
- **Owner**: `@dynamic-narrative`
- **Target IDs / Files**:
  - `design/narrative-v1/dynamic/memory_callbacks.json`:
    - Contradictory (`at_camp` + `party_contains: true`): `dyn.mem.camp_built_together_echo`, `dyn.mem.lyra_lent_manual_reading`, `dyn.mem.book_claim_reconsidered`
    - Blocked for active 1-companion follower (`at_camp`-locked campfire/milestone/quiet/grief): `dyn.mem.first_shared_camp_night`, `dyn.mem.hundredth_day_quiet`, `dyn.mem.interrupted_rescue_witnessed` (Slice Beat 8), `dyn.mem.creeper_crater_at_camp`, `dyn.mem.relic_camp_custody_check`, `dyn.mem.quiet_camp_zero_cloud_recall` (Slice Beat 7), `dyn.mem.rain_roof_repair_recall`, `dyn.mem.shared_tea_no_words`, `dyn.mem.aria_night_watch_nothing_came`, `dyn.mem.lantern_memorial_anniversary`, `dyn.mem.empty_seat_at_fire`
    - Flag mismatch: `dyn.mem.grief_ritual_declined_respected` (`event.save.player_opted_out_memorial` vs mortality's `flag.mort.<c>.ritual_opted_out`)
    - Null fallback on `offline_authored_only`: `dyn.mem.quiet_camp_zero_cloud_recall`, `dyn.mem.lantern_memorial_anniversary`, `dyn.mem.empty_seat_at_fire`, `dyn.mem.keepsake_lantern_carried`, `dyn.mem.shared_tea_no_words`, `dyn.mem.hundredth_day_quiet` (plus `muted: false` on `quiet_camp_zero_cloud_recall`).
- **Defect & Evidence**: `schemas/common.schema.json` `CompanionLifecycleState` defines `active_follower` and `at_camp` (`benched`, `PARTY_PROTOCOL.md:48`) as mutually exclusive states. Hence `3` callbacks requiring both `at_camp` and `party_contains == true` can never fire, and `11` campfire/Beat-7/Beat-8 memories lock out an `active_follower` companion (including Aria in 1-companion `PLAYABLE_SLICE.md` Beats 7–8!). Additionally, `6` `offline_authored_only` memories have `fallback_line_zh: null`, and `quiet_camp_zero_cloud_recall` requires `muted: false`.
- **Recommended Cut or Fix**: Replace `companion_state_is(..., "at_camp")` on campfire/shared-night callbacks with `any(party_contains == true, companion_state_is == "at_camp")` + camp/time context (keeping strict `at_camp` only on `swapped_partner_handover` and `unwitnessed_camp_disclosure_gate`); align `grief_ritual_declined_respected` flag/event naming with `mortality_system.json`; remove `muted: false` from `quiet_camp_zero_cloud_recall` and supply offline lines (or explicitly bind silent visuals to `dlg.multi.slice_quiet_camp_silence`).

### `IMM-004` — Playable Slice Beat 1/4/5/6/8 Contradictions & Returning-Player Portable Fallback Hallucinations
- **Severity**: `Critical`
- **Owner**: `@dialogue-designer` (shared with `@prologue-designer`, `@interaction-designer`, `@creative-director`)
- **Target IDs / Files**:
  - `design/narrative-v1/dialogue/aria_lines.json` (`dlg.aria.slice_first_contact`, `dlg.aria.slice_memory_callback`)
  - `design/narrative-v1/dialogue/ember_lines.json` (`dlg.ember.slice_first_contact`), `lyra_lines.json` (`dlg.lyra.slice_first_contact`)
  - `design/narrative-v1/prologue/prologue_quests.json` (`pro.node.crystal_contact`, `pro.puzzle.*`)
  - `design/narrative-v1/dialogue/multi_turn_scenes.json` (`dlg.multi.slice_first_contact_crystal`, `dlg.multi.slice_relic_verification`, `dlg.multi.slice_interrupted_rescue`, `dlg.multi.slice_memory_callback`)
  - `design/narrative-v1/interactions/player_interactions.json` (`inter.show.unexpected_relic_check`, `inter.refusal.travel_disagreement_refuse`, `inter.show.field_memory_evidence`)
  - `design/narrative-v1/slice/PLAYABLE_SLICE.md`
- **Defect & Evidence**:
  1. `dlg.{aria,ember,lyra}.slice_first_contact` all require `party_contains == true && rel_stage == stranger`, impossible at Beat 1 prior to recruitment.
  2. Returning Players entering via `pro.node.portable_camp_fallback` (`"你并未改动脚下一砖一瓦"`) immediately encounter `pro.node.crystal_contact` and `dlg.multi.slice_first_contact_crystal` hallucinating physical station flagstones, a west relay lever, an east 13-notch crystal plinth, and `"哨站那台转盘"`.
  3. `PLAYABLE_SLICE.md` recruits only Aria at Beat 3, jumps without recruitment into 3-companion `party_contains` requirements at Beat 4 (`dlg.multi.slice_relic_verification`) & Beat 6 (`dlg.multi.slice_interrupted_rescue`), then snaps back to solo Aria at Beats 5/7/8.
  4. `inter.*` labels still misnumber Beats (`Beat 3`, `Beat 4`, `Beat 9`) and `inter.show.field_memory_evidence` displays a 13-notch stone rubbing while Beat 5/8 tracks Aria's travel refusal.
  5. At Beat 8, `dlg.multi.slice_memory_callback` says `"那天你没跟来，所以这一格我标的是‘单人测’，不写‘我们’"` while co-listed `dlg.aria.slice_memory_callback` falsely claims shared credit (`"咱们踩实以后，我把它描成了实线... 第一条咱俩一起认过的路"`).
- **Recommended Cut or Fix**: Remove `party_contains` from `dlg.*.slice_first_contact`; add `flag.pro.portable_fallback_used` branches/lines for `pro.node.crystal_contact`, `dlg.multi.slice_first_contact_crystal`, and `pro.puzzle.*`; align Slice Beat 4/6 roster predicates (or provide 1-companion rescue variant in `dlg.multi.slice_interrupted_rescue` / explicit multi-companion note); fix Beat numbering & memory consistency between `dlg.multi.slice_memory_callback` and `dlg.aria.slice_memory_callback`.

### `IMM-005` — Cast Name Collision: Two Unrelated NPCs Named "老巴伦" (`Barren`)
- **Severity**: `High`
- **Owner**: `@ember-writer` (coordinated with `@worldbuilder`, `@aria-writer`, `@quest-designer`)
- **Target IDs / Files**:
  - Colliding usage (Ember's father): `design/narrative-v1/characters/ember/CHARACTER_BIBLE.md:51,59,62,94,129`, `SCENES_AND_ARCS.md:97,137`, `personal_chapters.json` (`quest.ember.ch05_cinderhearth_return`, `ch07_who_holds_the_lever`), `side_quests.json` (`quest.ember.sq04_side_pickaxe_balance`, `sq16_side_night_watch_inventory`)
  - Canonical usage (East-Sector Hearth-Warden guide / ferryman): `design/narrative-v1/world/world_lore.json:2098` (`world.doc.valley_scout_complaint`), `quests/world/world_chapters.json` (`ch02`, `xover_aria_map_audit`, `ch07`, `ch08`, `solo_cartographer`), `characters/aria/personal_chapters.json` (`ch02`–`ch08`)
- **Defect & Evidence**: Two wholly distinct characters share the exact name `老巴伦`—even appearing in the same Ch.8/council milieu beside 梅姨: one is the East-Sector guide/ferryman linked to Corin's false map and Little Martin's broken leg; the other is Ember's 26-year Cinderhearth Pit-3 winchman father (`Barren`) with a bad right shoulder.
- **Recommended Cut or Fix**: Rename Ember's father consistently across all `@ember-writer` files (`CHARACTER_BIBLE.md`, `SCENES_AND_ARCS.md`, `personal_chapters.json`, `side_quests.json`), leaving canonical `老巴伦` solely as the East-Sector elder/ferryman.

### `IMM-006` — Fourth-Wall Gaming Jargon & Secret Terminology Leaks in Lines, UI & System Prompts
- **Severity**: `High`
- **Owner**: `@dialogue-designer` (shared with `@interaction-designer`, `@dynamic-narrative`, `@prologue-designer`, `@quest-designer`, `@aria-writer`, `@ember-writer`, `@lyra-writer`)
- **Target IDs / Files**:
  - `dialogue/ember_lines.json`: `dlg.ember.tech_unknown_mod_honest` (`"存档"`, `"主线"`), `dlg.ember.slice_relic_unverified` (`"存档"`), `dlg.ember.uncertainty_power_draw` (`"主线"`), `dlg.ember.revise_add_stop_button` (`"停机按钮"`)
  - `dialogue/lyra_lines.json`: `dlg.lyra.fact_water_lava_obsidian` (`"这是原版常识"`)
  - `interactions/player_interactions.json`: `inter.show.verify_unknown_mod_recipe` (`"如果缺了前置模组，这行配方本档真没有"`)
  - `dynamic/dynamic_templates.json`: `dyn.tpl.unavailable_recipe_honesty` (`"可能这个整合包没有"`), `dyn.tpl.hearth_cooking_rotation` (`"原版不用切"`), `dyn.tpl.relic_unexpected_find_verify` (`{relic_item_id}` raw ID placeholder)
  - `prologue/prologue_quests.json`: `pro.node.reconverge_select.offline_lines[0]` (`"观测回传已稳态入库。折光台按你在本档实际出现的机会算出了参考建议（若为平局则如实并列呈现，绝不暗箱裁决）"`)
  - `quests/world/world_chapters.json`: `quest.world.ch04_drift_strata_check.offline_lines[1]` (`"外溢模组"`)
  - `characters/aria/personal_chapters.json`: `quest.aria.ch06_archivum_audit.pre_completion` (`"世界线"`)
  - `characters/{aria,ember,lyra}/prompts/{SOUL,LORE,BEHAVIOR}.md`: recurring `"存档"`, `"原版漏斗结构"`, `"模组"`, `"整合包"`, `"世界切片"`, and `lyra/BEHAVIOR.md:41` (`"立刻透露第十三观测员秘密"`)
- **Defect & Evidence**: In-world dialogue and live LLM prompt exemplars repeatedly expose out-of-world Minecraft/system vocabulary (`存档`, `本档`, `原版`, `整合包`, `前置模组`, `外溢模组`, `主线`, `世界线`, `稳态入库`) and Lyra's own prompt literally contains the secret phrase `"第十三观测员秘密"` in an injection example.
- **Recommended Cut or Fix**: Rewrite all player-facing jargon into natural Star Atlas in-world terminology (`这方天地 / 眼前这一界`, `常理 / 常见技艺`, `漂流层奇物 / 外域工艺`, `主回路 / 大账`), clean `pro.node.reconverge_select` into diegetic Society wording without `"稳态入库"` or parenthetical tie-break meta-notes, replace `{relic_item_id}` with `{relic_display_name}`, and scrub `"第十三观测员秘密"` + gaming/modpack phrasing from `characters/*/prompts/`.

### `IMM-007` — Missing `pair_private` Isolation Predicates & Incomplete `separated -> disabled_by_player` Romance Transitions
- **Severity**: `High`
- **Owner**: `@romance-designer` (shared with `@interaction-designer`, `@dialogue-designer`)
- **Target IDs / Files**:
  - `design/narrative-v1/romance/romance_routes.json`: `rom.route.{aria,ember,lyra}.legal_transitions`, `rom.scene.{aria,ember,lyra}.awkward_reunion`, and `33` `pair_private` `rom.scene.*` records
  - `design/narrative-v1/dialogue/multi_turn_scenes.json`: `dlg.multi.lyra_privacy_pace`, `dlg.multi.aria_private_evening_checkin`
  - `design/narrative-v1/interactions/player_interactions.json`: all `18` `pair_private` records (`inter.gaze.private_soft_eye_contact`, `inter.gesture.*`, `inter.refusal.decline_romance_stay_friends` / `request_pace_slowdown` / `disable_romance_mid_run` / `end_romance_respectfully`, `inter.trust.*`, `inter.show.lyra_cross_check_portrait_or_seal`, `inter.camp.invite_walk_ten_paces_private`, `inter.leave.*`, etc.)
- **Defect & Evidence**:
  1. All `33` `pair_private` romance scenes, `2` `pair_private` multi-turn scenes, and `18` `pair_private` interactions lack `party_contains(<other>, false)` (or `flag.party.private_walk_active`) predicates in `state_predicates`, leaving private confessions/boundaries/copperplate-seal talks unguarded when a third companion is standing in the party.
  2. `rom.route.{aria,ember,lyra}.legal_transitions` omit `separated -> disabled_by_player`, `awkward_reunion -> disabled_by_player`, and `refused_enduring_friendship -> disabled_by_player` despite being explicitly documented in `ROMANCE_AND_FRIENDSHIP.md:71,76,82`.
  3. `rom.scene.{aria,ember,lyra}.awkward_reunion` omit `{"op": "romance_enabled", "expected": true}` in `state_predicates`.
- **Recommended Cut or Fix**: Add the 3 `-> disabled_by_player` transitions to all three routes; add `romance_enabled: true` to `awkward_reunion`; enforce explicit private isolation predicates (`party_contains(<other>, false)` or private-walk active) on `pair_private` scenes, dialogues, and touch/confession/breakup interactions.

### `IMM-008` — Prop & Visual Discontinuities Against `CANON.md` & `Aria-Trio.png`
- **Severity**: `High`
- **Owner**: `@animation-director` (shared with `@interaction-designer`, `@lyra-writer`)
- **Target IDs / Files**:
  - `design/narrative-v1/animations/animations.json`: `records[37]` (`anim.shared.mine_marker_torch_check`), `records[24]` (`anim.ember.dialogue_animated_gestures`), `records[61]` (`anim.lyra.stitch_notebook_firelight` + `ANIMATION_DIRECTION.md:202`)
  - `design/narrative-v1/interactions/player_interactions.json`: `inter.gaze.aria_terrain_line_of_sight` vs `animations.json[39]` (`anim.aria.check_compass`)
  - `design/narrative-v1/characters/lyra/character_profile.json` (`visual_continuity`) & `CHARACTER_BIBLE.md:23-24`
- **Defect & Evidence**:
  1. `anim.shared.mine_marker_torch_check`: places Lyra's star crystal in her RIGHT hand (`"艾莉娅与莉拉右手火把或星晶"`), violating `Aria-Trio.png` / `CANON.md` (`levitating_near_left_palm`, LEFT hand).
  2. `anim.ember.dialogue_animated_gestures`: invents a nonexistent `"工装左胯腰带环"` (`left-hip belt ring`), whereas `Aria-Trio.png` puts Ember's pouch on her RIGHT hip, brass tool ring center-right front belt, and ONLY a thigh strap on her LEFT leg.
  3. `anim.lyra.stitch_notebook_firelight`: binds `prop.prop_id: "prop.camp_lantern"` with `hand_occupancy: "both_hands"` while describing sewing a blank notebook/cloak hem (`audio.sfx.parchment_smooth`).
  4. `inter.gaze.aria_terrain_line_of_sight`: says `"左手把麻花辫拨至胸前压稳图边，右手弹开黄铜罗盘"`, swapping Aria's right-shoulder braid hand and contradicting `anim.aria.check_compass`'s `off_hand` (left-hand) compass assignment.
  5. `lyra/character_profile.json` & `CHARACTER_BIBLE.md:23-24`: describe `"米白色长袖短衫"` (vs elbow/rolled sleeves with bare forearms in `Aria-Trio.png`) and `"帽带正中缀着一枚四芒金星徽"` (vs right-front side placement in `Aria-Trio.png`).
- **Recommended Cut or Fix**: Move Lyra's star crystal back to LEFT palm (or restrict RIGHT hand to vanilla torch) in `anim.shared.mine_marker_torch_check`; fix Ember's empty-left-hand resting position in `anim.ember.dialogue_animated_gestures`; fix `anim.lyra.stitch_notebook_firelight` `prop_id` to `prop.lyra_self_writing_atlas` (or clean blank-book/hem proxy instead of `prop.camp_lantern`); unify `inter.gaze.aria_terrain_line_of_sight` hand choreo with `anim.aria.check_compass`; update Lyra's sleeve description (elbow/rolled sleeves) and hat star position (right-front band) to match `Aria-Trio.png`.

### `IMM-009` — Designer Rules & Third-Person Summaries in Player-Facing Quest Fields
- **Severity**: `Medium`
- **Owner**: `@quest-designer` (shared with `@aria-writer`, `@ember-writer`)
- **Target IDs / Files**:
  - `design/narrative-v1/quests/world/world_chapters.json`: `quest.world.ending.{aria_ember,aria_lyra,ember_lyra}.choices[*].offline_reply_zh`
  - `design/narrative-v1/characters/aria/personal_chapters.json`: `quest.aria.{ch01,ch03,ch05,ch06,ch08}.cast_replacements[].replacement_line_zh`
  - `design/narrative-v1/characters/ember/personal_chapters.json`: `quest.ember.{ch03,ch04,ch04_alt_interruption,ch05,ch06,ch07,ch08_ending_friendship,ch08_ending_romance}.cast_replacements[].replacement_line_zh`
- **Defect & Evidence**: Whereas `@quest-designer` updated `quest.world.xover_lyra_thirteenth_mirror` into restrained in-world prose (`"无风石台一片寂静..."`), `aria` and `ember` `personal_chapters.json` still place explicit meta-rules (`"不代演"`, `"绝不触发虚幻对白"`, `"推进世界线"`, `"在世界主线第四章独立揭露"`) inside `replacement_line_zh`. Meanwhile, `quest.world.ending.{aria_ember,aria_lyra,ember_lyra}.choices[*].offline_reply_zh` use third-person summary text (`"两人分头扛起..."`) rather than direct scene beats/dialogue.
- **Recommended Cut or Fix**: Rewrite `aria` & `ember` `cast_replacements[].replacement_line_zh` as diegetic in-world fallback narration matching `xover_lyra_thirteenth_mirror`; convert `quest.world.ending.*.choices[*].offline_reply_zh` into in-scene lines/beats rather than third-person blurbs.

### `IMM-010` — Geographical Naming Drift in `world/LORE_BIBLE.md`
- **Severity**: `Medium`
- **Owner**: `@worldbuilder`
- **Target IDs / Files**: `design/narrative-v1/world/LORE_BIBLE.md:43` vs `LORE_BIBLE.md:80,145` & `design/narrative-v1/CANON.md:96`
- **Defect & Evidence**: `LORE_BIBLE.md:43` translates 折光台 as `(Ashport Observatory)` instead of canonical `(Refraction Terrace)` used at `LORE_BIBLE.md:80,145` and `CANON.md:96`.
- **Recommended Cut or Fix**: Replace `(Ashport Observatory)` at `LORE_BIBLE.md:43` with `(Refraction Terrace)`.

---

## RUNBOOK Dispatch Summary (For `@coordinator` Consolidation)

```text
@dialogue-designer | IMM-001, IMM-002, IMM-004, IMM-006 (build_dialogue_bank.py, {aria,ember,lyra}_lines.json, multi_turn_scenes.json, romance/private/slice/jargon) | (1) Remove auto `muted: false` from explicit Q&A/fact/boundary/refusal/grief/repair/slice `live_speech` lines; (2) Gate all 15 `grief_*` on witness/disclosure + `grief_callbacks_opted_out == false`, all 3 `grief_ritual_declined*` on `ritual_opted_out == true`, `bnd_father_not_today` pre-truth, and require recruited co-presence on exempt `build_dialogue_bank.py:348` contexts; (3) Remove `party_contains` from `dlg.*.slice_first_contact`, add portable-camp branch to `slice_first_contact_crystal`, resolve `slice_memory_callback` vs `dlg.aria.slice_memory_callback` contradiction & Beat 4/6 roster match; (4) Scrub `存档/原版/主线/按钮` jargon | 448/536 muted lockouts; 15 telepathic grief + 3 unconditional ritual-declined; 130 unrecruited-eligible lines; Beat 1/8 Slice contradictions | Quiet Explorer & Returning Player slice flows | Re-walkthrough Beats 1-8 & inspect generated JSON predicates
@dynamic-narrative | IMM-003, IMM-006 (memory_callbacks.json, dynamic_templates.json) | (1) Replace contradictory/restrictive `at_camp` predicates on campfire/Beat-7/Beat-8 memories with `any(party_contains == true, at_camp)` (except handover/absent-disclosure); (2) Align `grief_ritual_declined_respected` flag with `flag.mort.<c>.ritual_opted_out`; (3) Remove `muted: false` from `quiet_camp_zero_cloud_recall` and provide non-null offline lines for 6 `offline_authored_only` memories; (4) Scrub `整合包/原版` jargon and `{relic_item_id}` raw ID placeholder | 3 impossible `at_camp && party_contains` callbacks; 11 active-follower camp callbacks blocked; 6 null offline fallbacks; 4th-wall jargon in templates | Returning Player & Quiet Explorer camp callbacks | Predicate check on `memory_callbacks.json` + Beat 7/8 slice check
@prologue-designer | IMM-004, IMM-006 (prologue_quests.json) | Add `portable_fallback_used` response/puzzle adaptation to `pro.node.crystal_contact` and `pro.puzzle.*` so portable camp users don't hallucinate fixed ruins; clean `pro.node.reconverge_select` system/tie-break wording (`观测回传已稳态入库...本档...`) | `pro.node.portable_camp_fallback` followed immediately by fixed station `地砖/标杆/转盘/晶柱`; system phrasing in reconverge | Returning Player portable-beacon prologue | Walkthrough `portable_camp_fallback -> crystal_contact -> reconverge`
@ember-writer | IMM-005, IMM-006, IMM-009 (ember/{CHARACTER_BIBLE,SCENES_AND_ARCS,personal_chapters,side_quests,prompts/*}) | Rename Ember's father (`老巴伦/Barren`) everywhere to eliminate collision with canonical East-Sector `老巴伦`; rewrite `personal_chapters.json` meta-rule `cast_replacements` into diegetic narration; scrub `原版/模组/整合包/存档` prompt exemplars | Dual `老巴伦` collision vs `world_lore.json:2098` & Aria/World Spine; designer-rule `replacement_line_zh` | Lore Enthusiast cross-corpus consistency | Grep `巴伦|Barren` & inspect `cast_replacements` + prompts
@aria-writer | IMM-006, IMM-009 (aria/{personal_chapters.json,prompts/*}) | Rewrite `cast_replacements` meta-rules (`不代演`, `世界主线第四章`) into diegetic narration and `ch06` `pre_completion` `"世界线"`; scrub `存档/模组` phrasing in prompt exemplars | `aria/personal_chapters.json` meta `replacement_line_zh`; `"世界线"` in `ch06` | Lore Enthusiast & dead-Aria fallback polish | Inspect `aria/personal_chapters.json` & prompts
@lyra-writer | IMM-006, IMM-008 (lyra/{character_profile.json,CHARACTER_BIBLE.md,prompts/*}) | Remove `"立刻透露第十三观测员秘密"` and `整合包/模组/世界切片` phrasing from `lyra/prompts/`; align `lyra/character_profile.json` & `CHARACTER_BIBLE.md:23-24` sleeves (rolled/elbow-length, bare forearms) and hat-band star (`right-front`, not dead center) with `Aria-Trio.png` | Secret phrase in `lyra/BEHAVIOR.md:41`; attire mismatch vs `Aria-Trio.png` | Lore Enthusiast visual & prompt audit | Inspect `lyra/prompts/*` & `CHARACTER_BIBLE.md` against `Aria-Trio.png`
@romance-designer | IMM-007 (romance_routes.json) | Add missing `separated/awkward_reunion/refused_enduring_friendship -> disabled_by_player` legal transitions matching `ROMANCE_AND_FRIENDSHIP.md`; add `romance_enabled: true` to `awkward_reunion`; enforce `party_contains(<other>, false)` (or private-walk flag) on 33 `pair_private` `rom.scene.*` records | Missing 3 disable transitions; missing `romance_enabled` on `awkward_reunion`; unguarded `pair_private` scenes | Privacy firewall & mid-run opt-out integrity | Transition & predicate check on `romance_routes.json`
@interaction-designer | IMM-004, IMM-006, IMM-007, IMM-008 (player_interactions.json) | Fix Beat numbers (`Beat 3/4/9`) and Beat 5/8 consistency on Slice `inter.*`; add `party_contains`/private-walk isolation on 18 `pair_private` interactions; scrub `前置模组/本档` in `verify_unknown_mod_recipe`; reconcile `inter.gaze.aria_terrain_line_of_sight` hand choreo with `Aria-Trio.png` & `anim.aria.check_compass` | Off-by-1 Beat tags; unguarded `pair_private`; `前置模组/本档`; inverted Aria braid/compass hand | Quiet/Returning/Lore immersion & visual continuity | Inspect `player_interactions.json` predicates & text
@animation-director | IMM-008 (animations.json, ANIMATION_DIRECTION.md) | Fix `anim.shared.mine_marker_torch_check` (Lyra's star crystal is LEFT palm, not right hand), `anim.ember.dialogue_animated_gestures` (remove nonexistent `左胯腰带环`), and `anim.lyra.stitch_notebook_firelight` (`prop_id: prop.camp_lantern` bound while sewing notebook/hem) | Visual contradictions against `CANON.md` & `Aria-Trio.png` | Visual continuity & client rigging | Inspect `animations.json[24,37,61]` & `ANIMATION_DIRECTION.md:202`
@quest-designer | IMM-006, IMM-009 (world_chapters.json) | Scrub `外溢模组` in `quest.world.ch04_drift_strata_check.offline_lines[1]`; convert `quest.world.ending.{aria_ember,aria_lyra,ember_lyra}.choices[*].offline_reply_zh` from 3rd-person `"两人..."` summaries into direct scene/epilogue beats | `外溢模组` 4th-wall break; summary blurb reused as `offline_reply_zh` | Returning Player & Ending immersion | Inspect `world_chapters.json` Ch.4 & endings
@creative-director | IMM-004 (slice/PLAYABLE_SLICE.md) | Reconcile Slice Beat 3 (solo Aria) vs Beats 4 & 6 (3-companion `party_contains`) and Beat 8 (`dlg.multi.slice_memory_callback` solo-survey vs `dlg.aria.slice_memory_callback` shared-walk) across `PLAYABLE_SLICE.md` | Sequential vertical slice switches between 1- and 3-companion assumptions & contradictory Beat 8 memories | End-to-end paper slice playthrough | Re-walk `PLAYABLE_SLICE.md` Beats 1-8
@worldbuilder | IMM-010 (world/LORE_BIBLE.md) | Change `(Ashport Observatory)` at `LORE_BIBLE.md:43` to canonical `(Refraction Terrace)` | Naming mismatch vs `LORE_BIBLE.md:80,145` & `CANON.md:96` | World geography continuity | Inspect `LORE_BIBLE.md:43`
```

---

## Retest Results

*Retest Status: **COMPLETE — `10 / 10` findings verified `resolved`** (`0 open`, `0 partially_resolved` on re-walkthrough of the finalized post-revision disk corpus aligned with `@narrative-qa` #115 `run_validation.py --mode full` exit `0`, `1,417` records across `27` production JSONs).*

### 1. Re-Walkthrough Verification Summary (All 3 Personas)

- **Quiet Explorer Re-Walkthrough — PASS**:
  - `muted == true` no longer blocks Q&A, honest uncertainty, verified facts, boundaries, refusals, apologies, grief callbacks, recruitment, or slice memory callbacks (`muted == false` dropped from **`448/536` (`83.6%`)** to **`147/542` (`27.1%`)** strictly on unprompted chatter prefixes across `aria_lines.json` [`49/179`], `ember_lines.json` [`49/181`], and `lyra_lines.json` [`49/182`], while `multi_turn_scenes.json` and `companion_life.json` stay at `0`).
  - All `15` `dlg.*.grief_*` lines now gate on witness or disclosure plus grief opt-out, all `3` `grief_ritual_declined*` lines require `ritual_opted_out == true`, `dlg.aria.bnd_father_not_today` requires `flag.aria.corin_truth_faced == false`, and camp/greeting/boundary contexts require local co-presence (`party_contains == true` or `companion_state_is == "at_camp"`).
  - `memory_callbacks.json` resolves all `3` impossible `at_camp && party_contains == true` contradictions (`0` remaining), widens the `11` camp/Beat-7/8 callbacks to active or benched companions within `flag.dyn.camp.player_within_camp_radius`, drops `muted: false` from `dyn.mem.quiet_camp_zero_cloud_recall`, fills all previously null `fallback_line_zh` fields (`0` nulls across all `52` records), and aligns `dyn.mem.grief_ritual_declined_respected` with `flag.mort.aria.ritual_opted_out`.
- **Returning Player Re-Walkthrough — PASS**:
  - Entering via `pro.node.portable_camp_fallback` routes cleanly into portable-adapted `offline_lines` across `pro.node.crystal_contact` (`dlg.pro.contact_portable_{aria,ember,lyra}`), `pro.puzzle.{aria,ember,lyra}` (`2` portable lines each), and `dlg.multi.slice_first_contact_portable` (gated on `flag.pro.portable_fallback_used`), calibrating only the 3x3 tripod, hand relay, and sample ring without hallucinating fixed station flagstones or stone plinths. `dlg.{aria,ember,lyra}.slice_first_contact` dropped `party_contains` and gate properly on `pro.node.crystal_contact`.
  - `PLAYABLE_SLICE.md v1.1.0` cleanly locks the main track to 1-companion Aria (`Beats 1–8`) with an explicitly labeled 3-companion branch; `interactions/player_interactions.json` aligns Beat labels (`1–8`) and switches `inter.show.field_memory_evidence` to Beat 5/8 route-revision sketches; Beat 8 `dlg.aria.slice_memory_callback` now matches `dlg.multi.slice_memory_callback` (`单人测`, folded page), with the shared riverbank memory cleanly moved to `dlg.aria.mem_riverbank_first_solid`.
  - All gaming/modpack jargon and raw `{relic_item_id}` placeholders in `dialogue/`, `dynamic/`, `interactions/`, `prologue/`, `world_chapters.json`, and `personal_chapters.json` / `side_quests.json` are scrubbed (`0` player-facing hits).
- **Lore Enthusiast & Visual Continuity Re-Walkthrough — PASS**:
  - `巴伦|Barren` collision eliminated (`0` hits across `characters/ember/` — renamed to `老耿`; canonical East-Sector `老巴伦` preserved in `world_lore.json`, `world_chapters.json`, `aria/`, and `mortality/`).
  - All `9` `characters/*/prompts/*.md` files contain **`0`** 4th-wall jargon hits and **`0`** leaks of `"立刻透露第十三观测员秘密"`.
  - `world/LORE_BIBLE.md:43` now matches `CANON.md:96` (`Refraction Terrace`, `0` `Ashport Observatory` hits).
  - `romance_routes.json` now includes all missing `-> disabled_by_player` transitions (`22` transitions per route), enforces `romance_enabled: true` on all `3` `awkward_reunion` scenes, and enforces `party_contains(<other>, false)` / `flag.party.private_walk_active` across **`33/33`** `pair_private` `rom.scene.*`, **`2/2`** `dlg.multi.*`, and **`18/18`** `player_interactions.json` private records (`0` unguarded gaps).
  - `Aria-Trio.png` / `CANON.md` prop audit clean: `anim.shared.mine_marker_torch_check` keeps Lyra's crystal strictly over LEFT palm; `anim.ember.dialogue_animated_gestures` drops nonexistent `左胯腰带环`; `anim.lyra.stitch_notebook_firelight` unbinds `prop.camp_lantern` (`prop_id: null`); `inter.gaze.aria_terrain_line_of_sight` aligns `左手托开黄铜罗盘` + `右手...右肩前的麻花辫` with `anim.aria.check_compass`; `lyra/character_profile.json` & `CHARACTER_BIBLE.md:23-24` match `Aria-Trio.png` (`挽至手肘处露出小臂的米白色卷袖短衫`, `帽带右前侧`).
  - All `cast_replacements[].replacement_line_zh` in `aria`, `ember`, `lyra` `personal_chapters.json` (`0` meta-rule hits) and dual-survivor ending `choices[*].offline_reply_zh` in `world_chapters.json` now read as restrained in-world prose.

### 2. Before / After Defect Verification Table

| ID | Owner(s) | Severity | Before (Wave 5 Baseline) | After (Wave 5C Retest Verified) | Final Status |
|---|---|---|---|---|---|
| `IMM-001` | `@dialogue-designer` | Critical | `448/536` solo lines required `muted == false` | `147/542` (`49` each, strictly unprompted ambient); all Q&A/refusal/apology/boundary/grief/slice lines fire while muted | **`resolved`** |
| `IMM-002` | `@dialogue-designer` | Critical | `15` grief lines lacked witness/opt-out gates; `3` ritual-declined lacked `ritual_opted_out`; `130` lines lacked presence gate; `bnd_father_not_today` lacked post-Ch.4 gate | All `15` grief lines gated on witness/disclosure + opt-out; `3/3` ritual-declined gated on `ritual_opted_out`; exempt contexts check party or `at_camp`; `bnd_father_not_today` checks `corin_truth_faced == false` | **`resolved`** |
| `IMM-003` | `@dynamic-narrative` | Critical | `3` contradictory `at_camp && party_contains`; `11` solo-blocked `at_camp` callbacks; `grief_ritual_declined_respected` flag mismatch; `muted: false` on Beat 7 recall & `6` null offline lines | `0` contradictions; `11` camp memories widened to `any(party_contains, at_camp)` + camp radius; `flag.mort.aria.ritual_opted_out` aligned; `0` null fallbacks across `52/52` records | **`resolved`** |
| `IMM-004` | `@dialogue-designer`, `@prologue-designer`, `@interaction-designer`, `@creative-director` | Critical | Beat 1 solo `slice_first_contact` required `party_contains`; portable beacon hit fixed ruins; Slice roster jumped `1->3->1`; Beat 8 solo vs shared contradiction; `inter.*` Beat `3/4/9` drift | `slice_first_contact` uncoupled from `party_contains`; dedicated portable beacon lines in `crystal_contact`, `pro.puzzle.*`, & `slice_first_contact_portable`; `PLAYABLE_SLICE.md v1.1.0` aligned; Beat 8 lines harmonized; `inter.*` Beats `1–8` & map sketch aligned | **`resolved`** |
| `IMM-005` | `@ember-writer` | High | `老巴伦/Barren` collided between canonical East-Sector elder and Ember's father | Ember's father renamed to `老耿（Geng）` across `characters/ember/` & synced in `mortality/` (`0` `巴伦\|Barren` hits in `ember/`) | **`resolved`** |
| `IMM-006` | `@dialogue-designer` + writers/designers | High | `存档/原版/整合包/模组/世界线/稳态入库` in spoken/UI lines & prompts; `{relic_item_id}` raw; `"立刻透露第十三观测员秘密"` in `lyra/BEHAVIOR.md:41` | `0` jargon/secret hits across `9/9` prompt files and all companion/prologue/world/dynamic/interaction player-facing lines; `{relic_display_name}` used | **`resolved`** |
| `IMM-007` | `@romance-designer`, `@interaction-designer`, `@dialogue-designer` | High | `33` `rom.scene.*`, `2` `dlg.multi.*`, `18` `inter.*` `pair_private` lacked co-present exclusion; `3` `-> disabled_by_player` transitions & `awkward_reunion` `romance_enabled` missing | `0` unguarded `pair_private` records (`33/33`, `2/2`, `18/18` gated); `22` transitions per route incl. all `-> disabled_by_player`; `3/3` `awkward_reunion` require `romance_enabled: true` | **`resolved`** |
| `IMM-008` | `@animation-director`, `@interaction-designer`, `@lyra-writer` | High | Right-hand Lyra crystal (`mine_marker_torch_check`); nonexistent `左胯腰带环`; `prop.camp_lantern` on `stitch_notebook_firelight`; inverted Aria hands (`terrain_line_of_sight`); Lyra sleeve/hat star mismatch | All `5` visual continuity discrepancies fixed and verified 1:1 against `CANON.md` & `Aria-Trio.png` | **`resolved`** |
| `IMM-009` | `@quest-designer`, `@aria-writer`, `@ember-writer` | Medium | `aria` & `ember` `personal_chapters.json` exposed `不代演/世界线` rules in `cast_replacements`; `3` dual endings used 3rd-person `"两人..."` `offline_reply_zh` | `0` meta-rule `replacement_line_zh` in `aria`/`ember`/`lyra` `personal_chapters.json`; all dual-ending `offline_reply_zh` rewritten as in-scene beats/speech | **`resolved`** |
| `IMM-010` | `@worldbuilder` | Medium | `world/LORE_BIBLE.md:43` read `(Ashport Observatory)` | Updated to canonical `(Refraction Terrace)` (`0` `Ashport Observatory` hits) | **`resolved`** |

### 3. Non-Blocking Engineering Wiring Notes (Observed During Wave 5C Retest)

1. **Cross-Module Grief/Opt-Out Flag Aliases (Wave 6 Runtime Event Bus)**: `dialogue/*_lines.json` checks `flag.mort.grief_callbacks_opted_out` and `flag.disclosure.mort_<dead>_death.to_<self>`, `dynamic/memory_callbacks.json` checks `flag.dyn.pref.grief_callbacks_opted_out` and `flag.disclosure.companion_permanent_death_confirmed.to_<self>`, and `inter.refusal.opt_out_memorial_ritual` writes `flag.mort.target_ritual_opted_out` while dialogue/dynamic check `flag.mort.<c>.ritual_opted_out`. Runtime engineering (`runtime_mapping.md`) should map player opt-out / disclosure actions cleanly across those aliases (and normalize `lyra` memorial opt-out just like `aria`/`ember`).
2. **System Diagnostic Strings in `mortality/mortality_system.json` (`1540, 1650, 1708, 1827`)**: Four out-of-character engine recovery/settlement `fallback_line_zh` notifications (`"已按本存档..."`, `"同伴在本存档永久长眠"`) were left outside companion dialogue scope; consider wording these as UI/journal ledger strings before shipping.
3. **`pro.puzzle.mixed_triangulation` Portable Banner**: Its existing lines already avoid fixed-station ruin nouns cleanly, though adding a brief portable-beacon greeting variant matching `pro.puzzle.{aria,ember,lyra}` could further polish Returning Player transitions.

---

## Resume Audit (`2026-12-16T06:02Z` — Post-Batch 1–2 Independent Re-Audit)

- **Reviewer**: `@immersion-reviewer` (Strictly **READ-ONLY** on all production files; verified directly against disk files, `narrative-swarm/Aria-Trio.png`, `backend/aria/runtime/prompt_loader.py`, and a read-only run of `design/narrative-v1/validation/run_validation.py --mode full`).
- **Honesty & Scope Disclosure**: Zero human playtesting or live NeoForge 1.21.1 execution occurred. All counts and findings below come from direct file inspection, `PromptLoader` execution, and deterministic corpus checks on the Batch 1–2 workspace state (`#11`–`#22`).
- **Overall Resume Audit Result**: **CLEAN PASS (Updated `2026-12-16T06:05Z` post-`#29`) — All 11 findings (`IMM-001`..`IMM-011`) verified `resolved` (`0` open) with `PromptLoader.build_system_prompt(max_chars=8000)` `truncated=False` across all 3 companions (`aria` `7,492`, `ember` `7,521`, `lyra` `7,993` at 4 skills) and `run_validation.py --mode full` `PASS (exit=0)` (`20/20` negative fixtures, `74/74` acceptance cases).**

### 1. Independent Verification of Batch 1–2 Mandates

| Audit Target | Verified Result | Exact Disk Evidence |
|---|---|---|
| **1. Fourth-wall jargon (`本存档` / `本档` / `重读存档`) elimination in player-facing text** | **PASS** | **0** occurrences across all player-facing JSON fields (`player_warning_zh`, `fallback_line_zh`, `line_zh`, `overhead_bubble_zh`, `offline_lines`, `prompt_text_zh`, `silence_preferred_when_zh`, `acknowledgment_line_zh`, `label_zh`, `offline_reply_zh`, `replacement_line_zh`, `memorial_ritual_zh`, `callback_line_zh`, `offline_authored_template_zh`, `title_zh`, `player_visible_text_zh`) across `mortality/`, `prologue/`, `characters/`, `dynamic/`, and `dialogue/`. `mortality_system.json` and `prologue_quests.json` contain **0** occurrences anywhere (even in metadata/notes, while preserving `AriaWorldData.saveId` per-save isolation in `mortality_system.json` `source_of_truth.notes`). *(Non-player-facing metadata fields such as `outcome_or_purpose` and `player_verb.{observable_world_change_zh,later_consequence_zh}` still retain descriptive `本存档`/`本档` references in `dialogue/`, `dynamic/`, and `aria/`.)* |
| **2. Canonical `flag.mort.grief_callbacks_opted_out` end-to-end consistency** | **PASS** | **0** occurrences of deprecated `flag.dyn.pref.grief_callbacks_opted_out` across all production JSONs (`schemas/{id_manifest,adapter_mapping}.json` keep it solely as `deprecated_alias` metadata). Canonical `flag.mort.grief_callbacks_opted_out` verified across: `mortality_system.json` (`6/6` `mort.memorial.*` records, `18` refs); `dialogue/{aria,ember,lyra}_lines.json` (`15/15` `grief_*` records with `expected: false`, `0` duplicate predicates after `dlg.lyra.grief_ritual_declined_ok` dedup); `dialogue/multi_turn_scenes.json` (`dlg.multi.silence_after_companion_loss` `knowledge_gate.required_predicates`); `dynamic/memory_callbacks.json` (`6/6` `grief_echo` records in both `trigger_predicates` and `contradiction_check_predicates`, `12` refs); and `dynamic/dynamic_templates.json` (`dyn.tpl.memorial_tending_optional` `state_predicates` covering `adventure` + `hardcore`). |
| **3. Zero `author_only` secret leakage & `0` `360/13` math leak** | **PASS** | **0** hits of `world.secret.*`, `第十三观测员`/`第十三记星官`/`无风之镜`/`铜版肖像`, `灰炉镇主炉深井暗管`/`负四十层`/`导热暗管`, or `柯林故意`/`假图`/`塌方坑`/`小马丁`/`缄星院` across all **9** `characters/*/prompts/{SOUL,LORE,BEHAVIOR}.md` files (`aria/prompts/LORE.md:10` covers only `public_canon` disappearance; `aria/BEHAVIOR.md:27` `伪造` and `lyra/BEHAVIOR.md:14` `篡改` are system-rule safety prohibitions). `prologue/prologue_quests.json` contains **0** `360/13`, **0** `360/12`, and **0** `十三等分` strings; `pro.puzzle.lyra_rune_star`, `pro.node.crystal_contact`, and `pro.puzzle.ember_mechanism_repair` expose only the empirical `30.0°` vs `~27.7°` (`2.3°` offset) visual discrepancy. `pro.puzzle.mixed_triangulation` also adds `dlg.pro.puzzle_mixed_portable_intro` for portable-beacon parity, and `pro.node.crystal_contact` adds a silence beat. |
| **4. `Aria-Trio.png` visual continuity & `quest.lyra.ch08_ending_romance` alignment** | **PASS** *(with minor non-blocking notes)* | Cross-checked directly against `narrative-swarm/Aria-Trio.png`: Aria (`aria/prompts/LORE.md:12-13`, `CHARACTER_BIBLE.md:21-26`, `character_profile.json:63-75`) matches right-shoulder chestnut braid, navy cloak with throat star clasp, right-hip satchel, red-`X` map, brass compass; Ember (`ember/prompts/LORE.md:11`, `CHARACTER_BIBLE.md:30-41`, `character_profile.json:65-77`) matches forehead cyan-teal goggles, yellow scarf, left-chest star pin, center-right brass tool ring, right-hip pouch, left-thigh strap, left-hand boxy lantern, and `0` `老巴伦`/`Barren` (`老耿` consistent); Lyra (`lyra/prompts/SOUL.md:11` + `LORE.md:9`, `CHARACTER_BIBLE.md:21-27`, `character_profile.json:64-75`) matches right-front hat-band star, dark-teal-lined violet cloak, elbow-rolled cream sleeves with bare forearms, right-hip atlas, left-palm cyan cube crystal. `quest.lyra.ch08_ending_romance` (`dlg.lyra.ch08_rom_02` + `dyn.mem.lyra_ch08_romance_closure.factual_summary_zh`) now reads `"安顿好自书星图扉页"`, reconciling all 3 Ch.7 choices (`cosign`, `erase_seal`, `keep_closed`). |
| **5. Ember em-dash cadence & blind-test spot check** | **PASS** | `ember_lines.json` `——` in `line_zh` dropped from `48/181` (`26.5%`) to **`5/181` (`2.8%`)** (`aria_lines.json` `3/179`, `lyra_lines.json` `6/182`, `multi_turn_scenes.json` `2/24` scenes / `0` turns); `ember/personal_chapters.json` (`3/61` spoken lines) and `side_quests.json` (`0/43`) match. `blind_test_b.md` (#1, #2, #8, #24) matches `ember_lines.json` verbatim with voice distinction intact. *(No human blind test or live playtest run.)* |
| **6. `PromptLoader.build_system_prompt` budget & truncation audit** | **PASS** *(re-verified post-`#29`)* | Post-`#29` (`@aria-writer`), `aria/prompts/{BEHAVIOR,SOUL,LORE}.md` tightened to `2,280 + 1,000 + 833` raw chars (`2,279 + 999 + 832` stripped); `PromptLoader.build_system_prompt(max_chars=8000)` now returns **`5,358`** chars (`0` skills, `truncated=False`) and **`7,492`** chars (`4` skills, `truncated=False`, `508` chars headroom), matching Ember (`7,521`) and Lyra (`7,993`), with all 7 warm exemplars, all 4 `[SITUATIONAL SKILLS]`, `0` `模组`, `0` `——`, and `0` `author_only` secrets intact. (`IMM-011` **closed**.) |

### 2. `IMM-011` Resolution & Re-Verification (`2026-12-16T06:05Z` post-`#29`)

#### `IMM-011` — Aria `PromptLoader` Overflow (`resolved`)
- **Severity**: `High` *(parallels `@creative-critic` `CRIT-024` and `@gameplay-reviewer` `GP-013`)*
- **Owner**: `@aria-writer`
- **Target Files**: `design/narrative-v1/characters/aria/prompts/{BEHAVIOR.md,SOUL.md,LORE.md}` (evaluated via `backend/aria/runtime/prompt_loader.py`)
- **Prior Defect (`06:02Z`)**: `aria/prompts/` totaled `7,578` raw chars (`BEHAVIOR` `4,084` + `LORE` `1,812` + `SOUL` `1,682`), overflowing `PromptLoader.build_system_prompt(max_chars=8000)` at both `0` skills (`8,823` -> `8,015` truncated) and `4` skills (`10,957` -> `8,015` truncated), slicing Example 2 and dropping Examples 3–7 plus all `[SITUATIONAL SKILLS]`.
- **Verified Post-`#29` Resolution (`06:05Z`)**:
  - `BEHAVIOR.md` trimmed to `2,280` chars (`2,279` stripped), `SOUL.md` to `1,000` chars (`999` stripped), `LORE.md` to `833` chars (`832` stripped).
  - Direct `PromptLoader.build_system_prompt` execution verified **`5,358`** chars (`0` skills, `truncated=False`) and **`7,492`** chars (`4` skills `['exploration', 'equipment', 'survival', 'progression']`, `truncated=False`, `has_policy=True`, `has_skills=True`).
  - Verified all 9 J1/behavior rules and all 7 warm Aria exemplars intact (incl. Example 3 guilt-free refusal, Example 4 craft-silence, Example 5 untrusted-data book fence, Example 6 `detail_requested` steps, Example 7 bubbles); `SOUL.md` keeps barley flatbread / mugwort tea / tilted-wolf doodles (`0` `——`); `LORE.md` keeps `Aria-Trio.png` visual continuity and `public_canon` isolation (`0` `author_only` secrets, `0` `模组`, `0` `存档`/`本档`, `0` `盐队`). **Status: `resolved`.**

### 3. Non-Blocking Editorial & Continuity Watch Items

1. **`prologue/PROLOGUE_DESIGN.md:215`**: Design prose still quotes `同伴会坦诚说「本档未实测」`, whereas `prologue_quests.json` and `dialogue/*_lines.json` player-facing lines already avoid `本档` (`手头没测过` / `眼下这片世界查不到`).
2. **`characters/lyra/personal_chapters.json` (`quest.lyra.ch08_ending_romance:scene_direction.blocking_notes_zh` & `ch08_unwritten_thirteenth_star`)**: Player-facing `dlg.lyra.ch08_rom_02` and `dyn.mem.lyra_ch08_romance_closure.factual_summary_zh` cleanly match all 3 Ch.7 outcomes (`安顿好自书星图扉页`), while non-player-facing `blocking_notes_zh` still references ink stains from rewriting the frontispiece (`指腹还沾着一点改写扉页留下的蓝黑墨渍`).
3. **`characters/ember/character_profile.json:69`**: `society_emblem_placement_zh` writes `"四角金星"` instead of canonical `"四芒金星"` (`CANON.md`, `ember/CHARACTER_BIBLE.md:35`, `ember/prompts/LORE.md:11`).
4. **`characters/lyra/prompts/LORE.md`**: Places only the right-hip atlas detail in `LORE.md:9` while full `Aria-Trio.png` attire sits in `SOUL.md:11` (`PromptLoader` sits at `7,993/8,000` chars with 4 skills, leaving 7 chars of headroom).

### 4. Offline Validator Verification (Read-Only Run, Post-`#29`)

- `.venv/bin/python design/narrative-v1/validation/run_validation.py --mode full --report-dir .../scratch/val_report_final --verbose` -> **`PASS (exit=0)`**: `12` schemas (`errors=0`), `2` schema examples (`passed=True`), `27` production JSON files (`schema_errors=0`), `1,417` production records (`graph_state_errors=0, warnings=0, deferred_refs=0`), `8` positive mini-corpus records (`errors=0`), `20/20` negative fixtures caught, `74/74` acceptance cases passed.

