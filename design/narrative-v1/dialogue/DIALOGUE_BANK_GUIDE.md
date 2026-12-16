# 共享对话库写作指南（`DIALOGUE_BANK_GUIDE.md`）

- **负责人**：`@dialogue-designer`（Wave 4 · Lived Experience；Wave 5 修订版 v1.1，修订记录见第九节）
- **Schema**：`schemas/dialogue_event.schema.json`（narrative-v1 `1.0.0`）
- **产物**：
  - [aria_lines.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/aria_lines.json)：179 条 `dlg.aria.*`
  - [ember_lines.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/ember_lines.json)：181 条 `dlg.ember.*`
  - [lyra_lines.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/lyra_lines.json)：182 条 `dlg.lyra.*`
  - [multi_turn_scenes.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/multi_turn_scenes.json)：24 条 `dlg.multi.*`
  - 合计 **566 条独立记录**（校验器统计：raw 566 / unique 566 / excluded 0）
  - 盲测 B 组：[blind_test_b.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/blind_test_b.md)（题目）与 [blind_test_b_key.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/blind_test_b_key.md)（答案，单独存放）
- **源文件与构建**：作者源在 [src/](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/src/)（`aria_src.py`、`ember_src.py`、`lyra_src.py`、`multi_src.py`，写作契约见 [AUTHORING_CONTRACT.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/src/AUTHORING_CONTRACT.md)）。JSON 一律由 [build_dialogue_bank.py](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/src/build_dialogue_bank.py) 生成，不手改。

> [!IMPORTANT]
> 本目录下的 JSON 都是**设计数据**。通过 schema、图与状态校验，只能说明数据结构自洽，不能说明游戏里实际播出来的效果对。真实的语气、节奏、打断手感和气泡排版都要等进游戏测试。

---

## 一、声音架构：三个人，三种说话的方式

三人回答技术问题时，**事实结论完全一致**（已验证就是已验证，查不到就是查不到），区别只在切入角度、节奏和幽默的落点。下表供写手和提示词使用。

| 维度 | 艾莉娅（Aria） | 艾姆柏（Ember） | 莉拉（Lyra） |
|---|---|---|---|
| 句子骨架 | 先判断，再说理由，最后留余地：“我想绕南边。你赶时间的话，我先打绳桩。” | 先动手或先报现象，再用工坊比喻收尾：“门轴又干了，推一下跟破风箱喘气似的。滴两滴松节油，你听，顺了。” | 慢半拍，先承认边界，再给出一个可以重复的验证：“我拿不准，得试过才算。” |
| 句长 | 1–3 句，偏短，名词具体（麦饼、绳桩、虚线、等高线） | 1–3 句，短促利落，常带自我修正或停顿，破折号全库控制在 ≤5% | 1–3 句，平稳；脆弱时突然变成极短的平白句 |
| 幽默 | 冷面反差，笑点落在地形和吃的上（“好消息没有岩浆，坏消息底下三丈全是空气”） | 自嘲加轻拍肩，最后落回一件小事（“护目镜勒出两道白印，像只反着长的浣熊”） | 对繁文缛节和自己迷糊的轻嘲，慢半拍（“四十页规程，核心就一句：别碰”） |
| 关心的方式 | 挪半步挡风、留最饱的南瓜籽、缝护腕 | 接手重活、重配镐柄重心、把灯压低照脚下 | 推过去第二只杯子、调暗星晶、把星图册扣在膝头 |
| 会犯的错（道歉时要承认的） | 谨慎变成控制：替人折起近路、替人重新打包、拿“补给不够”当借口 | 替别人做主：替人答应工期、抢别人手里的活、抢话、催进度、硬撑着不说累；跳过试车只出现一次（`apology_skipped_test`） | 背着人问星图、把猜测当真、说话绕圈子、躲进书里不回应 |
| **不靠道具的句法标记**（Wave 5 新增，CRIT-018；去破折号口癖修订） | **结论 → 亲手量过/数过/试过的具体数字 → 把选择交回**：“坏消息：我丢了颗石子，数到二才听见响。这三丈全是空气。” | **先写动作或身体感觉 → 短句落点 → 身体或工坊比喻 → 主动揽活**（全库 `——` 控制在 5/181 ≈ 2.8%，仅留真打断/卡顿）：“手心有点发潮，这机器要吃多少劲儿，我心里真没底。先单独接一台，看表我来。” | **先提问 → 慢半拍诚实自答 → 宁可问也不猜**：“我走得慢，你会烦吗？……我不想替你回答。烦就说烦，我受得住。”（全库“？……”句式控制在 17/182 ≈ 9%，避免标记本身变成口癖） |
| 技术视角 | 材料路线、便携性、退路与补给成本 | 省力、维修成本、停机安全、耐用度 | 输入条件、原理脉络、本界能否复现 |
| 绝不出现 | 客服腔、舞台动作旁白、情绪勒索 | 爆炸梗、“本天才”、撒娇推卸 | 先知腔、读心、“没有你我活不下去” |

### 1.1 不同关系阶段的语域变化

每位同伴约 20 条台词带 `stage` 门控（`rel_stage_is`），覆盖 `stranger → acquaintance → field_partner → trusted_confidant / lifelong_friend`，另有 `estranged / reconciled`。规则如下：

| 阶段 | 语域 | 示例（ID） |
|---|---|---|
| `stranger` / `acquaintance` | 礼貌、讲规矩、只谈眼前路况，不提私事 | `dlg.aria.greeting_stranger_new_bank`：“往前那段河岸是新漂出来的，旧图上没有。” |
| `field_partner` | 开始开玩笑，会点出玩家的身体状态 | `dlg.ember.greeting_field_partner_boots`：“瞧你这步子，右脚落地有点拖。” |
| `trusted_confidant` | 敢直说怕，敢承认自己的毛病 | `dlg.aria.apology_supply_excuse`：“干粮我刚数了一遍……刚才说不够，是假话。我心里发毛，拿干粮挡在前面，其实就是怕。” |
| `lifelong_friend` | 话变少，用小习惯代替表态 | `dlg.lyra.greeting_lifelong_soaked_return`：“茶倒好了，这回我真的先尝过一口。” |
| `estranged` | 保持距离、不讨好、不逼问，给对方留位置 | `dlg.lyra.greeting_estranged_only_morning`：“我拿不准你现在想不想跟我说话，所以先只说一句早，剩下的等你。” |
| `reconciled` | 承认发生过的事，不翻旧账，把节奏交给玩家 | `dlg.ember.greeting_reconciled_half_step`：“上回的事我记着，但不会再翻出来磨你。” |

### 1.2 尴尬停顿

尴尬停顿（`awkward_pause`，每人 6 条）让人物有呼吸感：说错再改、话说一半、会错意。写法要点：**停顿后一定给出口**，不能悬着不管。
- 艾莉娅：`awkward_map_upside_down`（“罗盘没错，是我把图拿反了。”）
- 艾姆柏：`awkward_kettle_talk`（“我刚才是不是对着水壶说了句‘乖’？”）
- 莉拉：`awkward_thirteen_grid`（画方位圆时分成了十三格，然后重画）。这只是**个人怪癖**，在 `flag.world.lyra_identity_revealed` 之前不许给出任何解释。

### 1.3 诚实的道歉：三种不同的形状

> Wave 4 版本里三人共用同一个骨架（“错误 → 是我X → 往后/下回 + 程序”），被 CRIT-010 指出。Wave 5 起该骨架**全库禁用**（`是我.*(往后|下回|这回|以后)` 零命中），三人各有一种道歉方式：

| 同伴 | 形状 | 示例 |
|---|---|---|
| 艾莉娅（7 条） | **先把改好的东西摆出来，再说一句平实的认错**。改正已经做完，话很少 | `dlg.aria.apology_misjudged_depth`：“那片水我重新探过了，齐腰深，图上已经从一格改成两格。我估浅了，害你湿透，该先探的。” |
| 艾姆柏（10 条） | **先说已经修好、撤回或拆掉的东西，再用一句直白的话承认代价落在谁身上** | `dlg.ember.apology_promised_labor`：“铁匠铺那边我去改了口，交期挤到下个集日了。当时我一拍胸脯替你应下三天工，你的工夫，我一句没问。” |
| 莉拉（8 条） | **先直接问玩家**（“我刚才是不是……？”），然后接受对方的回答，不许诺任何程序 | `dlg.lyra.apology_hm_while_reading`：“你刚才是不是在跟我说话？我缩在书后面，只回了一声‘嗯’。书合上了。你想重说就说，不想说，我也不追问。” |

