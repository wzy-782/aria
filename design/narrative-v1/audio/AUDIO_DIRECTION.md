# 《星图协会 · 遗境图鉴》音频与配音导演圣经（`AUDIO_DIRECTION.md`）

- **文档版本**：`1.0.0`（对应 `narrative-v1`）
- **主责角色**：`@audio-director`
- **资产范围**：`design/narrative-v1/audio/`（本圣经 + `audio_cues.json`，共注册 **64 条**唯一 `audio.*` 记录）
- **配对机器数据**：[audio_cues.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/audio/audio_cues.json)
- **上游正典与规范**：[CANON.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/CANON.md)、[DECISIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/DECISIONS.md)、[audio_cue.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/audio_cue.schema.json)、[id_manifest.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/id_manifest.json)、[runtime_mapping.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/runtime_mapping.md)
- **角色与动作上游对齐**：艾莉娅 / 艾姆柏 / 莉拉三份 `CHARACTER_BIBLE.md`、Wave 3 生存/死亡/组队/关系规范，以及 `@animation-director` 冻结的 72 项 `anim.*` 动作与打击点节拍（看板 `#57`）。

> [!NOTE]
> **设计期交付声明（零录音要求）**：本交付物为系统设计与导演规范文档（`recording_required_for_design_v1: false`），**不包含也不声称已完成**真实配音录制、音频文件混缩或客户端发声引擎代码。所有条目均分配标准化占位资产键（`aria:audio/...`）与确定性本地触发/静音/字幕回退规则，供后续美术/音频录制及客户端工程冲刺直接落地。

---

## 一、总体声学美学与四条刚性设计边界

### 1. 声学美学：“手艺、火候与留白”
面向数百小时的方块沙盒游玩，音频设计的第一原则是**耐听、克制、与方块世界同频呼吸**。如果声音像闹钟或手游弹窗一样不断索取注意力，玩家不出两小时就会关掉同伴音量。因此，本项目的全部声景围绕三种物理质感搭建：
1. **手艺材质（Tactile Craft）**：防水羊皮纸的粗纤维摩擦、磨润的黄铜罗盘合盖、油布工具囊与铁皮水壶、煤油防风提灯铁丝晃动、炭笔在石灰石与棉麻纸上的砂响。
2. **生活火候（Domestic Warmth）**：文火大麦汤的微沸气泡、硬木炭在避雨棚内的细微爆裂、雨滴敲在打蜡帆布上的稀疏间隔、热茶注入旧铁皮杯的温润水声。
3. **呼吸留白（Intentional Breathing Room）**：把**有意识的安静**视作一等声学层——大段落的探索、建造、听雨、守夜不填满音乐也不强行插话，而是以极低电平的空气底噪与偶尔一颗木炭响声告诉玩家：“同伴在场，画面没卡死，你也不必急着开口。”

### 2. 四条不可逾越的系统边界
1. **全本地零成本与零逐刻推理（`local_zero_cost`）**：所有语音方向触发、道具拟音、主题动机、环境床与字幕回退均由客户端/服务端确定性本地状态驱动，**`per_tick_llm_calls = 0`**，离线断网可 100% 完整发声或显示字幕。
2. **亡者永久静默锁死（Dead-Speaker Vocal Lockout）**：依据 `MORTALITY_AND_GRIEF.md` 与 `PARTY_PROTOCOL.md`，一旦 `char.aria` / `char.ember` / `char.lyra` 在 Adventure 或 Hardcore 模式进入 `permanently_dead`，所有关联该角色 `companion_id` 的实时语音与非语言呼吸反应立即永久锁死（`state_predicates` 强制要求 `alive: true`）。纪念场景仅使用无台词环境音、放置火石铜牌拟音与极简追忆乐句，绝不播放亡者“新声音”，绝不借遗产语音泄露莉拉 `strict_no_posthumous_leak` 秘密。
3. **隐私声学隔离（Acoustic Privacy Wall）**：标记 `pair_private` 的低声倾诉与亲密气息严格限制在 `<= 8` 格近距范围，配合 `PARTY_PROTOCOL.md` 的 8–12 格营地空间礼让，其余在营同伴绝不“隔火偷听”，也不在后续三人闲聊中复用私密语调线索。
4. **静音平等与零负罪感（Mute & Silence Parity）**：每一条注册 `audio.*` 均强制绑定 `respects_mute_toggle: true`。无论玩家开启全局静音（`silent_mode: true`）、禁用恋爱路线，还是在营地选择沉默不答，声学系统立即安静让位并以清晰双编码字幕保底全部玩法与解谜可读性，绝不弹出任何催促或委屈提示。

---

## 二、三位同伴配音导演规范、语速、呼吸与专有名词读音表

### 1. 艾莉娅（`char.aria`）— `audio.voice.aria.core_direction`
- **声线与年龄感**：24 岁成年女性偏中低音区（约 `195–235 Hz` 基频带），声带质感干燥清爽、略带磨砂暖意，像走过多年泥路和渡口、声音却依然稳当的野外老手；绝非甜美少女音，也绝非端着架子的冷漠女官。
- **语速与停顿节奏**：常态 **`3.8–4.5 字/秒`**，句子短实（1–3 句），先把结论和地形判断稳稳落地，句末干脆收音留给玩家自己拍板，绝不在句尾故意上扬拖长成“客服式反问”。仅在 Ch.4 因害怕失控而硬推绕路方案时，语速短暂上提至 `4.8–5.2 字/秒` 且句间换气变短；被玩家戳穿并松口后，先经历 `1.2–1.5 秒` 诚实停顿，再降回 `3.4–3.8 字/秒` 的平缓低音。
- **呼吸特征**：开口前常见极轻的鼻腔定气（不夸张“深吸气演戏”），笑点多落在吐字末尾带出的极短气声笑；思考或核对罗盘刻度时偶尔有一声极短的单音平调轻哼“嗯”。
- **冷幽默演法**：用完全正经、陈述路况般的平直语调说出荒诞句（如“下面三丈全是空气”“那只羊执行力比档案室强”），**禁止自己先笑场或加重重音暗示好笑**。
- **绝对禁区**：禁止“很高兴为您服务”式客服扬调；禁止朗读舞台动作旁白；禁止因为玩家改变路线或盖房子而叹出带委屈或责备意味的长气。

### 2. 艾姆柏（`char.ember`）— `audio.voice.ember.core_direction`
- **声线与年龄感**：22 岁成年女性中亮音区（约 `225–270 Hz` 基频带），口腔共鸣明快有力、带一点矿镇姑娘的接地气爽朗和说话时的笑容温度，像热炉边卷着袖子递扳手的熟人；绝非尖锐高频二次元萝莉音，更非疯癫爆炸狂人腔。
- **语速与停顿节奏**：常态 **`4.5–5.3 字/秒`**，起承利落、咬字干脆，像校准顺畅的棘轮一样有四拍律动感。看到巧妙红石或水车结构时语速可微升至 `5.6 字/秒` 但字头清晰不糊嘴；当她察觉同伴疲惫、听到灰炉镇旧工友消息，或在第 4 章红线试车认错时，语速主动放慢至 **`3.5–4.1 字/秒`**、音量降 `3–4 dB`、高频齿音收敛，呈现真实的体恤与沉稳。
- **呼吸特征**：拉下 `prop.ember_goggles` 干精细活前有一口干净短促的屏气吸气；修顺铜壶或水车后心情好时，会无意识哼一段几乎贴着气声的四拍工坊调；手背被烫到或硬撑被戳穿时只发出极短克制的轻嘶吸气，立刻转回手头活计。
- **热心与自嘲演法**：打趣时带轻快鼻笑和嘴角上扬感，绝不挖苦别人短处；被玩家指出设计缺陷并改错时，转折在 `400ms` 内完成——先半秒短顿，随即亮起眼睛痛快认账。
- **绝对禁区**：严禁“爆炸就是艺术！”式嘶吼破音；严禁矫揉造作的撒娇躲责腔；严禁在停机认错戏里强行哭腔煽情。

### 3. 莉拉（`char.lyra`）— `audio.voice.lyra.core_direction`
- **声线与年龄感**：外观约 25 岁成年女性清润中音区（约 `210–250 Hz` 基频带），共鸣通透干净、气息绵长平稳，像微雨夜里捧着热茶坐在对面的老友；绝非悬在半空的“神明先知咏叹调”，也非死气沉沉的冷冰冰机器人。
- **语速与停顿节奏**：常态 **`3.4–4.1 字/秒`**，从容不迫，允许句与句之间出现 **`400–800ms`** 的自然思考空白，听感松弛且绝不抢话。遇到有趣古书批注时的冷幽默往往**慢半拍**轻轻落下，带一点鼻腔微弯的笑意；在真正感到害怕或坦白记不起茶味时，修辞瞬间剥离，语速降到 `3.0–3.4 字/秒`，直白朴素得像刚开口没备课的学生。
- **呼吸特征**：倾听或拿不准某事时，唇边会有一段轻柔气声“嗯……”，表达“我在听，不急着拍板”；只有在强行向星图册索取记忆、指尖发冷的瞬间，才出现短促轻微的冷气倒吸并迅速收声归静。
- **实证克制演法**：讲旧历、铭文或模组边界时像聊家常般举重若轻，绝不背论文；遇到他人隐私话题时音量自然压低一分，留出体面距离。
- **绝对禁区**：严禁“凡人，星辰早已注定”式谜语人咏唱腔；严禁故意放慢拉出故弄玄虚的空洞混响；严禁透视读心式语气。

