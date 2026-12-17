# Aria E-Art · 交付与交接说明（`HANDOFF.md`）

## 1. 基线与隔离状态

- **执行批次**: Aria E-Art — 角色美术可行性与单角色样件（首轮交付 Ember 完整可预览样件，Aria 与 Lyra 交付背影轮廓与色板规划）
- **参考仓库基线**: `30363f3fce92d64a106391eed2f660282293e095`（`2026-12-16 08:08:32 +0000`，`feat(java): complete J3 modpack data, inventory awareness, visibility and Phase 0 fixes`），以只读 `git archive` 独立检出至本会话 `scratch/repo/`（**未进入 `output/`**）
- **核对后的技术约束**: Minecraft `1.21.1` / NeoForge `21.1.268`（`mod/gradle.properties`），纯 Java 发布，无 GeckoLib 等第三方动画依赖；基线实体碰撞箱 `sized(0.6F, 1.8F)` / `eyeHeight(1.62F)`，基线渲染器为 `HumanoidMobRenderer` + `ModelLayers.PLAYER_SLIM`；不假设 J3.1 已合并
- **输入来源与只读边界**: 独立根目录 `/home/wangziyi_google_com/E-Art/`；对话附带 `input.zip` 解包并设为只读（`chmod 444/555`）存于 `input/`（`Aria-Module-01-Characters.md`、`Aria-Module-02-First-Meeting.md`、`Aria-Module-06-Art-and-Interaction.md`）；历史概念图 `scratch/repo/narrative-swarm/Aria-Trio.png` 仅用于只读比对，未复制像素、未带入 `output/`
- **会话 A 隔离验证**: 全程未写入、切换、重置或污染 `/home/wangziyi_google_com/aria`、共享 `STATUS.md`、Mod 构建文件或任何真实游戏实例

---

## 2. 完整交付文件清单（全部位于 `/home/wangziyi_google_com/E-Art/output/`）

### 2.1 便携集成预览包（主编合成，全相对路径自包含，可直接拷走打开）
- [ember_portable/README.md](ember_portable/README.md) — 简体中文便携包使用与工具导入说明
- [ember_portable/preview.html](ember_portable/preview.html) — 零依赖离线 HTML5 预览页（浏览器直接打开查看三视图、三姿势、卸包对比、远距缩略图与原始贴图）
- [ember_portable/verify_portable.py](ember_portable/verify_portable.py) — 任意目录可运行的自包含校验脚本（仅依赖 Python 3 + NumPy）
- [ember_portable/models/ember.bbmodel](ember_portable/models/ember.bbmodel) — Blockbench 4.10 `modded_entity` 源模型（相对贴图 `../textures/ember_field.png`）
- [ember_portable/models/ember.obj](ember_portable/models/ember.obj) + [ember_portable/models/ember.mtl](ember_portable/models/ember.mtl) — Wavefront 中立网格（732 CCW 三角形，相对 `map_Kd ../textures/ember_field.png`）
- [ember_portable/models/ember.gltf](ember_portable/models/ember.gltf) — glTF 2.0 中立网格（16 命名节点，NEAREST 采样，MASK 镂空，相对 URI `../textures/ember_field.png`）
- [ember_portable/textures/ember_field.png](ember_portable/textures/ember_field.png) — 128×128 RGBA 原创像素贴图
- [ember_portable/poses/ember_key_poses.json](ember_portable/poses/ember_key_poses.json) + [ember_portable/poses/KEY_POSES.md](ember_portable/poses/KEY_POSES.md) — **待机 / 看人 / 翻手册**三动作关键姿势设计、触发与中断边界
- [ember_portable/renders/ember_turnaround_sheet.png](ember_portable/renders/ember_turnaround_sheet.png) — 正 / 右侧 / 背面 / 左侧 + 前后 3/4 六联三视图
- [ember_portable/renders/view_front.png](ember_portable/renders/view_front.png)、[view_side_right.png](ember_portable/renders/view_side_right.png)、[view_back.png](ember_portable/renders/view_back.png)、[view_side_left.png](ember_portable/renders/view_side_left.png) — 独立正/侧/背单视图
- [ember_portable/renders/ember_backpack_toggle.png](ember_portable/renders/ember_backpack_toggle.png) — 可隐藏背包 ON vs OFF 正/背/侧对比图
- [ember_portable/renders/ember_distant_thumbnails.png](ember_portable/renders/ember_distant_thumbnails.png) — 16 / 24 / 32 格远距缩略图（含等比放大与 1:1 真实像素原大）
- [ember_portable/renders/ember_key_poses_sheet.png](ember_portable/renders/ember_key_poses_sheet.png) — 待机 / 看人 / 翻手册三关键姿势实测渲染对照图