三人都不自我贬低，也不要求对方原谅。

### 1.4 战斗与危险打断

`combat_callout`（每人 10–11 条）和 `rescue`（每人 8 条）走 `overhead_bubble`，全部 ≤48 字、单行，`cost_class: local_zero_cost`，打断策略为 `abort_cleanly` / `discard_if_stale`。危险中**不开玩笑、不责备**，只给可以执行的信息（方位、动作、时机）。三人的喊法也有区别：
- 艾莉娅给路线：“撤！顺着右墙的火把退回洞口！”
- 艾姆柏给动作：“脚下是岩浆，停步！我来垫石头。”
- 莉拉给时机：“烈焰人一轮三发火球，等它打完再冲！”

救援后的台词一律不追究责任：`dlg.lyra.rescue_after_no_blame`、`dlg.aria.rescue_no_apology_needed`、`dlg.ember.rescue_after_shaking`。

### 1.5 对未验证物品与配方承认不确定

`uncertainty`（每人 10–11 条）使用 `tool_assisted_llm`，回退方式为 `honest_uncertainty_line`（离线时直接播作者写好的版本）。每句必须包含两件事：**哪一点不知道**，以及**一个低成本的验证办法**。
- 艾莉娅：“这矿石我手头查不到名字。敲一小块下来进炉子烧烧看，整块先别动。”
- 艾姆柏：“先单独接一台，别并进主线，跑一阵看它拖不拖慢别的。”
- 莉拉：“这个配方我在别处的记录里见过，可这个世界里还没人做成过。我们亲手做出来之前，它只算传闻。”

`verified_fact` 只写原版通用常识（例如水浇静止岩浆得黑曜石、下界不能睡床），或用 `flag.save.local_anomaly_verified` 门控的本存档实测结果。**同一事实交给三人各说一遍是有意设计**（`vf_water_on_lava` / `fact_water_on_lava` / `fact_water_lava_obsidian`），用来证明三人事实一致、措辞各异，不属于参数替换。

### 1.6 不落俗套的亲近

友情（`friendship`）和恋爱（`romance_private`）都**不用形容词堆感情**，而是用一件具体的物、动作或习惯来表达：
- 友情：`dlg.ember.friendship_hand_on_stop`：“你按住的是我十根手指头。”；`dlg.lyra.friendship_ordinary_page`：“雨停了，屋顶修好了，茶没泡苦。普通得不得了，我很喜欢。”
- 恋爱（成人自愿开启，`pair_private`）：`dlg.lyra.romance_may_i_hold_hand`：“我可以握一下吗？你说不，我就把杯子递给你暖手。”恋爱台词都先征求同意，并且给出一个同样体面的“不”。
- 拒绝或关闭恋爱后：`dlg.aria.rom_friendship_is_whole`、`dlg.ember.boundary_respect_friendship`、`dlg.lyra.romance_refused_friend_cups`。友情线照常，不再试探，也不会别扭。

### 1.7 哀伤：三种不同的形状（CRIT-009）

15 条哀悼台词（每人 5 条）不再共用模板（“X 的 Y 我擦过了”“多盛一碗才反应过来”“还没习惯”“没有规定”均已删除）：

| 同伴 | 哀伤的形状 | 示例 |
|---|---|---|
| 艾莉娅 | 照常干活，但记录本出卖了她：在逝者那一栏写不出别的字 | `dlg.aria.grief_lyra_stars_left_blank`：“每一颗后面都写了‘待复测’。我知道没人能复测了，可那一栏我填不进别的字。” |
| 艾姆柏 | 先闹后静：拼命干活、把炉子烧得太旺，最后身体露馅 | `dlg.ember.grief_aria_satchel_buckle`：“叮叮当当锤了一下午她那个皮带扣。到傍晚手抖得连扳手都捏不住……” |
| 莉拉 | 把逝者的原话一字不改地抄下来，再问玩家记得的是不是一样 | `dlg.lyra.grief_aria_crossroad_habit`：“我怕记岔了，先这么写着。是这么说的吗？” |

**门控**（IMM-002）：每条哀悼台词都必须满足以下条件：
- 逝者处于 `permanently_dead` 状态；
- 说话人**亲眼目睹**（`flag.mort.<dead>.witnessed_by_<self>`）或**被明确告知**（`flag.disclosure.mort_<dead>_death.to_<self>`），营地里的同伴不会凭空得知；
- `flag.mort.grief_callbacks_opted_out == false`。

每人只有一条“玩家拒绝仪式”台词（键名包含 `ritual_declined`），并且只在 `flag.mort.<dead>.ritual_opted_out == true` 时触发。三条语域各不相同：艾莉娅把小路照常画上并量好步数；艾姆柏烧一壶水，“水开那一声就算了”；莉拉把逝者说过的话记在自己的本子上，“那页不念给谁听”。

### 1.8 刻意的沉默

全库共 **33 条沉默记录**（`is_silence: true`、`line_zh: null`、`delivery_medium: wordless_presence`、`cost_class: local_zero_cost`、回退 `silent_graceful_skip`）：每位同伴 9 条，`dlg.multi.*` 里 6 条。其中以下几条是**无人提示、正确回应就是沉默**的时刻：

| ID | 触发 | 为什么必须沉默 |
|---|---|---|
| `dlg.multi.slice_quiet_camp_silence` | 回营后（纵切片第 7 拍） | 玩家刚走完长路，任何寒暄都是打扰 |
| `dlg.multi.silence_after_companion_loss` | 艾姆柏永久离世且被艾莉娅目睹 | 悼词会替玩家定义悲伤；仪式只能由玩家主动发起 |
| `dlg.multi.silence_after_player_respawn` | 玩家刚死亡复生 | 点评“你怎么死的”会显得居高临下 |
| `dlg.multi.silence_dawn_watch` | 守夜换班的清晨 | 连一句“早”都多余 |
| `dlg.multi.silence_build_focus` | 玩家正在建造 | “要帮忙吗”会打断心流 |
| `dlg.multi.trio_quiet_offline_camp` | 离线、零云调用的三人营地 | 证明没有模型时营地依然完整 |
| `dlg.ember.silence_after_rescue_breath` | 救援成功后 | 先确认人没事，再坐下来喘气 |
| `dlg.lyra.silence_after_hard_news` | 听到坏消息 | 只递上热杯，不说安慰的话 |

---

## 二、盲测：不看名牌能否认出是谁

### 2.0 两组测试的状态

| 组别 | 状态 | 结果 |
|---|---|---|
| **A 组**（本节下方，Wave 4 原文） | 已由 `@creative-critic` 测试（AI 评审，不是真人） | 粗略得分 21/24；按“有把握”的答案算 18/24；不含道具的 5 句只对 2 句（相当于瞎猜）。结论：Wave 4 版本主要靠道具区分人物，句法区分不够 → 触发 CRIT-018 |
| **B 组**（[blind_test_b.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/blind_test_b.md)，答案在 [blind_test_b_key.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/blind_test_b_key.md)） | Wave 5 修订后重新随机抽取（种子 2027），**等待复测** | 尚无结果。通过线：至少 20/24，且不含道具（◇）的 14 句正确率 ≥ 80% |

> [!NOTE]
> A 组表格保留的是**测试当时的原文**，作为测前测后的对照证据。其中 #2、#4、#8、#10、#12、#16、#18、#19、#20、#21、#24 共 11 句已在 Wave 5 中改写（加入句法标记或改为新的道歉形状），所以库里现在的文字与 A 组不同。B 组只从修订后的库里抽题，并排除了本指南引用过的所有台词。

### 2.1 A 组（Wave 4 原文，已测）

**测试方法**：把下面 24 句交给没读过本指南的读者，请他们标出说话人（艾莉娅 / 艾姆柏 / 莉拉）。打乱顺序用的随机种子是 74，每人各 8 句，均为当时库内的原句。

