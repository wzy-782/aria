# Aria E-Art · Ember 样件离线复现与多工具预览步骤（`preview_steps.md`）

本文档提供 Wave 2 定稿样件（`61` 立方体、`732` 三角形、`128×128` 原创贴图）的离线一键复验命令，以及在具备 GUI 的本地工作站上使用 **Blockbench 4.x**、**Blender 3.x / 4.x** 与 **glTF 2.0 查看器**打开并目检的操作清单。

> **环境边界说明**：当前开发工作区（Linux）仅安装 `python3` 与 `numpy`，未安装 Blockbench、Blender、JDK 21 或 Minecraft 1.21.1 / NeoForge 21.1.268 客户端。第 1 节命令已在本机实测通过（退出码 `0`）；第 2–4 节外部 GUI 导入步骤需在用户本机执行，离线通过不代表已完成 NeoForge 实机运行。

---

## 1. 离线一键验证与诊断图生成（已实测 PASS，退出码 `0`）

### 1.1 运行独立综合 QA 套件（推荐入口）

```bash
python3 /home/wangziyi_google_com/E-Art/output/checks/run_checks.py
```

**执行内容与产出**：
- 校验 `ember.bbmodel` 结构、整数尺寸、`box_uv` 零重叠与四象限分配（`61` 立方体、`17` 分组、`3,868 px`）；
- 校验 `ember.obj` / `ember.mtl` / `ember.gltf` 三角面数一致性（`732` 面）、**全部 `732/732` 三角形 CCW 正面绕序与外法线一致性**、相对贴图路径解析；
- 校验 `ember_field.png` `128×128` 尺寸、二值 Alpha `{0, 255}`、`100.0%` UV 覆盖（`3,868/3,868 px`）、`0` 越界杂像素、`100.0%` 冻结色板匹配及与 `aria_companion.png` 逐像素 `0.00%` 重合独立性；
- 运行 9 组核心姿态 + 6 组补充姿态（含冲刺 `±45°` 与外展高举 `+135°`）的精确 3D SAT OBB 穿模检测，以及 8 段背包肩带闭环连接性与共面 Z-fighting 排查；
- 自动生成 4 个产物于 `/home/wangziyi_google_com/E-Art/output/checks/`：
  1. [check_results.json](check_results.json) — 全部量化实测数据与状态摘要
  2. [pose_clipping_sheet.png](pose_clipping_sheet.png) — 9 姿态穿模复验图
  3. [backpack_toggle_check.png](backpack_toggle_check.png) — 正/背/侧三向卸包对比 + 肩带实连与胸前分道特写图
  4. [silhouette_distance_test.png](silhouette_distance_test.png) — 纯黑剪影 + 16/24/32 格远距可读性缩略图
- **退出码说明**：`0` = `PASS`（`0 BLOCKER` 且 `0 MAJOR`）；`1` = 存在待修复的 `BLOCKER` 或 `MAJOR` 项。

### 1.2 运行模型专项校验脚本

```bash
python3 /home/wangziyi_google_com/E-Art/output/model/verify_model.py
```

校验 `output/model/` 下所有模型/导出文件结构、CCW 绕序与多姿态 OBB 通畅性（实测 `PASS (0 errors)`）。

---

## 2. 在 Blockbench 4.x 中打开与交互检查（外部工作站）

### 2.1 目录结构要求（保持相对路径）

请保持以下相对目录结构（或直接使用 Wave 3 产出的便携目录 `output/ember_portable/`）：

```text
<任意根目录>/
├── model/
│   ├── ember.bbmodel
│   ├── ember.obj
│   ├── ember.mtl
│   └── ember.gltf
└── texture/
    └── ember_field.png
```

### 2.2 打开步骤

1. **桌面版 Blockbench 4.10+（推荐）**：
   - 菜单选择 **File → Open Model**，打开 `model/ember.bbmodel`。
   - 桌面版会自动解析 `relative_path: "../texture/ember_field.png"` 并加载 `128×128` 贴图。
2. **网页版 Blockbench（`web.blockbench.net`）**：
   - 因浏览器沙盒无法读取本地父目录相对路径且 `.bbmodel` 未嵌入 base64 副本，若打开后显示缺图棋盘格，请在右侧 **Textures** 面板右键 `ember_field.png` → **Change File / Import Texture**，手动选择 `texture/ember_field.png`。
3. **核对项目属性**（**File → Project**）：
   - `Format`: `Modded Entity`
   - `Box UV`: 已勾选（`true`）
   - `Texture Width / Height`: `128 × 128`

### 2.3 Blockbench 交互检查清单

- **显隐切换测试**：在右侧 **Outliner** 面板逐一点击眼睛图标隐藏/显示：
  - `backpack`：确认胸前细肩带、后背连接带、大背包与斜探测杆同步消失，**背面全幅 `8×8×1` 炭棕背心（过肩缝/中缝/束腰黄铜扣）与腰带无缝衔接无空洞**，正面背心完整；
  - `hair`：确认下方 `head_base` 头皮/耳侧已铺底发色，无裸露秃皮；
  - `hip_gear`、`prop_wrench`、`prop_field_manual`：确认独立隐藏干净，便于实机手持其他工具/盾牌。
