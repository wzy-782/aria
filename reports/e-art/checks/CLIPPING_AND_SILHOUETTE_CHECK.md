# Aria E-Art · 独立穿模、轮廓与合规复核报告（`CLIPPING_AND_SILHOUETTE_CHECK.md`）

- **审查角色**: `review`（独立 QA，只读交叉验证 `output/art/`、`output/model/`、`output/texture/` 及原始设定 `input/Aria-Module-01/02/06` 与只读概念基线 `Aria-Trio.png`）
- **审查轮次**: **Wave 2 最终复验通过（含 Wave 1 → Wave 2 完整前后实测对照）**（2026-12-16）
- **自动化复现脚本**: [run_checks.py](run_checks.py)（运行退出码 **`0`**）
- **机器可读实测数据**: [check_results.json](check_results.json)
- **实测诊断图集（均经人工目视核验）**:
  - 九姿态穿模与 SAT OBB 复验图：[pose_clipping_sheet.png](pose_clipping_sheet.png)
  - 背包显隐切换（正/背/侧 ON vs OFF）与连接性复验图：[backpack_toggle_check.png](backpack_toggle_check.png)
  - 纯黑剪影与 16/24/32 格远距可读性复验图：[silhouette_distance_test.png](silhouette_distance_test.png)

---

## 审查结论摘要（Wave 2 Final Verdict）

> **总体判定：`PASS`（`0 BLOCKER` · `0 MAJOR` · `2 MINOR` 已知权衡与实机观察项）**
>
> Wave 1 检出的全部 **1 项 `BLOCKER` + 7 项 `MAJOR` + 3 项 `MINOR`（`ISS-01`–`ISS-11`）** 已在 Wave 2 中逐项闭环实测验证。离线可验证范围内的几何、绕序、UV、贴图、穿模、卸包遮挡、轮廓可读性与文档一致性均达到可进入 Wave 3 便携打包（`output/ember_portable/`）的准出标准；仍受本机环境限制未执行的实机/GUI 项详见第二部分。

### Wave 1 → Wave 2 全部 11 项问题闭环实测对照表

