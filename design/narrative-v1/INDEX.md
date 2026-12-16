# Aria 叙事与交互设计总索引（`INDEX.md`）

- **项目**：Aria | 星图协会 · 遗境图鉴（`design/narrative-v1/`）
- **版本**：`narrative-v1`（Schema `1.0.0` + `v1.0.1` / `v1.0.2` 向后兼容增补；映射清单 `v1.0.3` 已对齐仓库 `v1.3.0-java-j1` 与 `v1.2.0`）
- **协调统筹**：`@creative-director`（对应原生蜂群 `coordinator`）
- **验证状态**：**PASS (`exit=0`)** — `12/12` Draft 2020-12 Schemas、`27/27` 生产 JSON、`1,417` 条唯一结构化记录（`0` 重复/换参灌水、`0` 断链、`0` 缺口）、`21/21` 故意破坏反例拦截、`75/75` 可执行验收场景与真实语料遍历通过；独立审阅 **48/48** 缺陷闭环。
- **范围声明**：本目录为**纯设计交付物**（可读简体中文设定圣经、可编辑提示词草稿、机器可读 UTF-8 JSON 与 JSON Schema、纸上切片、离线校验器与审阅档案），**未修改任何现有运行时代码或玩家存档数据**，不宣称已完成 Minecraft / NeoForge 实机玩法、3D 建模或录音制作。

---

## 一、统筹与发布包（`@creative-director`）