- **姿态旋转测试**（切换至 **Animate** 标签预览，勿覆盖保存基础站姿）：
  - `head`: `X = -30°`（低头）、`X = +25°`（抬头）、`X = -20°, Y = +45°`（左转低头）
  - `right_arm`: `X = +90°`（前抬）、`X = +135°, Z = -10°`（外展高举）、`X = -40°`（行走后摆）
  - `right_leg / left_leg`: `X = ±30°`（行走迈步）与 `±45°`（冲刺）
  - `read_manual`（Wave 2 零穿模预设）: `head [-20, +12, 0]`, `left_arm [+58, -4, -10]`, `right_arm [+18, +4, +8]`
- **导出 Java 实体参考**：如需进入 NeoForge 1.21.1 实机测试，使用 **File → Export → Export Java Entity**（选择 **Mojmap 1.17+ / 1.21**），并在实机客户端核对旋转轴正负号、负 `CubeDeformation` 与轻微共面观察项。

---

## 3. 在 Blender 3.x / 4.x 中预览中立格式（`.gltf` / `.obj`）

### 3.1 导入 glTF 2.0（首选）

1. 打开 Blender → **File → Import → glTF 2.0 (.glb/.gltf)** → 选择 `model/ember.gltf`。
2. `ember.gltf` 已内置 `magFilter: 9728 / minFilter: 9728`（最近邻像素采样）、`alphaMode: MASK` 与 16 个命名网格节点（挂在 `ember_root` 下），可直接在大纲视图隐藏 `backpack`、`prop_wrench`、`prop_field_manual` 等部件。
3. 切换至 **Material Preview** 或 **Rendered** 视图预览。

### 3.2 导入 Wavefront OBJ（对照检验 CCW 绕序与材质）

1. **File → Import → Wavefront (.obj)** → 选择 `model/ember.obj`（同目录 `ember.mtl` 自动解析 `map_Kd ../texture/ember_field.png`）。
2. 在 **Shader Editor** 中将 Image Texture 插值改为 **`Closest`**（保持 16 px/block 像素锐度），Alpha 连接至 Principled BSDF Alpha，Blend Mode 设为 **`Alpha Clip`**。
3. **关键绕序验证**：勾选 Viewport Shading 的 **`Backface Culling`** 并开启 **Overlays → Face Orientation**：
   - Wave 2 定稿中全部 `732` 个三角形已修正为 CCW 正面朝外，**全部外表面应统一呈蓝色**（零红色反面透空）。

---

## 4. 在独立 glTF 2.0 查看器中快速浏览

- **Khronos glTF Sample Viewer**：将保持相对结构的父目录（含 `model/ember.gltf` 与 `texture/ember_field.png`）一起拖入浏览器窗口；
- **VS Code 插件 `glTF Tools`**：右键 `output/model/ember.gltf` → *glTF: Preview 3D Model*，自动解析 `../texture/ember_field.png`。

---

## 5. 人工目检 10 点清单

| 序号 | 检查项 | 预期通过标准（Wave 2 基准） |
|---|---|---|
| 1 | 正面五官与风格红线 | 克制 2×2 琥珀像素眼、暖米眼白、无嘴无腮红、无四角星、无战术 MOLLE |
| 2 | 背面主轮廓 | 铜红短发 + 土褐工具背包 + 底部粗麻卷 + 右肩外斜探锻铁黄铜测杆（`Y=26.62`）在 16–32 格均清晰可辨 |
| 3 | 卸包完整性 | 隐藏 `backpack` 后正/背面全幅 `8×8×1` 炭棕背心与腰带无缝衔接，无空洞、无断层 |
| 4 | 背包物理连接 | 侧视下前带 → 肩桥 → 后连接带 → 背包形成闭环实连（`0.000u` 悬空） |
| 5 | 胸前层次 | 棕色细背带与内侧背心口袋分道清晰，零穿插、零顶穿 |
| 6 | 行走与冲刺 | `±30°` 行走、`±45°` 冲刺与 `-40°` 后摆臂均不穿入背包侧袋、腰包或底部卷布 |
| 7 | 低头 / 抬头 / 转头 | `-30°` / `+25°` / `yaw +45° + bow -20°` 均不穿入肩带、领口与背包本体 |
| 8 | 道具握持与标签 | 静态扳手自然斜下（`-56°`）、手册贴掌；翻手册姿态眼神朝向左掌，红/青/黄/蓝标签清晰 |
| 9 | 磨损与材质 | 右/左卷袖口油渍在 10–16 格中距清晰可读，裤腿不对称补丁针脚、鞋头磨痕与背包浮尘自然 |
| 10 | 绕序与实机观察项 | Backface Culling 下零透空反面；近距留意 `bp_top_flap.east` 与 `bp_tool_tube_r.east`（`X=3.65`）及侧发共面在 OpenGL 深度缓冲下的表现 |