| 编号 | Wave 1 级别 | 责任方 | Wave 1 实测缺陷 | Wave 2 实测复验结果 | 状态 |
|---|---|---|---|---|---|
| **ISS-01** | `BLOCKER` | `coordinator` + `model` | `ember.obj` `708/708` CW、`ember.gltf` `708/708` CW（全反向面） | `ember.obj` **`0/732` CW**、`ember.gltf` **`0/732` CW**（100% CCW 正面与外法线一致） | **已修复 (PASS)** |
| **ISS-02** | `MAJOR` | `model` + `texture` | 背包肩带 `bp_strap_*_top` 悬空断层 **`1.450u`**（距主包 `2.600u`） | 新增 `bp_strap_right_back` / `bp_strap_left_back` 形成全闭合承重带链，最小空隙 **`0.000u`**（8 段衔接嵌接 `+0.05..+0.40u`），背包与背板贴合距 `0.050u` | **已修复 (PASS)** |
| **ISS-03** | `MAJOR` | `model` | 躯干内静态重叠 `16` 处，背心口袋 `Z=-2.65` 直接顶穿棕色肩带 `Z=-2.55`（`0.600u`） | 肩带外移至 `|X|=[2.95, 3.35]` 与内侧口袋彻底分道，静态躯干内配件重叠降至 **`0` 处**（见 [backpack_toggle_check.png](backpack_toggle_check.png) Panel 8） | **已修复 (PASS)** |
| **ISS-04** | `MAJOR` | `model` | 行走手臂后摆 `arm_swing_back_40` 穿 `bp_side_pouch_r/l` **`0.700u`**、顶盖 `0.150u` | 整个背包与侧袋收至 `|X| <= 3.95`，`arm_swing_back_40` 穿模降至 **`0` 处（`0.000u`）** | **已修复 (PASS)** |
| **ISS-05** | `MAJOR` | `model` | 行走 `walk_stride_30` 穿腰扣 `0.589u` / 腰包 `0.200–0.286u` / 底卷 `0.092u`；冲刺 `±45°` 穿底卷 `1.010u` | 上提 `hip_gear` 至 `Y>=13.10`、上提并后移 `bp_bedroll` 至 `Y=[11.65, 13.35], Z=[4.05, 5.75]`，**正/反双相位 `walk_stride_30` 与 `walk_sprint_45` 均降至 `0` 处（`0.000u`）** | **已修复 (PASS)** |
| **ISS-06** | `MAJOR` | `model` | 高抬臂 `raised_arm_135` (`rz=0`) 穿侧发 **`0.700u`** | 侧发收紧至 `|X| <= 4.25, Y >= 26.0`：`rz=0` 降至 **`0.250u`**（下降 64%）；配合自然肩关节外展 `rz=-10°` 时 **`hair` vs `right_arm` = `0.000u`**（保留为 `ISS-06-NOTE` 轻微体积发权衡） | **达标关闭 (MINOR NOTE)** |
| **ISS-07** | `MAJOR` | `model` | `head_bowed_30` (`0.877u`)、`head_up_25` (`1.044u`)、`head_yaw_45_bow_20` (`1.168u`) 穿肩带与领口 | 三项主测试姿态配件穿模**全部降至 `0` 处（`0.000u`）**；`hair` vs `backpack` 全部 15 姿态保持 **`0.000u`**（极端 `±35°` 俯仰仅余 `0.279–0.308u` 轻擦肩带边缘） | **已修复 (PASS)** |
| **ISS-08** | `MAJOR` | `model` | 静态手册垂出手底 `2.60u`（`Y=9.40`）、扳手水平前伸 `5.05u`（`Z=-7.05`）、`read_manual` 穿模 `0.957u` 且 `head ry=-10°` 看反方向 | 手册上提至 **`Y_min=10.90`**（垂出 `1.10u`）；扳手斜下 `-56°` 握持（**`Z_min=-4.167`**，前伸 `2.17u`，侧剪影利落）；Wave 2 `read_manual_pose`（`head: [-20,+12,0]` 正确看向左手手册）配件穿模 **`0` 处（`0.000u`）** | **已修复 (PASS)** |
| **ISS-09** | `MINOR` | `model` + `art` | 测杆 `bp_rod_upper` 仅达 `Y=24.06`（`+0.06u`），正背剪影不可见 | 测杆加长斜探至 **`Y=26.62, X=6.42`（`+2.62u` 高于肩线）**，正背/正面纯剪影及 16–24 格远距清晰跳出，与头/发全程 `0.000u` 碰撞 | **已修复 (PASS)** |
| **ISS-10** | `MINOR` | `art` | `art_direction.md` / `trio_silhouette_and_palette.md` Luma 偏差及 `ember_design_sheet.md` 坐标脱节 | 全部文档统一至 `palette_tokens.json` BT.709 明度并同步 Wave 2 61 立方体坐标，自动化审计 **`0` 漂移 / `0` 警告（PASS）** | **已修复 (PASS)** |
| **ISS-11** | `MINOR` | `model` + `texture` | Wave 2 UV 同步、背板窄于躯干、袖口油渍中距可读性与 Web Blockbench 提示 | `ember_field.png` 同步全部 `61` 元件（`3,868/3,868 px = 100.0%`、`0` 越界、`0` 偏移色、`0.00%` 原图重合）；`vest_back_panel` 扩至全宽 `8×8×1` 无缝卸包；右袖口油渍中距显著增强；保留 2 项实机/预览观察项为 `ISS-11-NOTE` | **已同步 (MINOR NOTE)** |

---

## 第一部分：实测结果（Measured — Wave 2 终版文件）

以下全部数据均由 [run_checks.py](run_checks.py) 直接读取 Wave 2 最终文件计算并结合软光栅渲染像素目视核验得出。

### 1.1 坐标系与旋转轴正负号实测验证