### 2.2 分组专项源文件与审验文档
- **美术方向与三人规划（`output/art/`）**：
  - [art/art_direction.md](art/art_direction.md) — 增强原版规范、`Aria-Trio.png` 逐项比对覆盖表、已定/候选/排除清单
  - [art/trio_silhouette_and_palette.md](art/trio_silhouette_and_palette.md) — Aria / Ember / Lyra 背影优先轮廓与色板规划
  - [art/ember_design_sheet.md](art/ember_design_sheet.md) — Ember 16 px/block 构造标注与骨骼-色阶映射（已同步 Wave 2 坐标）
  - [art/palette_tokens.json](art/palette_tokens.json) — 机器可读色板令牌（Ember 冻结 17 组 / 72 令牌；Aria / Lyra 规划色板）
  - [art/trio_back_silhouette_sheet.png](art/trio_back_silhouette_sheet.png) — 三人纯剪影 + 背面色块 + 远距可读性对比图
  - [art/trio_palette_swatches.png](art/trio_palette_swatches.png) — 三人色卡与 Minecraft 群系对比检查卡
- **模型源件与规格（`output/model/`）**：
  - [model/MODEL_SPEC.md](model/MODEL_SPEC.md)、[model/ember.bbmodel](model/ember.bbmodel)、[model/ember.obj](model/ember.obj)、[model/ember.mtl](model/ember.mtl)、[model/ember.gltf](model/ember.gltf)、[model/ember_uv_spec.json](model/ember_uv_spec.json)、[model/ember_uv_layout.png](model/ember_uv_layout.png)、[model/verify_model.py](model/verify_model.py)
- **贴图源件与自检（`output/texture/`）**：
  - [texture/TEXTURE_NOTES.md](texture/TEXTURE_NOTES.md)、[texture/ember_field.png](texture/ember_field.png)、[texture/ember_field_4x_preview.png](texture/ember_field_4x_preview.png)、[texture/ember_uv_overlay_check.png](texture/ember_uv_overlay_check.png)、[texture/ember_palette_sheet.png](texture/ember_palette_sheet.png)
- **独立穿模与轮廓检查（`output/checks/`）**：
  - [checks/CLIPPING_AND_SILHOUETTE_CHECK.md](checks/CLIPPING_AND_SILHOUETTE_CHECK.md)、[checks/preview_steps.md](checks/preview_steps.md)、[checks/check_results.json](checks/check_results.json)、[checks/run_checks.py](checks/run_checks.py)、[checks/pose_clipping_sheet.png](checks/pose_clipping_sheet.png)、[checks/backpack_toggle_check.png](checks/backpack_toggle_check.png)、[checks/silhouette_distance_test.png](checks/silhouette_distance_test.png)
- **总审与交接文档**：
  - [REVIEW.md](REVIEW.md)
  - [HANDOFF.md](HANDOFF.md)（本文）

---

## 3. 实际执行的命令与验证结果

| 阶段 | 执行命令 | 实际结果 |
|---|---|---|
| 本地工具探测 | `which python3 node npm java javac gradle blender blockbench ...` | 仅 `python3`（`3.10.12` + `numpy 2.2.6`）、`node`、`npm` 可用；**缺失** `blockbench`、`blender`、`java`、`gradle`、`PIL`、`matplotlib`、`DISPLAY` |
| 模型生成与校验 | `python3 -B /home/wangziyi_google_com/E-Art/output/model/verify_model.py` | 退出码 `0`，**`RESULT: PASS (0 errors)`**（61 立方体、17 组、3,868 px UV、0 重叠、OBJ/glTF `0/732` CW、0 悬空、0 躯干内重叠） |
| 独立 QA 复验 | `python3 -B /home/wangziyi_google_com/E-Art/output/checks/run_checks.py` | 退出码 `0`，**`Overall Status: PASS (0 BLOCKER \| 0 MAJOR \| 2 MINOR)`**；9 主姿态中 8 姿态 `0.000u` 配件穿模、高抬臂 `rz=0` `0.250u`（带 `rz=-10°` 头发 `0.000u`）；贴图 100.0% 覆盖、`0.00%` 历史图重合 |
| 便携包合成 | `python3 /home/wangziyi_google_com/E-Art/scratch/shared/assemble_portable.py` | 退出码 `0`，产出全相对路径 `output/ember_portable/` 及 8 张实测渲染 PNG、`preview.html`、`ember_key_poses.json`；`idle` / `look_at_player` / `read_manual` 配件穿模均 **`0.000u`** |
| 便携包拷移测试 | `cp -r output/ember_portable scratch/portable_copy_test && (cd /tmp && python3 -B scratch/portable_copy_test/verify_portable.py)` | 退出码 `0`，**`PORTABLE PACKAGE VERIFICATION: PASS (0 errors)`**（证明独立拷移后零路径失效） |
| 产物卫生与隔离核查 | 扫描 `output/` 禁带文件 + `git -C /home/wangziyi_google_com/aria status --short` | `output/` 零缓存/模组/凭据/原版资产/仓库副本；会话 A 工作树未受本会话任何修改 |

