# B 组：机器运行条件与配方证据补全前后对照（`evidence-diff.md`）

- **基线提交**：`23b7233785b08634a4c9d08700b73827f14efa40`（`origin/main`）
- **本地工作分支**：`b-compatibility/machine-evidence`
- **真机基准环境**：Minecraft `1.21.1` / NeoForge `21.1.268` / Eclipse Temurin JDK `21.0.13.1+2-LTS` / `22` 个已加载模组 / `2,749` 注册物品 / `708` 注册 Tag / `4,947` 配方
- **机械可读快照**：
  - [frozen-samples.json](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/frozen-samples.json)
  - [sample-evidence.json](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/sample-evidence.json)
  - [coverage-diff-4947.json](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/coverage-diff-4947.json)
  - [gametest-run/per_recipe_after.json](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/gametest-run/per_recipe_after.json)
  - [gametest-run/gametest_metrics.json](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/gametest-run/gametest_metrics.json)

> **证据分层准则**：本表严格区分 **已证实**（配方 `Recipe.CODEC` / 数据包 JSON / 注册表 / 模组当前版本 JAR 字节码常量或实测运行时已加载配置）、**按默认配置推断**（未加载目标模组或使用未修改配置时按原模组默认定义推导，**绝不断言玩家机器实际升级或修改后的数值**）与 **还需检查**（现场世界状态保持 `UNKNOWN`，并提供面向玩家的下一步核对操作）。所有线上传输字段均严格限制在 `OpenAiCompatibleCloudProvider` 的 `<= 6` 条 × `<= 80` 字符上限内，零关键信息被截断。

---

## 1. 冻结样本 A：`create:mixing/brass_ingot`（Create `6.0.10`，`LicenseRef-Create-Mod-License`）

- **原始数据包定义**：`mod/.gametest_mods/create-1.21.1-6.0.10.jar` 内 `data/create/recipe/mixing/brass_ingot.json`
  - `type`: `"create:mixing"`，`heat_requirement`: `"heated"`
  - `ingredients`: `[{"tag": "c:ingots/copper"}, {"tag": "c:ingots/zinc"}]`
  - `results`: `[{"count": 2, "id": "create:brass_ingot"}]`（无固定 `processing_time`）

### 1.1 前后逐字段对照表（实测 22 模组 `runGameTestServer` 输出）

| 字段 | 修改前（`23b7233`） | 修改后（`b-compatibility/machine-evidence`） | 变化说明 |
|---|---|---|---|
| `supportLevel` | `PARTIAL` | `PARTIAL` | 保持 `PARTIAL`（不虚报为 `SUPPORTED`） |
| `unsupportedReasons` | `["machine_specific:create:mixing", "heat_required", "kinetic_energy"]` | 相同 | 保留精确原因分类 |
| `extractionMethod` / `machineCategory` | `CODEC_JSON` / `create:mixing` | 相同 | 沿用真实 `Recipe.CODEC` + 配方类别 |
| `processingTimeTicks` | 省略（`null`） | 省略（`null`） | **已证实**不臆造固定刻数；搅拌耗时随动力转速变化 |
| `heatRequirement` | `HEATED` | `HEATED` | 对应 `HeatCondition.HEATED` |
| `perTickConsumption` | `false` | `false` | 按配方消耗物料，非每 tick 消耗 |
| `inputs` | `#c:ingots/copper` x1, `#c:ingots/zinc` x1 (`TAG`, `CONSUMABLE`) | 相同 | 与原 JSON 及 `P1-001` 重叠分配兼容 |
| `outputs` | `create:brass_ingot` x2 (`ITEM`, `GUARANTEED`, `chance=1.0`) | 相同 | 准确保留 2 个锭产物数量 |
| `knownRequirements` | `["heat:HEATED"]` *(1 条)* | `["heat:HEATED", "runtime_cfg:min_rpm>=30,stress=4su/rpm(min_120su)", "rule:heated=kindled_burner_1_below_basin", "rule:mixer_2_above_basin(1_air_gap)", "recipe:duration_varies_with_rpm"]` *(5 条；无 Create 服务端配置时为 `default_cfg:...`；配置改大时为 `runtime_cfg_override:...`)* | 把默认/实测配置转速与应力、工作盆净空与热源相邻关系、以及动态耗时说明带入模型可见上下文 |
| `unknownRequirements` | `["kinetic_rpm_su_not_verified", "basin_placement_and_mixer_or_press_unverified", "blaze_burner_fuel_and_placement_unverified", "player_machine_ownership_unknown"]` *(4 条)* | `["kinetic_rpm_su_not_verified", "blaze_burner_fuel_and_placement_unverified", "next_check:verify_speed>=30rpm_and_su>=120", "next_check:mixer_2_above_basin(1gap),kindled_1_below", "next_check:basin_slot_tank_space_no_fluid_conflict", "player_machine_ownership_unknown"]` *(6 条，<=80 字符)* | 用明确的坐标规则和槽位冲突检查替换旧模糊占位符，指导玩家依次定位不工作原因 |

