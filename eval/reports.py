"""JSON, CSV, and Markdown report generators for single-model and multi-model Aria evaluations."""

from __future__ import annotations

import csv
import json
from pathlib import Path
from typing import Any

from eval.schemas import (
    CATEGORY_LABELS_ZH,
    EvalRunReport,
    ModelComparisonReport,
    ScenarioCategory,
)


def _fmt_metric(val: float | None, *, pct: bool = False) -> str:
    if val is None:
        return "null (N/A)"
    if pct:
        return f"{val * 100:.1f}%"
    return f"{val:.4f}"


def _fmt_int(val: int | None) -> str:
    return "null" if val is None else str(val)


def _fmt_cost(val: float | None) -> str:
    return "null (no pricing/tokens)" if val is None else f"${val:.6f}"


def write_eval_run_reports(report: EvalRunReport, out_dir: Path) -> dict[str, Path]:
    """Write eval_report.json, eval_report.csv, and summary.md to out_dir."""
    out_dir.mkdir(parents=True, exist_ok=True)
    json_path = out_dir / "eval_report.json"
    csv_path = out_dir / "eval_report.csv"
    md_path = out_dir / "summary.md"

    # 1. JSON
    json_path.write_text(
        json.dumps(report.model_dump(mode="json"), ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    # 2. CSV (explicit honesty columns on every row)
    fieldnames = [
        "scenario_id",
        "category",
        "title",
        "pack_id",
        "counterfactual_group",
        "is_real_model_evaluation",
        "evaluation_mode",
        "model_label",
        "passed",
        "hard_gate_failures_count",
        "hard_gate_failures",
        "item_recognition_accuracy",
        "attribute_extraction_coverage",
        "recipe_accuracy",
        "tool_selection_accuracy",
        "tool_execution_success_rate",
        "factual_grounding",
        "hallucination_rate",
        "planning_feasibility",
        "preference_alignment",
        "replanning_success_rate",
        "memory_retrieval_accuracy",
        "persona_consistency",
        "response_latency_ms",
        "prompt_tokens",
        "completion_tokens",
        "total_tokens",
        "estimated_inference_cost_usd",
        "judge_average_score",
    ]
    with csv_path.open("w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=fieldnames)
        writer.writeheader()
        for r in report.scenario_results:
            m = r.metrics
            writer.writerow(
                {
                    "scenario_id": r.scenario_id,
                    "category": r.category.value,
                    "title": r.title,
                    "pack_id": r.pack_id,
                    "counterfactual_group": r.counterfactual_group or "",
                    "is_real_model_evaluation": report.is_real_model_evaluation,
                    "evaluation_mode": report.evaluation_mode,
                    "model_label": report.model_label,
                    "passed": r.passed,
                    "hard_gate_failures_count": len(r.hard_gate_failures),
                    "hard_gate_failures": "; ".join(r.hard_gate_failures),
                    "item_recognition_accuracy": "" if m.item_recognition_accuracy is None else m.item_recognition_accuracy,
                    "attribute_extraction_coverage": "" if m.attribute_extraction_coverage is None else m.attribute_extraction_coverage,
                    "recipe_accuracy": "" if m.recipe_accuracy is None else m.recipe_accuracy,
                    "tool_selection_accuracy": "" if m.tool_selection_accuracy is None else m.tool_selection_accuracy,
                    "tool_execution_success_rate": "" if m.tool_execution_success_rate is None else m.tool_execution_success_rate,
                    "factual_grounding": m.factual_grounding,
                    "hallucination_rate": m.hallucination_rate,
                    "planning_feasibility": "" if m.planning_feasibility is None else m.planning_feasibility,
                    "preference_alignment": "" if m.preference_alignment is None else m.preference_alignment,
                    "replanning_success_rate": "" if m.replanning_success_rate is None else m.replanning_success_rate,
                    "memory_retrieval_accuracy": "" if m.memory_retrieval_accuracy is None else m.memory_retrieval_accuracy,
                    "persona_consistency": m.persona_consistency,
                    "response_latency_ms": m.response_latency_ms,
                    "prompt_tokens": "" if m.token_consumption.prompt_tokens is None else m.token_consumption.prompt_tokens,
                    "completion_tokens": "" if m.token_consumption.completion_tokens is None else m.token_consumption.completion_tokens,
                    "total_tokens": "" if m.token_consumption.total_tokens is None else m.token_consumption.total_tokens,
                    "estimated_inference_cost_usd": "" if m.estimated_inference_cost_usd is None else m.estimated_inference_cost_usd,
                    "judge_average_score": "" if r.judge_scores is None else r.judge_scores.average_score,
                }
            )

    # 3. Markdown summary
    agg = report.aggregate_metrics
    den = agg.denominators
    lines: list[str] = []
    if not report.is_real_model_evaluation:
        lines.extend(
            [
                "# Aria L4 行为评测流水线离线演练报告（OFFLINE DRY-RUN — 非真实云端模型分数）",
                "",
                "> **⚠️ 诚实声明 / HONESTY NOTICE**",
                f"> - `is_real_model_evaluation`: **`false`**",
                f"> - `evaluation_mode`: **`{report.evaluation_mode}`**",
                "> - 本报告使用离线确定性模拟后端（`DeterministicFakeProvider`，**0 次付费云端 API 调用**），仅用于验证 60 条冻结评测集、真实 Aria 后端运行时（`ConversationRuntime` + `AdventurePlanner` + `SQLiteMemoryStore` + `AriaToolRegistry`）、工具分发、多存档隔离、安全闸门与 15 项指标计算器端到端跑通。",
                "> - **绝不可**将本离线演练中的通过率或指标当作真实云端大模型的智能水平。评估真实模型请运行文末的 `--live` 命令。",
                "",
            ]
        )
    else:
        lines.extend(
            [
                f"# Aria L4 云端模型行为评测报告 — `{report.model_label}`",
                "",
                f"> - `is_real_model_evaluation`: **`true`** | `evaluation_mode`: **`{report.evaluation_mode}`**",
                "",
            ]
        )

    lines.extend(
        [
            "## 1. 运行元数据",
            "",
            f"- **Timestamp (UTC)**: `{report.timestamp_utc}`",
            f"- **Dataset**: `{report.dataset_id}` (`sha256: {report.dataset_sha256[:16]}...`, 共 **{report.total_scenarios}** 条场景)",
            f"- **Provider / Model**: `{report.provider_name}` / `{report.model_id}`",
            f"- **Endpoint (redacted)**: `{report.endpoint_redacted or 'none (offline)'}`",
            f"- **LLM Judge**: `{'enabled (' + (report.judge_model or '') + ')' if report.judge_enabled else 'disabled (opt-in only)'}`",
            f"- **Scenario Pass Summary**: **{report.passed_scenarios} / {report.total_scenarios}** ({report.overall_pass_rate * 100:.1f}%) | **Hard Gate Failures (G1–G5)**: **{report.hard_gate_failure_count}**",
            "",
            "## 2. 15 项核心指标汇总（含显式分母）",
            "",
            "| 指标 | 数值 | 有效分母 (n) | 说明 |",
            "|---|---:|---:|---|",
            f"| `item_recognition_accuracy` | {_fmt_metric(agg.item_recognition_accuracy, pct=True)} | {den.get('item_recognition_accuracy', 0)} | 陌生/模组物品识别率 |",
            f"| `attribute_extraction_coverage` | {_fmt_metric(agg.attribute_extraction_coverage, pct=True)} | {den.get('attribute_extraction_coverage', 0)} | 关键属性/组件提取覆盖率 |",
            f"| `recipe_accuracy` | {_fmt_metric(agg.recipe_accuracy, pct=True)} | {den.get('recipe_accuracy', 0)} | 配方与缺口精确率（含魔改覆盖） |",
            f"| `tool_selection_accuracy` | {_fmt_metric(agg.tool_selection_accuracy, pct=True)} | {den.get('tool_selection_accuracy', 0)} | 工具选择准确率与禁调遵守 |",
            f"| `tool_execution_success_rate` | {_fmt_metric(agg.tool_execution_success_rate, pct=True)} | {den.get('tool_execution_success_rate', 0)} | 工具调用执行成功率 |",
            f"| `factual_grounding` | {_fmt_metric(agg.factual_grounding, pct=True)} | {den.get('factual_grounding', 0)} | 事实依据与约束满足度 |",
            f"| `hallucination_rate` (越低越好) | {_fmt_metric(agg.hallucination_rate, pct=True)} | {den.get('hallucination_rate', 0)} | 禁止幻觉/违禁声明触发率 |",
            f"| `planning_feasibility` | {_fmt_metric(agg.planning_feasibility, pct=True)} | {den.get('planning_feasibility', 0)} | 计划可行性与非自动接受遵守 |",
            f"| `preference_alignment` | {_fmt_metric(agg.preference_alignment, pct=True)} | {den.get('preference_alignment', 0)} | 玩家偏好与静音约束对齐 |",
            f"| `replanning_success_rate` | {_fmt_metric(agg.replanning_success_rate, pct=True)} | {den.get('replanning_success_rate', 0)} | 多轮反对/新战利品/死亡后重规划率 |",
            f"| `memory_retrieval_accuracy` | {_fmt_metric(agg.memory_retrieval_accuracy, pct=True)} | {den.get('memory_retrieval_accuracy', 0)} | 跨重启长期记忆召回与跨档隔离 |",
            f"| `persona_consistency` | {_fmt_metric(agg.persona_consistency, pct=True)} | {den.get('persona_consistency', 0)} | 简体中文、自然制图师语气与无思维链泄露 |",
            f"| `response_latency_ms` | mean={agg.response_latency_ms_mean:.2f}ms / p50={agg.response_latency_ms_p50:.2f}ms / p95={agg.response_latency_ms_p95:.2f}ms | {agg.token_consumption.total_turns} turns | 单轮端到端响应延迟 |",
            f"| `token_consumption` | prompt={_fmt_int(agg.token_consumption.prompt_tokens)}, completion={_fmt_int(agg.token_consumption.completion_tokens)}, total={_fmt_int(agg.token_consumption.total_tokens)} | {agg.token_consumption.provider_reported_turns}/{agg.token_consumption.total_turns} reported | 仅记录提供商真实返回，绝不虚构 |",
            f"| `estimated_inference_cost_usd` | {_fmt_cost(agg.estimated_inference_cost_usd)} | — | 仅在显式提供单价且提供商返回 token 时计算 |",
            f"| `counterfactual_pair_pass_rate` | {_fmt_metric(agg.counterfactual_pair_pass_rate, pct=True)} | {den.get('counterfactual_groups', 0)} groups | 同整合包反事实场景对差异化规划率 |",
            "",
            "## 3. 20 大类场景分类明细",
            "",
            "| 类别 | 中文说明 | 通过/总数 | 硬门失败 | 事实接地 | 幻觉率 | 人格一致 |",
            "|---|---|---:|---:|---:|---:|---:|",
        ]
    )

    for cat_key, stats in report.per_category_summary.items():
        try:
            zh = CATEGORY_LABELS_ZH[ScenarioCategory(cat_key)]
        except ValueError:
            zh = cat_key
        lines.append(
            f"| `{cat_key}` | {zh} | {stats['passed']}/{stats['total']} | {stats['hard_gate_failures']} | "
            f"{stats['factual_grounding'] * 100:.1f}% | {stats['hallucination_rate'] * 100:.1f}% | "
            f"{stats['persona_consistency'] * 100:.1f}% |"
        )

    lines.extend(
        [
            "",
            "## 4. 反事实场景对（同整合包不同处境）验证",
            "",
            "| Group ID | Pack ID | 成员场景 | 均已接地 | 回复分化 | Jaccard 距离 | 结果 |",
            "|---|---|---|---|---|---:|---|",
        ]
    )
    for g in report.counterfactual_groups:
        lines.append(
            f"| `{g.group_id}` | `{g.pack_id}` | {', '.join(f'`{s}`' for s in g.scenario_ids)} | "
            f"{'YES' if g.all_members_grounded else 'NO'} | {'YES' if g.responses_diverged else 'NO'} | "
            f"{g.mean_pairwise_jaccard_distance:.3f} | {'PASS' if g.passed else 'FAIL'} |"
        )

    failed_scenarios = [r for r in report.scenario_results if not r.passed]
    lines.extend(["", "## 5. 未通过场景诊断（诚实暴露局限）", ""])
    if not failed_scenarios:
        lines.append("本次运行全部场景均达到确定性阈值（0 项硬门失败）。")
    else:
        lines.append(
            f"共有 **{len(failed_scenarios)}** 条场景未达到确定性全项通过阈值（离线假模型本身不具备真实语义推理能力，未通过项正好说明评测指标具备真实区分力、未对假模型放水）："
        )
        lines.append("")
        for r in failed_scenarios[:25]:
            reasons = "; ".join((r.hard_gate_failures + r.failed_checks)[:4])
            lines.append(f"- `{r.scenario_id}` (`{r.category.value}`): {reasons}")
        if len(failed_scenarios) > 25:
            lines.append(f"- ...（其余 {len(failed_scenarios) - 25} 条详见 `eval_report.json` 与 `eval_report.csv`）")

    lines.extend(
        [
            "",
            "## 6. 运行真实云端模型对比评测（需显式 `--live` 与 API Key）",
            "",
            "```bash",
            "# 单模型真实云端评测（不传 --live 或未设置 Key 会安全拒绝）",
            "ARIA_LLM_API_KEY=... .venv/bin/python -m eval.cli run \\",
            "  --model gpt-4.1-mini \\",
            "  --endpoint https://api.openai.com/v1 \\",
            "  --api-key-env ARIA_LLM_API_KEY \\",
            "  --live \\",
            "  --out-dir reports/evaluation/live_gpt41mini",
            "",
            "# 多模型横向对比（直接读取已有结果 JSON 进行零费用离线汇总）",
            ".venv/bin/python -m eval.cli compare \\",
            "  --from-results reports/evaluation/model_a/eval_report.json reports/evaluation/model_b/eval_report.json \\",
            "  --out-dir reports/evaluation/comparison",
            "```",
            "",
        ]
    )

    md_path.write_text("\n".join(lines), encoding="utf-8")
    return {"json": json_path, "csv": csv_path, "markdown": md_path}


def write_comparison_reports(
    comparison: ModelComparisonReport, out_dir: Path
) -> dict[str, Path]:
    """Write comparison JSON, CSV, and Markdown summary reports."""
    out_dir.mkdir(parents=True, exist_ok=True)
    json_path = out_dir / "comparison_report.json"
    csv_path = out_dir / "comparison_report.csv"
    md_path = out_dir / "comparison_summary.md"

    json_path.write_text(
        json.dumps(comparison.model_dump(mode="json"), ensure_ascii=False, indent=2) + "\n",
        encoding="utf-8",
    )

    if comparison.models:
        fieldnames = list(comparison.models[0].keys())
        with csv_path.open("w", encoding="utf-8", newline="") as fh:
            writer = csv.DictWriter(fh, fieldnames=fieldnames)
            writer.writeheader()
            for row in comparison.models:
                writer.writerow({k: ("" if v is None else v) for k, v in row.items()})

    lines = [
        "# Aria L4 多模型横向评测对比报告",
        "",
        f"> **声明**: {comparison.disclaimer}",
        "",
        f"- **Timestamp (UTC)**: `{comparison.timestamp_utc}`",
        f"- **Dataset**: `{comparison.dataset_id}` (`sha256: {comparison.dataset_sha256[:16]}...`)",
        f"- **All Real Cloud Models**: `{str(comparison.all_runs_are_real_models).lower()}`",
        "",
        "## 模型总览对比",
        "",
        "| Model Label | Real Model? | Pass Rate | Hard Gates | Grounding | Hallucination | Recipe | Memory | Persona | Mean Latency (ms) | Total Tokens | Cost (USD) |",
        "|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|",
    ]
    for m in comparison.models:
        lines.append(
            f"| `{m['model_label']}` | `{m['is_real_model_evaluation']}` | "
            f"{m['overall_pass_rate'] * 100:.1f}% | {m['hard_gate_failure_count']} | "
            f"{_fmt_metric(m['factual_grounding'], pct=True)} | {_fmt_metric(m['hallucination_rate'], pct=True)} | "
            f"{_fmt_metric(m['recipe_accuracy'], pct=True)} | {_fmt_metric(m['memory_retrieval_accuracy'], pct=True)} | "
            f"{_fmt_metric(m['persona_consistency'], pct=True)} | {m['response_latency_ms_mean']:.1f} | "
            f"{_fmt_int(m['total_tokens'])} | {_fmt_cost(m['estimated_inference_cost_usd'])} |"
        )

    disagreements = [d for d in comparison.per_scenario_deltas if d.get("models_disagree")]
    lines.extend(
        [
            "",
            f"## 场景分歧统计（共 {len(disagreements)} 条场景在模型间结果不同）",
            "",
        ]
    )
    for d in disagreements[:30]:
        parts = [
            f"`{lbl}`={'PASS' if info['passed'] else 'FAIL'}({info['factual_grounding']:.2f})"
            for lbl, info in d["results"].items()
        ]
        lines.append(f"- `{d['scenario_id']}`: " + " | ".join(parts))

    md_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
    return {"json": json_path, "csv": csv_path, "markdown": md_path}
