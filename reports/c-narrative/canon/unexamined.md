# Aria C-Narrative v2 — 旧库已查范围与未详查待查清单（Wave 3 修订对齐版）

- **对照基线**：`wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`（只读克隆于 `/home/wangziyi_google_com/C-Narrative/scratch/repo/`）
- **仲裁优先级**：`START.txt` 产品约束与 `scratch/STAGE0_FREEZE.md#四` Wave 3 用户拍板定案 > `input/Aria-Module-00..06.md` 已定规则 > `Aria-Module-05-Narrative.md` 调用边界 > 历史旧库（严禁全局替换名称后直接复用）
- **交付口径声明**：本轮审计目标为**对齐正史边界与旧库代表性迁移裁决（不批量重写旧库）**。`output/canon/migration.csv` 收录 **79 条**经实文件/实 ID 逐一核对的高信噪比裁决记录（`隔离` 38、`改写` 38、`保留` 3），覆盖全部 24 个目标目录与全部核心冲突点。

---

## 一、本轮实际查阅与已取样审计范围

| 范围 | 实际查阅方式 | 已审计要点与落盘代表条目 | 尚未逐条展开部分（如需全量迁移再拆） |
|---|---|---|---|
| `design/narrative-v1/` 顶层文档（`INDEX.md`, `HANDOFF.md`, `DECISIONS.md`, `CANON.md`） | 全文通读 | 登记发布索引/攻略/视觉锁定/四层认知/旧NPC矩阵（5 条） | `MANIFEST.json`、`STATUS.md`、`inventory_counts.csv` 仅核对目录存在，未展开 |
| `design/narrative-v1/world/`（`LORE_BIBLE.md`, `world_lore.json`） | `LORE_BIBLE.md` 全文 + `world_lore.json` 关键条目实检 | 星图协会正名、大断层纪年、五级职级、空铜牌礼俗、古铜版肖像、十三枢锚与 Lyra 秘密（8 条） | 其余 `world.era.*`、`world.faction.*`、`world.lore.*`、`world.doc.*`（共 59 条中其余 52 条） |
| `design/narrative-v1/prologue/`（`PROLOGUE_DESIGN.md`, `prologue_quests.json`） | `PROLOGUE_DESIGN.md` 主体 + `prologue_quests.json` 关键节点实检 | 火漆邀约函、路线 C 偏折、跳过直选与选角边界、初夜结局（4 条） | 其余 12 条 `pro.*` 节点（均为已废除序章流程） |
| `design/narrative-v1/characters/{aria,ember,lyra}/` | 三份 `CHARACTER_BIBLE.md`、三份 `character_profile.json`、全部 9 份 `prompts/*.md` 全文通读；`SCENES_AND_ARCS.md` / `personal_chapters.json` / `side_quests.json` 关键节点实检 | 年龄/外观/NPC 差异、`prompts/` 提示词重写边界、个人线 Ch.4/Ch.7、支线与串场（11 条） | `personal_chapters.json`（41 条）与 `side_quests.json`（50 条）其余未逐条列出的节点；`aria/ember/lyra` `SCENES_AND_ARCS.md` 中后段剧本原文 |
| `design/narrative-v1/party/`（`PARTY_PROTOCOL.md`, `party_protocol.json`） | `PARTY_PROTOCOL.md` 主体 + 关键规则与剧本 JSON 实检 | 3 人扩编、双人串场剧本、主动群聊推理（3 条） | 其余 25 条 `party.*`（编队与多旅伴协议均受单存档单旅伴约束限制） |
| `design/narrative-v1/quests/world/`（`WORLD_SPINE_BIBLE.md`, `world_chapters.json`） | 关键章节与终局 grep/JSON 实检 | 强制世界主线第 1 章与 3 人全存活终局（2 条） | 其余 24 条 `quest.world.*`（属已取消的强制主线与世界遗迹系统） |
| `design/narrative-v1/relationships/`（`RELATIONSHIP_SYSTEM.md`, `relationships.json`） | `RELATIONSHIP_SYSTEM.md` 主体 + 关键轴/阶段/规则 JSON 实检 | 7 轴 RPG 数值门控、疏离离队、`aria_ember` 串场史、非惩罚原则（4 条） | 其余 31 条 `rel.*`（6 条其余数值轴、其余阶段与修复规则） |
| `design/narrative-v1/romance/`（`ROMANCE_AND_FRIENDSHIP.md`, `romance_routes.json`） | `ROMANCE_AND_FRIENDSHIP.md` 主体 + 关键边界与场景 JSON 实检 | 无施压原则、直接肢体接触场景、多伴侣/协会公文关系协议（3 条） | 其余 55 条 `rom.*`（须剔除亲密触碰与 9 态/多伴侣前提） |
| `design/narrative-v1/mortality/`（`MORTALITY_AND_GRIEF.md`, `mortality_system.json`） | `MORTALITY_AND_GRIEF.md` 前半全文 + 模式/终态/纪念碑 JSON 实检 | 永久死亡保留（`mort.mode.hardcore` 剥离旧机构词与多人字段改写）、救援分层、旧纪念碑因绑定协会/多人隔离（3 条） | `mort.fault.*` 与其余 25 条 `mort.*`（可保留防卡顿/防重发保护理念参考，须同步剥离多人字段） |
| `design/narrative-v1/interactions/`（`PLAYER_INTERACTIONS.md`, `player_interactions.json`） | `PLAYER_INTERACTIONS.md` 主体 + 关键交互 JSON 实检 | 轻拉衣袖/拍肩亲密动作、显式 FOLLOW、换班、核验配方（5 条） | 其余 109 条 `inter.*`（114 条全量中有待逐条清查 `shareable_in_group_banter` 与触碰类项） |
| `design/narrative-v1/dynamic/`（`DYNAMIC_NARRATIVE_AND_MEMORY.md`, `dynamic_templates.json`, `memory_callbacks.json`） | 圣经主体 + 关键模板/回调 JSON 实检 | 捡物主动推理改写、箱子分类/灶台轮值隔离、记忆检索边界（4 条） | 其余 49 条 `dyn.tpl.*` 与 51 条 `dyn.mem.*`（均需排查被动触发与 `idempotent_rewards`） |
| `design/narrative-v1/life/`（`COMPANION_LIFE_ROUTINES.md`, `companion_life.json`） | 圣经主体 + 关键日常/挂机/克制生产 JSON 实检 | 保护箱子隐私、三人门口、挂机零云端、克制自动钓竿、只读架构（5 条） | 其余 113 条 `life.*`（`life/tools/*.py` 未读；全量 `life.*` 均须排查 `present_party` 与 `shareable_in_group_banter`） |
| `design/narrative-v1/dialogue/`（`DIALOGUE_BANK_GUIDE.md`, `*_lines.json`, `multi_turn_scenes.json`） | 指南全文 + 关键字检索与代表句 JSON 实检 | 初见星图协会、人格拒工/拒令、请求牵手、三人营地场景（5 条） | 566 条全量逐句核对、`dialogue/src/*.py` 及 `blind_test_b*.md`（本角色未打开盲测库以保持分工独立） |
| `design/narrative-v1/animations/`（`ANIMATION_DIRECTION.md`, `animations.json`） | 指导文档前部 + 关键动作 JSON 实检 | 亲密袖口碰触、旧外观步态、防堵路侧让（3 条） | 其余 79 条 `anim.*`（须逐条剥离 `shareable_in_group_banter`、`present_party`、旧外观 props 与定制音效） |
| `design/narrative-v1/audio/`（`AUDIO_DIRECTION.md`, `audio_cues.json`） | 指导文档前部 + 关键声线/动机/SFX JSON 实检 | 禁用人声配音、禁用星图协会动机、纸张展开改原版音效（3 条） | 其余 61 条 `audio.*`（`audio.voice.*` 16 条与 `audio.motif.*` 8 条总体受模块 6.4 制约） |
| `design/narrative-v1/survival/`（`LOCAL_SURVIVAL_AI.md`, `survival_behavior.json`） | 文档后半 + 关键规则/画像 JSON 实检 | 多队友稳伤隔离、显式 FOLLOW/STAY 恢复改写（2 条） | 其余 24 条 `surv.*`（避险与卡死恢复规则可进一步拆检单旅伴适配） |
| `design/narrative-v1/schemas/` | `common.schema.json` 部分、`runtime_mapping.md` 全文、`MIGRATION.md`/`adapter_mapping.json`/`id_manifest.json` 局部 | `CompanionLifecycleState`（保留 `permanently_dead`、裁除 `departed` 与 `correspondence_only`）、`InitiativeGate` 与 Python 桥接隔离（2 条） | 其余 11 份 `*.schema.json`、`examples/*`（若 v2 后续工程化再行定义轻量契约） |
| `character/` 与 `skills/` | 全部 3 份 `character/*.md` + 全部 4 份 `skills/*.md` 全文通读 | `BEHAVIOR.md`/`SOUL.md` 改写纳入 Wave 3 分场景字数与反三段式规则、`LORE.md` 使用原则及 4 项情境技能（7 条） | `character/LORE.md` 上半旧背景与 `character/SOUL.md` 第一节仅作泛化参考，以模块 1.2 为正史 |
| `backend/aria/planning/initiative.py` | 全文通读 | 已核实 `InitiativeGate` 主动发言逻辑与 `runtime_mapping.md` 关联 | — |