### 1.2 三层证据归类与源码/字节码依据

| 证据类别 | 具体结论 | 源码与字节码依据（`create-1.21.1-6.0.10.jar`） | 可复现校验命令 |
|---|---|---|---|
| **已证实**（配方 / 机器规则 / 服务端实测配置） | ① 消耗 `1` 个 `#c:ingots/copper` + `1` 个 `#c:ingots/zinc`，必出 `2` 个 `create:brass_ingot`。<br>② `heat_requirement="heated"`，要求 `HeatCondition.HEATED`（即点燃态 `KINDLED`/`SEETHING`，常规营火/被动热源不够，且无需超级燃烧焰饼）。<br>③ 动力搅拌器（`MechanicalMixerBlock`）最低速度等级为 `SpeedLevel.MEDIUM`（不同于压块机/砂轮/水车继承 `SpeedLevel.NONE` 只需 >0 RPM）；无固定 `processing_time`，实际耗时按 `Mth.log2((int)(512/rpm))` 缩放。<br>④ 摆放约束：`MechanicalMixerBlockEntity` 通过 `BasinOperatingBlockEntity.getBasin()` 检测 `worldPosition.below(2)` 的 `BasinBlockEntity`（搅拌器必须在工作盆上方 **2 格**、中间留 **1 格空隙**；`MechanicalMixerBlock.canSurvive()` 禁止 `below(1)` 为工作盆）；`BasinBlockEntity.getHeatLevelOf()` 检测工作盆正下方 `worldPosition.below(1)` 方块。<br>⑤ 22 模组 `GameTestServer` 运行时实测读取 `AllConfigs.server()`：`mediumSpeed = 30.0f`、`CStress.getImpact(MECHANICAL_MIXER) = 4.0 SU/RPM`（最低 `120 SU`），标记为 `runtime_cfg:`。 | - `data/create/recipe/mixing/brass_ingot.json`<br>- `MechanicalMixerBlock.getMinimumRequiredSpeedLevel() -> SpeedLevel.MEDIUM`<br>- `MechanicalMixerBlock.canSurvive() -> !BasinBlock.isBasin(pos.below())`<br>- `BasinOperatingBlockEntity.getBasin() -> worldPosition.below(2)`<br>- `BasinBlockEntity.getHeatLevelOf() -> worldPosition.below(1)`<br>- `HeatCondition.testBlazeBurner()`<br>- `AllBlocks.MECHANICAL_MIXER -> CStress.setImpact(4.0d)`<br>- `CKinetics.mediumSpeed = 30.0f` | `"$JAVA_HOME/bin/javap" -cp mod/.gametest_mods/create-1.21.1-6.0.10.jar -p -c com.simibubi.create.content.kinetics.mixer.MechanicalMixerBlock com.simibubi.create.content.processing.basin.BasinOperatingBlockEntity com.simibubi.create.infrastructure.config.CKinetics`<br>实机配置输出见 `sample-evidence.json` + `./gradlew runGameTestServer` |
| **按默认配置推断**（未加载 Create 或单测离线态） | 在不加载 Create JAR / 尚未载入服务端配置（如脱离 NeoForge 的 L1 单元测试或玩家仅看未连服目录）时，依据 Create `6.0.10` 编译默认值推断最低转速 `>= 30 RPM`、应力消耗系数 `4 SU/RPM`（最低 `120 SU`），前缀严格标记为 `default_cfg:` 而非 `runtime_cfg:`；若服务端或整合包修改了 `create-server.toml`，线上读取后会切换为 `runtime_cfg_override:`。 | - `CKinetics.<init>`: `mediumSpeed` 默认 `30.0f`<br>- `AllBlocks`: `MECHANICAL_MIXER` 默认 `4.0d`<br>- [ModMachineConfigProbe.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/game/recipe/mods/ModMachineConfigProbe.java) | `./gradlew test --tests "com.aria.companion.game.recipe.mods.CreateMachineEvidenceTest"` |
| **还需检查**（现场状态保持 `UNKNOWN` -> 下一步检查） | ① 当前搅拌器实际转速是否 `>= 30 RPM`、所属动力网路剩余应力（SU）是否足够 `4 * RPM`（默认最低 `120 SU` headroom）。<br>② 空间拓扑是否满足「工作盆在地面 `y`、`y+1` 为空、搅拌器位于 `y+2`」且顶/侧齿轮正确啮合（防止直接把搅拌器贴放在工作盆 `y+1` 处）。<br>③ 工作盆正下方 `y-1` 是否摆了 `create:blaze_burner` 且处于 **已点燃（KINDLED）** 状态（仍有可燃燃料，未熄火或仅用营火/岩浆）。<br>④ 工作盆内原料（铜锭、锌锭）是否足量、输出槽/流体槽是否留空且未混入触发其它混合配方冲突的原料或流体。<br>⑤ 玩家是否已拥有/可触达该整套机械装置（Aria 只读规则，不代表玩家执行合成或自动放置）。 | —（现场方块状态未接入世界扫描；受 `P2-001` 与 Phase 6 隔离规则保持 `UNKNOWN`） | 端到端 Mock HTTP 验证：`MachineEvidenceBlackBoxTest`（`test01`, `test02`, `test06`） |