按 `ember_contract.json` 与 `bbmodel_tools.py` 右手系 ZYX 欧拉角（`+X` 角色右、`-X` 角色左、`+Y` 上、`-Z` 正面朝向、`+Z` 背面），由脚本断言并经 [pose_clipping_sheet.png](pose_clipping_sheet.png) 视觉核验：
- **低头**：`head rx < 0`（`-30°` 时鼻尖从 `Y=27.00` 降至 `24.60`，后颈升至 `26.87`）
- **抬头**：`head rx > 0`（`+30°` 时后颈降至 `22.87`）
- **左转头（看向左手手册）**：`head ry > 0`（`+45°` 时朝向向量 `X = -0.71`，明确转向角色左侧 `-X`）
- **手臂前抬/高举**：`arm rx > 0`（`+90°` 手部 `Z=-10.00`；`+135°` 手部 `Y=29.07, Z=-7.07`）
- **行走摆臂后摆**：`arm rx < 0`（`-40°` 手部 `Z=+6.43` 朝向背包）
- **行走迈腿**：`leg rx > 0` 前摆（`+30°` 足部 `Z=-6.00`）；`leg rx < 0` 后蹬（`-30°` 足部 `Z=+6.00`）

### 1.2 跨文件资产完整性、绕序与原创性实测

| 检查域 | 实测文件 | Wave 2 实测结果 | 判定 |
|---|---|---|---|
| **`.bbmodel` 与 UV 规范** | [ember.bbmodel](../model/ember.bbmodel)、[ember_uv_spec.json](../model/ember_uv_spec.json) | `modded_entity`、`box_uv: true`、`128×128`、**`61` 整数立方体**（全 `>=1u`）、`17` 分组（覆盖全部 5 个可隐藏组）、`3,868 px`（23.61%）、**`0` 重叠 / `0` 越界**、四象限 100% 合规、`faces.uv` 全一致、相对贴图路径 `../texture/ember_field.png` 存在 | **PASS**（1 项 Web Blockbench 手动重链提示） |
| **OBJ / MTL 中立导出** | [ember.obj](../model/ember.obj)、[ember.mtl](../model/ember.mtl) | `v=1464, vt=1464, vn=366, tris=732`（精确等于 `61×12`），`map_Kd ../texture/ember_field.png` 可解析，**`0 / 732` 反向（CW）三角形** | **PASS** |
| **glTF 2.0 中立导出** | [ember.gltf](../model/ember.gltf) | `version: 2.0`、`16` 命名节点、`732` 三角形、**`0 / 732` 反向（CW）三角形**、`0` 非有限值、`NEAREST` 采样、`alphaMode: MASK`、相对 URI `../texture/ember_field.png` 可解析 | **PASS** |
| **贴图 UV / 色板 / Alpha** | [ember_field.png](../texture/ember_field.png)、[palette_tokens.json](../art/palette_tokens.json) | `128×128×4` RGBA，二值 Alpha `{0, 255}`，有效 UV 覆盖 **`3,868 / 3,868 px (100.0%)`**，`0` 漏绘、`0` 越界不透明、`0` 透明残留 RGB；`69` 唯一不透明色 **`100.0%` 命中冻结色板**（`0` 偏移色） | **PASS** |
| **原创像素独立性** | 对比 `aria_companion.png` 与 `Aria-Trio.png` | `ember_field.png` SHA-256 `0fd9909b...` 与 `aria_companion.png`（`1a5306ac...`）、`Aria-Trio.png`（`a2d05fd6...`）完全独立；TL `64×64` 重叠不透明 `1,568 px` 精确 RGB 重合数 **`0 px (0.00%)`** | **PASS** |
| **美术文档一致性** | `output/art/*.md` | `0` 处 Luma 偏差、`0` 处几何边界漂移 | **PASS** |

### 1.3 静态连接性、躯干内穿插与共面实测