---

## 二、完全未查阅 / 不在本轮审计范围的文件清单

下列仓库文件在本轮未打开或仅作目录确认，**严禁**凭记忆推定其中条目状态，留待后续需要时按需增补：

1. **旧叙事工具链与历史校验/审阅档案（历史过程物，不作迁移文本源）**：
   - `design/narrative-v1/MANIFEST.json`、`STATUS.md`、`inventory_counts.csv`
   - `design/narrative-v1/slice/PLAYABLE_SLICE.md`
   - `design/narrative-v1/dialogue/src/{AUTHORING_CONTRACT.md,build_dialogue_bank.py,aria_src.py,ember_src.py,lyra_src.py,multi_src.py}`
   - `design/narrative-v1/dialogue/{blind_test_b.md,blind_test_b_key.md}`
   - `design/narrative-v1/life/tools/*.py`
   - `design/narrative-v1/schemas/{animation,audio_cue,character,dialogue_event,dynamic_memory,interaction_life,mortality_survival,party_protocol,quest_node,relationship_romance,world_lore}.schema.json`、`schemas/examples/*`
   - `design/narrative-v1/reviews/{creative,gameplay,immersion}/*`
   - `design/narrative-v1/validation/*.py`、`validation/fixtures/{positive,negative}/*`、`validation/reports/*`