### 4. 专有名词读音、重音与正音指南（Pronunciation Guide）

| 专有名词 | 汉语拼音与声调 | 重音与连读口型指引 | 常见错读避坑（配音员/TTS 必校） |
|---|---|---|---|
| **星图协会** | `Xīngtú Xiéhuì` | 轻重均平，“星图”略实，“协会”自然落尾 | 切忌读成仪式化朗诵腔或生硬切开成两截 |
| **折光台** | `Zhéguāngtái` | “折”读二声 `zhé` 咬清，三字连贯上扬 | **严禁**错读为 `zhē`（折腾）或 `shé`（折本） |
| **灰炉镇** | `Huīlúzhèn` | 重音落于“灰炉”，带生活市井烟火气 | “炉 `lú`”饱满圆润，不带播音腔夸大卷舌 |
| **柯林** | `Kēlín` | `Kē` 平稳起音，`lín` 轻落不拖长 | 艾莉娅提及父亲时保持克制口语，绝不带哭腔颤音 |
| **艾莉娅** | `Àilìyà` | 连续三个去声需作轻重缓冲：`Ài`（微重）-`lì`（轻过渡）-`yà`（柔和收音） | 避免念成机械生硬的三记砸钉“艾·莉·娅！” |
| **艾姆柏** | `Àimǔbó` | “柏”此处为 Ember 音译，**定读 `bó`（二声，同琥珀/柏林）**；`mǔ` 轻短过渡 | **严重错误警告**：绝对不可读作树名 `bǎi` 或 `bò` |
| **莉拉** | `Lìlā` | 轻快干净，前去声后阴平 | `lā` 收得短而不飘，不带撒娇拖音 |
| **缄星院** | `Jiānxīngyuàn` | “缄”定读 **`jiān`（一声，意为封口/静默）**，略压实后轻收“院” | **严重错误警告**：不可误读为 `xián`（咸）或 `zhēn`（针） |
| **大断层** | `Dàduàncéng` | 地质学常识口吻，“断层”略实，不带灾难旁白渲染 | 避免夸张的末日重读 |
| **复漂纪 / 旧纬纪** | `Fùpiāojì / Jiùwěijì` | “纪 `jì`”轻收，“纬”读三声 `wěi` | 不可把“纬 `wěi`”误读为四声 `wèi` |
| **铁砧理事会** | `Tiězhēn Lǐshìhuì` | “砧”定读 **`zhēn`（一声）** | 不可误读为 `zhàn`（占） |
| **无风之镜** | `Wúfēng zhī Jìng` | 平稳叙述感，“镜”收得清透不加神秘回声 | 不可念成魔幻地名宣誓口吻 |
| **炽脉层 / 虚穹层** | `Chìmàicéng / Xūqióngcéng` | “炽”读 `chì`，“穹”读 `qióng` | 不可把“炽”误读为 `zhì` |
| **《歇脚车》** | `Xiējiǎochē` | 艾姆柏带笑意的矿镇土名，口语亲切 | 不可念成冰冷工业代号 |

### 5. 非语言反应声谱表（Nonverbal Reaction Sheet — 13 项注册 Cue）

| 注册 ID | 角色 | 类型 | 时长 / 包络 | 声学与表演质感说明 | 严格区分红线 |
|---|---|---|---|---|---|
| `audio.voice.aria.dry_chuckle` | `char.aria` | 冷幽默轻笑 | `420ms` · 鼻息起音快收 | 短促克制的低气声轻笑（“哼……行吧”前导气笑） | 不开怀大笑，不带嘲讽讥笑感 |
| `audio.voice.aria.disagreement_breath` | `char.aria` | **分歧收声吐息** | `950ms` · `200ms` 顿吸 + `750ms` 缓呼 | 刚想辩解却忽然闭嘴、松开控制欲后吐出一口坦诚平静的气 | 绝非不耐烦白眼长叹 |
| `audio.voice.aria.listening_hum` | `char.aria` | 倾听单音轻哼 | `360ms` · 平稳低中音 | 极轻单音“嗯”，用于确认接收或看清地图刻度 | 音调平直微落，不敷衍 |
| `audio.voice.aria.camp_relief_sigh` | `char.aria` | 雨夜卸力轻叹 | `1100ms` · 柔和胸腔泄气 | 脱下湿斗篷坐在避雨棚里喝到热汤前的踏实呼气 | 零焦虑、零委屈或哀怨感 |
| `audio.voice.ember.amused_chuckle` | `char.ember` | 促狭短笑 | `480ms` · 鼻腔轻嗤接半声笑 | 调侃自己或旧规程时的爽朗短笑 | 笑完留余地，绝不刺耳高尖 |
| `audio.voice.ember.wrench_breath_intake` | `char.ember` | 拉镜屏息吸气 | `380ms` · 利落短吸 | 拉下 `prop.ember_goggles` 动手前稳住手腕的一口短定气 | 与卡顿惊吓声完全隔离 |
| `audio.voice.ember.workshop_hum_fourbeat` | `char.ember` | 四拍工坊轻哼 | `2400ms` · 贴气声四拍闭口哼 | 独立修顺零件后无意识哼出的稳当四拍（102 BPM），可随时打断 | 仅在安全闲暇时触发，受静音开关管控 |
| `audio.voice.ember.burn_wince_hiss` | `char.ember` | 烫伤克制轻嘶 | `320ms` · 齿间极轻吸气 | 碰热炉壁或硬撑被撞破时的短促收手吸气 | 克制写实，绝不卖惨夸张痛呼 |
| `audio.voice.lyra.soft_chuckle` | `char.lyra` | 翻书低笑 | `520ms` · 慢半拍气笑 | 看到古人批注互怼或自己认输时的清润低笑 | 温和带人间气，不神秘莫测 |
| `audio.voice.lyra.memory_chill_intake` | `char.lyra` | 记忆发冷倒吸气 | `540ms` · 极轻倒吸后骤静 | 强行索问星图典当记忆时指尖失温的微颤短吸气 | 不做惊悚鬼片喘息 |
| `audio.voice.lyra.contemplative_hum` | `char.lyra` | 思索与留白轻哼 | `450ms` · 柔和尾音微停 | 托着 `prop.lyra_star_crystal` 观察未知事物时的轻哼“嗯……” | 表“暂不急着下定论”，不故作高深 |
| `audio.voice.shared.combat_alert_intake` | 现役触发者 | **战斗突发警觉吸气** | `220ms` · 爆发前短吸 | Tier 1 遇袭瞬间收住日常闲聊的本能警觉吸气（紧跟 `combat_interrupt_alert`） | 单次触发受 `4s` 冷却防刷屏 |
| `audio.voice.shared.companionable_silence_beat` | 现役/营地 | **刻意留白静默节拍** | `3800ms` · 零语音（仅极微呼吸与衣料摩擦） | 明确宣告“此刻最好的回答是沉默”的无声陪伴反应 | 绝对禁止系统误判为超时报错 |

---

## 三、原创音乐动机简报（`audio.motif.*`）与“有声留白”环境静音设计（`audio.amb.*`）

### 1. 八项原创音乐动机设计简报（全部遵守极简室内乐配器，严禁宏大交响轰炸）

