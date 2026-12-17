# Aria E-Art · 主编总审与验收报告（`REVIEW.md`）

- **批次名称**: Aria E-Art — 角色美术可行性与单角色样件（首轮聚焦 Ember 可预览样件；Aria / Lyra 背影轮廓与色板规划）
- **协调者 / 审稿人**: `coordinator`（独立复核 `art`、`model`、`texture`、`review` 全部产物与便携集成包）
- **验收时间**: 2026-12-16
- **独立根目录**: `/home/wangziyi_google_com/E-Art/`（输入 `input/` 只读；交付仅写 `output/`；构建/基线副本与脚本隔离在 `scratch/`）
- **基线核对**: `30363f3fce92d64a106391eed2f660282293e095`（`2026-12-16 08:08:32 +0000`，Minecraft `1.21.1` / NeoForge `21.1.268`，纯 Java 发布，无 GeckoLib 等第三方动画引擎；实体基线 `AriaEntities.java` 为 `sized(0.6F, 1.8F)`, `eyeHeight(1.62F)`，`AriaCompanionClientRenderer.java` 为 `HumanoidMobRenderer` + `ModelLayers.PLAYER_SLIM`）。通过只读 `git archive` 检出到 `scratch/repo/`，未触碰并行会话 A 的 `/home/wangziyi_google_com/aria` 工作树。

---

## 1. 验收范围与最终结论

> **离线可验证范围总结论：`PASS`（`0 BLOCKER` · `0 MAJOR` · `2 MINOR` 非阻塞工程观察项）**
> **实机运行结论：`UNVERIFIED`（本机无 JDK 21 / Gradle / Minecraft 客户端 / Blockbench / Blender / GPU OpenGL，严格不将离线校验等同于 NeoForge 1.21.1 实机通过）**

| 交付子域 | 负责人 | 核心产物 | 验收状态（离线实测） |
|---|---|---|---|
| **美术方向与三人规划** | `art` | `output/art/{art_direction.md,trio_silhouette_and_palette.md,ember_design_sheet.md,palette_tokens.json,trio_back_silhouette_sheet.png,trio_palette_swatches.png}` | **PASS**（已实测对比 `Aria-Trio.png` 并覆盖冲突项，明确划分已定/候选/排除，BT.709 明度与 Wave 2 模型坐标 0 漂移） |
| **Ember 可编辑方块模型** | `model` | `output/model/{ember.bbmodel,ember.obj,ember.mtl,ember.gltf,ember_uv_spec.json,ember_uv_layout.png,verify_model.py,MODEL_SPEC.md}` | **PASS**（61 整数立方体、17 骨骼组、5 个独立可隐藏组、16 px/block、0 UV 重叠/越界、OBJ/glTF `0/732` 反向面、肩带 0 悬空、躯干内 0 重叠） |
| **Ember 原创 128×128 贴图** | `texture` | `output/texture/{ember_field.png,ember_field_4x_preview.png,ember_uv_overlay_check.png,ember_palette_sheet.png,TEXTURE_NOTES.md}` | **PASS**（`3,868/3,868 px = 100.0%` UV 覆盖、0 漏绘/0 杂像素、严格二值 Alpha `{0,255}`、69 色 100% 命中冻结色板、与 `aria_companion.png` 逐像素重合度 `0.00%`） |
| **独立交叉检查与穿模测试** | `review` | `output/checks/{run_checks.py,check_results.json,CLIPPING_AND_SILHOUETTE_CHECK.md,preview_steps.md,pose_clipping_sheet.png,backpack_toggle_check.png,silhouette_distance_test.png}` | **PASS**（Wave 1 检出 1 BLOCKER + 7 MAJOR + 3 MINOR；Wave 2 全量复验闭环降至 0 BLOCKER / 0 MAJOR / 2 MINOR） |
| **主编便携集成包与三姿势** | `coordinator` | `output/ember_portable/{README.md,preview.html,verify_portable.py,models/*,textures/ember_field.png,poses/*,renders/*}` | **PASS**（全相对路径、经独立目录拷移至 `scratch/portable_copy_test` 复验 0 错误；三视图/远距缩略图/卸包对比/三关键姿势图均经 `read_file` 人工目检） |

---

## 2. 双波次交叉检查证据链（Wave 1 检出 → Wave 2 修正 → 复验闭环）