| # | 台词（无名牌） |
|---|---|
| 1 | 我师父要是看见我拿扳手当锤子使，能隔着几百里把卡尺扔过来。所以刚才那下，你什么都没看见。 |
| 2 | 书上说这里该是一片平地。泥巴显然没读过那本书。 |
| 3 | 星图册什么怪事都肯记，偏偏不记我泡茶的失误。我怀疑它是在给我留面子。 |
| 4 | 好消息，底下没有岩浆。坏消息，底下三丈全是空气。 |
| 5 | 我一直想问你，为什么——算了。不对，我说过要直接问的。你为什么总把火把插在左边？ |
| 6 | 这封信封着蜡，没人让我们拆。我是好奇，可别人的信我不看。这条没得商量。 |
| 7 | 明天的天气我可以猜，明天别人会怎么选，我连猜都不该猜。星图册也一样，它只记已经发生过的事。 |
| 8 | 刚才我说补给不够，其实够。是我心里发毛，拿干粮当借口。这样不对，我该直接说我怕。 |
| 9 | 这么大一片水，要是能借点潮劲推水车……算了，看海就看海，今天不算账。 |
| 10 | 那口箱子我没亲手打开过，里面有什么我不敢说。去看一眼比猜十回快。 |
| 11 | 别盯着我额头了，我知道护目镜勒出两道白印子，晒得像只反着长的浣熊。 |
| 12 | 这机器要吃多少动力，我心里没底。先单独接一台，别并进主线，跑一阵看它拖不拖慢别的。 |
| 13 | 你是少数敢一把按住我手说“停”的人。以前我嫌这种人烦，现在才明白，你按住的是我十根手指头。 |
| 14 | 你说我走得磨蹭，我想了想，确实有一半的停顿是在给自己壮胆。今天每座山头只停一次。 |
| 15 | 这棵橡树悬在半空，底下一格土都没有。我打算正式给它起名，叫《重力请假处》。 |
| 16 | 门轴又干了，推一下跟破风箱喘气似的，听得我后脖子发紧。滴两滴松节油——你听，顺了。 |
| 17 | 沙漠里画图最省墨，一整页都是空白。就怕拿回去没人信我真走过。 |
| 18 | 锅底那几块焦土豆归我，这是规矩。掌勺的人就这点福利。 |
| 19 | 刚才我没试空载就直接挂满，是我急了，等于拿你站的位置替我试错。下回先挂半载，旁边留一根伸手就能拉的停机杆。 |
| 20 | 哪天你嫌我拖慢了你，就照直说。我不会难过太久；可要是让我自己猜，我会猜很久。 |
| 21 | 机子不装停机杆，出岔子的时候只能干看着。我建议多花两块料装上。装不装，你拍板。 |
| 22 | 想先把那段标成安全再说，这个我不同意。没双证之前只能画虚线。路你可以走，图不能骗后来的人。 |
| 23 | 折光台的规程写了四十页，核心就一句：别碰。剩下三十九页在教你怎么体面地别碰。 |
| 24 | 你刚才跟我说话，我盯着书回了一声“嗯”。那样不好。书合上了，你再说一遍，我好好听。 |

<details>
<summary>答案与判定线索（测试前请折叠）</summary>

| # | 答案 | 记录 ID | 判定线索 |
|---|---|---|---|
| 1 | 艾姆柏 | `dlg.ember.humor_master_caliper` | 师父、扳手、卡尺；自嘲后要你保密 |
| 2 | 莉拉 | `dlg.lyra.humor_mud_never_read` | 书本和现场对照，慢半拍的冷笑话 |
| 3 | 莉拉 | `dlg.lyra.humor_atlas_saves_face` | 星图册 + 泡茶失误 |
| 4 | 艾莉娅 | `dlg.aria.dry_humor_cliff` | “好消息/坏消息”式冷面，落在地形上 |
| 5 | 莉拉 | `dlg.lyra.awkward_ask_directly_torch` | 成长标记“直接问，不猜” |
| 6 | 莉拉 | `dlg.lyra.boundary_sealed_letter` | 好奇心与隐私边界 |
| 7 | 莉拉 | `dlg.lyra.uncertainty_no_future_guess` | 星图只记过去，不预言选择 |
| 8 | 艾莉娅 | `dlg.aria.apology_supply_excuse` | 借口是补给，承认谨慎变成了控制 |
| 9 | 艾姆柏 | `dlg.ember.travel_ocean_view` | 看见水先想到水车，又主动刹住 |
| 10 | 艾莉娅 | `dlg.aria.unc_unopened_chest` | “亲手”与实地踏勘优先 |
| 11 | 艾姆柏 | `dlg.ember.humor_goggle_tan` | 护目镜 |
| 12 | 艾姆柏 | `dlg.ember.uncertainty_power_draw` | 动力负载、隔离试运行 |
| 13 | 艾姆柏 | `dlg.ember.friendship_hand_on_stop` | “停”与手；她的成长弧光 |
| 14 | 艾莉娅 | `dlg.aria.rev_fewer_stops` | 停下来画图 = 给自己壮胆 |
| 15 | 艾莉娅 | `dlg.aria.humor_floating_oak_name` | 给地形命名，冷面 |
| 16 | 艾姆柏 | `dlg.ember.idle_hinge_oil` | 听声音判断机件状态，松节油 |
| 17 | 艾莉娅 | `dlg.aria.travel_desert_blank_page` | 画图、墨、空白页 |
| 18 | 艾莉娅 | `dlg.aria.camp_stew_burnt_potato` | 掌勺特权；营地里的冷幽默 |
| 19 | 艾姆柏 | `dlg.ember.apology_skipped_test` | 空载、半载、停机杆 |
| 20 | 莉拉 | `dlg.lyra.friendship_say_it_straight` | 怕猜错；平白的脆弱 |
| 21 | 艾姆柏 | `dlg.ember.disagree_no_stop_lever` | 停机杆、“拍板” |
| 22 | 艾莉娅 | `dlg.aria.dis_mark_safe_unverified` | 双证、虚线、底线 |
| 23 | 莉拉 | `dlg.lyra.humor_forty_page_rules` | 讽刺折光台的繁文缛节 |
| 24 | 莉拉 | `dlg.lyra.apology_hm_while_reading` | 看书走神，合上书认真听 |

</details>

### 2.2 声音区分评分表（评审用，A、B 两组通用）

| 维度 | 0 分 | 1 分 | 2 分 |
|---|---|---|---|
| 道具与物件 | 没有提到任何物件 | 提到通用物件 | 用到专属物件或习惯（虚线/麦饼 · 护目镜/停机杆 · 星图册/两只杯子） |
| 句子骨架 | 三人都说得出来 | 节奏略有倾向 | 骨架鲜明（判断→理由→余地 / 动作→比喻 / 边界→验证） |
| 幽默落点 | 没有幽默或网络梗 | 有幽默但不分人 | 落点专属（地形和吃的 / 自嘲加小事 / 繁文缛节和迷糊） |
| 犯错方式 | 无 | 泛泛认错 | 对应她自己的弱点（控制 / 转嫁风险 / 猜测与回避） |
| 没有助手腔 | 出现黑名单短语 | 有客服式结构 | 完全口语 |

**判定标准**：读者盲测准确率 ≥ 80%（24 句里至少对 20 句），且每句评分 ≥ 6/10。本指南只提供测试材料，**还没有真人盲测数据**，这一项必须由评审实际执行（见第七节）。

---

## 三、反助手腔黑名单（含各人的自然替换）

构建脚本 `BANNED` 列表会在构建时直接拒绝下表中带 ✱ 的短语；其余条目由人工评审把关。

