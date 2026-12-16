# Ember 基础外勤服贴图说明与自检记录（`TEXTURE_NOTES.md`）

- **角色与阶段**: Ember（Aria E-Art **Wave 2** 修订版基础外勤服样件，已与 Wave 2 模型全面同步）
- **贴图产物**: [ember_field.png](ember_field.png)（`128×128` PNG RGBA 8-bit，最近邻像素风，`16 px/block` 等密度）
- **上游冻结基准**:
  - 几何与 UV 合同：[ember_contract.json](file:///home/wangziyi_google_com/E-Art/scratch/shared/ember_contract.json)（`1.0.0-frozen`）
  - Wave 2 精确 UV 坐标表：[ember_uv_spec.json](../model/ember_uv_spec.json)（`61` 立方体、`366` 面、`3,868` 有效像素）
  - 冻结色板令牌：[palette_tokens.json](../art/palette_tokens.json)（`schema 1.0.0`，Ember 17 组材质色阶 / 71 个唯一 RGB）
- **确定性绘制脚本**: [paint_ember_texture.py](file:///home/wangziyi_google_com/E-Art/scratch/texture/paint_ember_texture.py)

---

## 1. Wave 2 同步修订与自动化量化自检（实测）

针对 `review` Wave 1 审查报告（`ISS-11`）及 `model` Wave 2 几何定稿（新增 2 块后背肩带连接件、调整 12 块立方体尺寸），本轮完成了全量 UV 重绘、躯干上下接缝对齐、右/左袖口油渍中距可读性强化及侧发接缝颜色对齐。通过 `python3 /home/wangziyi_google_com/E-Art/scratch/texture/paint_ember_texture.py` 与 [ember_uv_overlay_check.png](ember_uv_overlay_check.png) 实测验证（完整机器记录见 [texture_audit_report.json](file:///home/wangziyi_google_com/E-Art/scratch/texture/texture_audit_report.json)）：

| 检查项 | 实测结果（Wave 2） | 判定 |
|---|---|---|
| 分辨率与色彩通道 | `128 × 128`，8-bit RGBA，PNG 读写无损往返一致 | PASS |
| 有效 UV 面覆盖率 | `3,868 / 3,868 px`（`100.0%`，覆盖全部 `61` 元件 / `366` 面） | PASS |
| 漏绘像素（Uncovered Face Pixels） | `0 px` | PASS |
| 越界不透明杂像素（Stray Opaque Pixels） | `0 px`（有效 UV 矩形外全部为 `(0, 0, 0, 0)`） | PASS |
| 透明区残留 RGB | `0 px` | PASS |
| 二值 Cutout Alpha 约束 | 仅含 `{0, 255}`，无半透明柔边 | PASS |
| 冻结色板严格匹配率 | 使用 `69` 种唯一不透明色，**`100.0%` 命中 `palette_tokens.json`**（`0` 偏移色） | PASS |
| 模型联调只读复核 | `output/model/verify_model.py` 读取 `../texture/ember_field.png` 返回 `PASS (0 errors)` | PASS |
| 视觉 3D 复核 | 已用 `bbmodel_tools.render_bbmodel_view` 渲染六视角 + 六组局部特写并人工目检 | PASS |

### Wave 2 新增与改尺寸元件清单（已 100% 同步）

- **新增 2 块（Q3 BL）**：`bp_strap_right_back`（`1×3×1` @ `[24, 87]`）、`bp_strap_left_back`（`1×3×1` @ `[30, 87]`）——鞍棕皮革连接带 + 包顶衔接处 1px 暗黄铜固定铆钉，消除肩带断层。
- **改尺寸 12 块**：
  - Q2 TR：`hair_bangs_upper`（`8×2×1`）、`vest_back_panel`（扩宽至全幅 `8×8×1`，`X=±3.95, Y=14.05..21.95`）、`vest_front_right` / `vest_front_left`（`3×8×1`，`Y=14..22`）。
  - Q3 BL：`bp_main_pack`（`6×8×4`）、`bp_top_flap`（`7×2×4`，翻盖皮带精确对齐 `lx=1` 与 `lx=5`）、`bp_front_pocket`（`5×4×1`）、`bp_bedroll`（`8×2×2`）、`bp_strap_right_top` / `bp_strap_left_top`（`1×1×6`）、`bp_rod_upper`（加长至 `1×6×1` 锻铁刻度测杆 + 顶缘亮黄铜帽/铜环）。
  - Q4 BR：`wrench_handle`（`1×1×5`）。

---

## 2. 遮挡与隐蔽面复核（Occlusion Audit）

确保任何可隐藏分组（`backpack`、`hair`、`hip_gear`、`prop_wrench`、`prop_field_manual`）关闭或肢体大角度摆动时，均不出现空洞、纯色未绘块或穿帮：

| 隐蔽 / 遮挡区域 | 对应元件与面 | 实际绘制策略 | 复核结论 |
|---|---|---|---|
| **卸包后的背心完整后背** | `body_base.south` + `vest_back_panel`（全幅 `8×8×1`） | `vest_back_panel` 扩宽至全躯干宽度（`X=±3.95`），绘制完整炭棕重帆布后背：顶部磨白肩线、横向过肩拼接线（yoke seam）、脊柱竖向双针缝线、后腰调节袢 + 克制 1px 黄铜日字扣与下摆压边；`body_base.south` 的 `ly=0..1`（`Y=22..24`）无缝承接背心上过肩与颈后 1px 橄榄色衬衫领口，`ly=10`（`Y=13..14`）连续环绕皮革腰带，`ly=11`（`Y=12..13`）自然过渡为深炭灰裤腰。 | 已通过 `BACK NO-PACK` 与 `CLOSEUP: VEST BACK` 目视实测 |
| **3D 发片下方的头皮、耳侧与后颈** | `head_base.up/east/west/south/down` | `head_base.up` 全铺铜红发丝底色；`east/west` 在侧发与鬓角覆盖区实铺铜红发基色/阴影（前颊与耳缘自然过渡暖肤色）；`south` 全铺分层铜红短发，仅底部中心 `Y=24.0..24.4` 露出克制暗部后颈肤色（`#A66E50`），发片缝隙零秃皮露洞。 | 已通过正/双侧/背/低头 3/4 实测 |
| **腋下、体侧与双臂内侧** | `body_base.east/west`、`*_arm_base.west/east` | 躯干侧面绘制橄榄色衬衫袖窿折皱（`#4E5235`）+ 炭棕背心侧摆与侧铆钉 + 连续腰带（`ly=10`）与裤腰（`ly=11`）；双臂内侧完整绘制袖窿阴影、卷袖下暗部与裸前臂内侧阴影，抬臂翻手册零断层。 | 已通过 `READ MANUAL 3/4` 实测 |
| **大腿内侧、裆部与靴口内壁** | `*_leg_base.west/east/up`、`*_boot_cuff_ring.up/down` | 双腿内侧绘制深冷灰内缝阴影（`#1E2024` / `#292C30`），过渡至靴筒暗部（`#422717`）；靴口顶面 `up` 绘有翻折皮边（`#856345`）与内圈暗影（`#422717`）。 | 已通过正/侧/背与特写实测 |
| **靴底与背包贴背内侧** | `*_leg_base.down`、`*_boot_toe.down`、`bp_main_pack.north` | 靴底绘制深黑棕防滑粗底纹（`#241710` / `#422717`）；背包贴背内侧 `bp_main_pack.north` 绘制完整绗缝深帆布衬垫（`#523C27` / `#785A3B`）。 | 100% 实绘，无空面 |

---

## 3. 接缝与边缘连续性核查（Seam & Edge Continuity）

| 接缝区域 | 对齐检查点 | 实现与实测情况 |
|---|---|---|
| **头部四面与五官比例** | `head_base` (`east \| north \| west \| south`) | 正面 `north [8..16, 8..16]` 采用经典增强原版 `2×2` 琥珀眼（外侧暖羊皮纸眼白 `#EDE4D3` + 上内深浓缩瞳孔 `#3B2114` + 下内暖琥珀虹膜 `#D48924` + 上方 1px 铜棕眉 `#7A3319`，无腮红、无卡通大嘴）；前额与鬓角在四面平滑衔接。 |
| **侧发共面重叠区防闪烁对齐** | `hair_side_*_upper.east/west` (`ly=3`) ↔ `hair_side_*_lock.east/west` (`ly=0`) | Wave 2 模型将 `hair_side_*_upper` 与 `hair_side_*_lock` 外侧面均收紧至 `|X|=4.25` 并在 `Y=27.4..28.0, Z=-2.5..2.5` 存在共面重叠；贴图层面已将两块外侧面重叠区的逐像素发丝颜色完全对齐（`HRMRR` / `RRMRH`），经 `RIGHT SIDE (90)` 与 `LEFT SIDE (-90)` 实测已消除软光栅 Z-fighting 噪点。 |
| **躯干上下接缝与腰带对齐（Wave 2 重点）** | `body_base` (`ly=0..1, 10..11`) ↔ `vest_*` (`Y=14..22`) ↔ `hip_gear` (`Y=13.1..14.6`) | `body_base` 顶部 `ly=0..1`（`Y=22..24`）无缝承接 `vest_front_*` 与 `vest_back_panel` 的炭棕肩过肩与前襟橄榄衬衫；`ly=10`（`Y=13..14`）360° 连续绘制鞍棕皮革腰带精准对齐上移后的 `hip_belt_buckle` 与双侧腰包；`ly=11`（`Y=12..13`）绘为深炭灰工装裤腰，顺畅衔接双腿顶部。 |
| **背包翻盖皮带与扣带对齐** | `bp_top_flap.up/south` (`7px` 宽) ↔ `bp_flap_strap_r/l` (`X=±1.7`) | 精确换算 Wave 2 `7×2×4` 顶盖坐标：`X=±1.7` 精准落在顶面与背面 `lx=1` 和 `lx=5` 列，鞍棕皮带连续跨过包顶接至立体扣带与黄铜方扣，零错位。 |
| **卷袖口、靴口与邻近 UV 防渗色** | 全图集 `128×128` | 所有绘制严格限定在 `ember_uv_spec.json` 声明的 `366` 个矩形边界内，空白区保持纯透明 `(0, 0, 0, 0)`，配合 `NEAREST` 采样零越界渗色。 |

---

## 4. 生活化与工坊磨损细节清单（Workshop Wear Inventory）

1. **卷起袖口的机油与锈油渍（`ISS-11` Wave 2 强化）**：
   - 右袖口（主力持扳手侧 `right_sleeve_cuff_ring`）：在前缘、外侧及后缘翻折布面强化了成片深机油（`#2E2924`）+ 工坊油灰（`#544839`）+ 氧化锈油斑（`#6E452B`）聚簇，在 10–16 格中距视角下依旧清晰可辨，同时保持下前臂暖肤色清爽自然。
   - 左袖口（`left_sleeve_cuff_ring`）：非对称次级油灰与锈油蹭痕，避免左右机械镜像。
2. **不对称补丁工装裤**：
   - 右膝至右小腿外侧（`right_leg_base.north/east`）：磨旧粗帆布膝盖补丁（`#5C564D` / `#756E63`）配清晰粗实缝线（`#948875`）；左裤外侧小腿与左后袋（`left_leg_base.west/south`）配实用小加固补丁与磨旧后袋。
3. **厚重工装皮靴与磕碰痕迹**：
   - 翻折棕皮靴口（`#856345`）配外踝 1px 小黄铜扣；加固鞋头（`*_boot_toe`）绘制实用擦亮磨白（`#7D5236`）与厚重防滑黑棕鞋底（`#241710`）。
4. **偏大实用工具背包、连体肩带与加长测杆**：
   - 主帆布包（`#9C7A54`）与外袋底角绘制野外浮尘磨痕（`#C4AF92`）与鞍棕皮革护角（`#633C24`）；全闭环鞍棕皮革肩带（前带+肩桥+后连接带+黄铜铆钉）实连包体；底部横绑未漂白粗麻卷（`#ADA38B`）绘有两端卷芯螺旋纹与双道深棕麻绳绑带（`#574331`）；右侧加长斜探 `1×6×1` 测杆（`bp_rod_upper`）采用亮黄铜顶帽/铜环 + 锻铁刻度杆身，从背面与正面轮廓均一眼可辨。
5. **带彩色分类标签的外勤手册**：
   - `manual_body`：红胡桃磨旧皮面（`#6E3D2C`）、深棕折痕书脊（`#361B12`）、卷角磨白（`#8F553E`）、封面素面纸签（无星芒/徽章）；暖米叠纸切口（`#E6DAC0` / `#BFB295`）+ 微量墨线注记（`#4A4036`）。
   - 3 枚实体突出分类标签：赤陶红（`#C94A38`）、青松绿（`#4B9182`）、赭黄（`#DDA83B`），配顶切口第 4 枚灰蓝分类标记（`#4D749E`），在 Wave 2 零穿模 `read_manual` 视角中清晰可读。
6. **锻铁工程师扳手与实用腰包**：
   - `prop_wrench`：哑光锻铁手柄（`#6C747E`，Wave 2 缩短至 `1×1×5` 并自然斜下握持）+ 凹槽暗影 + 倒角高光（`#9CA5B0`）+ 颈部黄铜调节涡轮（`#C2953C` / `#E6C267`）。
   - `hip_gear`：上移至腰线 `Y=13.1..14.6` 的素面矩形黄铜腰带扣、右前紧凑皮质零件袋与左前细长卡尺皮套（无战术 MOLLE 织带与腿挂）。

---

## 5. 合规、原创性与验证边界声明

- **仅基础外勤服**：本贴图严格覆盖 Ember 基础外勤服，**不包含**换装变体、护目镜、领巾或雨披。
- **默认隐藏盔甲**：遵循《模块 6》§6.2 已定规则，**不制作**任何盔甲贴图。
- **100% 原创像素**：全部 3,868 个有效像素均由 [paint_ember_texture.py](file:///home/wangziyi_google_com/E-Art/scratch/texture/paint_ember_texture.py) 依据 Wave 2 `ember_uv_spec.json` 与 `palette_tokens.json` 逐像素确定性原创绘制，**未从** `aria_companion.png`、`Aria-Trio.png`、原版 Steve/Alex 或任何第三方皮肤复制像素。
- **风格红线核查**：零二次元大眼/腮红/夸张开口笑、零四角星抽卡徽记、零现代战术迷彩或 MOLLE 织带、零漂浮发光魔法纹。
- **实测范围与局限**：当前已完成离线 PNG 完整性、UV 零漏绘/零越界/二值 Alpha/100% 冻结色板脚本审计，以及基于 `bbmodel_tools.py` 软光栅器的 3D 多视角与特写目视检验；**尚未**在 Blockbench GUI 或 Minecraft 1.21.1 / NeoForge 21.1.268 实机光照与 Shader 环境中运行测试。

---

## 6. 本组交付清单

| 路径 | 规格与用途 |
|---|---|
| [ember_field.png](ember_field.png) | Wave 2 最终 128×128 RGBA 8-bit 像素贴图（被 `../model/ember.bbmodel`、`.mtl`、`.gltf` 相对引用） |
| [ember_field_4x_preview.png](ember_field_4x_preview.png) | 512×512 4x 最近邻放大预览（深色棋盘格底衬） |
| [ember_uv_overlay_check.png](ember_uv_overlay_check.png) | 1024×1024 Wave 2 四象限 UV 线框叠加与自动化指标自检图 |
| [ember_palette_sheet.png](ember_palette_sheet.png) | 直接从 `ember_field.png` 实际像素提取的色板频次与令牌合规对照卡 |
| [TEXTURE_NOTES.md](TEXTURE_NOTES.md) | 本说明与自检文档 |
| [paint_ember_texture.py](file:///home/wangziyi_google_com/E-Art/scratch/texture/paint_ember_texture.py) | 确定性贴图生成、自动化审计与 3D 自检渲染脚本（位于 `scratch/texture/`） |
| [ember_textured_check.png](file:///home/wangziyi_google_com/E-Art/scratch/texture/ember_textured_check.png) | Wave 2 六视角（正/右/左/背/卸包背/翻手册 3/4）+ 六组细节特写 3D 贴图自检图（位于 `scratch/texture/`） |