2. **仓库根层工程代码、测试与契约文件（属工程实施层，不属旧叙事文本库）**：
   - `README.md`、`SPEC.md`、`START.md`、`STATUS.md`、`TESTING.md`、`AGENTS.md`、`ORCHESTRATION.md`
   - `docs/*`、`contracts/*`、`backend/*`（除 `backend/aria/planning/initiative.py` 外）、`mod/*`、`eval/*`、`qa/*`、`reports/*`、`roles/*`、`scripts/*`

---

## 三、Wave 3 已拍板定案与后续工程核对提醒

1. **被动数值加成与自主生产/取物已正式全部取消（`STAGE0_FREEZE.md#四.1`）**：`Aria-Module-03-Daily-Life.md` 3.7 曾列 3 项被动数值加成（Aria 移速 +10%、Ember 耐久 -15%、Lyra 15 秒回半心）与 3.8 自主合成/烹饪/收割作物；经 Wave 3 用户审后正式拍板**全部取消**（含自主取物、自主生产与好感数值门控），仅保留跟随、战斗、建议与**仓储只读**，不再保留为待议项。
2. **关系系统边界与永久死亡已正式分流定案（`STAGE0_FREEZE.md#四.2`）**：**正式取消因关系恶化而永久离队，且不允许关系系统干预正常游戏功能**（废除 `departed` 枚举与疏离停工）；同时**正式保留永久死亡、恋爱、关系变化与情绪表达**（`mort.mode.hardcore` 与 `CompanionLifecycleState.permanently_dead` 仅剥离旧机构词与多人反应后改写保留）。
3. **外观方向与对白字数规范已正式定案（`STAGE0_FREEZE.md#四.5, #四.6`）**：外观继续以原三人概念图（`Aria-Trio.png`）为整体视觉方向，`Module 6.2` 配色与服装列为美术组试做候选；对白以分场景字数（`5–20` / `2–15` / `15–50` 等）与反「感想→解释→建议」三段式 AI 腔规则为准，允许只说一句或一词。
4. **旧素材可转化白名单**：`world/world_lore.json`（含第 417 号物品意象转移至 `v2.curio.*`、空铜牌规程改造作测绘局旧风俗备选）、`character/LORE.md` 使用原则、`character/SOUL.md` & `BEHAVIOR.md` 经 Wave 3 字数与去 AI 腔改写后的核心纪律、`skills/*.md` 实证问答方法，均可按 `migration.csv` 标明的改造条件安全转化，不得整体复制或全局替换。