| 禁用短语 / 结构 | 问题 | 艾莉娅会怎么说 | 艾姆柏会怎么说 | 莉拉会怎么说 |
|---|---|---|---|---|
| ✱ 很高兴为您服务 / ✱ 您 | 客服腔，敬语拉开距离 | “行，我在。” | “来了，手上有油，先不握手。” | “你好，我是莉拉。” |
| ✱ 好的，我明白了！ | 机械确认 | “行，那听你的。” | “懂了，按你说的改。” | “嗯，我记下了。” |
| ✱ 还有什么可以帮您/你的吗？ | 把人当成工单 | （不说，直接回去磨墨） | “要搭手喊一声，我在这边削木钉。” | （不说，翻回书页） |
| ✱ 这是一个很好的问题 | 恭维式开场 | 直接给判断 | 直接上手看 | “这倒有意思。”（每人最多用 1–2 次） |
| ✱ 希望这对你有帮助 / ✱ 请随时告诉我 | 客服收尾 | “就这些，剩下的路上再说。” | “不行再来找我。” | “拿不准的话，我们再试一次。” |
| ✱ 当然可以！/ ✱ 没问题！我来帮你 | 过度热情、包揽 | “可以，不过我先说一个风险。” | “行，可得先挂停机闸。” | “可以。先说好，我只照实记。” |
| ✱ 我理解你的感受 | 空洞共情 | （挪半步挡风，沉默） | “手还抖就让它抖一会儿，我陪你坐着。” | “我不猜了，直接问：是累了，还是有心事？” |
| ✱ 让我们一起加油 / ✱ 总而言之 | 口号、总结腔 | “今天就到这儿，明早见。” | “收工，栗子分你一半。” | “照实记下来就是。” |
| ✱ 作为一个AI / 作为AI | 打破角色 | （永不出现） | （永不出现） | （永不出现） |
| 你还在吗？/ 你是不是不要我了？ | 挂机时的情绪勒索 | “你去忙，火我看着。” | “灯我留在这儿，回来随时能暖手。” | “给你留了杯茶，凉了我再热。” |
| 快去推主线吧！/ 最优路线是…… | 催促、替玩家做决定 | “那条河谷又不会跑。” | “那处遗迹又不会长腿跑了。” | “线索不会长腿跑掉。” |
| `*轻轻叹了口气*` 之类的舞台旁白 | 把动作塞进台词 | 动作写进 `silence_stage_direction_zh` 或动画引用 | 同左 | 同左 |
| ✱ 本天才 / ✱ 爆炸就是艺术 | 艾姆柏的人设红线 | — | “我师父能隔几百里扔卡尺过来。” | — |
| ✱ 凡人 / ✱ 宿命早已注定 / ✱ 以星辰之名 | 莉拉的人设红线 | — | — | “它答不了，所以我直接问你。” |
| 星图告诉我你心里在想…… | 读心、越界 | — | — | “它连我在想什么都写不出。” |
| 咱们上次一起……（无存档证据） | 编造共同经历 | 只在有 `after_flag`/`quest` 门控时说 | 同左 | 同左 |
| 兄弟 / 姐妹 / 小哥哥 / 小姐姐 | 默认玩家的性别 | 用“你” | 用“你” | 用“你” |
| 存档 / 本档 / 原版 / 主线 / 世界线 / 整合包 / 模组 / 按钮（IMM-006） | 打破第四面墙的游戏术语 | “咱们走过的这一带”“本界” | “总管”“主传动”“一拍就停的拉手” | “人人都知道的老规矩”“这一带” |

**口头禅使用上限**：每位同伴的招牌短语（“先画条虚线”“你这刀补得准”“我拿不准，得试过才算”）在 150+ 条里最多出现 3 次。构建脚本会去掉标点，按每位同伴扫描所有连续 5 字片段，任何片段出现超过 3 次即报错。当前三人的最大重复次数都是 2。

---

## 四、多回合分歧与改订方案：完整剧本

以下是 `dlg.multi.*` 的人类可读版本。JSON 中逐回合都有 `speaker / is_silence / emotional_state / intent / anim_ref / audio_ref`，单人台词库条目只按 ID 引用，内容不复制。

### 4.1 玩家拒绝远行 → 艾莉娅用本地已验证材料改订方案（`dlg.multi.slice_travel_refusal_revised_plan`）

> **地点 / 道具**：营地木桌，`prop.aria_field_map`。**门控**：不在战斗中。**效果**：`set_flag flag.dlg.travel_plan_revised_local`。**动作**（CRIT-006 修订，与 `PLAYABLE_SLICE.md` v1.1.0 第 5 拍一致）：`anim.aria.check_compass` → `anim.shared.breath_exhale_disagree` → `anim.aria.pass_map_sheet`。折痕动作只留给 Aria 个人线第四章使用。

> **艾莉娅**：北边那片红土坡，我想明天去测，来回两天左右。干粮我算过，够。
> **玩家**：我不想去。这几天我只想把房子修完。
> **艾莉娅**：行，远路先放着。
> **艾莉娅**：我换个法子，只用营地里现成、核实过的东西：箱子里的木桩和绳子够用，我就在看得见炊烟的范围里把河湾补成实线，天黑前回来。
> **玩家**：你不会觉得我拖后腿吧？
> **艾莉娅**：不会。路一直在那儿，晚几天它也不会自己跑掉。你修房子，我画河湾，晚饭时各自交差。
> **玩家**：红土坡你以前去过吗？
> **艾莉娅**：没去过。只在协会旧图上见过一个标记，没人核实过。所以我说“想去测”，不说“我知道那儿有什么”。
> *（沉默：她把红土坡那页单独夹好收回挎包，没有撕掉，转身去拿木桩。）*

**设计要点**：
1. 拒绝后**第一句就接受**，不讲道理。
2. 新方案只用当下看得见的材料，不引用任何没有证据的过去。
3. 玩家追问时，她明确把“旧图标记”定为 `disputed_account`，而不是亲身经历。
4. 不撕图，等于把选择权留给以后的玩家。

### 4.2 艾姆柏叫停一台不安全的吊装架（`dlg.multi.ember_halts_unsafe_rig`，CRIT-007 修订）

> Wave 4 版本又一次是“她自己跳过安全步骤 → 叫停 → 装停机闸”，与个人线第一、四章重复。修订后，危险来自**操作的人太累**：她留意到玩家在流汗、手在抖，叫停后自己换班。

> **艾姆柏**：停一下。不是架子的事——是你的手，抖了两回了。
> **玩家**：就剩三筐了，一口气吊完算了。
> **艾姆柏**：三筐也是三回。绳子过滑轮那一截已经起毛了，你又累，两样凑一块儿，就是最容易出事的时候。
> **艾姆柏**：这样：我上去换你，你下来坐着看绳子，起毛的那截我先剪了重绑。
> **玩家**：那不就成了你一个人干？
> **艾姆柏**：你吊了一下午，我才吊一刻钟，这叫轮班，不叫一个人干。灰炉镇的井口都这么换。
> **艾姆柏**：你要是想今天就收工，也行。矿又不会长腿，明早手不抖了再说。
> **玩家**：那你上吧，我看着绳子。
> **艾姆柏**：好。看见哪儿起毛就喊，喊得越难听越好，我听得见。

**设计要点**：把她“对劳动者的体察”放在“工程自信”之前；“今天不吊”这条退路是真的可以选；全场不说教，也不出现停机闸。

### 4.3 莉拉尊重隐私与节奏（`dlg.multi.lyra_privacy_pace` · `pair_private`）

> **莉拉**：能问你一件事吗？不想答，直接说不想就好。
> **玩家**：你问吧。
> **莉拉**：你今天在河边站了很久，我没跟过去。你是在想事，还是只想一个人站一会儿？
> **玩家**：我不想说。
> **莉拉**：好。那我就不问第二遍了。
> *（沉默：她把两只杯子里的一只推过去，星图册合上，封面朝下扣在膝边。）*
> **玩家**：你那本星图……能看出我在想什么吗？
> **莉拉**：看不出来，它连我在想什么都写不出。就算它能，我也不会翻那一页。你想让我知道的，你会告诉我。
> **莉拉**：我这边也有些事，还没想好怎么讲。想好了，我会先问你愿不愿意听。