| 动机 ID | 主题归属 | 拍号 / BPM / 调式 | 配器编制（手艺音色） | 旋律轮廓与克制用法 | 冷却与时限 |
|---|---|---|---|---|---|
| `audio.motif.society_meridian_theme` | 星图协会与世界主线 | `6/8` · `84 BPM` · D 多利亚调式 | 尼龙吉他指拨 + 中音木笛 + 极轻黄铜钟片泛音 | 由三度上行迈向五度留白，像翻开一页还空着大半的地图；绝不用沉重铜管压迫 | 最长 `14s` · 冷却 `300s` |
| `audio.motif.aria_open_horizon` | 艾莉娅《没有终点的地图》 | `4/4` · `76 BPM` · G 混合利底亚调式 | 弱音木吉他 + 柔和风琴风箱（模拟干爽山风）+ 木制沙锤轻刷 | 四小节内保留两拍休止，末音故意停在未完全解决的九音上，呼应“只画虚线不写死终点” | 最长 `12s` · 冷却 `240s` |
| `audio.motif.ember_hearth_fourbeat` | 艾姆柏《会歇息的城市》 | `4/4` · `102 BPM` · C 大调五声音阶 | 暖木琴（软毛毡槌）+ 钢弦拨奏 + 极轻铜壶共鸣谐波 | 规整稳当的“哒—哒—哒—休”四拍工作律动，最终柔和放慢停在温暖主和弦，像收工熄炉 | 最长 `11s` · 冷却 `240s` |
| `audio.motif.lyra_thirteenth_margin` | 莉拉《不存在的第十三颗星》 | `13/8`（拆为 `3+3+3+2+2`）· `72 BPM` · E 小调泛音 | 钢片琴弱奏 + 竖琴天然泛音 + 极淡玻璃谐振 | 以不对称十三拍轻点星格，**留白时间占 55% 以上**，尾音清澈消散，拒绝神秘宗教感 | 最长 `13s` · 冷却 `240s` |
| `audio.motif.trio_camp_hearth` | 三人共处营火与商议 | `3/4` · `80 BPM` · D 大调 | 木笛（艾莉娅）、木琴轻敲（艾姆柏）、钢片琴点缀（莉拉）短暂轮奏 | 三件乐器先各自奏出一小句互不掩盖的动机，最后在炉火上融成一个轻量九和弦后自然退场 | 最长 `14s` · 冷却 `360s` |
| `audio.motif.memory_callback_echo` | **Playable-on-Paper Slice 记忆回调** | 无固定强拍 · `~70 BPM` · 取自当下在场角色调式 | 单件对应同伴主奏乐器奏出 `3.5s` 倒影短句（两至四个音） | 只做记忆钩沉的轻量回响，音量上限 `-16 LUFS`，遇对话立刻让路 `-10 dB` | 最长 `4.2s` · 冷却 `180s` |
| `audio.motif.quiet_remembrance` | 永久阵亡哀悼与重返旧营地 | `4/4` 自由散板 · `58 BPM` · A 自然小调 | 单支独奏低音长笛/弱音大提琴空弦泛音（无和声堆砌） | 极度克制，仅 4 个缓慢呼吸长音，不推泪点、不强迫悲伤；若玩家跳过仪式则 0 播放 | 最长 `10s` · 冷却 `600s` |
| `audio.motif.atlas_horizon_epilogue` | 世界/个人终章与独行收束 | `6/8` · `82 BPM` · G 大调 | 尼龙吉他 + 木笛 + 暖木琴 + 钢片琴（渐弱转为环境风声） | 从克制走向开阔，不靠大鼓与宏大合唱，而是像天亮后重新收好背包准备再出发 | 最长 `18s` · 仅终局触发 |

### 2. 专章：环境静音设计（Ambient Silence Design — `audio.amb.*`）

> **核心声学论证**：在传统工程里，“沉默”常被偷懒做成“什么文件也不播（Digital Zero / Dead Air）”。但在玩家戴着耳机玩 300 小时沙盒时，**突然的绝对数字零电平会让人怀疑游戏掉线、音频驱动崩溃或角色卡死**。真正的舒适沉默，是由精心雕刻的**空间空气底噪 + 大比例留白间隔 + 零突兀包络**组成的“有声静默层”。

1. **三层“有声静默”结构**：
   - **底层 · 空间空气柱（Air Floor，`-47` 至 `-42 LUFS`）**：极平缓、无循环接缝（Seamless Pink/Brown-Filtered Room Tone），随所在空间与雨棚变化微调高频滚降（例如棚下带一点木梁低频共鸣，旷野则多一点微弱高频空气流动）。
   - **中层 · 随机稀疏物理微响（Sparse Micro-Events，占时 `< 35%`）**：确保任意 10 秒窗内有 **`>= 60%` 为纯净空气留白**。例如 `audio.amb.campfire_rain_silence` 里，油布雨滴不是密集白噪声瀑布，而是有疏有密的单个雨滴撞击与每 4–7 秒才出现一次的轻柔硬木炭爆裂。
   - **边界 · `1200ms` 呼吸淡入淡出包络**：任何对话、动机结束退场或切换场景时，环境床绝不硬切，始终以 `1200ms` 对数曲线接回呼吸感。
2. **九大注册环境静默床分工**：
   - `audio.amb.campfire_rain_silence`（**Slice 营火细雨留白床**）：避雨棚外细雨落帆布 + 两步外文火炭轻爆 + 刻意留空的夜空气，专为零台词雨夜陪伴与无云端静默营地打造。
   - `audio.amb.hearth_embers_soft`：室内或深夜更贴近的炭火余温与微沸铜壶微响，服务 `pair_private` 私密交谈与深夜共坐（`ROMANCE_AND_FRIENDSHIP.md`）。
   - `audio.amb.overworld_breeze_grass`：主世界晴日旷野与草甸轻风床，极其稀疏的草叶摩挲与远空空气流，让长途建造与探索有空间透气。
   - `audio.amb.night_crickets_wind`（对接 `@companion-life`）：晴朗夜晚与守夜时的远方零星草虫鸣与平稳晚风，严格控制中高频刺耳度。
   - `audio.amb.solo_wind_lantern`：零存活独行营地（`party.scene.solo_zero_survivor_camp`）专用床音——晚风拂过防风铜提灯铁架的轻微空腔低嗡，零人声、零逼哭配乐。
   - `audio.amb.memorial_cold_hearth`：空铜牌立石与冷灶遗物匣前近乎无声的肃静空气床，仅保留两块火石落定后的石壁空间感。
   - `audio.amb.cinderhearth_mine_drip`：灰炉镇及深板岩矿道声床——拉长洞穴早期反射与偶发滴水，让矿下有物理深度却不遮蔽怪物脚步与苦力怕嘶嘶声。
   - `audio.amb.nether_basalt_hum` & `audio.amb.end_windless_silence`：炽脉层以浑厚低频玄武岩热气流替代尖锐熔岩嘶吼；虚穹层“无风之镜”则抽空一切风声与生物声，仅留极高空间感的微弱晶尘震颤——当玩家随后从下界或末地回到主世界听见 `campfire_rain_silence` 的雨声时，立即产生极强的回家治愈反差（呼应 `WORLD_SPINE_BIBLE.md` Ch.5–Ch.6）。

---

## 四、动画打击点同步、3D 空间衰减、混音避让、战斗打断、字幕无障碍、静音与离线降级规则

### 1. 动画打击点 1:1 同步总表（已绑定 `@animation-director` `#57` 冻结注册 ID）

> 所有 `anim_id`、`beat_index` 与 `offset_ms` 均与 `audio_cues.json` 中的 `animation_hit_points` 数组完全一致。`offset_ms` 为音频触发点相对该动画关键拍 `timestamp_ms` 的毫秒偏移（`-500..+500 ms`；负值表示提前声画铺垫，正值表示落位余韵）。