---

## 2. 冻结样本 B：`mekanism:metallurgic_infusing/alloy/infused`（Mekanism `10.7.19`，`MIT`）

- **原始数据包定义**：`mod/.gametest_mods/Mekanism-1.21.1-10.7.19.85.jar` 内 `data/mekanism/recipe/metallurgic_infusing/alloy/infused.json`
  - `type`: `"mekanism:metallurgic_infusing"`
  - `chemical_input`: `{"amount": 10, "tag": "mekanism:redstone"}`
  - `item_input`: `{"count": 1, "tag": "c:ingots/copper"}`
  - `output`: `{"count": 1, "id": "mekanism:alloy_infused"}`
  - `per_tick_usage`: `false`

### 2.1 前后逐字段对照表（实测 22 模组 `runGameTestServer` 输出）

| 字段 | 修改前（`23b7233`） | 修改后（`b-compatibility/machine-evidence`） | 变化说明 |
|---|---|---|---|
| `supportLevel` | `PARTIAL` | `PARTIAL` | 保持 `PARTIAL`（不虚报为 `SUPPORTED`） |
| `unsupportedReasons` | `["machine_specific:mekanism:metallurgic_infusing", "gas_or_chemical_mechanics", "energy_required"]` | 相同 | 保留 `energy_required` 等 3 项限制原因 |
| `processingTimeTicks` | **`200`** *(硬编码默认 `BASE_TICKS_REQUIRED` 被当成配方字段)* | **省略（`null`）** | **核心纠偏**：配方 JSON 无 `duration`，实际耗时随机器速度升级卡（`Speed Upgrade`）动态缩减，不再假装是配方常量 `200` |
| `heatRequirement` / `perTickConsumption` | `NONE` / `false` | 相同 | `per_tick_usage=false`，每次操作固定消耗 `10 mB` 红石化学品 |
| `inputs` | `#c:ingots/copper` x1 (`TAG`, `CONSUMABLE`), `#mekanism:redstone` `10 mb` (`CHEMICAL`, `tagId="mekanism:redstone"`, `perTickUsage=false`) | 相同 | 非 `toString()` 解析；保留 Tag 与精确 mB |
| `outputs` | `mekanism:alloy_infused` x1 (`ITEM`, `GUARANTEED`, `chance=1.0`) | 相同 | 精确保留输出 ID 与数量 |
| `knownRequirements` | `["base_energy_j_per_tick:50", "processing_ticks:200"]` *(把编译默认配置直接写作绝对已知)* | `["runtime_cfg:pre_upgrade=50J/t(20FE/t,rate=2.5)", "recipe:per_tick_chem=false", "dual_chem_path:extra_slot_convert_or_infusion_tank"]` *(3 条；未加载 Mekanism 配置时为 `default_cfg:...`；配置覆写时为 `runtime_cfg_override:...`；明确标 `pre_upgrade`)* | 清晰分隔「已加载运行时配置/默认值（未含升级卡）」「配方每 tick 标记」「Extra 槽固体转换与化学品输入双通道规则」 |
| `unknownRequirements` | `["fe_energy_supply_and_upgrade_scaling_unverified", "side_config_and_auto_eject_unverified", "player_machine_ownership_unknown"]` *(3 条)* | `["fe_energy_supply_and_speed_energy_upgrades_unverified", "next_check:infusion_tank_purity_or_dump_conflict", "side_config_and_auto_eject_unverified", "next_check:side_config_input_extra_output_faces", "player_machine_ownership_unknown"]` *(5 条，<=80 字符)* | 明确点出灌注内槽残留化学品冲突需点 `Dump`、Extra/Input/Output 侧面面配置及升级卡影响，直接可排查 |