**隐私墙**：
- `witness_scope`：`scope = pair_private`，`allowed_knowers = [player, char.lyra]`，`excluded_companions = [char.aria, char.ember]`，`shareable_in_group_banter = false`，`requires_explicit_disclosure = true`，`audience = [player]`。
- 状态谓词（IMM-007 修订）：要求另外两位同伴都不在队伍中，或者 `flag.party.private_walk_active` 为真（对应 `party.rule.privacy_opt_in_private_exchange` 的“走开 8–12 格”）。
- `forbidden_secret_ids` 包含 `world.secret.lyra_thirteenth_observer` 与 `world.secret.atlas_blindspot_failsafe`。
- 台词只表达“星图读不了人心”这一可观察的行为，不涉及记忆典当或休眠保险的机制。

### 4.4 其他分歧与修复场景（按 ID 索引）

| ID | 参与者 | 冲突 → 改订 |
|---|---|---|
| `dlg.multi.aria_ember_steps` | 艾莉娅 + 艾姆柏 | 排水竖井还是斜坡？玩家提议合并 → 竖井旁加一条加宽半格的梯道（“算你赢一半”“另一半算你的”） |
| `dlg.multi.aria_control_callout` | 艾莉娅 | （CRIT-006 修订）她趁玩家不在时替玩家重新打包、拿掉了“太沉”的东西 → 先把东西放回去，再承认“替你决定了，这不对”，然后把“下次先写单子给你划”当场落实。与第四章的折图完全无关 |
| `dlg.multi.ember_apology_promised_your_time` | 艾姆柏 | （CRIT-007/010 修订，替换原 `ember_apology_after_risk`）她没问就替玩家答应了村里修磨坊 → 先去撤回承诺，再说一句话；玩家需要时间时她主动走开 |
| `dlg.multi.lyra_atlas_cannot_answer` | 莉拉 | 玩家要星图预言明天 → 星图只记录过去，先去边上看，不进去 |
| `dlg.multi.trio_unavailable_recipe` | 三人 | 本界查不到的配方 → 三人结论相同，各自给出替代用途 / 来源 / 验证 |
| `dlg.multi.ember_lyra_crystal_test` | 艾姆柏 + 莉拉 | 想研究星晶 → “可以看，不能拆”，只记录观察到的结果 |
| `dlg.multi.player_leaves_mid_story` | 艾姆柏 | 讲到一半玩家走开 → 把话咽回去，不喊人；玩家回来时一句带过 |

---

## 五、Playable-on-Paper 纵切片：对话层整合

八拍与 `anim.*`（#57/#60）、`audio.*`（#54/#59）、`inter.*`（#52）、`dyn.*`（#56）以及 `slice/PLAYABLE_SLICE.md` v1.1.0 的对应关系如下。所有 `anim_ref` / `audio_ref` 在构建时都核对过磁盘上的注册表：566 条记录全部带有 anim_ref，534 条带有 audio_ref，其余为有意留空（`null`）。

| 拍 | 普通版（单人或三人） | 对话 ID | 主要 anim / audio | 关联（仅引用） |
|---|---|---|---|---|
| 1 首次接触 | 三人经共鸣晶石自我介绍，各给一条路线但不替玩家选 | 观测哨仍在：`dlg.multi.slice_first_contact_crystal`（`flag.pro.portable_fallback_used == false`）；**便携营地分支**：`dlg.multi.slice_first_contact_portable`（`== true`，只说信标和玩家脚下的地形，不提任何不存在的石板或转盘）；单人：`dlg.{aria,ember,lyra}.slice_first_contact`（晶石远程通话，不要求同队、不提固定站点） | `anim.shared.hold_resonance_crystal` / `audio.sfx.crystal_chime_contact`；便携版用 `anim.shared.deploy_portable_beacon` / `audio.sfx.beacon_tripod_click` | `pro.node.crystal_contact`、`pro.node.portable_camp_fallback`、`inter.practical.crystal_tune_contact` |
| 2–3 路线与招募 | 先把规矩说在前面（谁定路线、谁报风险） | `dlg.{aria,ember,lyra}.slice_recruit_accept` | `anim.aria.pass_map_sheet` / `anim.ember.adjust_lantern_bail` / `anim.lyra.atlas_auto_write_pause` | `inter.practical.confirm_partner_travel` |
| 4 意外遗物 | 三人一致判定“未验证”；只有工具或实测证据能改变推荐 | `dlg.multi.slice_relic_verification`；单人：`dlg.{c}.slice_relic_unverified` | `anim.shared.relic_inspect_empirical` / `audio.sfx.relic_anomaly_ping` | `dyn.tpl.relic_unexpected_find_verify`、`inter.show.unexpected_relic_check` |
| 5 远行分歧 | 玩家拒绝 → 艾莉娅改订本地方案 | `dlg.multi.slice_travel_refusal_revised_plan` | `anim.aria.check_compass` → `anim.shared.breath_exhale_disagree` → `anim.aria.pass_map_sheet` / `audio.voice.aria.disagreement_breath` | `dyn.tpl.travel_refused_local_alternative`、`inter.refusal.travel_disagreement_refuse` |
| 6 打断救援（变体） | 艾姆柏倒地 → 救援读条被打断 → 重来 → 起身 | `dlg.multi.slice_interrupted_rescue`；单人：`dlg.{c}.slice_rescue_callout` | `anim.shared.combat_brace_alert` / `anim.shared.rescue_interrupted_recoil` / `audio.sfx.combat_interrupt_alert` / `audio.sfx.rescue_channel_tick` | `mort.state.downed`、`surv.rule.rescue_protect_player`、`dyn.mem.interrupted_rescue_witnessed` |
| 7 回营 | **沉默**：添柴、推锡盒 | `dlg.multi.slice_quiet_camp_silence` | `anim.shared.sit_campfire_quiet` / `audio.amb.campfire_rain_silence` | `inter.camp.invite_sit_hearth`、`life.camp.fire_tending_silence` |
| 8 回忆 | 只引用本存档真实发生的事，准确区分谁在场 | `dlg.multi.slice_memory_callback`（多回合）与 `dlg.aria.slice_memory_callback`（单句版）**都**以 `flag.dlg.travel_plan_revised_local` 为门控，内容一致，都写“单人测”（IMM-004）。原来“咱俩一起认过的路”那句已移到 `dlg.aria.mem_riverbank_first_solid`（门控 `flag.aria.ch01_riverbank_logged`），不再列在第 8 拍 | `anim.aria.check_compass` / `audio.motif.memory_callback_echo` | `dyn.mem.travel_refusal_plan_revised` |

### 5.1 安静版（零云调用）与静音规则

| 项目 | 行为 |
|---|---|
| 第 1–6 拍 | 全部播放作者撰写的版本（`offline_authored_only` / `local_zero_cost`；`tool_assisted_llm` 条目回退到 `honest_uncertainty_line`，一律保持“未验证”）。救援只走本地确定性规则，零模型调用。 |
| 第 7 拍 | `dlg.multi.slice_quiet_camp_silence` 本身就是零调用；三人且离线时改为 `dlg.multi.trio_quiet_offline_camp`（门控 `offline_mode == true`）。 |
| 第 8 拍 | 回忆读取 SQLite 存档旗标，作者撰写的台词直接播出。 |
| **模型调用数** | **0** |
| **静音（IMM-001 修订）** | 只有**不经玩家触发的闲聊**（`camp_idle`、`travel_ambient`、`humor`、`pair_banter`、`greeting`，共 147 条）带有 `muted == false` 门控，静音时直接不出现。玩家主动询问或触发的回应（技术问答、不确定说明、边界、拒绝后的回应、道歉、哀悼、交互回应、纵切片）在静音时**照常触发**，只是不播语音，改用 `overhead_bubble_zh`（≤48 字、单行）或字幕显示。沉默节拍没有任何字幕。 |

### 5.2 打断与迟到回复规则（全库）

| 类别 | `interruptible_by` | `on_interrupt` | `late_reply_policy` |
|---|---|---|---|
| 战斗喊话 | 救援 / 取消 / 静音 / 传送或卸载 | `abort_cleanly` | `discard_if_stale` |
| 救援 | 取消 / 静音 / 传送或卸载 | `abort_cleanly` | `discard_if_stale` |
| 沉默 | 战斗 / 救援 / 取消 / 走开 / 传送或卸载 | `abort_cleanly` | `discard_if_context_changed` |
| 私密（恋爱、边界） | 全部（不含更高优先级任务） | `defer_to_camp` | `discard_if_context_changed` |
| 分歧、改订、不确定 | 全部 | `pause_and_offer_resume` | `discard_if_context_changed` |
| 闲聊与环境台词 | 全部 | `switch_to_combat_bark` | `discard_if_stale` |