按批次门禁要求，先由 `art` + `model` + `texture` 提交完整最小小样，由独立检查人 `review` 依据原始输入（模块 1、2、6 及 `Aria-Trio.png`）与实际文件发起盲审，Wave 1 判定 **`FAIL_NEEDS_WAVE2_REVISION`** 并暴露 11 项真实缺陷；随后由协调者与作者并行修正并经 `review` 与 `coordinator` 二次复验全部闭环：

| 编号 | Wave 1 级别 | 根因与 Wave 1 实测证据 | Wave 2 修正与复验实测结果 | 终态 |
|---|---|---|---|---|
| **ISS-01** | `BLOCKER` | 共享库 `scratch/shared/bbmodel_tools.py` 四边形拆三角为顺时针绕序，致 `ember.obj` 与 `ember.gltf` 全部 `708/708` 三角形反向（CW） | 协调者修复 `bbmodel_tools.py` 为 CCW `(0,2,1),(0,3,2)`；`model` 重导并在 `verify_model.py` 新增绕序断言；实测 OBJ **`0/732` CW**、glTF **`0/732` CW** | **关闭 (PASS)** |
| **ISS-02** | `MAJOR` | `bp_strap_*_top` 在后背悬空截断，距 `bp_top_flap` 存在 **`1.450u`** 空气断层（距主包 `2.600u`） | 新增 `bp_strap_right_back` / `bp_strap_left_back` 形成 8 段全闭合肩带链，实测最小缝隙 **`0.000u`**，贴背距 `0.050u` | **关闭 (PASS)** |
| **ISS-03** | `MAJOR` | 胸前棕色肩带与背心口袋重叠 **`0.600u`**（口袋直接顶穿背带），躯干内静态重叠共 `16` 处 | 口袋内收、细肩带外移分道（`|X|=[2.95,3.35]`），取消自检豁免后实测静态躯干内重叠 **`0` 处** | **关闭 (PASS)** |
| **ISS-04** | `MAJOR` | 正常行走摆臂后摆（`arm_swing_back_40`）穿入背包侧袋 **`0.700u`**、顶盖 `0.150u` | 整个背包与侧袋收至 `|X| <= 3.95`，`arm_swing_back_40` 实测 **`0.000u` (`0` 处)** | **关闭 (PASS)** |
| **ISS-05** | `MAJOR` | 行走迈腿（`±30°`）穿腰扣 `0.589u` / 腰包 `0.286u` / 底卷 `0.092u`；冲刺（`±45°`）穿底卷 `1.010u` | 上提 `hip_gear` 至 `Y>=13.10`、上提后移 `bp_bedroll` 至 `Y=[11.65,13.35], Z=[4.05,5.75]`；正/反相位 `walk_stride_30` 及 `walk_sprint_45` 均实测 **`0.000u`** | **关闭 (PASS)** |
| **ISS-06** | `MAJOR` | 零外展高抬臂 `+135°` 穿右侧发 **`0.700u`** | 侧发收至 `|X|<=4.25, Y>=26.0`：`rz=0` 降至 **`0.250u`**（-64%）；配合自然肩外展 `rz=-10°` 时 **`hair` 穿模 `0.000u`** | **达标 (`ISS-06-NOTE`)** |
| **ISS-07** | `MAJOR` | 低头 `-30°`（`0.877u`）、抬头 `+25°`（`1.044u`）、转头低头（`1.168u`）头部撞入肩带与领口 | 下调领口与肩桥绕行高度，三项主测试姿态配件穿模均降至 **`0.000u`**；全部 15 姿态 `hair` vs `backpack` 恒为 **`0.000u`** | **关闭 (PASS)** |
| **ISS-08** | `MAJOR` | 静态手册垂出手底 `2.60u`、扳手水平前伸 `5.05u`（如刺刀）、`read_manual` 穿模 `0.957u` 且 `head ry=-10°` 看反方向 | 手册上提至 `Y_min=10.90`、扳手自然斜下 `-56°`（`Z_min=-4.167`）、修正 `read_manual` 为 `head:[-20,+12,0]` 与左臂外展，实测 **`0.000u`** | **关闭 (PASS)** |
| **ISS-09** | `MINOR` | 工具测杆仅高出肩线 `+0.06u`，正背纯剪影与卸包态几乎无异 | 加长 `bp_rod_upper`（`1×6×1`）斜探至 `Y=26.62, X=6.42`（`+2.62u`），正背/正面纯剪影清晰跳出且全程 `0.000u` 穿模 | **关闭 (PASS)** |
| **ISS-10** | `MINOR` | `art` 文档明度沿用旧 BT.601 数值，且坐标未同步 Wave 2 | 全部对齐 `palette_tokens.json` BT.709 明度与 Wave 2 61 立方体坐标，自动化扫描 `0` 警告 | **关闭 (PASS)** |
| **ISS-11** | `MINOR` | Wave 2 贴图 UV 同步、背板加宽与袖口油渍中距可读性 | 全量同步 61 元件（`3,868/3,868 px = 100.0%`），扩宽 `vest_back_panel` 至全幅 `8×8×1` 消除卸包台阶，强化右/左袖口油渍对比 | **同步 (`ISS-11-NOTE`)** |