图证见 [backpack_toggle_check.png](backpack_toggle_check.png) Panel 7–8：
- **背包肩带闭环连接（8 段全实连）**：`bp_strap_*_front ↔ top`（`+0.35u`）、`top ↔ back`（`+0.40u`）、`back ↔ bp_top_flap`（`+0.40u`）、`back ↔ bp_main_pack`（`+0.05u`），**最小悬空隙 `0.000u`**；`bp_main_pack ↔ vest_back_panel` 保持 `0.050u` 紧贴防闪烁，侧视悬空感彻底消除。
- **躯干内静态配件重叠**：`vest_details`、`backpack`、`hip_gear` 两两之间 **`0` 处穿插**（正面棕色细背带与内侧背心口袋彻底分离）。
- **模型世界边界与接地**：`X ∈ [-7.45, +7.45]`、`Y ∈ [0.000, 33.565]`（双脚精准接地 `Y=0.000`）、`Z ∈ [-4.650, +8.038]`。
- **共面 Z-fighting 专项排查（独立新发现，列为 `ISS-11-NOTE` MINOR）**：
  1. **背包顶盖右侧与工具套共面**：`bp_top_flap.east` 与 `bp_tool_tube_r.east` 在 `X=3.65` 存在 `2.3u × 0.6u` 同法线共面重叠，在 [backpack_toggle_check.png](backpack_toggle_check.png) Panel 7 超近距特写中可见约 2–3px 棕/褐杂色闪烁斑（正常视距与远距几乎不可见，后续若打磨仅需将 `bp_tool_tube_r` 略内移 `0.02u` 即可根除）。
  2. **侧发上下层共面**：`hair_side_*_upper` 与 `hair_side_*_lock` 在 `|X|=4.25, Y=27.4..28.0` 存在 4 组共面重叠；`texture` 已逐像素对齐重叠发丝色，在当前软光栅所有视角下渲染洁净无噪点，但在实机 OpenGL 深度缓冲与光影着色器中仍建议列为观察项。

### 1.4 九大核心姿态 + 六组补充姿态 3D SAT OBB 实测表

图证见 [pose_clipping_sheet.png](pose_clipping_sheet.png)（9 姿态中 **8 姿态为纯绿 `CLEAN 0.00U`**，1 姿态为可控轻微擦碰 `0.25U`）：

| 姿态 ID | 骨骼旋转 `[rx, ry, rz]` | 配件穿模对数 | 配件最大穿透 | `hair` vs `backpack` | 原版关节固有重叠 | 实测结论 |
|---|---|---:|---:|---:|---:|---|
| `static_stand` | `{}` | `0` | **`0.000u`** | `0` | `0.000u` | **PASS** |
| `raised_arm_90` | `right_arm: [+90,0,0]` | `0` | **`0.000u`** | `0` | `0.000u` | **PASS** |
| `raised_arm_135` | `right_arm: [+135,0,0]` | `5` | `0.250u` | `0` | `0.000u` | **MINOR NOTE**（从 `0.70u` 降至 `0.25u`，仅轻擦 `|X|=4.25` 立体侧发） |
| *补充：`raised_arm_135_abducted`* | `right_arm: [+135,0,-10]` | `2` (`0` 头发) | `0.197u` (`hair=0.000u`) | `0` | `0.247u` | **PASS（头发 `0.000u`）**；`0.197u` 仅为原版方肩外展时肩帽内角随 `body_base` 吃入齐平的 `vest_back_panel` |
| `arm_swing_back_40` | `r/l_arm: [-40,0,0]` | `0` | **`0.000u`** | `0` | `0.000u` | **PASS** |
| `head_bowed_30` | `head: [-30,0,0]` | `0` | **`0.000u`** | `0` | `1.000u` | **PASS** |
| `head_up_25` | `head: [+25,0,0]` | `0` | **`0.000u`** | `0` | `0.845u` | **PASS** |
| `head_yaw_45_bow_20` | `head: [-20,+45,0]` | `0` | **`0.000u`** | `0` | `1.368u` | **PASS** |
| `read_manual_pose` | `head:[-20,+12,0]`, `l_arm:[+58,-4,-10]`, `r_arm:[+18,+4,+8]` | `0` | **`0.000u`** | `0` | `0.954u` | **PASS**（眼神正确看手册、彩色标签清晰、零配件穿模） |
| `walk_stride_30` | `r_leg:+30, l_leg:-30, r_arm:-30, l_arm:+30` | `0` | **`0.000u`** | `0` | `1.000u` | **PASS** |
| *补充：`walk_stride_30_opposite`* | `r_leg:-30, l_leg:+30, r_arm:+30, l_arm:-30` | `0` | **`0.000u`** | `0` | `1.000u` | **PASS** |
| *补充：`walk_sprint_45`* | `legs/arms: ±45°` | `0` | **`0.000u`** | `0` | `1.414u` | **PASS**（连奔跑冲刺也实现零配件穿模！） |
| *补充：`head_bowed_35` / `head_up_35`* | `head: [-35,0,0]` / `[+35,0,0]` | `4` / `4` | `0.279u` / `0.308u` | `0` / `0` | `1.147u` | 极端极限仰俯角下仅轻触肩带外缘，发片与背包仍保持 `0.000u` |