### 2.2 三层证据归类与源码/字节码依据

| 证据类别 | 具体结论 | 源码与字节码依据（`Mekanism-1.21.1-10.7.19.85.jar`） | 可复现校验命令 |
|---|---|---|---|
| **已证实**（配方 / 机器常量 / 服务端实测配置） | ① 每次操作消耗 `1` 个 `#c:ingots/copper` + `10 mB` `#mekanism:redstone`，必出 `1` 个 `mekanism:alloy_infused`，且 `per_tick_usage=false`（非每 tick 耗红石）。<br>② 灌注化学品具有双输入路径：`ChemicalInventorySlot.fillOrConvert` 既可接外部化学品罐/管道直入 `infusionTank`（容量 `MAX_INFUSE = 1000L` mB），也可在 Extra（紫槽）投入固体物品经 `mekanism:chemical_conversion` 自动转化：`#c:dusts/redstone` -> `10 mB`、`#mekanism:enriched/redstone` -> `80 mB`、`#c:storage_blocks/redstone` -> `90 mB`。<br>③ `TileEntityMetallurgicInfuser.BASE_TICKS_REQUIRED = 200` 是零升级卡基准刻数，`MekanismUtils.getTicks(...)` 与 `getEnergyPerTick(...)` 根据 `Upgrade.SPEED` 和 `Upgrade.ENERGY` 缩放真实耗电/耗时。<br>④ FE 换算关系：`UnitDisplayUtils$EnergyUnit.FORGE_ENERGY` / `IEnergyConversion.convertToDouble` 为 `J / forgeConversionRate`（默认 `2.5 J = 1 FE`）。<br>⑤ 22 模组 `GameTestServer` 经 `IMekanismConfig.isLoaded()` 读取已加载服务器配置：`UsageConfig.metallurgicInfuser = 50L J/t`、`GeneralConfig.forgeConversionRate = 2.5d` -> `20 FE/t`（基准 `pre_upgrade`），标记为 `runtime_cfg:`。 | - `data/mekanism/recipe/metallurgic_infusing/alloy/infused.json`<br>- `data/mekanism/recipe/chemical_conversion/redstone/{from_dust,from_enriched,from_block}.json`<br>- `TileEntityMetallurgicInfuser`: `BASE_TICKS_REQUIRED=200`, `MAX_INFUSE=1000L`, `IHasDumpButton.dump()`<br>- `UsageConfig.metallurgicInfuser` (默认 `50L`)<br>- `GeneralConfig.forgeConversionRate` (默认 `2.5d`)<br>- `IEnergyConversion.convertToDouble`<br>- `MekanismUtils.getTicks` / `getEnergyPerTick` | `"$JAVA_HOME/bin/javap" -cp mod/.gametest_mods/Mekanism-1.21.1-10.7.19.85.jar -p -v mekanism.common.tile.machine.TileEntityMetallurgicInfuser mekanism.common.config.GeneralConfig mekanism.common.config.UsageConfig`<br>实机配置输出见 `sample-evidence.json` + `./gradlew runGameTestServer` |
| **按默认配置推断**（未加载 Mekanism 或未绑定配置） | 当 `IMekanismConfig.isLoaded()` 为 false（例如未装 Mekanism 的纯原版环境或单测隔离期），按 Mekanism `10.7.19` 字节码默认值推断 **零升级基准** 为 `50 J/t = 20 FE/t @ forgeConversionRate=2.5`（标记 `default_cfg:pre_upgrade=50J/t(20FE/t,rate=2.5)`），而非声称玩家实际机器只有 `20 FE/t`（例如安装 8 个速度升级+无能量升级时单 tick 耗电会呈指数倍放大；整合包若覆盖 `usage.metallurgicInfuser` 或 `forgeConversionRate` 则切换为 `runtime_cfg_override:`）。 | - `ModMachineConfigProbe.captureMekanismFor("mekanism:metallurgic_infusing")`<br>- `MekanismRecipeInterpreter.populateMekanismMetadata(...)` | `./gradlew test --tests "com.aria.companion.game.recipe.mods.MekanismMachineEvidenceTest"` |
| **还需检查**（现场状态保持 `UNKNOWN` -> 下一步检查） | ① **灌注槽残留化学品冲突**：若 `infusionTank` 内残留非红石化学物（如碳、锡或钻石），即使还有 `> 0 mB` 也会卡死配方；检查机器内紫色条并必要时按 **Dump（倾倒）** 清空残留，或补充红石/富集红石。<br>② **FE 供能与升级卡状态**：核对机器能量条是否足以支撑当前已装 **速度升级（Speed）** 与 **能量升级（Energy）** 倍率后的实际每 tick `FE/t` 消耗。<br>③ **侧面面配置（SideConfig）与自动弹出（Auto-Eject）**：若连接漏斗/物流管道/线缆，检查 GUI 左上角侧面配置中的 Item Input（红）、Extra 灌注输入（黄/紫槽对应面）、Item Output（蓝）以及能量接口朝向是否开启并与外设接对。<br>④ **输出槽位空间与设备归属**：检查成品输出格是否被非 `alloy_infused` 物品堵满，并核实玩家拥有或可交互该冶金灌注机。 | —（现场机器 GUI、能量储量、升级槽位和红石缓存均保持 `UNKNOWN`） | 端到端 Mock HTTP 验证：`MachineEvidenceBlackBoxTest`（`test01`, `test02`, `test06`） |

