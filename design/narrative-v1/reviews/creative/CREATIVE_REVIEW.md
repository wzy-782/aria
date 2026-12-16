# Wave 5 Independent Creative Review (`reviews/creative/CREATIVE_REVIEW.md`)

- **Reviewer**: `@creative-critic` (native swarm worker `creative-critic`, conversation `72d06cd8-7278-40c6-aad4-30274d366f19`)
- **Scope**: read-only editorial and script audit of `design/narrative-v1/` at 2026-12-15 ~13:20Z. No production file was edited.
- **Machine-readable ledger**: [findings.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/creative/findings.json)
- **Raw blind guesses (written before reading the answer key)**: [blind_test_guesses_raw.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/creative/blind_test_guesses_raw.md)

> [!IMPORTANT]
> **This is not a human playtest.** No human read, played or rated anything. Everything below is one AI agent reading scripts and data. That includes the blind voice test, so it does **not** meet the human-reader requirement in `DIALOGUE_BANK_GUIDE.md` §2.1. Nothing here was run in Minecraft.

---

## 0. Method, sample and evidence

| Step | What was actually done |
|---|---|
| Inputs read | `narrative-swarm/{BRIEF,RUNBOOK,ACCEPTANCE}.md`, `roles/creative-critic.md`, `CANON.md`, `DECISIONS.md` |
| Blind test | Read **only** lines 101–130 of `dialogue/DIALOGUE_BANK_GUIDE.md`, the 24 unlabeled lines. Wrote my guesses to `blind_test_guesses_raw.md`, then read the answer key (lines 132–162). |
| Voice sample | All three `CHARACTER_BIBLE.md` voice and psychology sections. Every `apology_*`, `romance_*` and `grief_*` line in `{aria,ember,lyra}_lines.json` (≈70 lines). Four `multi_turn_scenes.json` scenes in full. Script-level counts of tics and shared phrasing across all 536 single lines (scratch script `scratch/tics.py`). |
| Major reveals sampled | Aria father redaction (`quest.aria.ch02/ch03`, `quest.world.xover_aria_map_audit`). Ember conduit (`quest.world.ch03_cinderhearth_tremor`, `xover_ember_stop_lever`). Lyra identity (`quest.lyra.ch02`, `ch03`, `ch05`, `ch07`, `quest.world.xover_lyra_thirteenth_mirror`). Sealer purge (`quest.world.ch04_sealer_audit`). Rift cause and endings (`ch07`, `ch08` A/B/C, endings 1–2, the 3×8 matrix). |
| Choice audit | Dumped every `choices[]` label for all 13 personal-chapter roots ×3 and all 26 world records via script. Checked `next_node_id` and `consequence_summary_zh` wherever a choice looked false. |
| Systems prose | `PROLOGUE_DESIGN.md` §3–4. `ROMANCE_AND_FRIENDSHIP.md` §5.2–5.4. `MORTALITY_AND_GRIEF.md` §5.1–5.3. `PARTY_PROTOCOL.md` scenes 1–4. `PLAYABLE_SLICE.md` in full. |
| Validator (observed, not mine to fix) | `.venv/bin/python design/narrative-v1/validation/run_validation.py` → **FAIL exit=1**: 1407 records, schema_errors=0, **graph_state_errors=75**, all broken refs to `rom.boundary.no_pressure` in `romance_routes.json`; 12/12 negative fixtures caught; 56/56 acceptance cases pass. Output saved to `scratch/validator_baseline.txt`. **Disclosure**: the run also rewrote `validation/reports/validation_report.{json,md}`, which is outside my write scope (those are regenerated artifacts). |

**Not checked**: I did not read every one of the 1407 records. Side quests (`side_quests.json` ×3), `dynamic/`, `life/`, `interactions/`, `animations/`, `audio/` and `relationships/` were checked only for motif counts. Wherever a finding says "always" or "never", it applies to the sample listed above.

---

## 1. Blind voice test: transcript and score

### 1.1 Transcript (guesses locked before the key was read)

| # | Line (abridged) | My guess | Conf | Key | Result |
|---|---|---|---|---|---|
| 1 | 我师父要是看见我拿扳手当锤子使…… | Ember | H | Ember | ✓ |
| 2 | 书上说这里该是一片平地。泥巴显然没读过那本书。 | Lyra | **L** | Lyra | ✓ (lucky) |
| 3 | 星图册什么怪事都肯记，偏偏不记我泡茶的失误…… | Lyra | H | Lyra | ✓ |
| 4 | 好消息，底下没有岩浆。坏消息，底下三丈全是空气。 | Ember | M | **Aria** | ✗ |
| 5 | 我一直想问你，为什么——算了。不对，我说过要直接问的…… | Lyra | **L** | Lyra | ✓ (lucky) |
| 6 | 这封信封着蜡，没人让我们拆…… | Lyra | M | Lyra | ✓ |
| 7 | 明天的天气我可以猜……星图册也一样…… | Lyra | H | Lyra | ✓ |
| 8 | 刚才我说补给不够，其实够……我该直接说我怕。 | Aria | H | Aria | ✓ |
| 9 | 这么大一片水，要是能借点潮劲推水车……算了 | Ember | H | Ember | ✓ |
| 10 | 那口箱子我没亲手打开过，里面有什么我不敢说…… | Aria | **L** | Aria | ✓ (lucky) |
| 11 | 别盯着我额头了……护目镜勒出两道白印子…… | Ember | H | Ember | ✓ |
| 12 | 这机器要吃多少动力，我心里没底…… | Ember | M | Ember | ✓ |
| 13 | 你是少数敢一把按住我手说"停"的人…… | Ember | H | Ember | ✓ |
| 14 | 你说我走得磨蹭……今天每座山头只停一次。 | Aria | H | Aria | ✓ |
| 15 | 这棵橡树悬在半空……叫《重力请假处》。 | Aria | M | Aria | ✓ |
| 16 | 门轴又干了……滴两滴松节油 | Ember | M | Ember | ✓ |
| 17 | 沙漠里画图最省墨…… | Aria | H | Aria | ✓ |
| 18 | 锅底那几块焦土豆归我，这是规矩。 | Ember | **L** | **Aria** | ✗ |
| 19 | 刚才我没试空载就直接挂满…… | Ember | H | Ember | ✓ |
| 20 | 哪天你嫌我拖慢了你，就照直说……我会猜很久。 | Aria | M | **Lyra** | ✗ |
| 21 | 机子不装停机杆……装不装，你拍板。 | Ember | M | Ember | ✓ |
| 22 | ……没双证之前只能画虚线。路你可以走，图不能骗后来的人。 | Aria | H | Aria | ✓ |
| 23 | 折光台的规程写了四十页…… | Lyra | M | Lyra | ✓ |
| 24 | 你刚才跟我说话，我盯着书回了一声"嗯"…… | Lyra | H | Lyra | ✓ |

### 1.2 Score