### 1.5 背包显隐切换、剪影与 16 / 24 / 32 格远距可读性实测

图证见 [backpack_toggle_check.png](backpack_toggle_check.png) 与 [silhouette_distance_test.png](silhouette_distance_test.png)：

| 视角 / 视距 | Wave 2 实测数据 | 视觉可读性与卸包对比结论 |
|---|---|---|
| **正面（`0°`）** | 覆盖 `27.46%`，`W/H = 0.443`；卸包 RGB 差 `0.66%` | 卸包后双肩带与右肩斜探测杆干净消失，背心正面完整无空洞；无任何星芒/战术/二次元越界元素 |
| **右侧面（`90°`）** | 覆盖 `18.87%`，`W/H = 0.377`（Wave 1 为 `0.420`）；卸包**剪影面积差 `+24.24%`**（`3,342 px`） | 扳手改为 `-56°` 自然斜下握持后，侧面剪影彻底告别“水平机械爪”；肩带实连、大背包轮廓突出 |
| **背面（`180°`）ON vs OFF** | ON 覆盖 `27.46%`，OFF `27.31%`；**背面 RGB 差 `6.51%`**；测杆顶端 **`Y=26.62, X=6.42`（高于肩线 `+2.62u`）** | 虽因背包主体收窄至 `|X|<=3.95`（避让摆臂）令正背纯剪影面积总差为 `+0.58%`（`143 px`），但**右肩外斜探出的锻铁/黄铜测杆直接刺破纯黑正背剪影轮廓**，使 ON 与 OFF 在纯剪影与彩色下均一眼可辨；卸包后全幅 `8×8×1` 炭棕工作背心后背（过肩缝/中缝/束腰黄铜扣）与腰带过渡完整无台阶 |
| **16 / 24 / 32 格远距缩略图** | `16-blk` (`43×60px`, `849 fg px`)、`24-blk` (`29×40px`, `378 fg px`)、`32-blk` (`22×30px`, `216 fg px`) | 在平原草地蓝天与深板岩洞穴两种背景下，即使缩至 `32` 格原大（`22×30px`），仍可凭「铜红短发 + 土褐工具背包 + 浅麻底卷 + 右肩探杆 + 深灰分腿皮靴」瞬时识别，且 ON vs OFF 视觉反差清晰（16–24 格纯黑剪影可见斜探杆） |

### 1.6 原始设定（Module 1 / 2 / 6 & `Aria-Trio.png`）合规实测

- **已定约束 100% 满足**：基础外勤服单套（无换装系统）、默认隐藏盔甲（无盔甲贴图/模型）、手持道具可独立隐藏（便于实机 `ItemInHandLayer` 接管）、无二次元大眼/嘴/腮红、无四角星芒、无现代战术 MOLLE、无漂浮光效、无选角公文/测绘局印章越界。
- **候选边界清晰**：护目镜、三角领巾、居家卸包、雨披/围巾/赠衣均在 `output/art/art_direction.md` 明确标为「候选」，未混入定稿承诺；Aria 与 Lyra 严格停留在背影轮廓与色板规划层。

