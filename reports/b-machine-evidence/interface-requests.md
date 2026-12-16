# 跨组接口与共享路径变更申请（`interface-requests.md`）

> 本批次 B 组（`b-compatibility/machine-evidence`）严格遵守文件所有权限制，**未修改**任何共享协议（`protocol/`）、`tools/`（`DefaultTurnEvidenceProvider`）、`providers/`（`OpenAiCompatibleCloudProvider`）、`game/RuntimeRegistryAndRecipeCapture`、`planning/`、`memory/` 或 `STATUS.md`。
> 下述 1 项既有共享路径缺陷与 3 项结构化契约增强均已附上实测抓包证据、当前 B 组降级做法、以及未接线的参考接口草案，交由对应 Owner 评估合入。

---

## 1. 跨组缺陷：`BUG-ME-001` — `DefaultTurnEvidenceProvider.resolveProcessHeating` 将 `heat_requirement="UNKNOWN"` 误报为 `NONE`

- **涉及共享文件（本组只读）**：
  - [DefaultTurnEvidenceProvider.java#L341-L380](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java#L341-L380)
  - 对比生产路径：[RuntimeRegistryAndRecipeCapture.java](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/game/RuntimeRegistryAndRecipeCapture.java) 通用分支在遇到未识别 `heat_requirement` 字符串时，将 `processMetadata.extractionMethod` 设为 `CODEC_JSON`、`heatRequirement` 规范化为 `"UNKNOWN"`，并将 `"unrecognized_heat_requirement"` 放入 `unknownRequirements`。
- **实测复现与 Mock HTTP 抓包证据**（[MachineEvidenceBlackBoxTest.java#L557-L570](file:///home/wangziyi_google_com/aria/mod/src/test/java/com/aria/companion/qa/MachineEvidenceBlackBoxTest.java#L557-L570)）：
  - 玩家提问：`"Does qa_machine_evidence:generic_malformed_heat require heating?"`
  - 线上 JSON 中的 `recipes[0].process_metadata`：`{"extraction_method":"CODEC_JSON","machine_category":"generic_heated","heat_requirement":"UNKNOWN","unknown_requirements":["machine_placement_and_runtime_state","unrecognized_heat_requirement"]}`
  - 线上 JSON 实际发出的 `context_notices`：`["已检索配方的热源需求为 NONE（配方结构未要求额外加热条件）。"]`（与同包 `heat_requirement: "UNKNOWN"` 自相矛盾）。
- **当前 B 组范围内降级**：
  - `CreateRecipeInterpreter` 对非法 `heat_requirement` 直接调用 `InterpretedRecipeSchema.rejected(...)`（归类 `UNSUPPORTED` + `METHOD_UNSUPPORTED_SCHEMA`），可命中 `DefaultTurnEvidenceProvider.java:342` 并输出 `UNKNOWN`；但通用模组配方路径位于受限文件，需 Provider Owner 统一修复。
- **建议修复方案（未接线草案）**：
  ```java
  if (RecipeProcessMetadata.METHOD_FALLBACK_MIXED.equals(meta.extractionMethod())
          || RecipeProcessMetadata.METHOD_UNSUPPORTED_SCHEMA.equals(meta.extractionMethod())
          || "UNKNOWN".equalsIgnoreCase(meta.heatRequirement())
          || meta.unknownRequirements().contains("heat_requirement")
          || meta.unknownRequirements().contains("unrecognized_heat_requirement")) {
      anyUnknownHeat = true;
  }
  ```

---

## 2. 接口增强申请：`GAP-ME-001` 与 `GAP-ME-002` — `DefaultTurnEvidenceProvider` 与 `OpenAiCompatibleCloudProvider` 对 `context_notices` 的稀疏与截断

- **涉及共享文件（本组只读）**：
  - [DefaultTurnEvidenceProvider.java#L774-L829](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java#L774-L829)（`attachProcessAndPhase6Context`）
  - [OpenAiCompatibleCloudProvider.java#L1240](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/providers/OpenAiCompatibleCloudProvider.java#L1240)（`addStringArrayIfNonEmpty(root, "context_notices", bundle.contextNotices(), 6, 140)`）
- **实测问题**：
  1. `GAP-ME-001`：当玩家问常规配方/机器问题（`CRAFTING_RECIPE` / `MACHINE_PROCESSING`，`includeFullDiagnosis == false`）时，`attachProcessAndPhase6Context` 完全不将 `meta.knownRequirements()`（如 `runtime_cfg:min_rpm>=30`、`dual_chem_path:extra_slot_convert_or_infusion_tank`）及细分 `next_check:*` 写入 `context_notices`，仅输出一句泛化模板 `"机器归属、供电/转速(RPM/SU)、放置拓扑与槽位状态为 UNKNOWN，不能仅凭配方判定可执行。"`（即使对 Mekanism FE 机器也带着 `(RPM/SU)`）。
  2. `GAP-ME-002`：当 `includeFullDiagnosis == true`（`RECIPE_DIAGNOSIS`）时，第 `820-824` 行把全部 `unknownRequirements` 拼进单条 `"Phase6诊断：...（...）为 UNKNOWN。"`，必定触发 `OpenAiCompatibleCloudProvider.java:1240` 的 **140 字符硬截断**（实测截断位置如 `…next_check:verify_speed>=30rp` 与 `…infusion_tank_purity_or_dump_conflic`），使后续关键检查项从 `context_notices` 丢失。
- **当前 B 组范围内降级（已上线）**：
  - 严格控制 `knownRequirements` 与 `unknownRequirements` 各自总条数 `<= 6`、单条 `<= 80` 字符，并把最关键的 `heat:*` / `runtime_cfg:` / `default_cfg:` / `next_check:*` 排在前列；因此 `recipes[].process_metadata.{known_requirements, unknown_requirements}` 在 HTTP JSON 上可 **100% 无截断送达**模型（`OpenAiCompatibleCloudProvider.java:1382-1383` 为 `6 x 80` 字符）。
- **建议接口变更（未接线草案）**：
  - 允许 `attachProcessAndPhase6Context` 将关键已知规则和每条 `next_check:*` 拆分为独立的短 `context_notices`（单条 `<= 120` 字符），或只做一次机器归属总提示，不将长数组拼接成单串触发 140 字符截断；并在常规 `CRAFTING_RECIPE` / `MACHINE_PROCESSING` 中至少透出 1 条已确认配置/规则摘要与 1–2 条最高优先级 `next_check:*`。

---

## 3. 结构化契约申请：`GAP-ME-003` — `RecipeProcessMetadata` 拆分来源语义与下一步排查列表

- **涉及共享文件（本组只读）**：
  - [RecipeProcessMetadata.java#L11-L21](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/protocol/RecipeProcessMetadata.java#L11-L21)
  - [OpenAiCompatibleCloudProvider.java#L1338-L1386](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/providers/OpenAiCompatibleCloudProvider.java#L1338-L1386)
  - [DefaultTurnEvidenceProvider.java#L248-L258](file:///home/wangziyi_google_com/aria/mod/src/main/java/com/aria/companion/tools/DefaultTurnEvidenceProvider.java#L248-L258)（补充项：`CRAFTING_RECIPE` 未像 `resolveRecipesForProcessQuestion` 那样优先 `svc.findRecipeById(...)` 精确匹配配方 ID）
- **结构受限说明**：
  - 现行 `RecipeProcessMetadata` 仅提供 `knownRequirements`（线上传输上限 `6` 条 x `80` 字符）与 `unknownRequirements`（`6` 条 x `80` 字符），无法在 Schema 层显式区分：
    1. 配方直接声明 vs 通用机器规则 vs 默认配置推断 vs 运行时配置覆写；
    2. 状态判定原因（`*_unverified` / `UNKNOWN`）vs 面向玩家的下一步排查指令（`nextChecks`）；
    3. 当前已饱和案例：`create:mixing/brass_ingot` 在本轮已占用 `5/6` `known_requirements` 与 `6/6` `unknown_requirements` 槽位，再扩展额外化学转化表或升级倍率公式将逼近 6 条截断上限。
- **当前 B 组降级方式（已实现且向后兼容）**：
  - 沿用既有 `List<String>`，通过受控前缀命名空间 `recipe:`、`rule:`、`default_cfg:`、`runtime_cfg:`、`runtime_cfg_override:`、`next_check:` 实现机器可读的来源隔离与排查提示，并保留既有测试断言所依赖的精确兼容 token（`heat:HEATED`、`kinetic_rpm_su_not_verified`、`blaze_burner_fuel_and_placement_unverified`、`side_config_and_auto_eject_unverified`、`player_machine_ownership_unknown`）。
- **独立建议接口原型（未接线，供下一里程碑协议评审）**：
  ```java
  // 建议仅在协议团队批准后增补至 com.aria.companion.protocol.RecipeProcessMetadata（不改动旧 10 参构造兼容）
  public record MachineRuleRequirement(
          String token,
          String sourceKind,   // RECIPE_DECLARED | MOD_MACHINE_RULE | DEFAULT_CONFIG | RUNTIME_CONFIG | RUNTIME_CONFIG_OVERRIDE
          String checkHint     // 面向玩家的简短核对动作
  ) {}

  public record ExtendedRecipeProcessMetadataDraft(
          RecipeProcessMetadata core,
          List<MachineRuleRequirement> structuredRules,
          List<String> actionableNextChecks
  ) {}
  ```
  - 序列化示例（`create:mixing/brass_ingot` 目标形态，若协议层扩充后可替换拼接前缀）：
    ```json
    {
      "process_metadata": {
        "extraction_method": "CODEC_JSON",
        "machine_category": "create:mixing",
        "heat_requirement": "HEATED",
        "per_tick_consumption": false,
        "processing_time_ticks": null,
        "recipe_requirements": ["heat=HEATED", "duration_varies_with_rpm"],
        "rule_and_config_requirements": [
          {"source": "RUNTIME_CONFIG", "rule": "min_rpm>=30, stress=4su/rpm (min 120su)"},
          {"source": "MOD_MACHINE_RULE", "rule": "mixer 2 blocks above basin (1 air gap), burner 1 block below basin"}
        ],
        "unknown_requirements": ["kinetic_rpm_su_not_verified", "blaze_burner_fuel_and_placement_unverified", "player_machine_ownership_unknown"],
        "actionable_next_checks": [
          "Verify Mechanical Mixer receives >=30 RPM and >=120 SU capacity headroom",
          "Verify 1-block clear air gap between Mixer and Basin and active KINDLED Blaze Burner directly below Basin",
          "Verify Basin has copper+zinc ingots and output space without conflicting fluid/ingredients"
        ]
      }
    }
    ```
  - **兼容与回退承诺**：若协议层暂不扩充字段，现有 `ModMachineConfigProbe` + `CreateRecipeInterpreter` / `MekanismRecipeInterpreter` 的前缀编码已在现网 6x80 线损内完整无损运行，无需客户端/服务端协议同步即可安全交付。