---

## 4. 关键发现：美术方向可行性与单角色制作成本评估

1. **增强原版 `16 px/block` + 四象限 `128×128` 整数 Box-UV 路线完全可行**：
   - 顶左 `64×64` 象限 100% 沿用原版 `PLAYER_SLIM` 骨骼与 UV 偏移，其余三象限仅占用总图集 `23.61%`（`3,868 / 16,384 px`），既为后续小挂件留出充裕空间，又天然适配纯 Java NeoForge 1.21.1 `LayerDefinition` / `CubeListBuilder`（无需引入 GeckoLib 或高分辨率混贴）。
2. **背影优先辨识度已验证成立，且“工具测杆”是 Ember 正背剪影的关键锚点**：
   - 三人规划（[trio_back_silhouette_sheet.png](art/trio_back_silhouette_sheet.png)）与 Ember 实测 16/24/32 格远距缩略图（[ember_distant_thumbnails.png](ember_portable/renders/ember_distant_thumbnails.png)）表明：通过**发型（低马尾 vs 铜红乱短发 vs 银灰长发）+ 衣摆（深绿长外套 vs 炭棕腰部背心 vs 灰蓝长裙）+ 包具/探杆（斜挎地图包 vs 偏大帆布工具包+斜探测杆 vs 素面旧书）**，在 32 格原大（`25×35px`）下仍能清晰区分。
   - **重要工程经验（来自 Wave 1 → Wave 2 实测）**：为彻底避免正常行走摆臂穿背包，背包宽度必须收在躯干通道 `|X| <= 3.95` 内；此时单靠背包本体在纯黑正背剪影下会被手臂遮挡，**必须在 `Z>=6.0` 的背包外侧安排高出肩线的非对称轮廓锚点（如 Ember 的斜探黄铜测杆 `Y=26.62`）**，同时满足“走动零穿模”与“正背纯剪影高辨识”。
3. **可隐藏背包足以支撑“居家卸包”轻量日常变化**：
   - 隐藏 `backpack` 分组后，侧面纯剪影面积减少 `24.24%`、背面色彩变化 `6.51%`，且露出完整 `8×8×1` 炭棕背心后背与过肩缝，视觉落差明确，**首版无需投入高成本制作整套换装系统**。
4. **单角色制作成本与复用估算（基于本轮实测）**：
   - **通用骨架与管线可 100% 复用**：四象限 `128×128` 合同、17 骨骼命名基线、SAT OBB 多姿态防穿模校验脚本、CCW 中立格式导出与便携包组装管线均已成型。
   - **按此管线扩产 Aria 与 Lyra 的单角色预估工作量**：约 **50–65 个整数立方体**、**1 张 `128×128` 像素贴图（约 3,500–4,200 有效像素）**；在人工 Blockbench + 像素手绘流程下约 **1.5–2.5 人日/角色**（其中 Aria 的重点防穿模区为“长外套后摆与迈腿、斜挎包与左臂摆动”，Lyra 的重点防穿模区为“银灰长发与转头/低头、长裙下摆与迈腿”）。

---

## 5. 待决事项（Open Decisions — 请在下一轮或美术定稿前拍板）

1. **Ember 候选配件取舍（来自 `Aria-Trio.png` 与模块 6）**：当前基础外勤服刻意未放**额头护目镜**与**赭黄三角领巾**（保留为候选），是否维持当前克制清爽版，还是在 Blockbench 中评估加装可隐藏护目镜？
2. **手持道具归属**：`prop_wrench` 与 `prop_field_manual` 当前做成了可独立隐藏的模型子组；后续接入 NeoForge 1.21.1 时，是采用“空手时显示模型自带手册/扳手，持武器/盾牌时自动隐藏并交由原版 `ItemInHandLayer` 渲染”，还是完全改走独立物品模型？
3. **居家卸包触发时机**：本轮已证明可隐藏 `backpack` 在技术与观感上均成立，后续是否按模块 3（日常行为）在“回到已认定安全屋/停留模式”时自动隐藏背包？
4. **轻微实机观察项处理时机**：`bp_top_flap.east` 与 `bp_tool_tube_r.east` 的 `X=3.65` 共面（2–3px 超近距斑点）以及 `hair_side_*` 共面，是在 Blockbench 人工打开时顺手微调 `0.02u`，还是待 NeoForge 实机渲染实测后再按需微调？
5. **Aria / Lyra 推进节奏**：确认 Ember 样件在真实 Blockbench 与人类审美审阅通过后，再启动 Aria（深栗低马尾+深绿补丁长外套+斜挎地图包）与 Lyra（银灰长发+深披肩+灰蓝长裙+旧书）的 3D 样件制作。

