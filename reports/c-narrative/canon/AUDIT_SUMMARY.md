# Aria C-Narrative v2 — 正史对齐与旧库迁移审计摘要（`AUDIT_SUMMARY.md`）

- **审计角色**: `canon`
- **对照基线**: `wzy-782/aria` @ `30363f3fce92d64a106391eed2f660282293e095`（只读克隆 `scratch/repo/`）
- **裁决依据（按严格优先级）**:
  1. `START.txt` 产品约束（及 `scratch/STAGE0_FREEZE.md` 二.1、四 Wave 3 用户拍板定案）
  2. `input/Aria-Module-00..06.md` 已定规则（`定稿原则` / `已定` / `已定方向`；`候选` 不默认升为正史）
  3. `input/Aria-Module-05-Narrative.md` 调用边界
  4. `scratch/repo/design/narrative-v1/` 与 `character/` / `skills/` 历史参考（严禁全局替换复用）

---

## 一、交付统计

- **`output/canon/migration.csv`**: 共 **79 条**代表性审计记录（严格 6 列 UTF-8 CSV），覆盖仓库内 **24 个**核心目录：
  - **`隔离`（`ISOLATED`）**: **38 条** — 涉及已废除的剧情序章、强制世界/个人任务链、多旅伴同队与串场、直接肢体亲密动作、7 轴 RPG 数值门控与疏离离队、绑死旧机构词与多人悼念的纪念脚本、人声配音与定制音乐动机、主动推理门控及 Python 桥接等。
  - **`改写`（对应 `v2.*` 归属）**: **38 条** — 涉及机构正名、三人年龄/家庭 NPC 重写、**保留 `Aria-Trio.png` 整体视觉方向并将 `Module 6.2` 列为美术组试做候选**（`DEC-004`、`anim.aria.walk_measured_stride`）、**保留永久死亡机制并仅剥离旧机构词与多人字段**（`mort.mode.hardcore`、`CompanionLifecycleState` 保留 `permanently_dead` 并裁除 `departed`/`correspondence_only`）、无惩罚原则与拒恋尊重剥离多人/7 轴依赖、`character/SOUL.md` 与 `character/BEHAVIOR.md` 纳入 Wave 3 分场景字数与反三段式 AI 腔规则、日常动作剥离 `shareable_in_group_banter`/`present_party`/定制音效、`skills/{equipment,progression}.md` 去除 `McInsightMCP`/`MCP` 外部依赖等。
  - **`保留`（对应 `v2.*` 归属）**: **3 条** — 仅限与 v2 完全一致且无旧设定/多人/MCP/固定字数模板冲突的纯原则片段（`character/LORE.md` 使用原则、`skills/exploration.md` 决策要点、`skills/survival.md` 决策要点）。
- **`output/canon/unexamined.md`**: 完整记录本轮实查方式、抽样边界及完全未打开文件清单，不伪造未查覆盖率。

---

## 二、核心冲突裁决总览（覆盖全部重点审查项）