| 文件 | 说明 |
|---|---|
| [INDEX.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/INDEX.md) | 本总索引，链接全部产出与审阅档案 |
| [HANDOFF.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/HANDOFF.md) | 综合交接手册：可读全流程攻略与分支、完整数据→动画→音频链路追踪、两小时含大段静默的日常游玩大纲、调用预算表、审阅前后对比、未覆盖风险与工程/美术/音频分级积压表 |
| [STATUS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/STATUS.md) | 6 个波次、22 名具名角色（含实际会话 ID）状态账本、已验证命令与恢复步骤 |
| [CANON.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/CANON.md) | 主正史账本、视觉连续性（直接核对 `narrative-swarm/Aria-Trio.png`）、四层认知隔离、ID 命名空间与秘密揭示矩阵 |
| [DECISIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/DECISIONS.md) | 决策日志（`DEC-001`–`DEC-010`）：含方案权衡、影响 ID、Schema `v1.0.1/v1.0.2` 增补、Wave 7 `J1`/`v1.2.0` 对齐与跨团队冲突裁决 |
| [MANIFEST.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/MANIFEST.json) | 机器可读发布清单（全量文件路径、归属、字节数、SHA-256、唯一计数与验收摘要） |
| [inventory_counts.csv](file:///home/wangziyi_google_com/aria/design/narrative-v1/inventory_counts.csv) | 全量 22 类结构化内容唯一计数 CSV（`1,417` 条唯一、`0` 剔除重复、`0` 缺口） |
| [slice/PLAYABLE_SLICE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/slice/PLAYABLE_SLICE.md) | Wave 4 整合「纸上可玩」八拍垂直切片（含 Adventure 救援被打断变体与零云端调用静默版） |

---

## 二、Wave 1 · 基础层（世界观、Schema 与离线校验）

| 角色 | 产出文件 | 核心内容与唯一计数 |
|---|---|---|
| `@worldbuilder` | [world/LORE_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/world/LORE_BIBLE.md)、[world/world_lore.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/world/world_lore.json) | 大断层纪年（5 纪元）、6 派系、18 设定条目、20 份可发现矛盾文献/信件、10 项分层秘密（`59` 条唯一，含零存活同伴独行解谜 6 步线索链） |
| `@systems-designer` | [schemas/common.schema.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/common.schema.json) 及 11 个领域 `*.schema.json`、[schemas/id_manifest.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/id_manifest.json)、[schemas/runtime_mapping.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/runtime_mapping.md)、[schemas/adapter_mapping.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/adapter_mapping.json)、[schemas/MIGRATION.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/MIGRATION.md)、[schemas/examples/valid_quest_node.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/examples/valid_quest_node.json)、[schemas/examples/invalid_quest_node.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/schemas/examples/invalid_quest_node.json) | 12 份 Draft 2020-12 Schema（`v1.0.2`）、45 个 ID 前缀、30 种有界声明式谓词、19 种确定性效果操作、Python/Java 现有契约与 `v1.3.0-java-j1`/`v1.2.0` 映射、PromptLoader 8000 字预算及统一 `flag.mort.grief_callbacks_opted_out` |
| `@narrative-qa` | [validation/run_validation.py](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/run_validation.py)、[validation/schema_checker.py](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/schema_checker.py)、[validation/graph_and_state.py](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/graph_and_state.py)、[validation/scenario_runner.py](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/scenario_runner.py)、[validation/reports/validation_report.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/reports/validation_report.md)、[validation/reports/validation_report.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/reports/validation_report.json)、`validation/fixtures/{positive,negative}/`（7 正例 + 21 反例） | 零依赖 Python 3.12 标准库离线单命令校验套件；覆盖 6 大验收场景 + Suite 7 生产语料真实图遍历与不变量门禁（`75/75 PASS`、`21/21` 反例拦截） |

---

## 三、Wave 2 · 角色、序章与世界主线

| 角色 | 产出文件 | 核心内容与唯一计数 |
|---|---|---|
| `@prologue-designer` | [prologue/PROLOGUE_DESIGN.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/prologue/PROLOGUE_DESIGN.md)、[prologue/prologue_quests.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/prologue/prologue_quests.json) | 《来自星图协会的邀请》10–20 分钟可跳过序章：16 个唯一节点、3 纯路线 + 混合/改道/跳过/0分直选/零重复奖励重温/旧存档便携信标兜底、机会归一化匹配算法、3 位初夜完整剧本与 3 条差异化通关记录 |
| `@quest-designer` | [quests/world/WORLD_SPINE_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/quests/world/WORLD_SPINE_BIBLE.md)、[quests/world/world_chapters.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/quests/world/world_chapters.json) | 8 章世界主线《断层经纬 · 第十三刻度》+ 3 条个人线交汇 + 3 段静默喘息 + 1 次实证校验 + 3 种理念抉择 × 全部 8 个存活子集（含独行 `[]`）共 24 套结局（`26` 个唯一节点） |
| `@aria-writer` | [characters/aria/CHARACTER_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/aria/CHARACTER_BIBLE.md)、[SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/aria/SCENES_AND_ARCS.md)、[character_profile.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/aria/character_profile.json)、[personal_chapters.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/aria/personal_chapters.json)、[side_quests.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/aria/side_quests.json)、`prompts/{SOUL,LORE,BEHAVIOR}.md` | 艾莉娅《没有终点的地图》：8 章个人主线（含 Ch.4 拒绝/打断/警觉应验/重返 4 变体、Ch.6 折中封存、Ch.8 挚友/恋爱等价双终局，共 `14` 节点）、16 条独立支线 + 营地账本收口（`17` 节点）、同场景三阶段重写 |
| `@ember-writer` | [characters/ember/CHARACTER_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/ember/CHARACTER_BIBLE.md)、[SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/ember/SCENES_AND_ARCS.md)、[character_profile.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/ember/character_profile.json)、[personal_chapters.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/ember/personal_chapters.json)、[side_quests.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/ember/side_quests.json)、`prompts/{SOUL,LORE,BEHAVIOR}.md` | 艾姆柏《永不停歇的城市》：8 章个人主线（含 Ch.4 夜班交期社会风险 + 4 替代分支、Ch.7 工人 45% 否决考验、Ch.8 等价双终局，共 `13` 节点）、16 条独立支线 + 营地收口（`17` 节点）、同场景三阶段重写 |
| `@lyra-writer` | [characters/lyra/CHARACTER_BIBLE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/lyra/CHARACTER_BIBLE.md)、[SCENES_AND_ARCS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/lyra/SCENES_AND_ARCS.md)、[character_profile.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/lyra/character_profile.json)、[personal_chapters.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/lyra/personal_chapters.json)、[side_quests.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/characters/lyra/side_quests.json)、`prompts/{SOUL,LORE,BEHAVIOR}.md` | 莉拉《不存在的第十三颗星》：8 章个人主线（含 Ch.4 衣里藏纸零塌方信任危机等 4 变体、Ch.7 独占三态抉择、Ch.8 等价双终局与严守亡后不泄密，共 `14` 节点）、16 条独立支线（`16` 节点）、同场景三阶段重写 |

---

## 四、Wave 3 · 关系、亲密、队伍与生死存续

| 角色 | 产出文件 | 核心内容与唯一计数 |
|---|---|---|
| `@relationship-designer` | [relationships/RELATIONSHIP_SYSTEM.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/relationships/RELATIONSHIP_SYSTEM.md)、[relationships/relationships.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/relationships/relationships.json) | 7 独立关系轴、9 阶段滞回阈值、反刷礼/反挂机惩罚、信任修复、3 组两两关系史 + 三人动态与可逆成长（`35` 条唯一） |
| `@romance-designer` | [romance/ROMANCE_AND_FRIENDSHIP.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/romance/ROMANCE_AND_FRIENDSHIP.md)、[romance/romance_routes.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/romance/romance_routes.json) | 3 条成年可选恋爱线与等价挚友线、19 条边界记录（含 `rom.boundary.no_pressure`）、36 个完整场景（双向拒绝、触碰同意、开放/专一约定、分手、重逢、双向复合、中途无损关闭，`58` 条唯一） |
| `@mortality-designer` | [mortality/MORTALITY_AND_GRIEF.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/mortality/MORTALITY_AND_GRIEF.md)、[mortality/mortality_system.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/mortality/mortality_system.json) | 3 难度（休闲/冒险 600-tick/硬核）、5 生死状态（`permanently_dead` 零出边）、6 套悼念/归巢场景（含零负罪拒办）、14 条故障vs风险矩阵（`28` 条唯一） |
| `@party-designer` | [party/PARTY_PROTOCOL.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/party/PARTY_PROTOCOL.md)、[party/party_protocol.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/party/party_protocol.json) | 0→1→2→3 渐进解锁、任务中无缝换人、阵型礼让、确定性单发言人选择（绝不默认三倍推理）、单次合批闲聊隐私防火墙、全部 8 子集与双人/三人未解决分歧场景（`28` 条唯一） |
| `@combat-behavior-designer` | [survival/LOCAL_SURVIVAL_AI.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/survival/LOCAL_SURVIVAL_AI.md)、[survival/survival_behavior.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/survival/survival_behavior.json) | 100% 本地零云端生存 AI：3 差异化风险画像、12 条本地中断/救援规则、11 条卡顿/传送门（100 tick）/虚空/区块卸载恢复规范（`26` 条唯一） |

---

## 五、Wave 4 · 鲜活体验（交互、生活、对话、动态记忆、动作与音频）

| 角色 | 产出文件 | 核心内容与唯一计数 |
|---|---|---|
| `@interaction-designer` | [interactions/PLAYER_INTERACTIONS.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/interactions/PLAYER_INTERACTIONS.md)、[interactions/player_interactions.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/interactions/player_interactions.json) | `114` 种独立玩家主动交互（`$target_companion` 参数化、8 扇区每页 ≤8 项翻页轮盘、零冲突键位替代、防误触保护与无负罪中途离开） |
| `@companion-life` | [life/COMPANION_LIFE_ROUTINES.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/life/COMPANION_LIFE_ROUTINES.md)、[life/companion_life.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/life/companion_life.json)、`life/tools/*.py` | `117` 种自主环境反应与营地生活循环（与 `inter.*` 零重叠、68 条静默优先、100% 禁止擅改玩家建筑与箱子、含 06:00–23:00 无主线日常时间表） |
| `@dialogue-designer` | [dialogue/DIALOGUE_BANK_GUIDE.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/DIALOGUE_BANK_GUIDE.md)、[dialogue/aria_lines.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/aria_lines.json)、[dialogue/ember_lines.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/ember_lines.json)、[dialogue/lyra_lines.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/lyra_lines.json)、[dialogue/multi_turn_scenes.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/multi_turn_scenes.json)、[dialogue/blind_test_b.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/blind_test_b.md)、[dialogue/blind_test_b_key.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/dialogue/blind_test_b_key.md)、`dialogue/src/*` | `566` 条原创简体中文对白（艾莉娅 179、艾姆柏 181、莉拉 182、多轮/静默 24；含 33 条明确沉默节拍、去道具句法辨识特征、反客服腔黑名单与盲测 A/B 集） |
| `@dynamic-narrative` | [dynamic/DYNAMIC_NARRATIVE_AND_MEMORY.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/dynamic/DYNAMIC_NARRATIVE_AND_MEMORY.md)、[dynamic/dynamic_templates.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dynamic/dynamic_templates.json)、[dynamic/memory_callbacks.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/dynamic/memory_callbacks.json) | `52` 个零模组依赖动态任务模板 + `52` 条事实来源与主观诠释严格分离的共享记忆回调（含双存档对比日记、过期/矛盾纠偏与 10 条云端输出确定性拒收规则） |
| `@animation-director` | [animations/ANIMATION_DIRECTION.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/animations/ANIMATION_DIRECTION.md)、[animations/animations.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/animations/animations.json) | `82` 份动作简报与逐毫秒节拍表（33 原版纤细骨架复用 / 22 姿态覆盖 / 27 定制道具层；100% 含低成本原版兜底与 `Aria-Trio.png` 道具左右手连续性） |
| `@audio-director` | [audio/AUDIO_DIRECTION.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/audio/AUDIO_DIRECTION.md)、[audio/audio_cues.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/audio/audio_cues.json) | `64` 条音频线索（16 声线/非言语反应、31 原创音效、8 原创主题动机、9 留白环境底噪；与 `animations.json` 双向命中点 0 误差同步、全静音/字幕兜底，无需录音） |

---

## 六、Wave 5 · 独立审阅与复验档案（只读审阅 → 责任人修订 → 复验闭环）

| 审阅角色 | 档案文件 | 审阅结论（修订前 → 修订后） |
|---|---|---|
| `@creative-critic` | [reviews/creative/CREATIVE_REVIEW.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/creative/CREATIVE_REVIEW.md)、[findings.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/creative/findings.json)、[blind_test_guesses_raw.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/creative/blind_test_guesses_raw.md)、[blind_test_b_guesses_raw.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/creative/blind_test_b_guesses_raw.md) | **24 / 24 `resolved`**（含 Wave 7 `CRIT-024` 与艾姆柏破折号/盲测 B 复核）；盲测集 A `21/24` → 集 B `23/24`（无道具 `13/14`，92.9%；已如实标注仍需真人盲测） |
| `@immersion-reviewer` | [reviews/immersion/IMMERSION_REVIEW.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/immersion/IMMERSION_REVIEW.md)、[findings.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/immersion/findings.json) | **11 / 11 `resolved`**（含 Wave 7 `IMM-011`、玩家可见“本存档”清零、统一哀悼旗标、提示词零秘密与 `Aria-Trio.png` 视觉连续性全部闭环） |
| `@gameplay-reviewer` | [reviews/gameplay/GAMEPLAY_REVIEW.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/gameplay/GAMEPLAY_REVIEW.md)、[findings.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/reviews/gameplay/findings.json) | **13 / 13 `resolved`**（含 Wave 7 `GP-013`、`v1.3.0-java-j1`/`v1.2.0` 契约映射、序章便携分支与动态场景共处门控全部闭环） |
| `@narrative-qa` | [validation/reports/validation_report.md](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/reports/validation_report.md)、[validation_report.json](file:///home/wangziyi_google_com/aria/design/narrative-v1/validation/reports/validation_report.json) | **PASS (`exit=0`)**（`0` 错误、`21/21` 反例拦截、`75/75` 套件通过，含 7 项实料注入故障非零退出验证） |