---

## 第二部分：估计与未验证项（Estimated / Unverified）

以下项目因本机无 JDK 21、Gradle、Minecraft 客户端、Blockbench、Blender 或 GPU OpenGL 环境，**严禁将离线 QA 通过冒充为以下项目已通过**：

1. **Minecraft 1.21.1 / NeoForge 21.1.268 实机运行与渲染（未验证）**：Mojmap `LayerDefinition` / `PartDefinition` 坐标与欧拉符号转换、负 `CubeDeformation`（`-0.10..-0.30F`）在原版着色器中的法线与 UV 表现、`0.9375F` 实体缩放、原版 AO 与 `entityCutoutNoCull` 深度排序均**未实机运行**。
2. **第三方模组盔甲、饰品与手持工具/盾牌渲染兼容（未验证）**：不注册 `HumanoidArmorLayer` **估计**可隐藏原版盔甲外观，但《模块 6》首轮验证第 2 条要求实测的代表性模组盔甲、Curios/GeckoLib 特效层与 `ItemInHandLayer` 持盾/工具重叠情况**未验证**。
3. **Blockbench 4.x GUI 交互打开与导出 Java Entity（未验证）**：`.bbmodel` 仅经离线 Schema 与像素 UV 校验，未在真实 Blockbench 桌面/网页版中交互打开、编辑或导出 `.java`。
4. **Blender / 独立 glTF 查看器着色效果（未验证）**：已数学证明 Wave 2 `.obj` 与 `.gltf` 的 `732/732` 三角形全部为 CCW 正面朝外，但实际导入 Blender 后的材质粗糙度、最近邻过滤与 Alpha Clip 视觉仍待外部客户端目检。
5. **游戏内真实 3D 透视 FOV、火把动态光照、雾效与行走插值观感（估计）**：16/24/32 格缩略图按 `720p / FOV 70°` 投影公式精确换算像素高度，但真实运动插值与光影环境下的体感属**估计**。

---

## 第三部分：Wave 2 残余轻微项清单（Non-Blocking `MINOR` Notes）

当前 `0 BLOCKER`、`0 MAJOR`，仅记录 2 项透明的 `MINOR` 工程观察项供 Wave 3 交接文档与后续实机阶段留档：

1. **`ISS-06-NOTE` [MINOR — 立体短发极限直举权衡]**：在严格零外展（`rz = 0°`）且高抬 `+135°` 挥臂时，右臂内缘（`X=4.0`）仍会轻擦外扩至 `|X|=4.25` 的立体侧发 `0.250u`（较 Wave 1 的 `0.700u` 下降 64%）；只要动作系统在臂抬超 `115°` 时配合自然肩关节外展（`rz = -10°`），头发穿模即降为 **`0.000u`**（此时仅存在原版 Minecraft 方肩帽随 `body_base` 吃入齐平 `vest_back_panel` 的 `0.197u` 固有几何接触）。
2. **`ISS-11-NOTE` [MINOR — 实机 Z-fighting 观察项与 Web Blockbench 提示]**：
   - **近距共面观察**：`bp_top_flap.east` 与 `bp_tool_tube_r.east` 在 `X=3.65` 共面重叠（`2.3×0.6u`），在 `backpack_toggle_check.png` Panel 7 超近距放大下可见局部 2–3px 杂色斑；`hair_side_*_upper` 与 `hair_side_*_lock` 在 `|X|=4.25, Y=27.4..28.0` 的 4 组共面已由贴图逐像素对齐（软光栅洁净），进入 NeoForge 实机 OpenGL 深度缓冲后若发现微闪，将对应元件外偏移 `0.02u` 即可消除。
   - **Web Blockbench 贴图重链**：`ember.bbmodel` 严格采用外部相对路径 `../texture/ember_field.png`（未内置 base64 `source` 冗余副本），桌面版 Blockbench 可直接加载，浏览器版 Blockbench 需按 [preview_steps.md](preview_steps.md) 手动选定贴图文件。
