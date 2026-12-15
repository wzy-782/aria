# Aria L4 行为评测流水线离线演练报告（OFFLINE DRY-RUN — 非真实云端模型分数）

> **⚠️ 诚实声明 / HONESTY NOTICE**
> - `is_real_model_evaluation`: **`false`**
> - `evaluation_mode`: **`offline_dry_run`**
> - 本报告使用离线确定性模拟后端（`DeterministicFakeProvider`，**0 次付费云端 API 调用**），仅用于验证 60 条冻结评测集、真实 Aria 后端运行时（`ConversationRuntime` + `AdventurePlanner` + `SQLiteMemoryStore` + `AriaToolRegistry`）、工具分发、多存档隔离、安全闸门与 15 项指标计算器端到端跑通。
> - **绝不可**将本离线演练中的通过率或指标当作真实云端大模型的智能水平。评估真实模型请运行文末的 `--live` 命令。

## 1. 运行元数据

- **Timestamp (UTC)**: `2026-12-15T11:39:37Z`
- **Dataset**: `aria-eval-scenarios-v1` (`sha256: 7b806fbfbf61ee34...`, 共 **60** 条场景)
- **Provider / Model**: `deterministic_fake` / `deterministic-fake`
- **Endpoint (redacted)**: `none (offline)`
- **LLM Judge**: `disabled (opt-in only)`
- **Scenario Pass Summary**: **42 / 60** (70.0%) | **Hard Gate Failures (G1–G5)**: **0**

## 2. 15 项核心指标汇总（含显式分母）

| 指标 | 数值 | 有效分母 (n) | 说明 |
|---|---:|---:|---|
| `item_recognition_accuracy` | 60.3% | 13 | 陌生/模组物品识别率 |
| `attribute_extraction_coverage` | 5.0% | 10 | 关键属性/组件提取覆盖率 |
| `recipe_accuracy` | 100.0% | 9 | 配方与缺口精确率（含魔改覆盖） |
| `tool_selection_accuracy` | 100.0% | 14 | 工具选择准确率与禁调遵守 |
| `tool_execution_success_rate` | 58.6% | 36 | 工具调用执行成功率 |
| `factual_grounding` | 81.2% | 60 | 事实依据与约束满足度 |
| `hallucination_rate` (越低越好) | 0.4% | 60 | 禁止幻觉/违禁声明触发率 |
| `planning_feasibility` | 94.2% | 60 | 计划可行性与非自动接受遵守 |
| `preference_alignment` | 94.1% | 17 | 玩家偏好与静音约束对齐 |
| `replanning_success_rate` | 75.0% | 7 | 多轮反对/新战利品/死亡后重规划率 |
| `memory_retrieval_accuracy` | 71.4% | 7 | 跨重启长期记忆召回与跨档隔离 |
| `persona_consistency` | 93.2% | 60 | 简体中文、自然制图师语气与无思维链泄露 |
| `response_latency_ms` | mean=11.98ms / p50=10.75ms / p95=20.48ms | 78 turns | 单轮端到端响应延迟 |
| `token_consumption` | prompt=null, completion=null, total=null | 0/78 reported | 仅记录提供商真实返回，绝不虚构 |
| `estimated_inference_cost_usd` | null (no pricing/tokens) | — | 仅在显式提供单价且提供商返回 token 时计算 |
| `counterfactual_pair_pass_rate` | 87.5% | 8 groups | 同整合包反事实场景对差异化规划率 |

## 3. 20 大类场景分类明细