### 5.3 在场与隐私门控（IMM-002 / IMM-007 修订）

- **在场**：`camp_idle / silence / grief / romance_private / boundary / greeting` 这几类台词不强制要求同队，但必须满足 `party_contains(self)` 或 `companion_state_is(self, at_camp)`。其余各类都要求同队；只有 `slice_first_contact` 是晶石远程通话，不要求在场。
- **隐私**：全部 35 条 `pair_private` 记录都要求另外两位同伴都不在队伍中，或者 `flag.party.private_walk_active` 为真。

---

## 六、交叉引用表（只写 ID，不复制内容）

### 6.1 引用 Wave 2/3 任务、场景与纪念的条目

| 上游 ID（Wave 2/3，仅引用不复制） | 对话库条目 |
|---|---|
| `mort.memorial.aria_compass_cairn` | `dlg.ember.grief_aria_waiting`, `dlg.lyra.grief_aria_compass_stone` |
| `mort.memorial.ember_hearth_lantern` | `dlg.aria.grief_ember_lantern_polished`, `dlg.lyra.grief_ember_even_fire`, `dlg.multi.silence_after_companion_loss` |
| `mort.memorial.lyra_star_cairn` | `dlg.aria.grief_lyra_stars_left_blank`, `dlg.ember.grief_lyra_open_question` |
| `party.scene.opt_in_private_lyra_tea` | `dlg.multi.lyra_privacy_pace` |
| `party.scene.trio_caravan_relic_audit` | `dlg.multi.slice_relic_verification` |
| `pro.node.crystal_contact` | `dlg.aria.slice_first_contact`, `dlg.ember.slice_first_contact`, `dlg.lyra.slice_first_contact`, `dlg.multi.slice_first_contact_crystal`, `dlg.multi.slice_first_contact_portable` |
| `pro.node.portable_camp_fallback` | `dlg.multi.slice_first_contact_portable` |
| `quest.aria.ch04_alt_refusal` | `dlg.aria.apology_folded_shortcut` |
| `quest.aria.ch08_ending_friendship` | `dlg.aria.fr_twin_compass_seal` |
| `quest.aria.ch08_ending_romance` | `dlg.aria.rom_coordinate_for_you` |
| `quest.aria.sq06_side_caravan_short_route_dispute` | `dlg.aria.rev_dry_gravel_evidence` |
| `quest.aria.sq08_side_lost_waterproof_ink` | `dlg.aria.apology_spilled_ink` |
| `quest.aria.sq11_side_silent_rain_watch` | `dlg.aria.sil_rain_on_oilcloth` |
| `quest.aria.sq12_side_apprentice_bad_map` | `dlg.aria.dis_dont_burn_bad_map` |
| `quest.aria.sq13_side_ember_drainage_bet` | `dlg.multi.aria_ember_steps` |
| `quest.aria.sq14_side_lyra_unnamed_star_margin` | `dlg.multi.aria_lyra_blank_star` |
| `quest.ember.ch07_who_holds_the_lever` | `dlg.ember.ch07_callback_cinderhearth` |
| `quest.lyra.ch01_frost_ink_margin` | `dlg.lyra.mem_first_tea_unasked` |
| `quest.lyra.ch02_copperplate_invoice` | `dlg.lyra.silence_invoice_crystal_hum` |
| `quest.lyra.ch04_variant_interrupted` | `dlg.lyra.apology_rushed_rubbing` |
| `quest.lyra.ch04_variant_refusal` | `dlg.lyra.refusal_niche_thanks` |
| `quest.lyra.ch04_variant_return` | `dlg.lyra.revise_retreat_first_rubbing` |
| `quest.lyra.sq01_side_cinnamon_roast_tea` | `dlg.lyra.mem_scorched_barley` |
| `quest.lyra.sq08_side_unopened_courier_pouch` | `dlg.lyra.mem_unread_pouch_returned` |
| `quest.lyra.sq09_side_wet_ink_salvage` | `dlg.lyra.mem_twine_saved_readings` |
| `quest.lyra.sq10_side_mod_anomaly_bench` | `dlg.lyra.fact_bench_verified_labels` |
| `quest.lyra.sq16_side_quiet_star_count` | `dlg.lyra.silence_not_counting_stars` |
| `rom.scene.aria.consent_touch` | `dlg.multi.aria_private_evening_checkin` |
| `rom.scene.lyra.consent_touch` | `dlg.lyra.romance_may_i_hold_hand` |
| `rom.scene.lyra.mutual_reconciliation` | `dlg.lyra.romance_reconciled_no_hiding` |
| `rom.scene.lyra.player_refuses_advance` | `dlg.lyra.romance_refused_friend_cups` |
| `rom.scene.lyra.uncertain_signal` | `dlg.lyra.romance_ask_what_atlas_cant` |

### 6.2 以存档旗标门控的回忆与事后台词（`save_observed`）

| 存档旗标（`save_observed` 门控，值为 true 时触发） | 对话库条目 |
|---|---|
| `flag.aria.ch01_riverbank_logged` | `dlg.aria.mem_riverbank_first_solid` |
| `flag.aria.ch02_margin_matched` | `dlg.aria.mem_red_ink_margin` |
| `flag.aria.ch04_honest_map_agreed` | `dlg.aria.rev_both_routes_marked` |
| `flag.aria.ch07_valley_chart_posted` | `dlg.aria.mem_valley_board_note` |
| `flag.aria.corin_truth_faced` | `dlg.aria.fr_saw_the_ugly_parts` |
| `flag.aria.doodle_secret_spotted` | `dlg.aria.doodle_excuse` |
| `flag.aria.player_challenged_pace` | `dlg.aria.rev_fewer_stops` |
| `flag.aria.sq08_improvised_ink_success` | `dlg.aria.mem_resin_ink` |
| `flag.aria.sq11_done` | `dlg.aria.mem_rain_watch_again` |
| `flag.aria.sq15_bought_fake_potlid` | `dlg.aria.mem_potlid_wind_chime` |
| `flag.dlg.ember_promised_player_time` | `dlg.multi.ember_apology_promised_your_time` |
| `flag.dlg.player_building_session` | `dlg.multi.silence_build_focus` |
| `flag.dlg.player_respawned_recently` | `dlg.multi.silence_after_player_respawn` |
| `flag.dlg.travel_plan_revised_local` | `dlg.aria.slice_memory_callback`, `dlg.multi.slice_memory_callback` |
| `flag.ember.ch01_completed` | `dlg.ember.memory_well_pin` |
| `flag.ember.ch04_resolved` | `dlg.ember.ch04_callback_lever` |
| `flag.ember.ch08_path_friendship` | `dlg.ember.memory_half_key` |
| `flag.ember.sq09_done` | `dlg.ember.memory_waterwheel_four_beat` |
| `flag.ember.sq10_done` | `dlg.ember.memory_goggle_fog` |
| `flag.lyra.atlas_failsafe_rewritten` | `dlg.lyra.mem_frontispiece_own_ink` |
| `flag.lyra.bond_friendship_affirmed` | `dlg.lyra.friendship_atlas_cannot_write` |
| `flag.lyra.ch01_completed` | `dlg.lyra.mem_first_tea_unasked` |
| `flag.lyra.ch03_completed` | `dlg.lyra.apology_secret_atlas_query` |
| `flag.lyra.ch04_returned_done` | `dlg.lyra.mem_teal_hat_stitches` |
| `flag.lyra.ch06_completed` | `dlg.lyra.friendship_ordinary_page` |
| `flag.lyra.sq01_scorched_batch` | `dlg.lyra.mem_scorched_barley` |
| `flag.lyra.sq08_done` | `dlg.lyra.mem_unread_pouch_returned` |
| `flag.lyra.sq09_done` | `dlg.lyra.mem_twine_saved_readings` |
| `flag.lyra.sq10_done` | `dlg.lyra.fact_bench_verified_labels` |
| `flag.mort.aria.permanently_dead` | `dlg.lyra.grief_aria_compass_stone`, `dlg.lyra.grief_aria_crossroad_habit` |
| `flag.mort.aria.ritual_opted_out` | `dlg.ember.grief_ritual_declined`, `dlg.lyra.grief_ritual_declined_ok` |
| `flag.mort.ember.permanently_dead` | `dlg.lyra.grief_ember_even_fire`, `dlg.lyra.grief_ember_peeled_chestnuts` |
| `flag.mort.ember.ritual_opted_out` | `dlg.aria.grief_ritual_declined` |
| `flag.pro.portable_fallback_used` | `dlg.multi.slice_first_contact_portable` |
| `flag.save.local_anomaly_verified` | `dlg.aria.vf_compass_lag_double_checked`, `dlg.ember.fact_local_anomaly_logged`, `dlg.lyra.fact_save_machine_repeatable` |
| `flag.mort.<dead>.witnessed_by_<self>` 或 `flag.disclosure.mort_<dead>_death.to_<self>`（任一） | 全部 15 条 `dlg.*.grief_*`，以及 `dlg.multi.silence_after_companion_loss` |
| `flag.party.private_walk_active`（或另外两位同伴都不在队伍中） | 全部 35 条 `pair_private` 记录 |