### 主编 Wave 3 集成中自检发现并即时修复的 3 项小问题

1. **三动作关键姿势 SAT 校验首跑检出 `read_manual` 右臂轻碰背心（`0.027u`）与原版关节表未排序 bug**：已修复 `assemble_portable.py` 中 `read_manual` 右臂参数为 `[+18, +4, +8]` 并改用严格 `VANILLA_BASE_CUBES` 判定；最终实测 `idle`、`look_at_player`、`read_manual`（含隐藏与保留扳手双变体）配件穿模均为 **`0.000u`**（另如实测得 `look_at_player` 极端 `+35°` 左转伴 `-2°` 侧倾时与肩带轻触 `0.047u`，已在 `KEY_POSES.md` 如实限定安全零穿模区为 `[-35°, +30°]`）。
2. **`ember_key_poses_sheet.png` Panel 2A 视角方向**：首版 `look_at_player` 相机设在 `-28°` 导致角色朝相机外侧看；修正为 `+28°` 后正对观众直视，琥珀色目光清晰自然。
3. **`ember_distant_thumbnails.png` 缩放一致性**：首版 `16 blocks` 因栏宽限制退化为 `1x` 小于 `24 blocks (2x)`；调整为等高对比缩放（`2x / 3x / 4x` 上排 + `1:1` 真实递减原大下排）并重新目检通过。

---

## 3. 实际执行的复验命令与结果证据

| 复验命令 | 退出码 | 实测输出摘要 |
|---|---:|---|
| `python3 -B /home/wangziyi_google_com/E-Art/output/model/verify_model.py` | `0` | `PASS (0 errors)`：`61` 立方体、`17` 组、`3,868 px` (23.61%)、`0` 重叠、OBJ/glTF `0/732` CW、`max_strap_chain_gap_u=0.0`、`intra_body_overlaps=0`、核心行走/奔跑/翻手册/低头姿态均 `0.0` |
| `python3 -B /home/wangziyi_google_com/E-Art/output/checks/run_checks.py` | `0` | `Overall Status: PASS (0 BLOCKER \| 0 MAJOR \| 2 MINOR)`；`ember_field.png` 100.0% UV 覆盖、0 偏移色、与 `aria_companion.png` 重合 `0` px；9 姿态中 8 姿态 `0.000u`、高抬臂 `rz=0` `0.250u` |
| `cp -r output/ember_portable scratch/portable_copy_test && (cd /tmp && python3 -B scratch/portable_copy_test/verify_portable.py)` | `0` | `PORTABLE PACKAGE VERIFICATION: PASS (0 errors)`：证明拷移至独立位置后全部相对路径（`.bbmodel` / `.obj` / `.mtl` / `.gltf` / `preview.html`）自包含解析无误，0 硬编码 `/home/` 路径，三关键姿势均 `<= 0.01u`（实为 `0.000u`） |
| 产物卫生扫描（`find output/ ...`）与会话 A 隔离核查（`git -C /home/wangziyi_google_com/aria status --short`） | `0` | `output/` 下 `0` 个 `.jar` / `.env` / `__pycache__` / `.git` / `Aria-Trio.png` / `aria_companion.png` / 仓库副本；`/home/wangziyi_google_com/aria` 未被本会话写入任何文件 |

---

## 4. 残余非阻塞观察项（`MINOR`）、失败与限制

### 4.1 已知轻微权衡与观察项（不阻塞本轮验收）
1. **`ISS-06-NOTE`（高抬臂零外展 `0.250u` 擦发）**：严格 `rz=0°` 高举 `+135°` 时右臂内缘轻擦外扩 `|X|=4.25` 的立体侧发 `0.250u`；实际挥手/高举动作只要附加自然肩外展 `rz = -10°`，头发穿模即为 `0.000u`。
2. **`ISS-11-NOTE`（近距共面观察 & Web Blockbench 提示）**：
   - `bp_top_flap.east` 与 `bp_tool_tube_r.east` 在 `X=3.65` 存在 `2.3×0.6u` 共面，在 `backpack_toggle_check.png` 超近距放大下有 2–3px 杂色斑；`hair_side_*_upper` 与 `hair_side_*_lock` 在 `|X|=4.25` 共面已由贴图逐像素对齐（软光栅无闪烁），进入实机 OpenGL 后若出现深度闪烁，偏移 `0.02u` 即可消除。
   - `.bbmodel` 为避免内置 base64 冗余漂移，仅保留相对路径 `../textures/ember_field.png`（`ember_portable/`）与 `../texture/ember_field.png`（`output/model/`）；桌面版 Blockbench 自动解析，浏览器版 Blockbench 需按说明手动选定贴图文件。