| 审计重点 | 旧库 (`narrative-v1` / 代码) 现状 | v2 最高裁决依据 | 迁移处理原则 |
|---|---|---|---|
| **1. 星图协会与机构正名** | 全库以「星图协会（Star Atlas Society）」、折光台七席、五级职级为核心世界组织，并存在相关主题动机与初遇台词 | `Module 0.0`、`0.7`、`STAGE0_FREEZE.md` | 正式公文用「**地理测绘、远地勘察及特别事务总局**」，日常/口语用「**测绘局**」或「**局里**」。因故乡时代（约 1700 年前后大航海尺度）、门与多世界关系已重构，**严禁全局替换名称后直接复用旧文本**。 |
| **2. 旧人物名、年龄、NPC 与外貌** | Aria 24 岁/深蓝斗篷红叉图/寻父柯林；Ember 22 岁/矿工老耿之女；Lyra 第十三记星官+自书星图+第 417 号意象关联；NPC 为柯林/老巴伦/老耿/梅姨/维斯 | `Module 1.1–1.4`、`5.2`、`5.5`、`6.1–6.2`、`STAGE0_FREEZE#四.5` | Aria 定为 27 岁（托马斯/埃德温/第四座城）；Ember 定为 24 岁刚毕业（父母经营精密机械作坊接测绘局维修、小六岁弟弟当学徒）；Lyra 走正常人类履历外派变化留白，**417 号等恐怖素材转交独立藏品 `v2.curio.*`**；旧 NPC 链隔离，采用 `Module 5.2` 测绘局熟面孔。**整体视觉方向保留 `Aria-Trio.png`，`Module 6.2` 新配色与服装仅列为美术组试做候选**。 |
| **3. 剧情序章与选角禁区** | 10–20 分钟《来自星图协会的邀请》观测哨/信标解谜、发放四角金星扣信物及初夜演出 | `Module 2.1–2.4`、`6.5` | **废除序章与试玩期**，改为游戏设置界面三选一并立即安全登场；**选角界面严禁出现公文、测绘局/总局名称、印章、履历或任何秘密**。 |
| **4. 多角色串场** | `0→1→2→3` 扩编、营地并行作息、双人/三人剧本（`party.*`, `rel.pair.*`, `dlg.multi.*`）、多队友倒地驰援及 `shareable_in_group_banter` 群聊字段 | `START.txt`、`Module 0.12`、`1.1`、`2.4` | **每个存档严格仅出现一名选定旅伴**；未选两人不加载实体、不通信、不串场、无共同经历预设；即便是单人生活/动画 JSON 也必须剥离 `present_party` / `shareable_in_group_banter` 残留。 |
| **5. 强制任务** | 8 章世界主线《断层经纬·第十三刻度》、世界遗迹生成、41 条个人线任务链、52 条带奖励动态任务模板 | `START.txt`、`Module 0.12`、`5.1`、`5.3` | 取消强制任务书、强制剧情主线、世界生成遗迹、收集进度条与任务奖励；不读信亦可获完整辅助，书信与藏品支持自由跳读。 |
| **6. 亲密动作** | `inter.gesture.*` 轻拉衣袖/拍肩/暖手、`rom.scene.*.consent_touch`、`dlg.lyra.romance_may_i_hold_hand`、`anim.aria.sleeve_tug_gentle` | `Module 6.3`、`1.9`、`4.5`、`STAGE0_FREEZE#四.2` | Wave 3 明确**保留恋爱、关系变化与情绪表达**；但未撤销 `Module 6.3`「**取消玩家与旅伴的直接肢体互动（含恋爱双人动作）**」，亲密动画继续暂缓，全部直接触碰交互、台词与动画仍隔离。 |
| **7. 人格拒绝与关系离队** | 角色因疲劳/原则口头拒工（`我今天得停`）、`rel.stage.estranged` 停工及 `departed` 永久离队 | `START.txt`、`STAGE0_FREEZE#二.1`、`#四.2` | 最高优先级 `START.txt` 与 Wave 3 定案：**取消人格拒绝执行指令、正式取消因关系恶化永久离队，且不允许关系系统干预正常游戏功能**（保留恋爱、关系变化与情绪表达）；风险提醒后若玩家坚持，旅伴仍顺畅配合跟随与工作。 |
| **8. 主动推理** | 捡物/开箱/回营触发的 `dyn.tpl.*` / `dyn.mem.*` 云端推理、`party.rule.batched_banter_single_call` 定时群聊、`InitiativeGate` 事件主动触发 | `START.txt`、`Module 5 先读这一页`、`5.7` | **仅在玩家主动请求后才允许游戏内模型推理或联网检索**；捡物、回家、开箱、挂机、收信均保持零后台/定时/每刻推理。 |
| **9. 自主生产与被动数值加成** | 7 轴好感/信任门控（`rel.axis.*`）、灶台/分类任务模板（`dyn.tpl.*`）；`Module 3.7/3.8` 曾列 3 项被动数值加成与自主合成/烹饪/收割 | `START.txt`、`STAGE0_FREEZE#二.1`、`#四.1` | 保留跟随、战斗、建议与**仓储只读**；Wave 3 **正式全部取消 Aria 移速 +10%、Ember 耐久 -15%、Lyra 15 秒回半心 3 项被动数值加成及自主生产/取物**，取消 RPG 数值门控。 |
| **10. 永久死亡、语音与音效** | `mort.mode.hardcore` 永逝、`mort.mode.adventure` 超时永逝、`mort.memorial.*`；`audio.voice.*` 配音与主题配乐 | `STAGE0_FREEZE#四.2`、`Module 3.6`、`4.9`、`6.4` | Wave 3 **保留永久死亡机制**（`mort.mode.hardcore` 与 `CompanionLifecycleState.permanently_dead` 保留，仅剥离旧机构词与多人反应），同时保留休闲/标准倒地救援定位；`Module 6.4` 纯文字对话、优先复用原版音效、禁用配音配乐。 |
| **11. 对白字数与去 AI 模板规则** | `character/SOUL.md`（1–3 句、先想后附备选）与 `character/BEHAVIOR.md`（常规 1–3 句 `<=260` 字、气泡 `<=48` 字） | `STAGE0_FREEZE#四.6` | 严禁固定「**先感想 → 再解释 → 最后补建议**」三段式 AI 腔与硬塞完整人设；**允许只说一句或一词**；落实分场景字数：日常随口 `5–20` 字、打招呼/简单回应 `2–15` 字、普通闲聊 `15–50` 字、情感交流按情境、教学/攻略按需、书信档案不限。 |