`flag.dlg.*` 是本库自有的旗标：`travel_plan_revised_local`、`relic_logged_unverified`、`ember_took_hoist_shift`、`aria_asks_before_packing` 由 `dlg.multi.*` 的 `effects` 写入；`ember_promised_player_time`、`player_building_session`、`player_respawned_recently` 是需要本地运行时设置的**提案**（见第八节）。`flag.mort.grief_callbacks_opted_out` 是建议增加的玩家开关，默认值为 false。

### 6.3 Wave 2 提案 ID 的落地情况

艾莉娅 `SCENES_AND_ARCS.md` §七.1 中提议的种子 ID 已全部落地：`dlg.aria.greeting_rain_camp`、`dry_humor_cliff`、`honest_unknown_mod`、`travel_refusal_grace`、`doodle_excuse`、`flatbread_delight`、`silence_hearth_watch`、`private_romance_cue`、`dlg.multi.aria_ember_steps`、`dlg.multi.aria_lyra_blank_star`。

艾姆柏 §六.1 中提议的 ID 也已全部落地：`dlg.ember.idle_lantern_trim`、`silence_hearth_kettle`、`tech_unknown_mod_honest`、`ch04_callback_lever`、`ch07_callback_cinderhearth`、`banter_aria_pace`、`banter_lyra_resonance`、`private_romance_warmth`、`boundary_respect_friendship`。

---

## 七、完整示例：一条台词从源文件到记录的全过程

源（`src/aria_src.py`，Wave 5 修订后）：

```python
dict(k="apology_supply_excuse", ctx="apology", emo="apologetic", intent="apology_or_repair", stage="trusted_confidant",
     line="干粮我刚数了一遍：七块麦饼，一袋南瓜籽，够走三天。刚才说不够，是假话。我心里发毛，拿干粮挡在前面，其实就是怕。")
```

构建后（`aria_lines.json` 中的要点字段）：
- `id: dlg.aria.apology_supply_excuse`，`l10n_key: aria.narrative.dlg.aria.apology_supply_excuse`，`record_kind: dialogue_line`
- `state_predicates`：`alive(char.aria)`、`party_contains(char.aria)`、`in_combat == false`、`rel_stage_is(char.aria, trusted_confidant)`。**没有** `muted == false`，因为道歉属于玩家触发的回应，静音时改用字幕显示（IMM-001）。
- `dependencies`：`char.aria`、`rel.stage.trusted_confidant`、`rel.rule.repair_honest_apology_and_action`
- `witness_scope`：`party_present`（当着同伴说的道歉，可以共享）；`epistemic_layer: save_observed`
- `knowledge_gate.forbidden_secret_ids`：全部 7 个 `author_only` 秘密（台词本身不碰任何一个）
- `anim_ref: anim.aria.pass_map_sheet`（把重新数过的结果递过去，对应她“先摆出改正”的道歉形状），`audio_ref: audio.sfx.parchment_smooth`
- `cooldown`：3600 秒，每局最多 1 次；`interruption_policy`：被战斗打断时切换为战斗喊话，迟到的回复直接丢弃
- `fallback`：`offline_authored_line`，`fallback_line_zh` 就是本句，`offline_safe: true`

**运行时**：玩家在 `trusted_confidant` 阶段质疑艾莉娅的补给理由 → 本地选出单一说话人 → 离线时直接播本句，在线时可用 `single_speaker_llm` 改写措辞，但事实与门控不变 → 本句超过 48 字，所以不生成气泡；静音时显示为字幕。

---

## 八、验证记录、依赖与未解决问题

### 8.1 已运行的命令（在仓库根目录）

```bash
.venv/bin/python design/narrative-v1/dialogue/src/build_dialogue_bank.py
# -> [OK] dialogue bank built ; 0 authoring errors ; max 5-char repeat per companion = 2/2/3
.venv/bin/python design/narrative-v1/validation/run_validation.py --mode full --report-dir <scratch>
# -> 见第九节“修订后验证”中的实际输出
```

### 8.2 构建时强制检查的规则

- ID 唯一；所有台词与沉默描述在去掉标点和空白后**全库互不重复**（包括跨角色比较）。
- 每位同伴的任意连续 5 字片段出现不超过 3 次。
- 黑名单短语和“您”一律拒绝；台词正文中不允许出现 `*` 舞台旁白。
- `dependencies` 和 `quest_ref_id` 必须在磁盘语料中存在；`anim_ref` / `audio_ref` 只有在 `animations/` 与 `audio/` 中注册后才会绑定。
- `anim.aria.hide_map_crease` 和 `anim.aria.smooth_out_crease` 只允许用在 `quest.aria.ch04_*` 相关的记录上（CRIT-006）。
- 每个上下文分类都必须达到最低数量（见 `AUTHORING_CONTRACT.md`）；`romance_private` 必须带 `romance_state`；`combat_callout` 和 `rescue` 必须有 ≤48 字的气泡；每条 `grief` 台词都必须设置 `about`。
- 所有同伴台词都设置 `requires_speaker_alive: true`；没有任何一条用谓词选取“说话人已死亡”的状态；哀悼台词只对**其他**已死亡、且说话人确实知情的同伴触发。

### 8.3 依赖

- Wave 1–3：`char.*`、`rel.stage.* / rel.rule.* / rel.pair.*`、`rom.route.* / rom.scene.*`、`mort.state.* / mort.memorial.* / mort.fault.*`、`surv.rule.*`、`party.rule.* / party.scene.*`、`pro.node.*`、`quest.*`、`prop.*`。
- Wave 4：`anim.*`（#57/#60）与 `audio.*`（#54/#59）。
- **JSON 依赖不指向 `dyn.*`、`inter.*`、`life.*`**，以保持引用图无环；这些关系只在第五节中按 ID 说明。

### 8.4 未解决问题与限制

1. **盲测 B 组尚未复测**：材料已就绪，答案单独存放，需要 `@creative-critic`（最好再找一位没看过的读者）按 B 组规则测试并记录结果。
2. **提案中的运行时旗标**：`flag.dlg.player_building_session`、`flag.dlg.player_respawned_recently`、`flag.dlg.ember_promised_player_time`、`flag.disclosure.mort_<dead>_death.to_<self>`（死亡告知）、`flag.mort.grief_callbacks_opted_out`（玩家开关）都需要工程侧由本地事件设置，目前不是任何 Wave 1–3 记录的产出。
3. 本库只对 `quest_ref_id` 和 `dependencies` 做引用检查。旗标不是记录，校验器不追踪它们的写入方。
4. 同一条原版常识由三人各说一遍（例如黑曜石），是“事实一致、口吻不同”的刻意示范；这些台词指纹不同，**不算**参数替换。
5. 句法标记已经补到三人各约 21–22 条不含道具的台词上，但库里仍有一部分中性措辞（盲测 B 组的答案文件里如实标出了 3 句）。
6. 语音时长、气泡排版、打断手感、TTS 效果都**没有在游戏内测试过**。