| `audio.*` ID | 绑定 `anim.*` ID（`#57`） | `beat_index` | 动画关键拍基准时间 | `offset_ms` | 声画咬合说明 |
|---|---|---|---|---:|---|
| `audio.sfx.wax_seal_crack` | `anim.shared.wax_letter_open` | `1` | `650 ms` | `0` | 拇指掰开星图协会火漆印瞬间清脆碎裂 |
| `audio.sfx.parchment_unfold` | `anim.shared.wax_letter_open` | `2` | `1300 ms` | `+20` | 信纸展平、折痕绷直沙响 |
| `audio.sfx.parchment_unfold` | `anim.aria.unfold_field_map` | `1` | `550 ms` | `0` | 艾莉娅双手摊开红叉羊皮测绘图（**Slice Beat 2**） |
| `audio.sfx.crystal_chime_contact` | `anim.shared.hold_resonance_crystal` | `1` | `450 ms` | `-20` | 举起共鸣联络晶石亮起首道频段光晕（**Slice Beat 1**） |
| `audio.sfx.beacon_tripod_click` | `anim.shared.deploy_portable_beacon` | `1` | `700 ms` | `0` | 便携测绘信标三脚架支脚卡锁到位 |
| `audio.sfx.brass_compass_tick` | `anim.aria.check_compass` | `1` | `550 ms` | `0` | 翻开黄铜罗盘内盖并等待指针微颤卡格（**Slice Beat 8**） |
| `audio.sfx.brass_compass_tick` | `anim.aria.hide_map_crease` | `2` | `1250 ms` | `0` | 艾莉娅用黄铜罗盘底座“嗒”地压实折角（**Slice Beat 5**） |
| `audio.sfx.parchment_fold_tense` | `anim.aria.hide_map_crease` | `1` | `600 ms` | `0` | 艾莉娅用罗盘压实地图右上角折痕（**Slice Beat 5**） |
| `audio.sfx.parchment_smooth` | `anim.aria.smooth_out_crease` | `2` | `1350 ms` | `0` | 移开罗盘双指推平折痕，恢复诚实图面（**Slice Beat 5**） |
| `audio.sfx.clasp_metal_tap` | `anim.aria.touch_star_clasp` | `1` | `500 ms` | `0` | 指尖轻碰领口四角金星扣确认誓约（**Slice Beat 8**） |
| `audio.sfx.tin_lid_slide` | `anim.aria.slide_tin_box_seeds` | `1` | `650 ms` | `0` | 推开装干艾草与炒南瓜籽的扁锡盒盖 |
| `audio.sfx.camp_tea_pour_quiet` | `anim.aria.campfire_pour_tea` | `1` | `750 ms` | `0` | 营地提壶倒入热艾草茶（**Slice Beat 3**） |
| `audio.sfx.ember_goggles_click` | `anim.ember.goggles_pull_down` | `1` | `350 ms` | `0` | 护目镜卡扣拉下至眼前（**Slice Beat 2**） |
| `audio.sfx.ember_goggles_click` | `anim.ember.goggles_push_up` | `1` | `400 ms` | `0` | 停手倾听时将护目镜推回额头（**Slice Beat 8**） |
| `audio.sfx.ember_lantern_clink` | `anim.ember.adjust_lantern_bail` | `1` | `500 ms` | `0` | 提柄校直微晃，黄铜铁环发出清响（**Slice Beat 3**） |
| `audio.sfx.ember_wrench_ping` | `anim.ember.goggles_caliper_measure` | `2` | `1600 ms` | `0` | 扳手/卡尺轻敲铜管测音验证（**Slice Beat 2**） |
| `audio.sfx.steam_valve_hiss` | `anim.ember.lever_lock_twohand` | `1` | `750 ms` | `+40` | 压下共治停机闸后的稳态泄压放气 |
| `audio.sfx.lyra_crystal_hum_soft` | `anim.lyra.crystal_scan_low` | `1` | `500 ms` | `-40` | 掌心星晶低悬扫描异常时的柔和共振（**Slice Beat 2**） |
| `audio.sfx.lyra_crystal_drop_dissonance` | `anim.lyra.crystal_dim_flinch` | `1` | `450 ms` | `0` | 星晶骤黯收进袖口时的短促失谐沉降 |
| `audio.sfx.atlas_frost_ink_bloom` | `anim.lyra.crystal_scan_low` | `2` | `1350 ms` | `0` | 自书星图纸面凝出霜花空白并停笔（**Slice Beat 2**） |
| `audio.sfx.atlas_frost_ink_bloom` | `anim.lyra.atlas_auto_write_pause` | `2` | `1500 ms` | `0` | 自书星图写到未言明心事处骤停留白（**Slice Beat 3**） |
| `audio.sfx.atlas_leather_close` | `anim.lyra.atlas_turn_facedown` | `1` | `700 ms` | `0` | 合拢并反扣棕皮星图册守住隐私（**Slice Beat 8**） |
| `audio.sfx.charcoal_rubbing_stone` | `anim.shared.calibrate_meridian_ring` | `1` | `800 ms` | `0` | 炭笔拓印方位环与石碑刻度摩擦声 |
| `audio.sfx.charcoal_pencil_sketch` | `anim.aria.circle_map_charcoal` | `1` | `700 ms` | `0` | 在羊皮图或《普通日子小抄本》上刷刷批注速写 |
| `audio.sfx.charcoal_pencil_sketch` | `anim.lyra.atlas_auto_write_pause` | `1` | `600 ms` | `0` | 星图自书笔锋先稳步沙沙落墨（**Slice Beat 3**） |
| `audio.sfx.tin_mug_clink_warm` | `anim.lyra.preheat_two_mugs` | `1` | `750 ms` | `0` | 烫热两只旧铁皮杯并轻放木凳 |
| `audio.sfx.relic_anomaly_ping` | `anim.shared.relic_inspect_empirical` | `2` | `1600 ms` | `0` | 实证检测陌生模组/遗物瞬间的短促中立探音（**Slice Beat 4**） |
| `audio.voice.aria.listening_hum` | `anim.shared.honest_uncertainty_shrug` | `1` | `550 ms` | `0` | 面对未知配方或模组时坦然应声“得先验过才算”（**Slice Beat 4**） |
| `audio.voice.lyra.contemplative_hum` | `anim.lyra.ai_tool_think_crystal` | `2` | `1850 ms` | `0` | 托着星晶思索留白后轻哼“嗯……”再给出实证回应 |
| `audio.voice.aria.disagreement_breath` | `anim.shared.breath_exhale_disagree` | `1` | `600 ms` | `-30` | 行程分歧停顿吐息先于松肩收图落位（**Slice Beat 5**） |
| `audio.sfx.combat_interrupt_alert` | `anim.shared.combat_brace_alert` | `0` | `0 ms` | `0` | 遭遇偷袭第 0 帧立刻响起并抢占打断闲聊（**Slice Beat 6**） |
| `audio.voice.shared.combat_alert_intake` | `anim.shared.combat_brace_alert` | `1` | `350 ms` | `0` | 紧随警报沉身举盾时的单次短促警觉吸气（**Slice Beat 6**） |
| `audio.sfx.downed_beacon_pulse` | `anim.shared.downed_kneel_signal` | `1` | `600 ms` | `0` | Adventure 模式倒地跪伏投射温柔低频脉冲（**Slice Beat 6**） |
| `audio.sfx.rescue_channel_tick` | `anim.shared.rescue_stabilize_hold` | `1` | `500 ms` | `0` | 玩家按住施救读条时的稳态推进节拍（**Slice Beat 6**） |
| `audio.sfx.rescue_complete_breath` | `anim.shared.rescue_recovery_stand` | `1` | `550 ms` | `+20` | 救援完成拉起同伴稳伤后的齐松一口气（**Slice Beat 6**） |
| `audio.sfx.memorial_flint_tag_place` | `anim.shared.leave_flint_and_salt` | `1` | `850 ms` | `0` | 俯身在冷灶旁放妥两块火石与空铜牌轻响 |
| `audio.sfx.boot_yield_step_soft` | `anim.shared.sidestep_yield` | `1` | `400 ms` | `0` | 窄道/门洞侧身礼让时靴底轻蹭木石面 |
| `audio.sfx.rel_stage_hearth_chime` | `anim.shared.gift_decline_gentle` | `1` | `600 ms` | `0` | 关系里程碑或温和划界时的单音暖木铜弦提示 |
| `audio.voice.shared.companionable_silence_beat` | `anim.shared.ai_silence_companion_present` | `1` | `1200 ms` | `0` | 营火并肩静坐与零云端沉默节拍（**Slice Beat 7**） |
| `audio.amb.campfire_rain_silence` | `anim.shared.sit_campfire_quiet` | `1` | `1100 ms` | `0` | 坐下靠火堆时平滑接管雨棚留白环境床（**Slice Beat 7**） |
| `audio.voice.aria.listening_hum` | `anim.aria.dialogue_attentive_lean` | `1` | `800 ms` | `0` | 艾莉娅倾听微倾姿态配单音轻哼“嗯”（对齐 `#60`） |
| `audio.voice.ember.amused_chuckle` | `anim.ember.dialogue_animated_gestures` | `1` | `650 ms` | `0` | 艾姆柏鲜活手势说话配鼻腔轻笑（对齐 `#60`） |
| `audio.voice.lyra.soft_chuckle` | `anim.lyra.dialogue_calm_hand_pose` | `1` | `950 ms` | `0` | 莉拉从容手势配慢半拍清润低笑（对齐 `#60`） |
| `audio.sfx.ember_lantern_clink` | `anim.shared.mine_marker_torch_check` | `1` | `700 ms` | `0` | 矿道核验路标时提灯轻晃清响（对齐 `#60`） |
| `audio.sfx.distant_thunder_rumble` | `anim.shared.listen_to_rain` | `1` | `900 ms` | `+120` | 避雨棚抬头看雨后接远空沉雷微振 |
| `audio.amb.night_crickets_wind` | `anim.shared.night_watch_seated` | `1` | `1200 ms` | `0` | 守夜落座时切入夜虫与晚风留白声床 |

### 2. 3D 空间衰减、遮挡与私密隔离规则
- **衰减档位（`distance_attenuation_blocks`）**：
  - **`0` 格（2D 非空间化通道）**：主题动机（`audio.motif.*`）、全局提示音（`rel_stage_hearth_chime`）、倒地脉动告警（`downed_beacon_pulse` 在 `<= 24` 格内改用极低方向混音确保不漏救）。
  - **`8` 格（私密近距圈）**：扁锡盒推盖、铁皮杯轻碰、`pair_private` 低声倾诉与呼吸反应。配合 `PARTY_PROTOCOL.md` 中“自愿 1 对 1 交谈相距 8–12 格”规程，留在主营火的同伴处于自然声学衰减外，强化“无人偷听”的沉浸真实感。
  - **`12–16` 格（常规交互圈）**：正常对话声线（`voice_direction` 16 格可清听、16 格外快速滚降）、护目镜/扳手/提灯/星晶悬浮/羊皮纸展开。
  - **`24–48` 格（广域与环境触发圈）**：`combat_interrupt_alert`（24 格）、`steam_valve_hiss`（20 格）、`distant_thunder_rumble`（48 格远雷滚响）。