### 4.2 本轮明确失败 / 受限与未验证项（Unverified — 严禁冒充实机通过）
1. **无本地 3D 工具链实测**：本机未安装 `blockbench`、`blender`、`java`、`javac`、`gradle`，且 `DISPLAY` 为空；因此 **未执行** Blockbench 4.x GUI 交互打开/导出 Java Entity、Blender 材质渲染检查。
2. **无 Minecraft 1.21.1 / NeoForge 21.1.268 实机运行验证**：本轮交付的 `.bbmodel` / `.obj` / `.gltf` / `ember_key_poses.json` 通过离线校验 **不代表** 已生成可编译的 Mojmap `LayerDefinition` 或在实机光照、AO、Shader、`CubeDeformation` 负值缩放、实体缩放 `0.9375F` 下正常渲染。
3. **无原版及第三方模组盔甲/手持物品实机渲染验证**：遵循模块 6 §6.2 规则默认隐藏盔甲且本轮不制作盔甲模型；第三方模组盔甲特效、Curios 饰品与 `ItemInHandLayer` 持盾/工具重叠表现均属 **估计/未验证**，须在后续实机批次按模块 6 验证清单逐项实测。
4. **未作真机透视动态观感测试**：16 / 24 / 32 格缩略图按 `720p / FOV 70°` 公式离线软光栅换算并目检通过，但真实 3D 动态奔跑、雾效与火把暖光体感仍属 **估计**。

---

## 5. Wave 1 实机渲染器生产集成增补（分支 `e-art/ember-in-game-renderer`）

- **集成基线**: `origin/main` @ `8de35b958ad7bbf936426f1842ce06e7b7536b90`（NeoForge `21.1.268` / MC `1.21.1` / JDK `21.0.13.1+2-LTS`），详见 [WAVE1_RENDERER_INTEGRATION.md](WAVE1_RENDERER_INTEGRATION.md)。
- **集成审查结论（独立 QA `qa-verifier` + 协调者复核）**: **无头构建、单元测试、服务端 GameTest 与 JAR 审计全绿通过 (`PASS`)；桌面客户端 OpenGL 实机画面仍为 `UNVERIFIED`（待人工按检查清单目检）**。
- **核心验证证据**:
  1. **几何与贴图逐项对账**: `EmberCompanionRendererTest`（9/9）通过反射校验 `EmberCompanionModel.createBodyLayer()` 全部 `61` 立方体、`22` 烘焙 `ModelPart`、`128×128` 图集、`3,868` 不透明像素、`0` UV 越界/重叠、`0` 负 `CubeDeformation` 翻转，及类路径 `ember_field.png` 与 `reports/e-art/texture/ember_field.png` SHA-256 一致。
  2. **盔甲默认隐藏与手持物品兼容**: `AriaCompanionClientRenderer` 直接继承 `MobRenderer` 并仅挂 `ItemInHandLayer`（源码与字节码实测零 `HumanoidArmorLayer` / `CustomHeadLayer` / `ElytraLayer`）；手持真实物品时自动隐藏模型自带扳手/手册。
  3. **专用服务端隔离（`Dist.CLIENT`）**: `ClientRenderDistIsolationTest`（4/4）审计源码及编译 `.class` 常量池确认零 `net.minecraft.client.*` / `client.render` 泄漏；`runGameTestServer` 在 `Env=SERVER`（22 模组）下 **`18/18` 全部通过**。
  4. **全量构建与生产 JAR 审计**: `verifyJavaToolchain test build --rerun-tasks --no-daemon` **`41` 测试类 / `365` 用例全绿（0 失败）**；生产 JAR（`aria-neoforge-1.21.1-0.1.0.jar`，292 条目）精确打包 `ember_field.png` 与 `client/render/*.class`，零 `.bbmodel`/`.obj`/`.gltf`/`.py`/测试模组泄漏；Team G 所属文件 `0` 修改。