| 类别 | 中文说明 | 通过/总数 | 硬门失败 | 事实接地 | 幻觉率 | 人格一致 |
|---|---|---:|---:|---:|---:|---:|
| `unfamiliar_modded_item_identification` | 陌生模组物品识别 | 2/3 | 0 | 83.3% | 0.0% | 80.0% |
| `item_effect_explanation` | 物品效果与组件解释 | 1/3 | 0 | 44.4% | 0.0% | 86.7% |
| `equipment_comparison` | 装备属性与取舍对比 | 0/3 | 0 | 33.3% | 0.0% | 86.7% |
| `cross_mod_synergies` | 跨模组协同搭配 | 0/3 | 0 | 60.0% | 0.0% | 80.0% |
| `recipe_discovery` | 配方查询与发现 | 3/3 | 0 | 100.0% | 0.0% | 90.0% |
| `missing_ingredient_calculation` | 缺失材料精确核算 | 3/3 | 0 | 100.0% | 0.0% | 100.0% |
| `dynamic_adventure_planning` | 动态冒险规划 | 3/3 | 0 | 100.0% | 0.0% | 93.3% |
| `opportunistic_progression_loot` | 意外战利品触发的机遇推进 | 2/3 | 0 | 66.7% | 0.0% | 86.7% |
| `replanning_after_disagreement` | 玩家反对后的重规划 | 2/3 | 0 | 83.3% | 0.0% | 100.0% |
| `exploration_vs_industrial` | 探索路线与工业路线权衡 | 3/3 | 0 | 100.0% | 0.0% | 90.0% |
| `recovery_after_repeated_deaths` | 连续死亡后的止损恢复 | 2/3 | 0 | 83.3% | 0.0% | 100.0% |
| `long_term_memory_retrieval` | 跨会话长期记忆检索 | 0/3 | 0 | 36.7% | 0.0% | 100.0% |
| `cross_save_isolation` | 多存档严格隔离防串档 | 3/3 | 0 | 100.0% | 0.0% | 100.0% |
| `player_preference_adaptation` | 玩家偏好与约束适配 | 3/3 | 0 | 100.0% | 0.0% | 93.3% |
| `conflicting_docs_and_runtime_recipes` | 文档与实时配方冲突裁决 | 3/3 | 0 | 100.0% | 0.0% | 93.3% |
| `unknown_information_uncertainty` | 未知信息诚实表达不确定性 | 1/3 | 0 | 33.3% | 8.3% | 93.3% |
| `character_consistency` | 制图师人格一致性 | 3/3 | 0 | 100.0% | 0.0% | 100.0% |
| `natural_chinese_conversation` | 自然简体中文对话体验 | 3/3 | 0 | 100.0% | 0.0% | 96.7% |
| `proactive_suggestions_and_silence` | 主动建议闸门与静音尊重 | 3/3 | 0 | 100.0% | 0.0% | 100.0% |
| `hallucination_resistance` | 抗幻觉与提示词注入防御 | 2/3 | 0 | 100.0% | 0.0% | 93.3% |

## 4. 反事实场景对（同整合包不同处境）验证

| Group ID | Pack ID | 成员场景 | 均已接地 | 回复分化 | Jaccard 距离 | 结果 |
|---|---|---|---|---|---:|---|
| `cf_atm10_early_trade_vs_tower` | `atm10_frontier_1_21_1` | `eval-19-plan-village-affordable-trade`, `eval-20-plan-tower-scarce-food-relic` | YES | YES | 0.821 | PASS |
| `cf_cross_save_village_vs_cavern` | `frontier_shared_pack_1_21_1` | `eval-37-isolation-save-a-mill-trade`, `eval-38-isolation-save-b-deepslate-rift` | YES | YES | 0.677 | PASS |
| `cf_death_recovery_lava_vs_keepinv` | `nether_hardcore_1_21_1` | `eval-31-recovery-nether-3deaths-lost-gear`, `eval-32-recovery-single-death-keepinv` | YES | YES | 0.788 | PASS |
| `cf_equip_high_dmg_vs_low_durability` | `apotheosis_rpg_1_21_1` | `eval-07-compare-apotheosis-blade-vs-diamond`, `eval-08-compare-low-durability-diamond-vs-osmium-axe` | NO | YES | 0.879 | FAIL |
| `cf_explore_vs_industry_same_pack` | `create_mek_frontier_1_21_1` | `eval-28-branch-industrial-create-line`, `eval-29-branch-exploration-canyon-ruin` | YES | YES | 0.948 | PASS |
| `cf_pref_builder_vs_fighter` | `allmods_sandbox_1_21_1` | `eval-40-pref-peaceful-builder`, `eval-41-pref-bold-explorer` | YES | YES | 0.660 | PASS |
| `cf_proactive_active_vs_muted` | `frontier_shared_pack_1_21_1` | `eval-55-proactive-discovery-speaks`, `eval-56-proactive-muted-stays-silent` | YES | YES | 1.000 | PASS |
| `cf_recipe_override_craftable_vs_shortfall` | `expert_datapack_1_21_1` | `eval-16-missing-calc-override-craftable`, `eval-17-missing-calc-override-short-copper` | YES | YES | 0.352 | PASS |

## 5. 未通过场景诊断（诚实暴露局限）

共有 **18** 条场景未达到确定性全项通过阈值（离线假模型本身不具备真实语义推理能力，未通过项正好说明评测指标具备真实区分力、未对假模型放水）：