- **方崖与门洞遮挡**：当发声同伴与玩家之间存在 `>= 2` 格实心石块/方崖墙体时，客户端对其声源自动施加 `LPF 1800 Hz` 低通滤波与 `-5 dB` 衰减（`combat_alert` 类关键生存提示除外，仅做轻微方位偏移不削弱可听度）。

### 3. 并发上限、混音编组与 Sidechain Ducking 矩阵

系统划分五个独立 `ducking_group` 混音母线，通过确定性优先级与平滑侧链避让保证任何时候都**不糊、不吵、不三路抢话**：

| 混音母线 (`ducking_group`) | 同时发声上限 | 避让规则（触发本组时对下级压制） | 重叠冲突策略 (`overlap_policy`) |
|---|---|---|---|
| `combat_alert` | `2` | **强压制**：`voice` `-18 dB` / 立即中止；`motif` 立即淡出（`150ms`）；`sfx_prop` `-12 dB`；`ambient` `-10 dB` | `cancel_lower_priority`（战斗瞬间清场） |
| `voice` | `1`（硬锁单说话者） | **礼貌让位**：`motif` `-9 dB`；`ambient` `-4 dB`；`sfx_prop` `-3 dB` | `queue`（常规对话排队 `<= 2500ms` 窗口）或 `skip_if_busy`（呼吸杂音跳过不抢主句） |
| `sfx_prop` | `4` | 仅对 `ambient` 施加 `-2 dB` 微避让，确保手艺细节清晰可触 | `skip_if_busy`（同名拟音设 `250ms–1200ms` 防抖冷却） |
| `motif` | `1` | 对 `ambient` 施加 `-3 dB` 让旋律有空间而不盖住雨声 | `skip_if_busy`（若已在播更高优先级场景或战斗则跳过，不排队堆积） |
| `ambient` | `2`（跨区交叉淡变） | 不压制任何组，只作底层空气托底 | `duck_ambient`（新环境床以 `1200ms` 交叉淡入顶替旧床） |

### 4. 战斗与救援中断优先权阶梯（0–100，严密对齐 `LOCAL_SURVIVAL_AI.md` 与 `MORTALITY_AND_GRIEF.md`）
- **Rank `95–100`（Tier 1 战斗打断与保命）**：`audio.sfx.combat_interrupt_alert` (`100`)、触发者 `audio.voice.shared.combat_alert_intake` (`95`)。在 `in_combat` 上升沿 `0ms` 瞬间触发，强制截断在途闲聊 TTS/语音播放、同步触发动画 `<= 150ms` 收起日常道具（地图/星图/茶杯）的清理音效，并向后端发出 `CancellationRequest` 丢弃迟到语音包。
- **Rank `88–94`（Tier 2 倒地与救援读条）**：`audio.sfx.downed_beacon_pulse` (`92`)、`audio.sfx.rescue_channel_tick` (`90`)、`audio.sfx.rescue_complete_breath` (`88`)。
  - **暂停与故障冻结铁律**：在 `mort.fault.server_pause_freeze`（ESC 暂停）、`player_disconnect_freeze`、`chunk_unload_suspend` 或 `server_tick_lag_spike`（MSPT > 120ms / 单刻停顿 > 250ms）期间，`downed_beacon_pulse` 与 `rescue_channel_tick` 立刻随 `local_server_tick` 暂停而静止，绝不靠本地系统时钟继续播放误导性倒计时声！
  - **合法打断复位**：若玩家在读条中途被敌怪击退（`anim.shared.rescue_interrupted_recoil`），`rescue_channel_tick` 在 `0ms` 内立刻硬切中止（绝不继续瞎响“滴答”误以为还在拉人）。
- **Rank `70–85`（关键剧情对话与主动交互语音）**：核心对话方向、非语言分歧呼吸、危机提示语音。
- **Rank `40–68`（道具拟音与环境互动）**：拉镜、提灯、罗盘、羊皮纸、异常遗物探测、关系里程碑单音。
- **Rank `25–38`（原创音乐动机）** 与 **Rank `5–18`（环境留白声床）**：任何时候服从战斗与对话避让。

### 5. 字幕时机、无障碍双编码与全局静音规范
1. **字幕长度与停留时长（对齐 `OverheadBubbleState.java`）**：
   - 语音台词气泡与封闭字幕严格遵循**单行 `<= 48` 字符**、不含换行符、经 `sanitizeSingleLine` 清洗；停留时长受 `1500ms–15000ms` 区间约束（默认 `6000ms`），动作拟音与非语言反应字幕（如 `[艾莉娅 · 轻笑]`、`[中继器 · 稳态两拍 ● ○ ● ○]`）停留 `1800ms–3000ms` 后自动淡出，不遮挡视野。
2. **双编码视觉无障碍（Deaf / Hard-of-Hearing Parity）**：
   - 所有重要音频线索均拥有对应的 `silent_visual_fallback_zh` 与空间方位徽标（如 `[左侧 · 铜灯微晃]`、`[后方 · 急停举盾警戒]`、`[下方 · 柔和倒地脉动环]`），使听障玩家与关闭声音的玩家无需听音即可 100% 完成序章齿轮两拍检修、矿道空响侦测及危机救援。
3. **全局静音开关（`silent_mode: true` / `muted: true`）**：
   - 玩家可在客户端按键、对话界面或配置文件中一键切换 `silent_mode`（按 `(save_id, player_uuid)` 持久化于 `backend/aria/memory/store.py`）。
   - `muted == true` 时：`audio.voice.*`、`audio.sfx.*`、`audio.motif.*`、`audio.amb.*` **全部抑制硬件音频输出（0 dB -> 静音）**，无云端发声请求，自动切换至无障碍字幕/屏幕微提示或纯静默呈现，绝无“你关我声音我好伤心”的道德绑架。

### 6. 确定性离线与本地 TTS 降级策略（`tts_fallback_policy`）
由于 `design-v1` 不预设任何云端语音合成收费 API 或预先录制完成的人声包，系统按三档策略在本地零成本稳定运行：
1. **`subtitle_only_default`（默认离线零成本主路径）**：所有台词直接以自然简体中文对话窗 + `<= 48` 字头顶气泡呈现，辅以 1 声极轻的对应角色拟音锚点（`brass_compass_tick` / `ember_lantern_clink` / `lyra_crystal_hum_soft`）提示说话人已回应；零语音包依赖、零加载卡顿。
2. **`optional_local_tts_opt_in`（可选本地端侧 TTS 扩展槽位）**：仅当玩家在客户端配置中**显式开启**本地离线语音合成引擎（如本地系统语音或开源轻量中文声学模型，绝不上传对话至未授权第三方云端 TTS）时启用；遵循本圣经第 2 节的读音表、语速与停顿标签（SSML/标点分段），并在 `in_combat` 上升沿或 `CancellationRequest` 触发时于 `<= 50ms` 内中断播放，迟到返回包（`stale reply`）直接丢弃不发声。
3. **`nonverbal_chime_plus_subtitle`（非语言反应兜底）**：用于叹息、轻笑、吸气、沉默与战斗预警；若无真人录音，可用极其克制的 1 音乐器泛音或纯动画+封闭字幕替代（如 `companionable_silence_beat` 仅靠坐姿添柴动作与环境风声完整表达）。

---

## 五、64 项注册资产总表（`aria:audio/...` 占位 ID、优先级与 Wave 2–4 对照）

### 1. `audio.voice.*` — 声线规范与非语言反应（16 项）