---

## 3. 全量 `4,947` 配方实测前后覆盖与字段变化（22 模组 `runGameTestServer`）

来自同环境 [coverage-diff-4947.json](file:///home/wangziyi_google_com/aria/reports/b-machine-evidence/coverage-diff-4947.json) 的全量逐配方精确比对（基线 `23b7233` vs 本轮修改后 `b-compatibility/machine-evidence`）：

| 指标 | 修改前（`23b7233`） | 修改后（实测 `4,947`） | 差值 / 变化说明 |
|---|---:|---:|---|
| 总加载配方 | `4,947` | `4,947` | `0`（同 22 模组环境，`2,749` 物品，`708` 注册表 Tag） |
| **`SUPPORTED`** | `2,867` (57.95%) | `2,867` (57.95%) | **`0`**（严格不追逐伪提升） |
| **`PARTIAL`** | `1,946` (39.34%) | `1,946` (39.34%) | **`0`**（零回退，无 `SUPPORTED -> PARTIAL` / `PARTIAL -> UNSUPPORTED`） |
| **`UNSUPPORTED`** | `134` (2.71%) | `134` (2.71%) | **`0`** |
| `processMetadata` 证据精确增强数 | — | **`1,809`** 条配方 | 覆盖 **38 类**机器配方：**`550`** 条 Create 类（`538` `create:*` + `12` `farmersdelight:create/*`）+ **`1,259`** 条 `mekanism:*`（`1,262` 减去 `3` 条零耗能且非矿机保持不变的 `evaporating/{brine,lithium}` 与 `activating/polonium`），含 `1,807` 条 `PARTIAL` + `2` 条 `UNSUPPORTED`（`mekanism:energy_conversion`）；完整按类型明细见 `coverage-diff-4947.json` |
| `unsupportedReasons` 语义纠偏 | — | **`2`** 条 | **`mekanism:separator/brine` 与 `mekanism:separator/water`**：移除原先错误的 `zero_base_machine_energy_cost`，补回真实存在电解耗能的 `energy_required`（经 `TileEntityElectrolyticSeparator` 字节码 `2 * H2_fuel * energy_multiplier` 验证） |
| `inputs` / `outputs` 结构回退或变更 | — | **`0`** | 所有 4,947 条输入/输出完全保真 |

> *(注：`unsupportedReasons` 中还观测到 `apotheosis` `87` 条与 `6` 条 Set 元素输出序列号由排序导致的等价集合重排，原因集合 `set(...)` 完全一致，非语义变化。)*

---

## 4. 缺失可选第三方模组兼容性与现有安全保护机制核验

1. **缺失可选模组仍可独立编译与运行**：
   - `javap -v` 验证编译后的 `ModMachineConfigProbe.class`、`CreateRecipeInterpreter.class`、`MekanismRecipeInterpreter.class` 常量池输出 `ZERO_DIRECT_MOD_CLASS_REFS_VERIFIED`——字节码中没有任何对 `com.simibubi.*`、`mekanism.*`、`vectorwing.*` 的类符号硬引用。
   - 生成的 `mod/build/generated/sources/modMetadata/META-INF/neoforge.mods.toml` 仅要求 `neoforge` 与 `minecraft`，未增加任何第三方必装依赖；`./gradlew verifyJavaToolchain jar --no-daemon` 产出 `aria-neoforge-1.21.1-0.1.0.jar`（`727,582` 字节 / `710.5 KiB`）。
   - [MachineEvidenceBlackBoxTest.java](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/MachineEvidenceBlackBoxTest.java) `test05`、以及 L1 测试中 Create/Mekanism 类不在编译测试运行 classpath（`ClassNotFoundException`）时，自动降级为 `default_cfg:` 而零异常。
   - *(诚信边界：独立纯原版无模组 `runGameTestServer` 实机未另建空 `.gametest_mods/` 目录重跑，已由字节码 `ZERO_DIRECT_MOD_CLASS_REFS_VERIFIED`、`neoforge.mods.toml` 与 L1 缺类实测覆盖。)*
2. **既有正确性与保护机制完整保留**：
   - 大 Tag 完整解析（`P1-002`：300 成员尾部匹配 + 游戏内 `192` 成员 `c:dyed`）；
   - 多配方/双槽重叠材料不重复计数（`P1-001` `DinicMaxFlow`、`MachineEvidenceBlackBoxTest.test01`）；
   - 历史容器（`HISTORICAL_OBSERVATION`）、未打开容器、隐藏进度与堆叠级箱子裁剪隔离（`P2-001`）；
   - 数据包热重载替换/删除配方与异步索引代际隔离（`P2-002`）；
   - **零新增世界/方块扫描循环**、**零外部服务**。

---

## 5. 性能与线上传输观测（实测 `GameTestServer` 对比）

| 指标 | 基线 `J3.2-T1`（`reports/gametest/j3_2_t1_gametest_metrics.json`） | 本轮 `b-machine-evidence`（`gametest-run/gametest_metrics.json`） | 对比结论 |
|---|---:|---:|---|
| `coldCaptureDurationMs` | `68 ms` | `62 ms` | 无回归 |
| `warmCachedCaptureDurationMs` | `67 ms` | `60 ms` | 无回归（单属性按需反射探针耗时微秒级） |
| `indexBuildDurationMs` | `119 ms` | `109 ms` | 无回归 |
| `j32ThreeQueriesMicros` | `482 us` | `409 us` | 查询延迟稳定低于 0.5 ms |
| `fullBrassTurnLatencyMs`（含 Mock HTTP） | `53.0 ms` | `53.0 ms` | 端到端响应无退化 |
| `outboundHttpRequestBytes`（`brass_ingot` 包） | `9,149 B` | `9,433 B` | 仅 `+284 B`（承载完整规则与 `next_check`） |

---

## 6. 从剩余 `134` 条 `UNSUPPORTED` 中评估唯一最具价值的下一类别（与必须保留 `UNKNOWN` 的动态边界）

经对 `mod/.gametest_mods/` 内真实模组数据包 JSON 抽检，剩余 `134` 条 `UNSUPPORTED` 配方按机械可解释性与玩家决策价值切分如下：

1. **推荐作为下一步唯一优先拓展类别：`apothic_enchanting:infusion`（灌注附魔台，共 `20–23` 条）**
   - **范围**：`apothic_enchanting:infusion`（`20` 条核心项：`18` 条 `apothic_enchanting` + `2` 条 `apotheosis`），另有 `keep_nbt_infusion`（`2` 条）与 `potion_charm_infusion`（`1` 条）。
   - **结构与玩家价值**（已在 `ApothicEnchanting-1.21.1-1.6.4.jar` 实测 JSON）：
     - 拥有**完全确定性的单物品 `input` 与单物品 `result`**（如 `data/apothic_enchanting/recipe/infusion/budding_amethyst.json`：`amethyst_block -> 1x budding_amethyst`；`carrot.json`：`carrot -> 1x golden_carrot`）；
     - 明确带有三项附魔台环境门槛与上限字段 `requirements` / `max_requirements`（`eterna`、`quanta`、`arcana`，例如 `eterna: 60, quanta: 30..50, arcana: 50`），能像机器配方一样被安全归类为 `PARTIAL`，直接回答玩家**「书架够不够、Quanta 有没有超上限、差多少 Arcana」**的真实痛点，而无需读取世界内方块 NBT。
2. **明确必须永久保留 `UNSUPPORTED` / 动态 `UNKNOWN` 的其余类别（`111–114` 条，不应强行支持）**：
   - `apotheosis:salvaging`（`28` 条）：分解任意词缀/稀有度装备，产出数量为随机区间 `min_count..max_count` 且输入取决于战利品 NBT，属随机区间产出；
   - `apothic_spawners:spawner_modifier`（`26` 条）：用消耗品原位修改已放置刷怪笼的内部属性（`stat_changes`），无物品产出，属就地实体 NBT 修改；
   - `minecraft:smithing_trim`（`18` 条）与 `minecraft:crafting` / `smithing` 动态自定义配方（`25` 条，含 `14` 条原版特殊配方、`7` 条模组 `CustomRecipe`、`6` 条 `apotheosis` 镶嵌/恶念/至高/洗名/拆除打孔锻造修改器）：输出完全依赖输入装备现有 NBT、附魔、耐久或染料组合；
   - `apotheosis:gem_cutting`（`5` 条）与 `apotheosis:reforging`（`5` 条）：重铸与宝石纯度升级随输入装备底座与随机词缀决定具体结果，动态 NBT 输出不可静默确定；
   - `mekanism:energy_conversion`（`2` 条）：仅输出焦耳能量数字 `10000`/`90000`，无物品/流体/化学品物质产物，继续保留在燃料/能量转换范畴即可。
