# Aria E-Art · Ember 可携带预览包（`ember_portable/`）

本目录为自包含、全相对路径的 **Ember** 单角色美术样件包，可将整个 `ember_portable/` 文件夹复制到任意机器独立打开与复核，不依赖仓库路径、Python 后端、游戏原版资产或第三方 Mod。

## 目录结构

```text
ember_portable/
├── README.md                          # 本说明（简体中文）
├── preview.html                       # 零依赖离线网页预览（直接双击浏览器打开即可看全部视图）
├── verify_portable.py                 # 独立相对路径、绕序、UV、贴图与三关键姿势穿模校验脚本
├── models/
│   ├── ember.bbmodel                  # Blockbench 4.10 modded_entity 可编辑源模型（相对路径 ../textures/ember_field.png）
│   ├── ember.obj                      # Wavefront OBJ 中立网格（732 CCW 三角形，mtllib ember.mtl）
│   ├── ember.mtl                      # 材质定义（map_Kd ../textures/ember_field.png）
│   └── ember.gltf                     # glTF 2.0 中立网格（16 命名节点，NEAREST 采样，相对 URI ../textures/ember_field.png）
├── textures/
│   └── ember_field.png                # 128×128 RGBA 原创像素贴图（SHA-256: 0fd9909b4d5d4622...）
├── poses/
│   ├── ember_key_poses.json           # 待机 / 看人 / 翻手册 三关键姿势结构化参数
│   └── KEY_POSES.md                   # 三动作关键姿势设计、触发与中断边界说明
└── renders/
    ├── ember_turnaround_sheet.png     # 正 / 右侧 / 背面 / 左侧 + 前后 3/4 六联三视图
    ├── view_front.png                 # 正面单图（0°）
    ├── view_side_right.png            # 右侧面单图（90°）
    ├── view_side_left.png             # 左侧面单图（-90°）
    ├── view_back.png                  # 背面单图（180°）
    ├── ember_backpack_toggle.png      # 可隐藏背包 ON vs OFF 正/背/侧对比图
    ├── ember_distant_thumbnails.png   # 16 / 24 / 32 格远距游戏视距缩略图（含 1:1 原大）
    └── ember_key_poses_sheet.png      # 待机 / 看人 / 翻手册 三关键姿势渲染对照图
```

## 快速打开与复验方式

1. **直接浏览渲染图与汇总**：用浏览器打开 `preview.html`（或直接看 `renders/*.png`）。
2. **在 Blockbench 4.x 中打开编辑**：
   - 桌面版 Blockbench：直接打开 `models/ember.bbmodel`，相对路径 `../textures/ember_field.png` 会自动解析；若在网页版 Blockbench（web.blockbench.net）打开，按提示手动选定 `textures/ember_field.png` 即可。
   - 在 Outliner 中勾选/隐藏 `backpack`、`hair`、`hip_gear`、`prop_wrench`、`prop_field_manual` 即可验证独立显隐。
3. **在 Blender / 通用 3D 查看器中打开**：
   - 导入 `models/ember.gltf`（推荐，已设 `NEAREST` 采样与 `MASK` 镂空）或 `models/ember.obj`（自动读 `ember.mtl`），确认贴图过滤为 Closest / Nearest。
4. **离线运行自校验脚本**（需要 Python 3 + NumPy）：
   ```bash
   python3 verify_portable.py
   ```

## 诚实限制声明（重要）

- 本包中所有 `renders/*.png` 均由离线 CPU 确定性软件光栅器直接解析本目录 `models/ember.bbmodel` 与 `textures/ember_field.png` 生成，**不是** Minecraft 1.21.1 / NeoForge 客户端实机截图。
- `.bbmodel` / `.obj` / `.gltf` JSON 校验通过**不等同于**已在 NeoForge 21.1.268 中完成 Java `LayerDefinition` 编译与实机运行验证（本机无 JDK 21、Gradle、Blockbench、Blender 或 Minecraft 客户端）。
- 本轮交付严格聚焦基础外勤服（默认隐藏盔甲、无换装系统）与 3 个单人关键姿势设计；不包含双人互动、语音/TTS、定制 GUI、正式游戏代码接线或第三方模组资产。