| 注册 ID | 类别 (`cue_kind`) | 角色 | 优先级 | `ducking_group` | 战斗权 | 衰减(格) | 占位资产 ID (`aria:audio/...`) | TTS 策略 |
|---|---|---|---|---|---:|---:|---|---|
| `audio.voice.aria.core_direction` | `voice_direction` | `char.aria` | `P0` | `voice` | `78` | `16` | `aria:audio/voice/aria/core_direction` | `optional_local_tts_opt_in` |
| `audio.voice.ember.core_direction` | `voice_direction` | `char.ember` | `P0` | `voice` | `78` | `16` | `aria:audio/voice/ember/core_direction` | `optional_local_tts_opt_in` |
| `audio.voice.lyra.core_direction` | `voice_direction` | `char.lyra` | `P0` | `voice` | `78` | `16` | `aria:audio/voice/lyra/core_direction` | `optional_local_tts_opt_in` |
| `audio.voice.aria.dry_chuckle` | `nonverbal_reaction` | `char.aria` | `P1` | `voice` | `72` | `12` | `aria:audio/voice/aria/dry_chuckle` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.aria.disagreement_breath` | `nonverbal_reaction` | `char.aria` | `P0` | `voice` | `76` | `12` | `aria:audio/voice/aria/disagreement_breath` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.aria.listening_hum` | `nonverbal_reaction` | `char.aria` | `P1` | `voice` | `70` | `12` | `aria:audio/voice/aria/listening_hum` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.aria.camp_relief_sigh` | `nonverbal_reaction` | `char.aria` | `P1` | `voice` | `68` | `10` | `aria:audio/voice/aria/camp_relief_sigh` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.ember.amused_chuckle` | `nonverbal_reaction` | `char.ember` | `P1` | `voice` | `72` | `12` | `aria:audio/voice/ember/amused_chuckle` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.ember.wrench_breath_intake` | `nonverbal_reaction` | `char.ember` | `P1` | `voice` | `71` | `10` | `aria:audio/voice/ember/wrench_breath_intake` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.ember.workshop_hum_fourbeat` | `nonverbal_reaction` | `char.ember` | `P2` | `voice` | `62` | `10` | `aria:audio/voice/ember/workshop_hum_fourbeat` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.ember.burn_wince_hiss` | `nonverbal_reaction` | `char.ember` | `P1` | `voice` | `74` | `10` | `aria:audio/voice/ember/burn_wince_hiss` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.lyra.soft_chuckle` | `nonverbal_reaction` | `char.lyra` | `P1` | `voice` | `72` | `12` | `aria:audio/voice/lyra/soft_chuckle` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.lyra.memory_chill_intake` | `nonverbal_reaction` | `char.lyra` | `P1` | `voice` | `75` | `10` | `aria:audio/voice/lyra/memory_chill_intake` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.lyra.contemplative_hum` | `nonverbal_reaction` | `char.lyra` | `P1` | `voice` | `70` | `12` | `aria:audio/voice/lyra/contemplative_hum` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.shared.combat_alert_intake` | `nonverbal_reaction` | `null` | `P0` | `combat_alert` | `95` | `20` | `aria:audio/voice/shared/combat_alert_intake` | `nonverbal_chime_plus_subtitle` |
| `audio.voice.shared.companionable_silence_beat` | `nonverbal_reaction` | `null` | `P0` | `voice` | `60` | `8` | `aria:audio/voice/shared/companionable_silence_beat` | `subtitle_only_default` |

### 2. `audio.sfx.*` — 原创道具、UI、生存与纪念拟音（31 项）

| 注册 ID | 归属 | 优先级 | `ducking_group` | 战斗权 | 衰减(格) | 占位资产 ID (`aria:audio/...`) | 核心用途与出处对齐 |
|---|---|---|---|---:|---:|---|---|
| `audio.sfx.crystal_chime_contact` | 共享 | `P0` | `sfx_prop` | `68` | `24` | `aria:audio/sfx/crystal_chime_contact` | **Slice Beat 1** 首次共鸣晶石接洽清鸣 |
| `audio.sfx.wax_seal_crack` | 共享 | `P0` | `sfx_prop` | `55` | `10` | `aria:audio/sfx/wax_seal_crack` | 序章火漆信封开启 / Ch.4 密函拆封 |
| `audio.sfx.beacon_tripod_click` | 共享 | `P0` | `sfx_prop` | `58` | `16` | `aria:audio/sfx/beacon_tripod_click` | 便携测绘信标支脚卡锁（坏哨兜底） |
| `audio.sfx.parchment_unfold` | `char.aria` | `P0` | `sfx_prop` | `56` | `12` | `aria:audio/sfx/parchment_unfold` | **Slice Beat 2** 羊皮图展开（对齐 `valid_quest_node.json`） |
| `audio.sfx.parchment_fold_tense` | `char.aria` | `P1` | `sfx_prop` | `60` | `10` | `aria:audio/sfx/parchment_fold_tense` | **Slice Beat 5** Ch.4 压折红叉图角紧绷折纸声 |
| `audio.sfx.parchment_smooth` | `char.aria` | `P1` | `sfx_prop` | `56` | `10` | `aria:audio/sfx/parchment_smooth` | **Slice Beat 5** 推平折痕恢复诚实图面 |
| `audio.sfx.brass_compass_tick` | `char.aria` | `P0` | `sfx_prop` | `58` | `10` | `aria:audio/sfx/brass_compass_tick` | **Slice Beat 8** 黄铜罗盘合盖微颤（对齐 `valid_quest_node.json`） |
| `audio.sfx.clasp_metal_tap` | `char.aria` | `P1` | `sfx_prop` | `52` | `8` | `aria:audio/sfx/clasp_metal_tap` | 轻触协会四角金星扣确认誓约 |
| `audio.sfx.tin_lid_slide` | `char.aria` | `P1` | `sfx_prop` | `46` | `8` | `aria:audio/sfx/tin_lid_slide` | 推开扁锡盒分炒南瓜籽与艾草叶 |
| `audio.sfx.ember_goggles_click` | `char.ember` | `P0` | `sfx_prop` | `58` | `10` | `aria:audio/sfx/ember_goggles_click` | **Slice Beat 2/8** 拉下或推回黄铜护目镜卡扣 |
| `audio.sfx.ember_lantern_clink` | `char.ember` | `P0` | `sfx_prop` | `54` | `14` | `aria:audio/sfx/ember_lantern_clink` | **Slice Beat 3** 暖光方提灯提柄微晃清响 |
| `audio.sfx.ember_wrench_ping` | `char.ember` | `P0` | `sfx_prop` | `60` | `16` | `aria:audio/sfx/ember_wrench_ping` | 扳手/卡尺敲击铜管或石壁听回响 |
| `audio.sfx.steam_valve_hiss` | `char.ember` | `P0` | `sfx_prop` | `62` | `20` | `aria:audio/sfx/steam_valve_hiss` | 齿轮中继器/停机闸黄铜泄压阀放气 |
| `audio.sfx.ember_kettle_whistle_clean` | `char.ember` | `P1` | `sfx_prop` | `48` | `16` | `aria:audio/sfx/ember_kettle_whistle_clean` | 调顺后的铜水壶清亮稳当哨音 |
| `audio.sfx.lyra_crystal_hum_soft` | `char.lyra` | `P0` | `sfx_prop` | `52` | `12` | `aria:audio/sfx/lyra_crystal_hum_soft` | 左手青蓝星晶立方日常微光低嗡 |
| `audio.sfx.lyra_crystal_drop_dissonance` | `char.lyra` | `P1` | `sfx_prop` | `64` | `12` | `aria:audio/sfx/lyra_crystal_drop_dissonance` | 星晶发冷失谐骤暗清响（`lyra/SCENES_AND_ARCS.md`） |
| `audio.sfx.atlas_frost_ink_bloom` | `char.lyra` | `P0` | `sfx_prop` | `60` | `10` | `aria:audio/sfx/atlas_frost_ink_bloom` | **Slice Beat 2** 自书星图霜花凝结停笔脆响 |
| `audio.sfx.atlas_leather_close` | `char.lyra` | `P0` | `sfx_prop` | `56` | `10` | `aria:audio/sfx/atlas_leather_close` | **Slice Beat 8** 反扣厚皮星图册守住他人隐私 |
| `audio.sfx.charcoal_rubbing_stone` | `char.lyra` | `P0` | `sfx_prop` | `52` | `12` | `aria:audio/sfx/charcoal_rubbing_stone` | 炭笔拓印方位环与碑文砂石摩擦声 |
| `audio.sfx.charcoal_pencil_sketch` | 共享 | `P1` | `sfx_prop` | `45` | `10` | `aria:audio/sfx/charcoal_pencil_sketch` | 营地速写与翻页铅笔刷刷声（对接 `@companion-life`） |
| `audio.sfx.tin_mug_clink_warm` | `char.lyra` | `P1` | `sfx_prop` | `48` | `8` | `aria:audio/sfx/tin_mug_clink_warm` | 旧铁皮杯轻碰与温茶入杯尾韵 |
| `audio.sfx.camp_tea_pour_quiet` | 共享 | `P1` | `sfx_prop` | `46` | `8` | `aria:audio/sfx/camp_tea_pour_quiet` | 营地暖壶轻倒热草茶/大麦茶（零催促） |
| `audio.sfx.relic_anomaly_ping` | 共享 | `P0` | `sfx_prop` | `65` | `16` | `aria:audio/sfx/relic_anomaly_ping` | **Slice Beat 4** 未知遗物/模组机关实证探音 |
| `audio.sfx.distant_thunder_rumble` | 共享 | `P2` | `sfx_prop` | `42` | `48` | `aria:audio/sfx/distant_thunder_rumble` | 远空沉雷轻滚（触发棚下躲雨观察，对接 `@companion-life`） |
| `audio.sfx.combat_interrupt_alert` | 共享 | `P0` | `combat_alert` | `100` | `24` | `aria:audio/sfx/combat_interrupt_alert` | **Slice Beat 6** Tier 1 遇袭瞬间收械切态警报 |
| `audio.sfx.downed_beacon_pulse` | 共享 | `P0` | `combat_alert` | `92` | `24` | `aria:audio/sfx/downed_beacon_pulse` | **Slice Beat 6** 倒地 600 tick 温柔低频脉冲 |
| `audio.sfx.rescue_channel_tick` | 共享 | `P0` | `combat_alert` | `90` | `12` | `aria:audio/sfx/rescue_channel_tick` | **Slice Beat 6** 救援读条稳步节拍（遇打断/卡顿冻结） |
| `audio.sfx.rescue_complete_breath` | 共享 | `P0` | `combat_alert` | `88` | `14` | `aria:audio/sfx/rescue_complete_breath` | **Slice Beat 6** 救援成功扶起稳伤舒缓落地声 |
| `audio.sfx.memorial_flint_tag_place` | 共享 | `P1` | `sfx_prop` | `58` | `12` | `aria:audio/sfx/memorial_flint_tag_place` | 放妥火石粗盐并挂上空铜牌轻响 |
| `audio.sfx.boot_yield_step_soft` | 共享 | `P1` | `sfx_prop` | `44` | `12` | `aria:audio/sfx/boot_yield_step_soft` | 门洞/窄道礼让退步及靠柱休养轻步声 |
| `audio.sfx.rel_stage_hearth_chime` | 共享 | `P1` | `sfx_prop` | `50` | `0` | `aria:audio/sfx/rel_stage_hearth_chime` | 关系进阶/平静划界时的极轻暖木铜弦单音 |

### 3. `audio.motif.*`（8 项）与 `audio.amb.*`（9 项）资产速查表（合计 `16 + 31 + 8 + 9 = 64` 项）

| 注册 ID | 类别 | 角色 | 优先级 | 占位资产 ID (`aria:audio/...`) | 冷却 / 场景 |
|---|---|---|---|---|---|
| `audio.motif.society_meridian_theme` | `musical_motif` | `null` | `P0` | `aria:audio/motif/society_meridian_theme` | 300s · 发现新观测哨/主线里程碑 |
| `audio.motif.aria_open_horizon` | `musical_motif` | `char.aria` | `P1` | `aria:audio/motif/aria_open_horizon` | 240s · 艾莉娅测绘突破与终章留白 |
| `audio.motif.ember_hearth_fourbeat` | `musical_motif` | `char.ember` | `P1` | `aria:audio/motif/ember_hearth_fourbeat` | 240s · 艾姆柏四拍工程调顺与共治闸 |
| `audio.motif.lyra_thirteenth_margin` | `musical_motif` | `char.lyra` | `P1` | `aria:audio/motif/lyra_thirteenth_margin` | 240s · 莉拉无风之镜与改写扉页 |
| `audio.motif.trio_camp_hearth` | `musical_motif` | `null` | `P1` | `aria:audio/motif/trio_camp_hearth` | 360s · 三人围坐营火共同商议 |
| `audio.motif.memory_callback_echo` | `musical_motif` | `null` | `P0` | `aria:audio/motif/memory_callback_echo` | 180s · **Slice Beat 8** 共享记忆回调 |
| `audio.motif.quiet_remembrance` | `musical_motif` | `null` | `P1` | `aria:audio/motif/quiet_remembrance` | 600s · 哀悼纪念/重返旧营地 |
| `audio.motif.atlas_horizon_epilogue` | `musical_motif` | `null` | `P1` | `aria:audio/motif/atlas_horizon_epilogue` | 终局 · 世界主线收束新途 |
| `audio.amb.campfire_rain_silence` | `ambient_silence_bed` | `null` | `P0` | `aria:audio/amb/campfire_rain_silence` | **Slice Beat 7** 雨棚炭火有声留白床 |
| `audio.amb.hearth_embers_soft` | `ambient_silence_bed` | `null` | `P0` | `aria:audio/amb/hearth_embers_soft` | 私密炭火余温床（`pair_private`） |
| `audio.amb.overworld_breeze_grass` | `ambient_silence_bed` | `null` | `P0` | `aria:audio/amb/overworld_breeze_grass` | 主世界晴日旷野微风透气床 |
| `audio.amb.night_crickets_wind` | `ambient_silence_bed` | `null` | `P1` | `aria:audio/amb/night_crickets_wind` | 晴朗夜营虫鸣与轻风守夜床 |
| `audio.amb.solo_wind_lantern` | `ambient_silence_bed` | `null` | `P1` | `aria:audio/amb/solo_wind_lantern` | 零存活独行营地提灯风声床 |
| `audio.amb.memorial_cold_hearth` | `ambient_silence_bed` | `null` | `P1` | `aria:audio/amb/memorial_cold_hearth` | 冷灶纪念柱静谧空间床 |
| `audio.amb.cinderhearth_mine_drip` | `ambient_silence_bed` | `null` | `P1` | `aria:audio/amb/cinderhearth_mine_drip` | 灰炉镇及深板岩矿道滴水床 |
| `audio.amb.nether_basalt_hum` | `ambient_silence_bed` | `null` | `P1` | `aria:audio/amb/nether_basalt_hum` | 炽脉层稳态低频热气流声床 |
| `audio.amb.end_windless_silence` | `ambient_silence_bed` | `null` | `P1` | `aria:audio/amb/end_windless_silence` | 虚穹层无风之镜极静耳鸣留白床 |

### 4. Wave 2–3 历史提案命名 -> Wave 4 冻结 ID 归并对照表

| 上游圣经提案 ID | 冻结归并目标 `audio.*` ID | 归并说明 |
|---|---|---|
| `audio.sfx.crystal_chime_thirteen` / `crystal_chime_static`（序章/主线） | `audio.sfx.crystal_chime_contact` | 统一为星图协会共鸣晶石声纹，不按频段拆出重复换皮条目 |
| `audio.sfx.parchment_fold_pass`（`PARTY_PROTOCOL.md`） | `audio.sfx.parchment_unfold` / `parchment_smooth` | 交接与展开共享羊皮纸包络组 |
| `audio.sfx.caliper_click`（`PARTY_PROTOCOL.md`） | `audio.sfx.ember_wrench_ping` | 统一归入艾姆柏腰带扳手与游标卡尺校准组 |
| `audio.sfx.lantern_bail_clink`（`PARTY_PROTOCOL.md`） | `audio.sfx.ember_lantern_clink` | 统一命名，对齐 `ember/CHARACTER_BIBLE.md` |
| `audio.sfx.book_close_muted`（`PARTY_PROTOCOL.md`） | `audio.sfx.atlas_leather_close` | 统一对应反扣合拢 `prop.lyra_self_writing_atlas` |
| `audio.sfx.flint_place_quiet` / `brass_tag_hang_quiet`（死亡/组队） | `audio.sfx.memorial_flint_tag_place` | 同一仪式连贯动作合为一轨高质感拟音 |
| `audio.sfx.camp_retreat_soft_step`（`MORTALITY_AND_GRIEF.md`） | `audio.sfx.boot_yield_step_soft` | 统一使用轻柔革靴退步声配合靠柱休养动画 |
| `audio.amb.campfire_crackling` / `overworld_rain_shelter` / `shelter_rain_heavy` | `audio.amb.campfire_rain_silence` | 通过天气参数混合干湿层，零冗余拆分 |
| `audio.amb.camp_distant_fire` / `hearth_kettle_simmer` | `audio.amb.hearth_embers_soft` | 统一作为近距/室内炭火余烬留白床 |
| `audio.motif.aria_cartographer_dusk` | `audio.motif.aria_open_horizon` | 对齐 `aria/SCENES_AND_ARCS.md` |
| `audio.motif.ember_warm_forge` / `cinderhearth_warmth` | `audio.motif.ember_hearth_fourbeat` | 对齐 `ember/CHARACTER_BIBLE.md` |
| `audio.motif.lyra_twilight_atlas` / `thirteenth_star_quiet` | `audio.motif.lyra_thirteenth_margin` | 对齐 `lyra/SCENES_AND_ARCS.md` |
| `audio.motif.world_quiet_camp` | `audio.motif.society_meridian_theme` | 与 `audio.amb.campfire_rain_silence` 分工，静默营地优先走纯环境床 |

---

## 六、Playable-on-Paper Slice 声学时间轴（含中断救援压低 + 零云端静默营地变体）

> 贯穿 Wave 4 八拍垂直切片：初遇共鸣晶石 -> 路线选择与招募 -> 发现未知遗物 -> 行程分歧与拒绝 -> **分支 A（遇袭中断救援）** 与 **分支 B（零云端调用静默营地）** -> 记忆回调收束。

### 1. 路径 A：完整游玩含「战斗突袭中断救援」声学时间轴（`muted: false`）

| 切片节拍 | 触发交互 / 对白 / 动作 ID | 实时声学编排与混音变化 | 静音/无障碍双编码同步 |
|---|---|---|---|
| **Beat 1 · 初遇联络** | `pro.node.crystal_contact` + `inter.practical.crystal_tune_contact` + `anim.shared.hold_resonance_crystal` (`beat 1 @ 450ms`) | `T+430ms` 响起 `audio.sfx.crystal_chime_contact`（-12 LUFS，压低 `ambient` `-2 dB`）；若在场拆信则接 `wax_seal_crack` (`650ms`) -> `parchment_unfold` (`1320ms`)。单一发言者轮流播报，绝不三路同时压叠。 | `[晶石 · 清亮共鸣回波]` |
| **Beat 2 · 路线初探** | `anim.aria.unfold_field_map` / `anim.ember.goggles_pull_down` / `anim.lyra.crystal_scan_low` | 艾莉娅展开羊皮图 `audio.sfx.parchment_unfold` (`550ms`)；艾姆柏下拉护目镜 `audio.sfx.ember_goggles_click` (`350ms`) + `ember_wrench_ping` (`1600ms`)；莉拉星晶轻嗡 `lyra_crystal_hum_soft` (`460ms`) 后在星图翻页骤停 `audio.sfx.atlas_frost_ink_bloom` (`1350ms`)。 | `[羊皮纸展开]` / `[护目镜清扣]` / `[星图 · 霜花停笔]` |
| **Beat 3 · 招募启程** | `inter.practical.confirm_partner_travel` + `anim.ember.adjust_lantern_bail` / `anim.aria.campfire_pour_tea` | `audio.sfx.ember_lantern_clink` (`500ms`) 或 `camp_tea_pour_quiet` (`750ms`) 后轻响一声极短的 `audio.sfx.rel_stage_hearth_chime` (`0dB` 主线微提示，绝不炸耳)。 | `[提灯清响]` · `[同伴已同行]` |
| **Beat 4 · 意外遗物验物** | `inter.show.unexpected_relic_check` + `dyn.tpl.relic_unexpected_find_verify` + `anim.shared.relic_inspect_empirical` | 蹲检步声后 `T+1600ms` 响起 `audio.sfx.relic_anomaly_ping`（中性单音）；如未测过该模组/配方，`honest_uncertainty_shrug` 配 `audio.voice.lyra.contemplative_hum` 或 `aria.listening_hum`，诚实留白绝不硬配“发现神物音乐”。 | `[实证测探 · 本界未验]` |
| **Beat 5 · 行程分歧与拒绝** | `inter.refusal.travel_disagreement_refuse` + `dlg.multi.slice_travel_refusal_revised_plan` + `anim.aria.hide_map_crease` -> `breath_exhale_disagree` -> `smooth_out_crease` | 艾莉娅压住图角 `audio.sfx.parchment_fold_tense` (`600ms`)，语速略紧；玩家当场拒绝后，进入 `1200ms` 无配乐呼吸空拍——`T+570ms` 触发 `audio.voice.aria.disagreement_breath` 吐息释怀，接 `parchment_smooth` (`1350ms`) 抚平地图并用平稳离线短句重订本地路线。 | `[艾莉娅 · 轻呼一口气，摊平地图]` |
| **Beat 6 · 裂隙中断救援** | `surv.rule.combat_interrupt_banter` + `mort.state.downed` + `inter.practical.rescue_downed_channel` + `anim.shared.combat_brace_alert` -> `downed_kneel_signal` -> `rescue_stabilize_hold` -> `rescue_interrupted_recoil` -> `rescue_recovery_stand` | 1. **遇袭瞬间 (`0ms`)**：`audio.sfx.combat_interrupt_alert`（Rank `100`, `cancel_lower_priority`）当帧切断所有在途闲聊、`motif` `150ms` 退场、下发 `CancellationRequest`；`+350ms` 沉身举盾帧响起 `audio.voice.shared.combat_alert_intake`。<br>2. **同伴倒地**：`audio.sfx.downed_beacon_pulse`（Rank `92`, `1.2s/次` 柔和低频脉动，绝不尖叫）。<br>3. **引导与被打断**：玩家按住读条响起 `audio.sfx.rescue_channel_tick`（Rank `90`）；中途被箭击退时，`rescue_interrupted_recoil` 在 **`0ms` 内硬切**中止 `rescue_channel_tick` 防止误导。<br>4. **暂停保护与拉起**：若玩家按 ESC 或遭遇 `MSPT>120ms` 卡顿，倒计时音频同步静止；最终拉起成功触发 `audio.sfx.rescue_complete_breath`（Rank `88`）。 | `[前方警戒！]` / `[救援读条中]` / `[救援被打断]` / `[已稳伤扶起]` |
| **Beat 7 · 营地休整留白** | `life.camp.post_rescue_recovery` + `life.camp.rain_return_dry_out` + `anim.shared.sit_campfire_quiet` | 脱战满 `100 tick` 后，`ambient` 以 `1200ms` 淡入切回 `audio.amb.campfire_rain_silence`（油布雨滴 + 炭火轻爆），并触发 `audio.voice.aria.camp_relief_sigh` 与温和的 `audio.sfx.camp_tea_pour_quiet`，随后退入大段安静。 | `[棚外细雨 · 营火轻爆]` |
| **Beat 8 · 记忆回调** | `dyn.mem.travel_refusal_plan_revised` + `inter.show.field_memory_evidence` + `anim.aria.check_compass` / `anim.lyra.atlas_turn_facedown` | `audio.sfx.brass_compass_tick` (`550ms`) 后极轻铺入 `3.5s` 的 `audio.motif.memory_callback_echo`（`-16 LUFS`，对白响起时立刻避让 `-10 dB`），确认那场争执后的彼此信任。 | `[轻柔怀旧乐句]` |

### 2. 路径 B：零云端调用静默营地变体（Quiet Zero-Cloud-Call Camp Variant）
- **运行条件**：`offline_mode: true`、`cloud_calls: 0`、`per_tick_llm_calls: 0`；覆盖 **`muted: false`（纯环境有声留白）** 与 **`muted: true`（完全静音无障碍模式）** 双情形。
- **走查过程**：
  1. 玩家结束白日勘测后返回雨棚营地，触发 `life.camp.fire_tending_silence` 与 `life.afk.breathing_room_zero_cloud`，随后玩家主动发起 `inter.camp.invite_sit_hearth` 或 `inter.quiet.wordless_nod_and_handwarmer`。
  2. 系统判定进入 `dlg.multi.slice_quiet_camp_silence`（`is_silence: true`, `cost_class: offline_authored_only`）。
  3. **若 `muted == false`**：`audio.amb.campfire_rain_silence` 以 `1200ms` 平滑托底（`-45 LUFS` 空间底噪 + 每 5 秒一声硬木炭轻爆 + 稀疏雨滴）；仅在艾莉娅添柴或递热茶杯时播放一次极轻的 `audio.sfx.tin_lid_slide` 与 `audio.voice.shared.companionable_silence_beat`；全程**零背景洗脑音乐、零“你在吗”气泡、零云端请求**。
  4. **若 `muted == true`**：全部硬件发声被确定性抑制，仅于玩家刚坐下时在角落显示 1 次柔和视觉字幕 `[炉火微暖 · 并肩静坐不语]`（`2200ms` 后自动淡出），此后持续 20 分钟建造或发呆皆保持洁净视野与完全静默陪伴。

---

## 七、现有代码库只读契约映射与音频工程增量待办

| 仓库既有锚点（只读观察） | 当前实现能力 | 下一步音频工程对接需求（对应 `schemas/runtime_mapping.md` `eng.p1.animation_and_audio_hooks`） |
|---|---|---|
| `backend/aria/memory/store.py` (`silent_mode`) & `AriaProtocolModels.java` | 已按 `(save_id, player_uuid)` 持久化 `silent_mode`，且 `InitiativeGate` 会在静音时拦截主动发言 | 客户端音频调度器在发声前强制读取 `silent_mode` 与总音频开关（`respects_mute_toggle: true`），确保静音时 0 声波输出但照常投递 `silent_visual_fallback_zh` |
| `mod/.../client/dialogue/OverheadBubbleState.java` | 已实现 `<= 48` 字符单行气泡、`sanitizeSingleLine` 清洗及 `1500–15000ms` TTL | 将 `accessibility_and_mute.subtitle_text_zh` 接入同一套单行清洗管线与客户端辅助字幕槽，避免与头顶气泡重叠 |
| `mod/.../client/dialogue/UxClientHooks.java` & `AriaConfig.java` | 客户端主线程 `Minecraft.getInstance().execute(...)` 调度与本地环回安全配置已就绪 | 新增 `AriaAudioCueDispatcher`：按 `ducking_group` 维护并发池（`max_concurrent_instances`）、5 组侧链避让、`animation_hit_points` 帧回调、以及 `CancellationRequest` 硬止音接口 |
| `AriaCompanionEntity.java` & 服务端生存事件 | 已存在实体与同步框架 | 挂接 `in_combat` 上升沿取消挂钩、倒地读条随 `ServerTickEvent` / `ChunkEvent.Unload` 冻结的声学状态同步，以及 `permanently_dead` 永久禁止触发任何 `audio.voice.*` 的本地门禁 |