---

## 6. 下次最小可执行步骤（Minimal Next Steps）

1. **人工目检便携预览包（零环境要求，1 分钟）**：
   - 直接用浏览器打开 `/home/wangziyi_google_com/E-Art/output/ember_portable/preview.html`，按标签页依次检查正侧背三视图、三动作关键姿势、卸包对比、远距离缩略图与原始 128×128 贴图，同时对照 [art/trio_back_silhouette_sheet.png](art/trio_back_silhouette_sheet.png) 确认三人背影方向。
2. **在带 GUI 的开发机上用真实 Blockbench 4.x 打开验真（5 分钟）**：
   - 整包复制 `output/ember_portable/` 到本地电脑，用桌面版 Blockbench 4.10+ 打开 `models/ember.bbmodel`（或在 Blender 导入 `models/ember.gltf`）：
     - 核对 `../textures/ember_field.png` 自动加载、贴图过滤为 Nearest；
     - 在 Outliner 中逐一开关 `backpack`、`hair`、`hip_gear`、`prop_wrench`、`prop_field_manual`；
     - 实测一次 **File → Export → Export Java Entity (Mojmap 1.21)**，确认导出代码结构与坐标方向无异常。
3. **（未来独立工程批次，不在本轮）NeoForge 1.21.1 客户端接入与实机测试**：
   - 在专门的客户端集成批次中注册 128×128 `LayerDefinition`（不挂 `HumanoidArmorLayer` 实现默认隐藏盔甲），并按《模块 6》首轮验证清单第 2 条实测原版及代表性模组盔甲、持盾/工具与 `idle` / `look_at_player` / `read_manual` 实机表现。

---

## 7. Wave 1 增补：Ember 纯 Java NeoForge 1.21.1 生产渲染器已集成（`e-art/ember-in-game-renderer`）

> 详细技术报告与桌面客户端逐项人工目检清单见 [WAVE1_RENDERER_INTEGRATION.md](WAVE1_RENDERER_INTEGRATION.md)。

- **完成状态**：已基于 `origin/main`（`8de35b958ad7bbf936426f1842ce06e7b7536b90`）在隔离分支 `e-art/ember-in-game-renderer` 将 Ember 61 立方体纯 Java `LayerDefinition`（`EmberCompanionModel`）、`128×128` 贴图（`mod/src/main/resources/assets/aria/textures/entity/ember_field.png`）、原版风格防穿模动画与 `STAY` 自动卸包、默认隐藏盔甲（仅挂 `ItemInHandLayer`）及多角色客户端外观解析器（`CompanionAppearanceResolver`）合入 `mod/src/main/`，**零改动 Team G 服务端/AI 文件与 `mod/build.gradle`**。
- **无头自动化实测**：
  - `verifyJavaToolchain test build --rerun-tasks --no-daemon` → **PASS**（**41 测试类 / 365 用例 / 0 失败**，含 13 项新增 `client.render` 几何/UV/动画/外观/字节码隔离测试）。
  - `runGameTestServer --no-daemon` → **PASS**（`Env=SERVER` 22 模组下 **18/18 GameTests 全部通过**，证明专用服务端零类加载泄漏）。
  - 生产 JAR 审计 → **PASS**（`aria-neoforge-1.21.1-0.1.0.jar` 含 `ember_field.png` 与 `client/render/*.class`，零原型/脚本/测试模组泄漏）。
- **明确未验证项与下一步**：无头构建与测试**不能证明**真实 OpenGL 客户端渲染观感；请按 [WAVE1_RENDERER_INTEGRATION.md](WAVE1_RENDERER_INTEGRATION.md) §4 在桌面 Minecraft 1.21.1 客户端使用 `-Daria.client.companionAppearance=ember`（或命名 `Ember`）逐项核对 3/16/32 格轮廓、行走动画、`/aria stay` 卸包与头顶气泡、穿甲隐藏及手持工具/盾牌效果。