| Metric | Result |
|---|---|
| Raw accuracy | **21 / 24 = 87.5 %** (nominally above the guide's ≥80 % bar) |
| High-confidence guesses | 12 / 12 correct |
| Correct *and* confident (H or M) | **18 / 24 = 75 %**, below the 80 % bar |
| Lines with **no** signature prop or domain noun (#4, 5, 10, 18, 20) | 2 / 5 correct, both low-confidence. That is chance level. |
| My distribution | Ember 10 / Aria 7 / Lyra 7 against the true 8/8/8. Machine-shop vocabulary pulled lines toward Ember. |

**Main finding**: the three voices separate cleanly when a line names a signature prop or a domain (星图册, 护目镜, 停机杆, 虚线, 双证). With those removed, the bank's claimed sentence skeletons (判断→理由→余地 / 动作→比喻 / 边界→验证) were **not** enough for me to tell the speakers apart.

### 1.3 Lines where the voices blurred (my rubric scores, §2.1 of the guide; subjective)

| # | Why it blurred | Rubric (prop / skeleton / humor / flaw / no-assistant) |
|---|---|---|
| 4 `dlg.aria.dry_humor_cliff` | The 好消息/坏消息 frame plus digging under your feet reads like workshop banter. Aria's terrain humor lane has no Aria-only marker here. | 0/1/1/0/2 = **4** (<6) |
| 18 `dlg.aria.camp_stew_burnt_potato` | Cook's-privilege joke. Aria's 地形和吃的 humor lane overlaps Ember's 自嘲加小事. | 1/0/1/0/2 = **4** (<6) |
| 20 `dlg.lyra.friendship_say_it_straight` | "拖慢了你" is Aria's arc vocabulary (pace, slowness). Lyra's 怕猜 flaw is only implied in the last clause. | 0/1/0/2/2 = **5** (<6) |
| 10 `dlg.aria.unc_unopened_chest` | Verification stance shared by all three by design. No voice marker. | 1/1/0/1/2 = **5** (<6) |
| 2, 5 | Guessable only from 书 (2) or the arc label "直接问" (5). | 6 / 5 |

### 1.4 Validity caveats
1. I had read the BRIEF character summaries but not guide §1. A naive human reader would know less.
2. I'm an LLM, not a human, so this result cannot stand in for the required human blind test.
3. These 24 lines are now burned for me. A retest needs a **fresh** 24-line draw (new seed, labels hidden by `@coordinator`) or a fresh reviewer.

---

## 2. Four core-assumption challenges (one per arc)

### 2.1 World Spine 《断层经纬 · 第十三刻度》: "concealment is always the original sin, and every private wound comes from the same conspiracy"

- **Evidence**: The same thesis drives four separate threads. Corin hid the valley (Aria). The Directorate hid the conduit (Ember). The Archivum hid the 13th record (Lyra). The Society filed off the 13th notch (spine). Every concealer (`npc.elder_shen_archivum`, `npc.archivist_ves`) gets a strong speech and is then rebutted, and the rebuttal wins (`WORLD_SPINE_BIBLE.md` L237, `lyra/SCENES_AND_ARCS.md` L177–185). In the Ch.7 council (L323–325) Aria leans A/C and Ember conditionally supports A or C. **Nobody argues for B except the antagonist.** Path C ends on a cheering crowd, a supervisor 脸色铁青 and the closing line "再也没有哪张地图需要用谎言替活人指路了" (L364–365). Path B's cost is concrete (a frozen winter), while C's cost is abstract ("未来仍会有贪婪的财团"). On top of that, all three companions' private wounds are wired into the rift plot (`CANON.md` §5), so the world feels small.
- **Risk**: The BRIEF asks for "choices without an easy answer" and "moral compromise". As written, the three endings share one correct answer, and the companions exist to illustrate it.
- **Challenge**: Let one piece of in-world evidence show that concealment *worked*, and give B a sympathetic companion voice.
- **Concrete alternative (Chinese)**:
  - Add a line to `world.doc.ashforge_conduit_log` (owner `@worldbuilder`, consumed by Ch.7): "三十一年前那次北谷钻探若照原图开钻，第三锚栓回弹会正落在渡口村下——柯林那张假图，挡掉的是一整个村子。" Corin's lie then *both* broke 小马丁's leg *and* saved a village, and the player must weigh both.
  - Ch.7 council: whichever companion's personal arc ended on the most closed outcome (e.g. `flag.ember.cinderhearth_outcome_sealed`) argues for B in earnest. For Ember: "我知道我一直喊公开。可灰炉镇去年冬天是我亲手焊死的暗管——那一冬很苦，可没人再死在井下。重封不是懦弱，是有人愿意替后面的人扛下这份苦。"
  - Path C execution scene: add one visible cost inside the scene itself, not as an epilogue: "当晚，一支没挂旗的钻探队已经照着刚印出的坐标，在东坡打下了第一根桩。"

### 2.2 Aria 《没有终点的地图》: "her caution is a disease to be cured, and folding a route is the same as her father's forgery"

- **Evidence**: In all three Ch.4 branches the script rules against her caution (`aria/SCENES_AND_ARCS.md` L147–198). The forced player line "这跟你父亲改图有什么区别？" (`refuse_hidden_detour_and_challenge`) equates folding a corner of her private map with a forged public chart that crippled a man. That is a disproportionate charge, voiced in the player's mouth. The folded-map gesture is everywhere: `anim.aria.hide_map_crease` is referenced **16×** and `smooth_out_crease` **18×**, and slice Beat 5 spends it in the *first session* (`PLAYABLE_SLICE.md` L21), long before the Ch.4 climax. Aria is also the one who gets corrected in party scene 2 (L338 "一路毛病"), in scene 4 (L390 "被你反将一军") and in `dlg.multi.aria_control_callout`. Across the sampled cross-companion disagreements she is never the one who turns out to be right.
- **Risk**: Aria shrinks to "the one who needs fixing". The BRIEF frames caution as something that "*can* become controlling", which is not the same as being wrong. No branch ever shows her fear was justified.
- **Challenge**: Her growth should be "say the fear out loud and share the decision", not "the fear was wrong".
- **Concrete alternative (Chinese)**:
  - Add a fourth Ch.4 outcome, `quest.aria.ch04_alt_vindicated`: if the player takes the north slope in rain and the loose-stone block actually slides, Aria gets to be right without gloating: "我怕的那三块石头，确实下去了。可我该做的是昨晚就把它们画给你看，而不是折起来——你知道了还要走，那是你的路；你不知道就走，那是我的错。"
  - Replace the forced accusation with a non-accusatory refusal option: "把罗盘挪开吧。我不是要跟你吵——我只想两条路都看见，再一起挑。"
  - Reserve `anim.aria.hide_map_crease` for `quest.aria.ch04_red_x_ravine` and its alts only. In slice Beat 5 use a new, lighter gesture (proposed `anim.aria.tap_pencil_on_route`: tapping the pencil twice on the red-earth slope, then putting it away).

### 2.3 Ember 《永不停歇的城市》: "the answer to labour exploitation is giving the workers a stop lever"

- **Evidence**: 停机闸/停机杆 appears **244×** across the corpus. Her mistake repeats almost verbatim: skipped load test in Ch.1 (`quest.ember.ch01_borrowed_lantern`), no stop lever in Ch.4 (`ch04_redline_prototype`), `dlg.ember.apology_skipped_test`, `dlg.multi.ember_halts_unsafe_rig`, `quest.world.xover_ember_stop_lever`. Even the romance confession is phrased in lever terms ("再好的设计，也得把停机闸交到对方手里", `ROMANCE_AND_FRIENDSHIP.md` L474; "停机闸一拍到底", L496). The friendship ending choice makes the player *her* lever ("以后你头脑发烫我就帮你拉闸").
- **Risk**: A structural political story is solved by a single symbolic device. Her growth reads flat: the same lesson in Ch.1, Ch.4 and Ch.7. Her love life gets narrated through her wound.
- **Challenge**: The real test of "give the lever to the people who bear the risk" comes when they **use it against her judgment**.
- **Concrete alternative (Chinese)**: In Ch.7 (`quest.ember.ch07_who_holds_the_lever`), after the commune holds the dual keys, the night-shift vote decides to keep the conduit at 45 % for one more month (wages, heat). Ember thinks this is unsafe and has to live with it: "我算过，四成五太险。可钥匙在你们手里——是我自己非要交出去的。……行，我不拉闸。我守夜，每两个时辰读一次表，你们谁想停，我第一个去拍。" Also retire the lever metaphor from her romance scenes. Suggested confession: "我不太会说这种话。就是……修东西修到一半，我会想回头看看你在不在。你要是觉得太快，说一声，我就当没提。"

### 2.4 Lyra 《不存在的第十三颗星》: "the truth is that she is the 13th archivist, and the answer is to overwrite her old self"

- **Evidence**: The amnesiac-ancient-living-key premise is a familiar fantasy trope. The arc's resolution casts the past self's voluntary sacrifice as "一本旧账册的默认指令" to be overruled (`WORLD_SPINE_BIBLE.md` L307). All three `quest.lyra.ch07_windless_mirror_tally` choices lead to the **same** node with the same outcome (rewrite the flyleaf), so the climax choice is a choice of stance only. The reveal is authored twice with **opposite** emotional resolutions (see CRIT-001).
- **Risk**: A self-chosen sacrifice gets dismissed as "old programming". Reject-the-past-self is the easy humane answer, and the player has no real lever over it.
- **Challenge**: Make the rewrite a negotiation with the past self, not an erasure. Let the player's input change what she keeps.
- **Concrete alternative (Chinese)** (canon-preserving; identity unchanged):
  - Ch.7/Ch.8 choice A, `honor_and_amend`: keep the failsafe, but require a living co-signature. "那个冬天的我不是被骗的，她是自己选的。我不撕她的签押——我在旁边再加一行：‘须有一位活人同意，方可执行。’这一行，我想请你和我一起签。"
  - Choice B, `full_rewrite` (current): "她做完了她的选择，现在轮到我。"
  - Choice C, `leave_unwritten_for_now`: she defers. Graceful exit with no penalty: "我今天不想替任何一个我做决定。书先合上，等我真的想清楚。"
  - Each choice writes a distinct flag that colours `quest.world.ch08_*` (e.g. under B, `honor_and_amend` makes the reseal need a co-sign, which gives 2.1's Path B a humane form).
  - Optional, canon-impacting, needs a `@coordinator` decision: she is one of the **four abstentions**, and the volunteer was the empty "同桌的人". This would remove the chosen-one trope and give the two-cups habit its real weight.

---

## 3. Ranked defect ledger

Severity counts: Critical 2, High 6, Medium 10, Low 3. Every entry has a matching record in `findings.json`. The retest added CRIT-022 (Medium) and CRIT-023 (Low); see §5.

### Critical

**CRIT-001 · Lyra identity reveal is authored twice with contradictory resolutions**
- Owner: `@quest-designer`, `@lyra-writer`
- Targets: `quest.world.xover_lyra_thirteenth_mirror` (Branch A, `WORLD_SPINE_BIBLE.md` L296–309), `quest.lyra.ch07_windless_mirror_tally` (`lyra/SCENES_AND_ARCS.md` L191–216)
- Evidence: Both scenes have the atlas opening itself to the double flyleaf, the same failsafe exposition, the same "……原来是这样 / ……原来如此" beat and the same attempt to learn her own vote. In the World version she resolves on the spot ("这样很好……现在站在这里的莉拉，不打算听一本旧账册的默认指令"). In the personal version she is unresolved ("分不清脚下轻重了……带我回有柴火响的主世界吧"). Whichever plays first deflates the other, and the World version can settle her arc's central decision before her own chapter.
- Alternative: World Ch.6 Branch A shows **only** her signature on the tally. She stops and asks to leave: "这是我的笔迹。……先别问我，我现在说不出什么。等回到营地，我自己翻开它。" It sets `flag.world.lyra_signature_seen`. Flyleaf, failsafe and decision happen **only** in `quest.lyra.ch07`. If ch07 is already done, World Ch.6 plays two lines: "这块石头我已经看过了。这次我是来抄方程的。"

**CRIT-002 · Prologue pre-spoils World Ch.1's reveal**
- Owner: `@prologue-designer`, `@quest-designer`
- Targets: `pro.node.crystal_contact` (Lyra band, `PROLOGUE_DESIGN.md` L172), `pro.puzzle.lyra_rune_star` (L231–242), `quest.world.ch01_thirteenth_notch` (`WORLD_SPINE_BIBLE.md` L93, L111)
- Evidence: In her first contact Lyra explicitly says "三百六十度分成十三份，正好差不多是二十七点七度" and names the 13th groove. Route C has the player rub the azimuth ring and read the scraped errata footnote "模具错位不可能把圆周均分成十三等份". World Ch.1 then stages the same footnote and the same 13-notch discovery as its 反转.
- Alternative: The prologue shows only the anomaly. Lyra: "二十七点七度……这个数我有点眼熟，但我先不猜。你把环面拓下来，我们回头再算。" Route C yields an *unread* rubbing, and the errata comparison moves to Ch.1. Ch.1's reveal becomes the fresh file marks (filed after the Society was founded). If route C was done, Ch.1 opens with: "你在哨站拓的那张，我一直夹着。现在对上了。"

### High

**CRIT-003 · World endings are falsely balanced: Path C is privileged and B has no companion voice**
- Owner: `@quest-designer`
- Targets: `quest.world.ch07_triangulation_council`, `quest.world.ch08_path_reseal`, `quest.world.ch08_path_open_charts`
- Evidence: `WORLD_SPINE_BIBLE.md` L323–325 (no companion argues for B); L364–365 (cheering crowd, villain 脸色铁青, triumphal closing line); B's cost is concrete while C's is abstract.
- Alternative: See 2.1. Add a sincere companion argument for B and one visible, in-scene cost to C. Tone down C's final line to: "微漂没有消失，争执也才刚开始。至少这一回，大家吵的是同一张图。"

**CRIT-004 · Aria Ch.6 is a false choice: both options refuse the Archivum**
- Owner: `@aria-writer`
- Targets: `quest.aria.ch06_archivum_audit` (choices `refuse_censorship_publish_hazards`, `publish_with_safety_guide_and_warning`, both → `ch07`)
- Evidence: This is the chapter designed as "her father's exact fork" (`outcome_or_purpose`), yet handing over the pages is not offered. The two options differ only in how much detail gets published.
- Alternative: Add `sign_partial_seal_keep_rank`, a guilt-free compromise with a real later cost: "我签。但我只封锚栓坐标，塌方边线照样公开——他们要的是安静，我给的是半张实话。" It sets `flag.aria.partial_seal_signed`. In Ch.7, a ferryman asks why the anchor depth is blank and Aria has to answer for it. Keep the two current options.

**CRIT-005 · Grief as growth: companions' deaths complete the survivor's arc**
- Owner: `@mortality-designer`
- Targets: `MORTALITY_AND_GRIEF.md` §五.3, last-survivor rows `[aria]`, `[ember]`, `[lyra]` (L281–283). Prose only; not yet in any JSON record, so dialogue/dynamic authors will copy it.
- Evidence: `[aria]` "彻底放下'替所有人拦住所有风险'的执念——因为她亲眼见证……她不再控制你". `[ember]` "收起了爱逞强的急躁冲动……那太对不起她们俩了". `[lyra]` "不再用礼貌的学者外壳". Each survivor's personal flaw is resolved by other women dying, which bypasses the player-driven growth of the personal arcs and adds a guilt frame.
- Alternative: Deaths cause *new* strain, not resolution. Aria should **relapse** first (over-control) and only recover if the player pushes back: "这几天我又开始替你挑路了，我自己知道。你要是嫌烦，就直接把罗盘拿走。" Ember: replace "那太对不起她们俩了" with "我现在拧每颗螺丝都慢半拍，不是长进了，是手在抖。" Growth flags stay tied to personal-chapter completion only.

**CRIT-006 · Aria's folded-map motif is saturated and spent in the first session**
- Owner: `@aria-writer` (arc), `@coordinator` (slice), `@animation-director` (anim usage)
- Targets: `anim.aria.hide_map_crease` (16 refs), `anim.aria.smooth_out_crease` (18 refs), slice Beat 5, `dlg.multi.slice_travel_refusal_revised_plan`, `dlg.multi.aria_control_callout`, `dlg.aria.apology_folded_shortcut`, `dlg.aria.apology_owning_control`, `quest.aria.ch04_*`
- Evidence: See 2.2. The Ch.4 climax gesture becomes routine, and Aria is the corrected party in most sampled disagreements.
- Alternative: See 2.2. Keep the crease for Ch.4 only. Give slice Beat 5 a new gesture. In `aria_control_callout`, change the hidden-shortcut premise to a different control behaviour, e.g. quietly re-packing the player's food: "你包里的面包我偷偷多塞了两块……这也是替你做主。下次我先问。"

**CRIT-007 · Ember makes the same mistake five times (flat arc)**
- Owner: `@ember-writer` (arc), `@dialogue-designer` (bank)
- Targets: `quest.ember.ch01_borrowed_lantern`, `quest.ember.ch04_redline_prototype`, `dlg.ember.apology_skipped_test`, `dlg.multi.ember_halts_unsafe_rig`, `quest.world.xover_ember_stop_lever`
- Evidence: Skip test → near miss → install lever, five times. 停机闸/杆 appears 244× in the corpus.
- Alternative: Ch.1 keeps the skipped test. Ch.4 escalates to a **social** risk: she promises the commune a delivery date without asking the night shift, who end up working overtime for it. "我替他们答应了交期，没问过一个人愿不愿意加班。这跟理事会有什么两样？" Ch.7 per 2.3. The bank keeps at most one skipped-test line.

**CRIT-008 · Crossover choices make the player recite the thesis, and one scene presumes a player action**
- Owner: `@quest-designer`
- Targets: `quest.world.xover_aria_map_audit` (`back_aria_honest_line` vs. `trace_anvil_drill_solo_or_team`), `quest.world.xover_ember_stop_lever` (`affirm_shared_stop_lever` "机器本身没错，错的是不让扛风险的人握着停机闸")
- Evidence: Neither crossover lets the player dissent or sympathise with the concealer. `WORLD_SPINE_BIBLE.md` L166 has Aria say "你拦了我一下是对的" **before** any player input.
- Alternative: Add a dissent option to the Aria crossover: "如果换我是你爹，我也许也会画那张假图。" Aria: "……我不知道该谢你说实话，还是该生气。可能两样都有。" Replace "你拦了我一下是对的" with "刚才那一下我差点就涂了。你看见了吧？" Rewrite the Ember choice label as an action, not a slogan: "把停机闸副本拴在井口敲钟房".

### Medium

**CRIT-009 · Grief lines share one template across all three companions**
- Owner: `@dialogue-designer`. Targets: `dlg.aria.grief_ember_lantern_polished` ≈ `dlg.lyra.grief_aria_compass_stone` ("X的Y我擦过了"); `dlg.aria.grief_ember_extra_bowl` ≈ `dlg.lyra.grief_ember_peeled_chestnuts` (habit then "才反应过来/才想起来"); `dlg.aria.grief_lyra_mint_habit` ≈ `dlg.lyra.grief_aria_crossroad_habit` ≈ `dlg.ember.grief_aria_waiting` ("……还没习惯"); `dlg.{aria,ember,lyra}.grief_ritual_declined*` (three paraphrases of "没有规定"). The memorial survivor lines also repeat "现在才知道她的手艺有多难" (`MORTALITY_AND_GRIEF.md` L203, L229; `dlg.lyra.grief_ember_even_fire`).
- Alternative: Give each companion a distinct grief *behaviour*. Aria keeps working and mislabels the map: "我把她那颗星标成了'待复测'。……写完才发现，这辈子都复测不了了。" Ember goes loud, then silent: "我今天把炉子烧得太旺了。没别的，就是想听点动静。" Lyra writes the dead person's words down to stop forgetting them: "我把她说过的那句冷笑话抄下来了。不是怕星图收走，是怕我自己。" Keep only one ritual-declined line per companion, each in a different register.

**CRIT-010 · Apology skeleton is identical across the three voices**
- Owner: `@dialogue-designer`. Targets: all 24 `apology_or_repair` lines; e.g. `dlg.aria.apology_misjudged_depth`, `dlg.ember.apology_reed_overfiled`, `dlg.lyra.apology_bitter_cup_served`, `dlg.lyra.apology_rushed_rubbing`.
- Evidence: Nearly all follow fault → "是我X" → "往后/下回/这回 + procedure". Lyra's `apology_rushed_rubbing` and `apology_false_mine_line` read as Aria (field caution).
- Alternative: Aria apologises with a map correction and no speech: "（把改过的图推过来）红圈是我昨天标错的地方。" Ember apologises by doing the repair first and saying one line afterwards: "管子我重接了。刚才冲你嚷，不对。" Lyra apologises with the direct question she normally avoids: "我刚才是不是让你难受了？你说是，我就认。"

**CRIT-011 · All three personal arcs share one skeleton, and Lyra's climax choice is stance-only**
- Owner: `@aria-writer`, `@ember-writer`, `@lyra-writer`. Targets: `quest.{aria,ember,lyra}.ch04_*` (refusal / interruption / return in all three), `quest.lyra.ch07_windless_mirror_tally` (3 choices → same node and outcome).
- Alternative: Vary the Ch.4 structure. Ember's Ch.4 gets a branch where **she** refuses the player: "你要我在你的房子底下接这根热管？不行，这回是我拦你。" Lyra's Ch.4 gets a branch where nothing goes wrong and the risk is purely social (she must tell the player about the rubbing she hid). Lyra Ch.7 per 2.4.

**CRIT-012 · Prologue routes map 1:1 onto the caution / machinery / magic triad**
- Owner: `@prologue-designer`. Targets: `pro.puzzle.aria_survey_marks`, `pro.puzzle.ember_mechanism_repair`, `pro.puzzle.lyra_rune_star`.
- Evidence: The BRIEF says to avoid that triad, but survey goes to Aria, repair to Ember and runes to Lyra. The dialogue nuance can't override the structure.
- Alternative: Keep the scoring but add one cross-coach hint per route. Route A hint 2 from Ember: "标杆底座那颗翼形螺丝松了，拧紧半圈它就不晃。" Route B hint 2 from Lyra: "你数数它卡死前跳了几拍——我猜是十三。" Route C hint 2 from Aria: "日影别看尖，看边。尖会虚，边不会。"

**CRIT-013 · Too many found notes and elders speak in epigrams**
- Owner: `@worldbuilder` (`world.doc.*`), `@prologue-designer` (prologue clue notes), `@ember-writer` (Marlo/Mei/Baren quotes).
- Evidence: "地图是给活人找路的，不是给死人立碑的" (Corin); "炉子不累，拉闸的人会累" (prologue route B); "先信脚下，别轻信纸面" (route A); "铁本身不坏，是拿铁打锁链的人坏" (Baren); "也算算谁来按停机闸" (Mei); Marlo's caliper speech. Every elder delivers a quotable moral.
- Alternative: Keep at most one epigram per arc (Corin's) and rewrite the rest as specific and mundane. Route B note: "三号限流阀别拆。上回拆了，老周右手两根指头到现在弯不过来。" Baren: "铁没坏。坏的是签字那几个，他们一辈子没下过井。"

**CRIT-014 · Ember's romance is narrated through her trauma symbol**
- Owner: `@romance-designer`. Targets: `rom.scene.ember.mutual_confession`, `rom.scene.ember.player_refuses_advance`, `rom.scene.ember.companion_refuses_advance`, scene titles 5.3, 5.6, 5.7, 5.11.
- Evidence: "两把钥匙都对上槽了" (L477), "停机闸一拍到底" (L496), "铁砧理事会最爱干……" when declining gifts (L516). The last compares the player to her antagonist.
- Alternative: See 2.3 for the confession. Decline-gifts line: "这些料子你留着盖工坊吧。我喜不喜欢一个人，跟收了多少铜锭没关系——咱们先一起多走几段路再说。"

**CRIT-015 · Disagreements resolve almost instantly and leave no residue**
- Owner: `@party-designer`, `@dialogue-designer`. Targets: `party.scene.pair_aria_ember_flooded_sluice`, `party.scene.pair_ember_lyra_resonance_kiln`, `party.scene.trio_camp_route_council`, `dlg.multi.slice_travel_refusal_revised_plan` (design note "第一句就接受").
- Evidence: In the sampled scenes a companion invents the win-win and the player rubber-stamps it. Scene 4 also has a meta-wink at the stereotype: "平常催着赶路的剧本不是归我拿吗？" (L389).
- Alternative: Give one scene per pair an unresolved ending that comes back later. For example, in `pair_aria_lyra_contradictory_milestone` both versions of the map get copied, and a later `dyn.mem.*` callback reports which one a caravan actually used: "盐队用的是你那张有注脚的。起雾那天，他们没往断崖拐。……行，这回算你的。" Cut the meta-wink line.

**CRIT-016 · A pre-Rift portrait shows the Society's clasp, an unregistered secret or a continuity slip**
- Owner: `@lyra-writer`, `@worldbuilder`. Targets: `world.doc.copperplate_portrait_invoice`, `quest.lyra.ch02_copperplate_invoice` (`lyra/SCENES_AND_ARCS.md` L96), `world/LORE_BIBLE.md` L83.
- Evidence: The portrait is from "旧纬纪终前十年", yet it is described with "斗篷……扣四芒罗盘星徽", the emblem of a Society founded *after* the Rift. The BRIEF requires every secret to have a knower, a reveal condition and consequences.
- Alternative: Either register `world.secret.society_emblem_origin` (`disputed_account`; knower `world.faction.silent_archivum`; revealed in World Ch.4 via the 013-丙 list), or change the invoice to "扣一枚四芒星纹旧扣（形制与后来的协会徽章近似）" and let Lyra remark: "……这扣子，协会是照着谁做的？"

**CRIT-017 · Shared comforts blur the three companions**
- Owner: `@ember-writer`, `@lyra-writer`, `@aria-writer`, `@dialogue-designer`.
- Evidence: Chestnuts are a listed favourite for both Ember (`ember/CHARACTER_BIBLE.md` L89) and Lyra (`lyra/CHARACTER_BIBLE.md` L111); 栗子 appears 231× in the corpus. Silver-birch leaf is a keepsake for both Aria (L110) and Lyra (L121). All three bibles claim she is the companion most at ease with silence (Aria L103, Ember L144, Lyra L108). There is canon drift too: `dlg.aria.grief_lyra_mint_habit` gives Lyra a mint habit that is not in her bible.
- Alternative: Canonise mint for Lyra, since the bank already invented it. "薄荷叶泡在冷水里，第二天早上喝，比茶醒神。" Lyra buys chestnuts *for Ember* but doesn't love them: "我不太爱吃栗子，可我爱看你剥。" Change Lyra's bookmark to a fern frond (she already presses ferns). Each bible should describe a *different* kind of silence: Aria working, Ember resting her hands, Lyra waiting to be asked.

**CRIT-018 · Voice identity rests on props (blind test)**
- Owner: `@dialogue-designer`, `@aria-writer`, `@lyra-writer`. Targets: `dlg.aria.dry_humor_cliff`, `dlg.aria.camp_stew_burnt_potato`, `dlg.aria.unc_unopened_chest`, `dlg.lyra.friendship_say_it_straight`.
- Evidence: §1. Lines without a prop or domain marker scored at chance and 4–5/10 on the rubric.
- Alternative: Give each voice a syntax marker that works without props. Aria makes a verdict and then a measured hedge with a number: "底下三丈全是空气——我拿石子试过，数到二才落地。" Ember speaks in action first, then a body image: "焦土豆归我。掌勺的手烫了三回，总得有点回本。" Lyra speaks in a question she then answers herself honestly: "你会嫌我慢吗？……我猜你不会，可我不想猜。你直接说。"

### Low

**CRIT-019 · 曾姑母 / 曾祖母 inconsistency**
- Owner `@lyra-writer`. Target `quest.lyra.ch02_copperplate_invoice`, choice `check_cold_fingers` ("别急着讲曾祖母的笑话了") vs. the scene's "远房曾姑母" (`lyra/SCENES_AND_ARCS.md` L104, and `offline_reply_zh` in `personal_chapters.json` L739). Alternative: change the choice label to "别急着讲远房曾姑母的笑话了".

**CRIT-020 · Gendered buddy term**
- Owner `@romance-designer`. Target `rom.scene.ember.player_refuses_advance` ("咱当铁哥们最痛快"). This implies a male player, against BRIEF/CANON open identity (the bank blacklist already bans 兄弟). Alternative: "我宁肯听你大声说'咱俩当最铁的搭档最痛快'".

**CRIT-021 · Closing-line tic: handing the decision back with the same phrase**
- Owner `@quest-designer`, `@aria-writer`, `@mortality-designer`. Evidence: "你定" 19×; "明天往哪边走/往哪儿走" 7×; endings 1, 2 and 8 all close on "you decide where tomorrow goes". Alternative: Let some endings close on an image with no prompt. E.g. trio: "三盏灯挂在同一根横梁上。没人提明天去哪儿，锅里的汤还够再盛一轮。"

---

## 4. What already works (keep it)

- **Lyra Ch.3** (`quest.lyra.ch03_cinnamon_tea_toll`): the forgotten cinnamon tea is a small, specific, earned cost. It is the best scene in the sample.
- **Ember Ch.7** (`quest.ember.ch07_who_holds_the_lever`): a real trilemma with distinct, concrete costs. Use it as the model for fixing CRIT-004.
- **Antagonists**: Shen and Ves get coherent, sympathetic reasons. CRIT-003 asks the writing to *follow through* on that, not to change it.
- **Tic control in the bank**: the 5-gram ≤3 rule works. Single-line catchphrases are rare (e.g. 虚线 2×, 双证 3× for Aria). The repetition problems sit at the **template** level (CRIT-009/010) and the **cross-document motif** level (CRIT-006/007/017).
- **Mortality refusal panel** (§五.1): three equal options and zero guilt. Exemplary.

---

## 5. After Revision / Retest

> **Retest done 2026-12-15 ~13:57Z, after all owners reported `[done]` (#94–#113).** Of the 21 original findings, 20 were resolved and 1 (CRIT-017) was partially resolved. The retest also raised 2 new findings: CRIT-022 (Medium, a regression from the voice fix) and CRIT-023 (Low). **Micro-polish pass done 14:03Z (#119–#126): all 23 findings are now resolved.** Two non-blocking residuals remain: RELATIONSHIP_SYSTEM.md L229 still says birch for Lyra, and Ember's lines are still dash-heavy. Every verdict comes from re-reading the cited scenes plus script checks. Scratch scripts: `scratch/retest_probe.py` and `scratch/update_findings_retest.py`. This was an editorial re-read by an AI. Nothing was played and no human tested anything.

### 5.1 Blind voice retest, Set B (2026-12-15 ~13:40Z; AI reviewer, not human)

- Source: `dialogue/blind_test_b.md` (seed 2027, 24 lines, 14 prop-free ◇). I wrote my guesses to [blind_test_b_guesses_raw.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/creative/blind_test_b_guesses_raw.md) **before** opening `blind_test_b_key.md`.
- **Contamination**: I already knew the marker briefs (#92) and the revision samples (#98–#100). Five lines (#7, 9, 11, 12, 18) I had already read elsewhere, so they are scored separately. This was **not** a naive-reader test.

| Metric | Set A (original) | Set B (revised) |
|---|---|---|
| Raw accuracy | 21/24 (87.5 %) | **23/24 (95.8 %)** |
| Prop-free accuracy | 2/5 marker-free (chance) | **13/14 ◇ (92.9 %)** |
| Excluding lines I already knew | n/a | 18/19; ◇ 11/12 |
| Confident (H/M) and correct, excluding known lines | 18/24 | 15/19 (79 %). #4, #10 and #22 were low-confidence guesses that happened to be right. |
| Misattributed | #4, #18, #20 | #21 `dlg.lyra.uncertainty_unnamed_liquid` (guessed Aria). The key itself flags it as a "neutral line". |

**Verdict on CRIT-018**: passes the guide's criteria (≥20/24, ◇ ≥80 %) **when the reviewer is an AI already primed with the markers**. The human blind test required by `DIALOGUE_BANK_GUIDE.md` §2.1 is still outstanding. Neutral lines (#3, #21, #22) still read as anyone's.

| ID | Sev | Owner | Before | After (evidence) | Result |
|---|---|---|---|---|---|
| CRIT-001 | Critical | @quest-designer, @lyra-writer | Reveal written twice; the two versions resolve oppositely | WORLD_SPINE_BIBLE.md L306-329: Branch A1 now only '……这是我的笔迹。' / '先别问我…' + flag.world.lyra_signature_seen; A2 two-line ack; xover JSON has no reveal_secret. Flyleaf/failsafe/decision only in quest.lyra.ch07 (pre_completion disabled). | **resolved** |
| CRIT-002 | Critical | @prologue-designer, @quest-designer | Prologue stated 360/13 and quoted the errata footnote | Prologue player-facing text: 0 hits of 三百六十/十三等分/模具错位 (remaining hits are designer notes). Ch.1 owns 360/13 + errata + new file marks; route-C ack '你在哨站拓的那张，我一直夹着。现在对上了。' Residual note: pro.puzzle.lyra_rune_star fallback.behavior (developer field) still describes an overlay '360/12=30.0 vs 360/13=27.7' — make sure the shipped accessibility panel shows only '30.0° vs 27.7°' as in PROLOGUE_DESIGN.md L248. | **resolved** |
| CRIT-003 | High | @quest-designer | Nobody argued for B; C read as triumphant | Ch.7 council L338-342: Ember sincerely argues reseal (gated on flag.ember.cinderhearth_outcome_sealed / ch03_conduit_capped, alternate line otherwise); Aria admits she could have sided with B. Path C L381-383: Directorate buys prints, '当晚…在东坡打下了第一根桩', closer toned down. | **resolved** |
| CRIT-004 | High | @aria-writer | Both Ch.6 choices refused the Archivum | quest.aria.ch06_archivum_audit now has sign_partial_seal_keep_rank; Ch.7 gated choice answer_baron_about_blank_depth exists. | **resolved** |
| CRIT-005 | High | @mortality-designer | Companion deaths completed the survivors' arcs, plus a guilt frame | MORTALITY_AND_GRIEF.md L283-285: Aria relapses into over-control and needs pushback; Ember '不是长进了，是手在抖', guilt frame removed; Lyra retreats into transcription. Growth flags bound to personal chapters. | **resolved** |
| CRIT-006 | High | @aria-writer, @coordinator, @animation-director | Crease anim had 16/18 refs; used in slice Beat 5; accusatory player line | crease anims scoped to quest.aria.ch04_* (builder now errors otherwise; only dialogue use is dlg.aria.apology_folded_shortcut quest_ref ch04_alt_refusal); slice Beat 5 = check_compass→breath_exhale_disagree→pass_map_sheet; aria_control_callout = repacked bag; ch04_alt_vindicated added; accusatory line 0 hits, replaced by refuse_folded_detour_calmly; party scenes 2/4 no longer have Aria fold instantly. | **resolved** |
| CRIT-007 | High | @ember-writer, @dialogue-designer | Same skipped-test mistake ×5; 停机闸/杆 244× | Ember Ch.4 now a social mistake ('我替他们答应了交期，没问过一个人愿不愿意加班。'); bank keeps exactly 1 skipped-test line; 停机闸/杆 corpus 244→145 (world crossover keeps the theme). | **resolved** |
| CRIT-008 | High | @quest-designer | Choices only recited the thesis; '你拦了我一下' presumed a player action | Dissent choices added: empathize_with_corin_concealment, argue_shut_conduit_over_lever; '你拦了我一下' 0 hits → '刚才那一下我差点就涂了。你看见了吧？'; stop-lever choice is a physical action. | **resolved** |
| CRIT-009 | Medium | @dialogue-designer | Grief lines shared one template across all three | Grief shapes now distinct: Aria records betray her (修理人一栏空着/待复测/观测人写了莉拉); Ember loud then body gives out; Lyra transcribes exact words and asks the player. Watch item → CRIT-022 (Ember 手抖 in 3/5). | **resolved** |
| CRIT-010 | Medium | @dialogue-designer | One apology skeleton across all 24 lines | Apology regex 是我.*(往后/下回/这回/以后) = 0. Aria fix-first, Ember already-undone + cost-to-you, Lyra question-first. Watch item → CRIT-022 (Lyra '不辩' closer 4/10). | **resolved** |
| CRIT-011 | Medium | @aria-writer, @ember-writer, @lyra-writer | Identical Ch.4 skeletons; Lyra ch07 choices were stance-only | Aria ch04_alt_vindicated; Ember ch04 ember_blocks_player_shortcut; Lyra ch04_variant_hidden_rubbing; Lyra ch07 three choices set distinct flags (co_signed / erased_seal / deferred_seal) that change Ch.8. | **resolved** |
| CRIT-012 | Medium | @prologue-designer | Routes mapped 1:1 onto the caution/machine/magic triad | Tier-2 cross-companion hints dlg.pro.hint_{aria,ember,lyra}_t2_60s present (Ember on route A, Lyra on B, Aria on C). | **resolved** |
| CRIT-013 | Medium | @worldbuilder, @prologue-designer, @ember-writer | Epigrams everywhere | 0 hits for 先信脚下/炉子不累/铁本身不坏/也算算谁来按停机闸/会炸炉子的蠢货 in production; Corin's single epigram kept. | **resolved** |
| CRIT-014 | Medium | @romance-designer | Lever/key metaphors in Ember's romance; Directorate comparison | ROMANCE_AND_FRIENDSHIP.md §5 (Ember): 0 hits of 停机闸/双钥/两把钥匙/拉闸/铁砧理事会; new confession is plain speech. | **resolved** |
| CRIT-015 | Medium | @party-designer, @dialogue-designer | Disagreements resolved instantly; meta-wink | Pair scenes now end with unresolved positions + later callbacks (flag.party.{sluice,milestone,kiln}_*); meta-wink removed. | **resolved** |
| CRIT-016 | Medium | @lyra-writer, @worldbuilder | Pre-Rift portrait wore the Society clasp | Invoice now '近似四芒星纹的旧镀金铜扣' in world.doc and lyra SCENES L96-100; '四芒罗盘星徽' 0 hits. | **resolved** |
| CRIT-017 | Medium | @ember-writer, @lyra-writer, @aria-writer, @dialogue-designer | Shared chestnut, birch and silence; mint drift | Final pass 14:03Z: romance/ and interactions/ now use 细羽蕨叶星边书签 / inter.gift.lyra_pressed_fern_leaf (0 Lyra 银桦 in romance_routes.json, ROMANCE_AND_FRIENDSHIP.md, player_interactions.json). Remaining 银桦 hits belong to Aria (her keepsake) or are generic pressed leaves. Non-blocking prose residual: RELATIONSHIP_SYSTEM.md L229 still describes Lyra's bond token as '金星线锁边的银桦叶书签' (@relationship-designer, MD only, no JSON). | **resolved** |
| CRIT-018 | Medium | @dialogue-designer, @aria-writer, @lyra-writer | Prop-free lines guessed at chance (2/5) | Set B (seed 2027): 23/24, prop-free 13/14 (92.9%); excluding lines I had already read 18/19. AI reviewer already primed with the marker briefs, so this is NOT a human test; the human blind test required by DIALOGUE_BANK_GUIDE §2.1 is still outstanding. New watch items in CRIT-022. | **resolved** |
| CRIT-019 | Low | @lyra-writer | 曾祖母 vs 曾姑母 | 曾祖母 0 hits. | **resolved** |
| CRIT-020 | Low | @romance-designer | 铁哥们 | 铁哥们 0 hits. | **resolved** |
| CRIT-021 | Low | @quest-designer, @aria-writer, @mortality-designer | Same '你定 / 往哪边走' closer everywhere | World endings: 0 你定/往哪边走 closers; trio closes on the image line. Bank-level 你定 inflation is tracked separately in CRIT-022. | **resolved** |
| CRIT-022 | Medium | @dialogue-designer, @lyra-writer, @aria-writer | (new at retest) | Final pass 14:03Z: Lyra '？……' 17/182 (9.3%); Lyra disagreement hand-backs 0; Lyra 不辩-type closers 1; Ember grief 手抖 1/5; reviewer exemplar lines 0 hits in characters/*/prompts and character_profile.json; Lyra ch07 climax rewritten in new wording. Non-blocking watch: Ember '——' still in 48/181 lines (27%). | **resolved** |
| CRIT-023 | Low | @quest-designer, @ember-writer | (new at retest) | Final pass 14:03Z: script scan of player-facing fields (line/offline_reply/reply/fallback/replacement/acknowledgment/label/player_visible/camp_reminder/bubble/text) across all production JSON finds 0 chapter labels (第N章 / Ch.N). Ember ch07 ack is now '三百户人家过冬的暖气和井下矿工的安危都在这张台上，得当着大伙儿亲手拍板。'; bible L341 has 'Ch.2' removed. | **resolved** |

### 5.2 Items open at the 13:57Z retest (RUNBOOK rows; closed 14:03Z, see the table)

```text
@romance-designer @interaction-designer | CRIT-017 rom.route.lyra friendship payoff, rom.scene.lyra.{player_refuses_advance,midrun_romance_disable,boundary_memory_check,friendship_payoff}, inter.gift.lyra_pressed_silver_birch_leaf | Change Lyra's bookmark to 细羽蕨叶星边书签 and rename the gift to inter.gift.lyra_pressed_fern_leaf (or equivalent) | ROMANCE L694/751/894/913/927/938; romance_routes.json friendship_payoff_summary_zh "金星锁边银桦干叶书签"; PLAYER_INTERACTIONS L167 vs quest.lyra.ch08 reward | reward-item parity between personal Ch.8 and romance payoff | grep 银桦 under romance/ and interactions/ for Lyra = 0
@dialogue-designer @lyra-writer @aria-writer | CRIT-022 dlg.lyra.* (28 "？……" lines, 6 disagree hand-backs, 4 不辩 closers), dlg.ember.grief_*, quest.lyra.ch07 L212, aria prompts/SOUL.md | Cap the new markers (Lyra "？……" ≤10%; no 你定 in Lyra's disagreements; vary apology closers; Ember 手抖 ≤1); remove verbatim reviewer exemplars from the climax and prompts | script counts 13:40Z | long-run voice distinctness, cloud prompt style | re-count
@quest-designer @ember-writer | CRIT-023 quest.ember.ch07_who_holds_the_lever (acknowledgment_line_zh), world_chapters offline/replacement lines, WORLD_SPINE L341 | Remove chapter numbers and designer notes from player-facing text | "第七章政治与工程终局决断需由玩家亲手抉择。"; "如果我在 Ch.2…" | immersion | grep 第[一二三四五六七八]章|Ch\.[0-9] in player-facing fields
```

### 5.3 Before/after example (regression evidence)

- **Before** (`dlg.aria.apology_misjudged_depth`): "那片水我估浅了一格，害你湿到腰。是我偷懒没先拿棍子探。往后过水我走前面。" This is the shared skeleton.
- **After**: "那片水我重新探过了，齐腰深，图上已经从一格改成两格。我估浅了，害你湿透，该先探的。" The fix comes first. It no longer matches the regex `是我.*(往后|下回|这回|以后)`.
- **Before** (World Ch.6, Lyra Branch A): "……原来是这样……现在站在这里的莉拉，不打算听一本旧账册的默认指令。" This resolved her arc inside the world spine.
- **After**: "……这是我的笔迹。" / "……先别问我，我现在说不出什么。等回到营地，我自己翻开它。" The decision now happens only in `quest.lyra.ch07`, which has three outcomes with distinct flags.

### 5.4 Remaining limits
- No human playtest and no human blind test were run. The Set B score comes from an AI reviewer who already knew the voice markers.
- The retest covered every CRIT ID, but it did not re-read the whole corpus (side quests and `life/` were checked only by grep).
- Several revisions use my suggested Chinese lines word for word. That is fine for this pass, but each owner should rewrite them in their own voice over time so the reviewer's phrasing doesn't become the canon (see CRIT-022).

---

## 6. Resume Audit (2026-12-16T06:00Z)

- **Reviewer**: `@creative-critic` (read-only across all production files; edits confined to `design/narrative-v1/reviews/creative/`).
- **Scope**: Independent editorial, cadence, prompt-warmth, and spoiler/meta-jargon re-audit of all Batch 1–2 modifications (`dialogue/`, `characters/{aria,ember,lyra}/`, `prologue/`, `mortality/`, `dynamic/`).
- **Honesty disclosure**: AI editorial and script audit only. **No human playtest and no naive human blind test were run.** Set B lines (#1, #2, #8, #24) were evaluated for prop-free voice distinction and sync accuracy without fabricating a naive re-score.

### 6.1 Summary Verdict

| Area | Status | Key Evidence |
|---|---|---|
| Ember dialogue cadence & `blind_test_b.md` | **PASS** | `ember_lines.json` `——` reduced `48/181` (26.5%) → **`5/181` (2.8%)**; all 5 kept dashes are genuine speech breaks. `blind_test_b.md` (#1, #2, #8, #24) & `blind_test_b_key.md` `0` mismatches, `0` dash clues, prop-free voice distinction intact. |
| `Ember` & `Lyra` prompts + personal arcs | **PASS** | Warm companion voice preserved; `0` secrets, `0` `本存档`; `PromptLoader.build_system_prompt` (4 skills, `max_chars=8000`) passes: Ember `7,521` chars, Lyra `7,993` chars (`truncated=False`). |
| `Aria` prompts (`CRIT-024`) | **RESOLVED (2026-12-16T06:04Z)** | Originally failed at `06:00Z` (`BEHAVIOR.md` `4,084` chars → `8,823` at 0 skills / `10,957` at 4 skills, `truncated=True`). Re-verified after `@aria-writer` `#29` trim (`BEHAVIOR.md` `2,280`, `SOUL.md` `1,000`, `LORE.md` `833`): `PromptLoader.build_system_prompt(max_chars=8000)` returns **`5,358`** (0 skills) and **`7,492`** (4 skills), `truncated=False`, all 7 warm exemplars intact, `0` `模组`/`——`/`author_only` leaks. |
| `Aria` `personal_chapters.json` & `side_quests.json` | **PASS** | 8 cleaned meta strings (`玩家`/`节点`/`主线`/`设置`) read naturally; `CHARACTER_BIBLE.md` aligned to `四芒金星扣`. |
| `prologue_quests.json` & `PROLOGUE_DESIGN.md` | **PASS** | `0` hits of `360/13`, `360/12`, `十三等分`, `模具错位`, `本档`. Accessibility overlay shows `30.0° vs ~27.7° (2.3°)` without Ch.1 deduction; new `dlg.pro.puzzle_mixed_portable_intro` and `crystal_contact` silence beat fit smoothly. |
| `mortality_system.json` & `MORTALITY_AND_GRIEF.md` | **PASS** | `0` hits of `本存档` / `本档` / `重读存档`; solemn tone preserved (`此方天地`, `这段旅程`, `幸存者或你独自一人依然可以走完前路`); `flag.mort.grief_callbacks_opted_out` aligned across all 6 `mort.memorial.*` records with guilt-free wording. |
| `dynamic_templates.json` & `memory_callbacks.json` | **PASS** | `0` hits of deprecated `flag.dyn.pref.grief_callbacks_opted_out`; `flag.mort.grief_callbacks_opted_out` wired across all 6 `grief_echo` callbacks + `dyn.tpl.memorial_tending_optional`; 4 new `subtitle_and_visual_cue` lines (`18–25` chars) are concise and evocative; `第十三观测员` / `本存档` scrubbed. |
| Offline validator (scratch report) | **PASS** | `run_validation.py --mode full --report-dir .../scratch/val_final` (`06:04Z`) → `PASS (exit=0)`: `12` schemas (`0` errors), `27` files, `1,417` records (`0` errors/warnings), `20/20` negative fixtures, `74/74` acceptance cases. |

### 6.2 Detailed Checks

1. **Ember cadence & `blind_test_b.md` (`dialogue/src/{ember,multi,lyra}_src.py`, `ember_lines.json`, `multi_turn_scenes.json`, `blind_test_b{,_key}.md`)**:
   - `ember_lines.json`: **`5/181` (2.8%)** `——` occurrences (`awkward_wrong_part`, `awkward_story_cut`, `rescue_self_pinned`, `grief_lyra_unfinished_stories`, `slice_first_contact`), below Aria (`3/179`, 1.7%) and Lyra (`6/182`, 3.3%). All 43 rewrites read fluidly in Ember's voice (`"烫、烫！咸麦饼边角刚焦脆"`, `"脚底一滑，膝盖赶紧往下沉"`), and `boundary_own_rest` switched `"手开始抖了——"` to `"手腕都发僵了，"` (avoiding overlap with grief `手抖`).
   - `multi_turn_scenes.json`: `2/24` scene `line_zh` and `5` `multi_turn_turns` entries retain `——`, all motivated cuts (`slice_first_contact_crystal[1]`, `slice_interrupted_rescue[1]`, `ember_halts_unsafe_rig[0]`, `ember_lyra_crystal_test[3]`, `player_leaves_mid_story[0]`). `dlg.multi.silence_after_companion_loss` now enforces `flag.mort.grief_callbacks_opted_out == false`. `dlg.lyra.grief_ritual_declined_ok` deduplicated `flag.mort.aria.ritual_opted_out`.
   - `characters/ember/`: `personal_chapters.json` retains `3/184` spoken/player-facing `——` (all 3 in Ch.4 mid-argument interruptions); `side_quests.json` `0/193`; `SCENES_AND_ARCS.md` `2`; `CHARACTER_BIBLE.md`, `character_profile.json`, and `prompts/*` `0`.
   - `blind_test_b.md` revised entries:
     - **#1 (`dlg.ember.travel_swamp_mud`, ◇)**: `"腿肚子都绷紧了。这泥吸靴子，一脚一脚往外拔，跟拔锈死的销子一样。踩着树根走，前头那段我先蹚。"` — prop-free and dash-free; physical sensation + pin simile + taking the lead remain unmistakably Ember.
     - **#2 (`dlg.ember.build_furnace_row`)**: `"我站到进料口比了比，一排熔炉共用一个口，省了来回跑腿。就是出料那头离箱子远了点，挪一格更顺，要挪我来搬。"` — tactile layout check + volunteering to move the chest.
     - **#8 (`dlg.ember.reply_shown_item`, ◇)**: `"我上手掂掂看。嗯，做工扎实，接缝也齐。这款我没见过，不过看你拿着挺顺手。"` — improved over `"让我瞧瞧——"`: opens with physical hefting (`我上手掂掂看`) + craft-seam inspection.
     - **#24 (`dlg.ember.refusal_wants_quiet`, ◇)**: `"嘴先上锁，想清静就清静。我在那头磨工具，要人搭手就拍两下工作台。"` — prop-free and dash-free; crisp physical metaphor + workshop presence + help cue.
   - Top 5-gram repeats across the bank remain `2/2/3` (Aria/Ember/Lyra); `0` `bubble > 48`, `0` `line > 260`, `0` player-facing `本存档` or chapter leaks across all 27 JSON files.

2. **Prompts (`characters/{aria,ember,lyra}/prompts/{SOUL,LORE,BEHAVIOR}.md`)**:
   - **Ember & Lyra**: `SOUL.md` and `BEHAVIOR.md` keep warm companion personality (`"前臂搭膝头安静听水壶烧开"`, `"求之不得，连轴转最伤轴瓦"`, `"在石阶晾受潮的笔记并浸壶明早的冷水薄荷"`). All 9 prompt files have `0` `author_only` secret hits, `0` `本存档`, and `0` verbatim reviewer exemplars.
   - **Aria defect (`CRIT-024`, High) — RESOLVED at `2026-12-16T06:04Z`**:
     - *At `06:00Z`*: `Aria BEHAVIOR.md` (`4,084` chars) overloaded Section 一 (`2,663` chars) with raw J1/Java symbols, overflowing `PromptLoader.build_system_prompt(max_chars=8000)` at 0 skills (`8,823` chars) and 4 skills (`10,957` chars, `truncated=True` mid-sentence in Example 2).
     - *After `@aria-writer` `#29`*: `BEHAVIOR.md` (`2,280` chars), `SOUL.md` (`1,000` chars), and `LORE.md` (`833` chars) preserve Aria's warmth (barley flatbread rivalry, tilted-wolf doodles, craft silence), all 7 tone exemplars, and required J1/BEHAVIOR rules while scrubbing `模组`, `盐队`, and the 2 `——` in `SOUL.md`. Re-ran `PromptLoader.build_system_prompt(max_chars=8000)`: **`5,358` chars (0 skills, `truncated=False`)** and **`7,492` chars (4 skills, `truncated=False`, 508 chars headroom)**; `0` `模组`/`——`/`本存档`/`author_only` secret hits.
   - **Remaining non-blocking watch items**:
     1. `characters/lyra/prompts/BEHAVIOR.md` L22 & L26 use slightly UI-bracketed phrasing (`"你主手这枚【星辉谐振晶】"`, `"你主手这把附魔【效率 II】的【铁镐】"`) vs Aria's `"你手里这枚指南针"`, and Lyra with 4 skills sits at `7,993/8,000` chars (7 chars of headroom).
     2. `characters/ember/character_profile.json` L68 still reads `四角金星罗盘徽章` while `ember/prompts/LORE.md` and `aria/CHARACTER_BIBLE.md` align on `四芒`.

### 6.3 Owner Action Closed (`CRIT-024` → `resolved`)

- `@aria-writer` resolved `CRIT-024` in `#29`; independently re-verified at `2026-12-16T06:04Z` (`PromptLoader` `5,358` / `7,492` chars, `truncated=False`; `run_validation.py --mode full` `PASS exit=0`, `20/20` negative fixtures, `74/74` acceptance cases). All `24/24` findings in `findings.json` are now `resolved` (`0` open). Remaining outstanding gate outside offline design scope: human blind voice test and in-game Minecraft playtest.