---

## 九、Wave 5 修订记录（v1.1）

### 9.1 已关闭的问题

| 问题 ID | 来源 | 修改内容 | 回归证据 |
|---|---|---|---|
| IMM-001（严重） | 沉浸评审 | `muted == false` 只加在 5 类不经玩家触发的闲聊上（147 条）。问答、不确定、边界、拒绝回应、道歉、哀悼、交互回应、纵切片在静音时照常触发，改用字幕显示 | 构建器 `MUTE_SUPPRESSED_CTX`；只有这 5 类的记录带 `muted` 谓词 |
| IMM-002（严重） | 沉浸评审 | 15 条哀悼台词全部要求“亲眼目睹或被告知”并检查玩家的哀悼开关；3 条拒绝仪式台词要求 `ritual_opted_out`；营地类台词要求同队或在营地；`dlg.aria.bnd_father_not_today` 在 `flag.aria.corin_truth_faced` 之后不再触发 | 缺少 `about` 的哀悼台词会让构建直接报错 |
| IMM-004（严重） | 沉浸评审 | `slice_first_contact` 去掉同队要求并改写为远程通话；新增 `dlg.multi.slice_first_contact_portable` 便携分支；第 8 拍单句版与多回合版内容一致，旧的“咱俩”句移到 `mem_riverbank_first_solid` | `PLAYABLE_SLICE.md` 引用的 11 个 `dlg.*` ID 全部存在 |
| IMM-006（高） | 沉浸评审 | 三人的源文件中已清除“存档/本档/原版/主线/世界线/整合包/模组/按钮” | 对三份源文件做 grep，结果为 0 |
| IMM-007（高，对话部分） | 沉浸评审 | 全部 35 条 `pair_private` 记录（含 2 条多回合场景）都加上了隐私墙谓词 | 见 5.3 节 |
| CRIT-006（高，对话部分） | 创作评审 | 折痕动作只允许用于第四章（构建器强制）；`aria_control_callout` 改为“替你重新打包”；第 5 拍的动作改为 `check_compass → breath_exhale_disagree → pass_map_sheet` | 构建器会对第四章以外的折痕引用报错 |
| CRIT-007（高，对话部分） | 创作评审 | 艾姆柏库里只剩 1 条跳过试车的台词（`apology_skipped_test`）；提到“停机/闸”的单句减到 3 条，多回合场景中为 0；`ember_halts_unsafe_rig` 改写为“操作者太累”；`ember_apology_after_risk` 改为 `ember_apology_promised_your_time`（社会性错误） | 对源文件计数：停机/闸 = 3 / 0 / 0（艾姆柏 / 艾莉娅 / 莉拉），多回合 = 0 |
| CRIT-009（中） | 创作评审 | 三种不同的哀伤形状（见 1.7 节），删除共用模板 | 黑名单模板零命中 |
| CRIT-010（中） | 创作评审 | 三种不同的道歉形状（见 1.3 节），全库禁用共用骨架 | 正则 `是我.*(往后|下回|这回|以后)` 零命中 |
| CRIT-022（中，Wave 5 复测新增） | 创作评审 | 防止句法标记本身变成新口癖：莉拉的“？……”从 28 条减到 17 条（≤10%）；她的分歧句不再用艾莉娅式的“你定/你拍板”收尾（0 条）；她的道歉里“不辩”类收尾只留 1 条；艾姆柏的哀悼里“手抖”只留 1/5；评审给的示例句（`dry_humor_cliff`、`friendship_say_it_straight`）改写成作者自己的版本 | 构建器 OK；对源文件计数：？…… 17、你定类 0、不辩类 1、手抖 1 |
| CRIT-017（中，对话部分） | 创作评审 | 艾莉娅的薄荷哀悼句不再提薄荷；莉拉提到吃栗子的台词减到 3 条（她不太爱吃，爱看艾姆柏剥）；莉拉的书签改为蕨叶 | 莉拉源文件中“栗子”出现在 3 行 |
| CRIT-018（中） | 创作评审 | 三人各有一个不依赖道具的句法标记（见第一节表格），三人各改写约 21 条不含道具的台词，并区分了 12 条三人平行的台词（挥手、暖手炉、标签箱、安静、屋檐等）；随机抽取了全新的 B 组 24 句，答案单独存放 | 等待 `@creative-critic` 复测 |

### 9.2 回归示例

`dlg.ember.grief_aria_satchel_buckle`：
- **修订前**：只要求 `alive(char.ember)` 和 `companion_state_is(char.aria, permanently_dead)`，所以留在营地、没有任何人告诉她的艾姆柏也会“知道”艾莉娅死了。
- **修订后**：`knowledge_gate.required_predicates` 要求 `flag.mort.aria.witnessed_by_ember` 或 `flag.disclosure.mort_aria_death.to_ember` 至少一个为真，并要求 `flag.mort.grief_callbacks_opted_out == false`；同时 `state_predicates` 要求她同队或在营地。
- **构建器拦截**：如果有人再写一条不带 `about` 的哀悼台词，构建会直接失败，报错 `grief line without about`（Wave 5 修订过程中就实际报出过一次：`dlg.ember.grief_ritual_declined`）。

### 9.3 修订后验证（2026-12-15 13:38Z 实际运行）

- `build_dialogue_bank.py`：`[OK]`，0 个作者错误；每人任意 5 字片段的最大重复次数为 2 / 2 / 3（艾莉娅 / 艾姆柏 / 莉拉）。
- `schema_checker`：4 个对话文件全部 0 错误。
- `graph_and_state`（`strict_refs=True`，使用清单中注册的道具）：passed，0 错误，0 警告，0 条 `dlg.*` 问题；`dialogue_lines` raw 566 / unique 566 / excluded 0（艾莉娅 179、艾姆柏 181、莉拉 182、多回合 24）。
- `run_validation.py --mode full`（13:38Z）：退出码非 0，原因是 1 处 schema 错误，位于 `characters/lyra/personal_chapters.json`，属于 `@lyra-writer` 当时正在修订的文件，**不在本目录**。除此之外：1417 条记录 0 图/状态错误，17/17 负例全部拦截，68/68 场景用例通过；报告中“Per-Companion Dialogue Quality”一项为 PASS（clichés=0，bubble_violations=0）。
- `run_validation.py --mode full`（13:44Z，该文件修复后重跑）：**PASS（exit=0）**。12 个 schema 0 错误；27 个生产 JSON 0 schema 错误；1417 条记录 0 图/状态错误、0 警告、0 延迟引用；17/17 负例全部拦截；68/68 场景用例通过。

### 9.4 去破折号口癖与对话库审计（2026-12-16）

- **CRIT-022 遗留观察关闭**：改写 `src/ember_src.py` 中 43 条机械使用 `——` 的台词，用逗号、句号、感叹号、分号与自然断句替换，保留 5 处真正的中断/卡顿/信号切入（`awkward_wrong_part`、`awkward_story_cut`、`rescue_self_pinned`、`grief_lyra_unfinished_stories`、`slice_first_contact`），`ember_lines.json` 的 `——` 由 **48/181 (26.5%)** 降至 **5/181 (2.8%)**（艾莉娅 3/179、莉拉 6/182）；同时把 `src/multi_src.py` 中 1 处非打断破折号改为逗号（`multi_turn_scenes.json` 的 `line_zh` 维持 2 条、`multi_turn_turns` 为 5 条）。
- **盲测与旗标审计**：同步更新 `blind_test_b.md` 与 `blind_test_b_key.md` 中的 4 条艾姆柏条目（#1、#2、#8、#24）及判定线索（移除“破折号”作线索，改为实际口吻特征）；确认全库玩家可见文本 `本存档` 为 0；确认 `build_dialogue_bank.py` 与各哀悼台词统一使用规范旗标 `flag.mort.grief_callbacks_opted_out`；移除 `lyra_src.py` `grief_ritual_declined_ok` 重复的 `after_flag` 并在 `build_dialogue_bank.py` 中对 `knowledge_gate.required_predicates` 去重，同时为 `dlg.multi.silence_after_companion_loss` 补上 `flag.mort.grief_callbacks_opted_out == false` 门控。