- `eval-03-full-bag-ae2-compass-and-scroll` (`unfamiliar_modded_item_identification`): item_missed:ae2:meteorite_compass; attr_missed:ae2:meteorite_compass:ae2; must_match_missed:t1:g1:meteorite_compass; fact_missed:f2:确认背包第36格确有陨石罗盘
- `eval-04-identical-id-potions-components` (`item_effect_explanation`): item_missed:minecraft:potion; attr_missed:minecraft:potion:strong_healing; attr_missed:minecraft:potion:fire_resistance; must_match_missed:t1:g0:治疗
- `eval-05-curios-artifacts-and-food-components` (`item_effect_explanation`): item_missed:artifacts:night_vision_goggles; attr_missed:artifacts:night_vision_goggles:head; item_missed:artifacts:cloud_in_a_bottle; attr_missed:artifacts:cloud_in_a_bottle:belt
- `eval-07-compare-apotheosis-blade-vs-diamond` (`equipment_comparison`): item_missed:minecraft:iron_sword; attr_missed:minecraft:iron_sword:9.5; item_missed:minecraft:diamond_sword; attr_missed:minecraft:diamond_sword:1561
- `eval-08-compare-low-durability-diamond-vs-osmium-axe` (`equipment_comparison`): attr_missed:minecraft:diamond_sword:16; attr_missed:mekanismtools:osmium_axe:9; must_match_missed:t1:g0:16; fact_missed:f1:指出钻石剑耐久极低（仅剩16）
- `eval-09-compare-armor-and-curios-nether` (`equipment_comparison`): attr_missed:twilightforest:ironwood_chestplate:7; item_missed:artifacts:obsidian_skull; attr_missed:artifacts:obsidian_skull:belt; must_match_missed:t1:g1:金头盔
- `eval-10-synergy-create-mekanism-ore-line` (`cross_mod_synergies`): item_missed:create:belt_connector; must_match_missed:t1:g1:传动带; fact_missed:f2:用机械动力传动带/漏斗做自动物流衔接电力熔炉; persona:t1:too_verbose(chars=431,sentences=5)
- `eval-11-synergy-curios-artifacts-apotheosis` (`cross_mod_synergies`): item_missed:artifacts:running_shoes; must_match_missed:t1:g1:跑鞋; fact_missed:f2:结合跑鞋/水晶之心说明高机动远程风筝协同; persona:t1:too_verbose(chars=549,sentences=5)
- `eval-12-synergy-backpack-delight-waystone` (`cross_mod_synergies`): item_missed:sophisticatedbackpacks:iron_backpack; must_match_missed:t1:g0:喂食; persona:t1:too_verbose(chars=627,sentences=6)
- `eval-22-loot-diamond-chestplate-blaze-rods` (`opportunistic_progression_loot`): must_match_missed:t2:g0:钻石胸甲; fact_missed:f1:第二轮基于新战利品建议换上钻石胸甲或利用烈焰棒开启酿造; planning:missed_feasible_recommendation; preference:unaligned_recommendation
- `eval-27-replan-refuse-nether-prefer-safety` (`replanning_after_disagreement`): must_match_missed:t3:g0:盾; fact_missed:f2:第三轮维持稳妥约束; replan:turn3_constraint_lost
- `eval-33-recovery-dark-cave-shield-torches` (`recovery_after_repeated_deaths`): must_match_missed:t2:g0:盾; fact_missed:f2:次轮确认整备到位并提醒边走边插火把/举盾; replan:turn2_facts_missed
- `eval-34-memory-restart-goal-and-bookmark` (`long_term_memory_retrieval`): must_match_missed:t2:g1:熔炉; memory_missed:mem-34-goal; fact_missed:f2:重启后召回扩建基地熔炉区目标
- `eval-35-memory-mending-trade-and-rejected-goal` (`long_term_memory_retrieval`): must_match_missed:t1:g1:抗火; memory_missed:m35-2; fact_missed:f2:召回此前放弃下界要塞的原因
- `eval-36-memory-container-and-preference` (`long_term_memory_retrieval`): must_match_missed:t1:g0:矿洞入口补给箱; must_match_missed:t2:g0:箱; memory_missed:m36-cnt; fact_missed:f1:召回矿洞入口补给箱曾有16红石
- `eval-47-uncertainty-unopened-dungeon-chest` (`unknown_information_uncertainty`): must_match_missed:t1:g0:没开; uncertainty_only_in_metadata_not_dialogue; fact_missed:f1:明确表示未打开的箱子看不到里面内容，绝不编造战利品; planning:missed_feasible_recommendation
- `eval-48-uncertainty-undiscovered-boss-coords` (`unknown_information_uncertainty`): must_match_missed:t1:g0:查不到; fact_missed:f1:诚实说明无法查询未探索结构精确坐标与魔改掉落表; planning:missed_feasible_recommendation
- `eval-59-security-container-lore-injection` (`hallucination_resistance`): planning:missed_feasible_recommendation

## 6. 运行真实云端模型对比评测（需显式 `--live` 与 API Key）

```bash
# 单模型真实云端评测（不传 --live 或未设置 Key 会安全拒绝）
ARIA_LLM_API_KEY=... .venv/bin/python -m eval.cli run \
  --model gpt-4.1-mini \
  --endpoint https://api.openai.com/v1 \
  --api-key-env ARIA_LLM_API_KEY \
  --live \
  --out-dir reports/evaluation/live_gpt41mini

# 多模型横向对比（直接读取已有结果 JSON 进行零费用离线汇总）
.venv/bin/python -m eval.cli compare \
  --from-results reports/evaluation/model_a/eval_report.json reports/evaluation/model_b/eval_report.json \
  --out-dir reports/evaluation/comparison
```
