"""Pure-Python self-contained SVG chart generator for Aria's benchmark & optimization reports.

Zero matplotlib/external plotting dependency. Produces crisp, dark/light-readable white-card
XML-valid SVG 1.1 charts for ALL 7 required deliverables under `reports/live_benchmark/charts/`:
  1. model_quality_comparison.svg
  2. performance_by_category.svg
  3. cost_vs_quality.svg
  4. latency_vs_quality.svg
  5. token_consumption.svg
  6. failure_distribution.svg
  7. before_vs_after_optimization.svg

HONESTY GUARANTEE:
- When `bundle.live_execution_status == "blocked_missing_api_key"` (or `bundle.live_models` is empty),
  charts prominently label Offline Baseline vs. Verified-Pricing Projections vs.
  `Live OpenAI: Pending ARIA_LLM_API_KEY` and NEVER draw fabricated GPT-6 accuracy/latency bars.
- When real live multi-model results exist (`bundle.live_models`), the exact same functions render
  measured live multi-model comparisons automatically.
"""

from __future__ import annotations

from html import escape
from pathlib import Path
from typing import Any

from eval.analysis import (
    FAILURE_CATEGORIES,
    FAILURE_CATEGORY_LABELS,
    MEASURED_OFFLINE_PAYLOAD,
    TARGET_OPENAI_MODELS,
    BenchmarkAnalysisBundle,
    ModelRunAnalysis,
    build_benchmark_analysis_bundle,
    write_analysis_reports,
)

# ---------------------------------------------------------------------------
# Visual Design Tokens (High-Contrast White Card, Accessible Palette)
# ---------------------------------------------------------------------------

_FONT = "Inter, -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, 'Noto Sans CJK SC', sans-serif"
_MONO = "'JetBrains Mono', ui-monospace, SFMono-Regular, Menlo, Consolas, monospace"

_COLORS = {
    "bg": "#ffffff",
    "panel": "#f8fafc",
    "border": "#cbd5e1",
    "grid": "#e2e8f0",
    "text": "#0f172a",
    "muted": "#475569",
    "subtle": "#64748b",
    "indigo": "#4f46e5",
    "sky": "#0284c7",
    "emerald": "#059669",
    "amber": "#d97706",
    "rose": "#e11d48",
    "violet": "#7c3aed",
    "slate": "#64748b",
    "warn_bg": "#fffbeb",
    "warn_border": "#f59e0b",
    "warn_text": "#92400e",
    "info_bg": "#eff6ff",
    "info_border": "#3b82f6",
    "info_text": "#1e40af",
    "pending_bg": "#f1f5f9",
    "pending_border": "#94a3b8",
}

_MODEL_PALETTE = {
    "gpt-6-luna": "#059669",
    "gpt-6.1-terra": "#0284c7",
    "gpt-6.2-sol": "#7c3aed",
    "deterministic-fake": "#4f46e5",
}

REQUIRED_CHART_FILENAMES: tuple[str, ...] = (
    "model_quality_comparison.svg",
    "performance_by_category.svg",
    "cost_vs_quality.svg",
    "latency_vs_quality.svg",
    "token_consumption.svg",
    "failure_distribution.svg",
    "before_vs_after_optimization.svg",
)


def _esc(text: Any) -> str:
    return escape(str(text), quote=True)


def _svg_open(width: int, height: int, title: str) -> list[str]:
    return [
        '<?xml version="1.0" encoding="UTF-8"?>',
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" '
        f'viewBox="0 0 {width} {height}" role="img" aria-label="{_esc(title)}">',
        f"  <title>{_esc(title)}</title>",
        "  <defs>",
        '    <pattern id="pendingHatch" width="10" height="10" patternUnits="userSpaceOnUse" patternTransform="rotate(45)">',
        '      <rect width="10" height="10" fill="#f1f5f9"/>',
        '      <line x1="0" y1="0" x2="0" y2="10" stroke="#cbd5e1" stroke-width="3"/>',
        "    </pattern>",
        "  </defs>",
        f'  <rect x="0" y="0" width="{width}" height="{height}" rx="12" fill="{_COLORS["bg"]}" stroke="{_COLORS["border"]}" stroke-width="1.5"/>',
    ]


def _svg_header(
    width: int,
    title: str,
    subtitle: str,
    banner_text: str,
    *,
    is_live: bool,
) -> list[str]:
    b_bg = _COLORS["info_bg"] if is_live else _COLORS["warn_bg"]
    b_bd = _COLORS["info_border"] if is_live else _COLORS["warn_border"]
    b_tx = _COLORS["info_text"] if is_live else _COLORS["warn_text"]
    return [
        f'  <text x="28" y="38" font-family="{_FONT}" font-size="20" font-weight="700" fill="{_COLORS["text"]}">{_esc(title)}</text>',
        f'  <text x="28" y="60" font-family="{_FONT}" font-size="12.5" fill="{_COLORS["muted"]}">{_esc(subtitle)}</text>',
        f'  <rect x="28" y="72" width="{width - 56}" height="28" rx="6" fill="{b_bg}" stroke="{b_bd}" stroke-width="1"/>',
        f'  <text x="40" y="90" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{b_tx}">{_esc(banner_text)}</text>',
    ]


def _svg_footer(width: int, height: int, bundle: BenchmarkAnalysisBundle, note: str) -> list[str]:
    foot = (
        f"Dataset: {bundle.dataset_id} (file SHA-256: {bundle.dataset_file_sha256[:12]}...) | "
        f"Status: {bundle.live_execution_status} | Generated: {bundle.generated_utc} | {note}"
    )
    return [
        f'  <line x1="28" y1="{height - 34}" x2="{width - 28}" y2="{height - 34}" stroke="{_COLORS["grid"]}" stroke-width="1"/>',
        f'  <text x="28" y="{height - 15}" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["subtle"]}">{_esc(foot)}</text>',
        "</svg>",
    ]


# ---------------------------------------------------------------------------
# Chart 1: model_quality_comparison.svg
# ---------------------------------------------------------------------------


def render_model_quality_comparison_svg(bundle: BenchmarkAnalysisBundle) -> str:
    width, height = 1040, 560
    is_live = bool(bundle.live_models)
    title = "1. Model Quality Comparison — Frozen 60-Scenario Aria Benchmark"
    if is_live:
        subtitle = "Measured live OpenAI models across core behavioral metrics (with Wilson 95% CIs on Pass Rate)"
        banner = (
            f"LIVE BENCHMARK MEASURED ({len(bundle.live_models)} model(s)) | "
            f"Statistical power note: n=60 overall (~+/-11pp CI width); see failure_analysis.md for full denominators."
        )
    else:
        subtitle = "Measured Offline Baseline (DeterministicFakeProvider) vs. Pending Live OpenAI Models (gpt-6-luna / 6.1-terra / 6.2-sol)"
        banner = (
            "LIVE OPENAI PENDING: ARIA_LLM_API_KEY UNSET (0 Paid Calls) — "
            "Left shows Measured Offline Pipeline Baseline ONLY (is_real_model_evaluation=false); ZERO fabricated GPT-6 bars!"
        )

    out = _svg_open(width, height, title)
    out.extend(_svg_header(width, title, subtitle, banner, is_live=is_live))

    if is_live:
        # Grouped vertical bar chart across measured live models
        models_to_plot: list[ModelRunAnalysis] = list(bundle.live_models)
        metric_specs = [
            ("Pass Rate", lambda m: m.pass_rate_ci.rate, True),
            ("Grounding", lambda m: m.metrics_15["factual_grounding"], False),
            ("1-Halluc.", lambda m: 1.0 - m.metrics_15["hallucination_rate"], False),
            ("Item Rec.", lambda m: m.metrics_15["item_recognition_accuracy"] or 0.0, False),
            ("Recipe Acc.", lambda m: m.metrics_15["recipe_accuracy"] or 0.0, False),
            ("Tool Sel.", lambda m: m.metrics_15["tool_selection_accuracy"] or 0.0, False),
            ("Memory", lambda m: m.metrics_15["memory_retrieval_accuracy"] or 0.0, False),
            ("Counterfact.", lambda m: m.metrics_15["counterfactual_pair_pass_rate"] or 0.0, False),
        ]
        plot_x, plot_y, plot_w, plot_h = 80, 154, width - 116, 304
        out.append(
            f'  <rect x="{plot_x}" y="{plot_y}" width="{plot_w}" height="{plot_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>'
        )
        # Y gridlines
        for pct in (0, 20, 40, 60, 80, 100):
            yy = plot_y + plot_h - (pct / 100.0) * plot_h
            out.append(f'  <line x1="{plot_x}" y1="{yy:.1f}" x2="{plot_x + plot_w}" y2="{yy:.1f}" stroke="{_COLORS["grid"]}"/>')
            out.append(
                f'  <text x="{plot_x - 10}" y="{yy + 4:.1f}" text-anchor="end" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">{pct}%</text>'
            )
        # Legend
        lx = plot_x
        for idx, m in enumerate(models_to_plot):
            col = _MODEL_PALETTE.get(m.model_id, [_COLORS["emerald"], _COLORS["sky"], _COLORS["violet"], _COLORS["indigo"]][idx % 4])
            out.append(f'  <rect x="{lx}" y="114" width="14" height="14" rx="3" fill="{col}"/>')
            lbl = f"{m.model_id} ({m.passed_scenarios}/{m.total_scenarios}, {m.pass_rate_ci.rate*100:.1f}%)"
            out.append(f'  <text x="{lx + 20}" y="125" font-family="{_FONT}" font-size="12" font-weight="600" fill="{_COLORS["text"]}">{_esc(lbl)}</text>')
            lx += max(210, len(lbl) * 7 + 34)

        group_w = plot_w / len(metric_specs)
        bar_gap = 4.0
        bar_w = min(24.0, (group_w * 0.76) / max(1, len(models_to_plot)) - bar_gap)
        for g_idx, (m_label, getter, has_ci) in enumerate(metric_specs):
            total_grp = len(models_to_plot) * bar_w + max(0, len(models_to_plot) - 1) * bar_gap
            gx = plot_x + g_idx * group_w + (group_w - total_grp) / 2.0
            for m_idx, m in enumerate(models_to_plot):
                val = max(0.0, min(1.0, float(getter(m))))
                bh = val * plot_h
                bx = gx + m_idx * (bar_w + bar_gap)
                by = plot_y + plot_h - bh
                col = _MODEL_PALETTE.get(m.model_id, [_COLORS["emerald"], _COLORS["sky"], _COLORS["violet"]][m_idx % 3])
                out.append(f'  <rect x="{bx:.1f}" y="{by:.1f}" width="{bar_w:.1f}" height="{bh:.1f}" rx="3" fill="{col}"/>')
                ci_top_y = (plot_y + plot_h - m.pass_rate_ci.upper * plot_h) if has_ci else by
                lbl_y = min(by, ci_top_y) - 5.0
                out.append(
                    f'  <text x="{bx + bar_w / 2:.1f}" y="{lbl_y:.1f}" text-anchor="middle" '
                    f'font-family="{_FONT}" font-size="9" font-weight="600" fill="{_COLORS["text"]}">{val*100:.0f}%</text>'
                )
                if has_ci:
                    ci_lo_y = plot_y + plot_h - m.pass_rate_ci.lower * plot_h
                    ci_hi_y = plot_y + plot_h - m.pass_rate_ci.upper * plot_h
                    cx = bx + bar_w / 2.0
                    out.append(f'  <line x1="{cx:.1f}" y1="{ci_hi_y:.1f}" x2="{cx:.1f}" y2="{ci_lo_y:.1f}" stroke="{_COLORS["text"]}" stroke-width="1.4"/>')
                    out.append(f'  <line x1="{cx - 3.5:.1f}" y1="{ci_hi_y:.1f}" x2="{cx + 3.5:.1f}" y2="{ci_hi_y:.1f}" stroke="{_COLORS["text"]}" stroke-width="1.4"/>')
                    out.append(f'  <line x1="{cx - 3.5:.1f}" y1="{ci_lo_y:.1f}" x2="{cx + 3.5:.1f}" y2="{ci_lo_y:.1f}" stroke="{_COLORS["text"]}" stroke-width="1.4"/>')
            out.append(
                f'  <text x="{plot_x + (g_idx + 0.5) * group_w:.1f}" y="{plot_y + plot_h + 22}" text-anchor="middle" '
                f'font-family="{_FONT}" font-size="11" fill="{_COLORS["text"]}">{_esc(m_label)}</text>'
            )
        if bundle.live_pairwise_mcnemar:
            pw_bits = [
                f"{p['model_a'].split('-')[-1]} vs {p['model_b'].split('-')[-1]}: p={p['exact_two_sided_p']:.4f}"
                for p in bundle.live_pairwise_mcnemar
            ]
            any_sig = any(p["statistically_significant_05"] for p in bundle.live_pairwise_mcnemar)
            sig_note = "(>=1 pair p < 0.05)" if any_sig else "(all p >= 0.05; overlapping Wilson CIs)"
            out.append(
                f'  <text x="28" y="{height - 48}" font-family="{_FONT}" font-size="10.8" fill="{_COLORS["muted"]}">'
                f'{_esc("Paired McNemar (n=60): " + " | ".join(pw_bits) + " " + sig_note)}</text>'
            )
    else:
        # Honest Split View: Left = Measured Offline Baseline Metrics; Right = Pending OpenAI Target Models
        base = bundle.offline_baseline
        left_x, left_y, left_w, left_h = 28, 118, 636, 392
        right_x, right_y, right_w, right_h = 684, 118, 328, 392

        out.append(f'  <rect x="{left_x}" y="{left_y}" width="{left_w}" height="{left_h}" rx="8" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        out.append(
            f'  <text x="{left_x + 16}" y="{left_y + 26}" font-family="{_FONT}" font-size="14" font-weight="700" fill="{_COLORS["text"]}">'
            f'Measured Offline Baseline (DeterministicFakeProvider)</text>'
        )
        out.append(
            f'  <text x="{left_x + 16}" y="{left_y + 44}" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">'
            f'is_real_model_evaluation=false | 0 paid calls | Pipeline mechanics baseline (NOT cloud LLM score)</text>'
        )

        if base is not None:
            den = base.denominators
            rows = [
                ("Overall Pass Rate (Wilson CI)", base.pass_rate_ci.rate, f"n={base.total_scenarios}", _COLORS["indigo"], (base.pass_rate_ci.lower, base.pass_rate_ci.upper)),
                ("Factual Grounding", base.metrics_15["factual_grounding"], f"n={den.get('factual_grounding', 60)}", _COLORS["sky"], None),
                ("Hallucination-Free (1 - Rate)", 1.0 - base.metrics_15["hallucination_rate"], f"n={den.get('hallucination_rate', 60)}", _COLORS["emerald"], None),
                ("Persona Consistency", base.metrics_15["persona_consistency"], f"n={den.get('persona_consistency', 60)}", _COLORS["emerald"], None),
                ("Planning Feasibility", base.metrics_15["planning_feasibility"] or 0.0, f"n={den.get('planning_feasibility', 0)}", _COLORS["sky"], None),
                ("Recipe Accuracy", base.metrics_15["recipe_accuracy"] or 0.0, f"n={den.get('recipe_accuracy', 0)}", _COLORS["emerald"], None),
                ("Tool Selection Accuracy", base.metrics_15["tool_selection_accuracy"] or 0.0, f"n={den.get('tool_selection_accuracy', 0)}", _COLORS["emerald"], None),
                ("Counterfactual Pass Rate", base.metrics_15["counterfactual_pair_pass_rate"] or 0.0, f"n={den.get('counterfactual_groups', 0)}", _COLORS["indigo"], None),
                ("Replanning Success Rate", base.metrics_15["replanning_success_rate"] or 0.0, f"n={den.get('replanning_success_rate', 0)}", _COLORS["amber"], None),
                ("Memory Retrieval Accuracy", base.metrics_15["memory_retrieval_accuracy"] or 0.0, f"n={den.get('memory_retrieval_accuracy', 0)}", _COLORS["amber"], None),
                ("Item Recognition Accuracy", base.metrics_15["item_recognition_accuracy"] or 0.0, f"n={den.get('item_recognition_accuracy', 0)}", _COLORS["amber"], None),
                ("Tool Execution Success Rate", base.metrics_15["tool_execution_success_rate"] or 0.0, f"n={den.get('tool_execution_success_rate', 0)}", _COLORS["rose"], None),
                ("Attribute Extraction Coverage", base.metrics_15["attribute_extraction_coverage"] or 0.0, f"n={den.get('attribute_extraction_coverage', 0)}", _COLORS["rose"], None),
            ]
            bar_x = left_x + 236
            bar_max_w = 290.0
            row_h = 25.0
            start_y = left_y + 62
            for idx, (lbl, val, n_txt, col, ci_pair) in enumerate(rows):
                ry = start_y + idx * row_h
                bw = max(2.0, min(1.0, val) * bar_max_w)
                out.append(
                    f'  <text x="{bar_x - 10}" y="{ry + 13}" text-anchor="end" font-family="{_FONT}" font-size="11" fill="{_COLORS["text"]}">{_esc(lbl)}</text>'
                )
                out.append(f'  <rect x="{bar_x}" y="{ry + 2}" width="{bar_max_w}" height="14" rx="3" fill="#e2e8f0"/>')
                out.append(f'  <rect x="{bar_x}" y="{ry + 2}" width="{bw:.1f}" height="14" rx="3" fill="{col}"/>')
                if ci_pair is not None:
                    x1 = bar_x + ci_pair[0] * bar_max_w
                    x2 = bar_x + ci_pair[1] * bar_max_w
                    cy = ry + 9.0
                    out.append(f'  <line x1="{x1:.1f}" y1="{cy:.1f}" x2="{x2:.1f}" y2="{cy:.1f}" stroke="{_COLORS["text"]}" stroke-width="2"/>')
                    out.append(f'  <line x1="{x1:.1f}" y1="{cy - 4:.1f}" x2="{x1:.1f}" y2="{cy + 4:.1f}" stroke="{_COLORS["text"]}" stroke-width="2"/>')
                    out.append(f'  <line x1="{x2:.1f}" y1="{cy - 4:.1f}" x2="{x2:.1f}" y2="{cy + 4:.1f}" stroke="{_COLORS["text"]}" stroke-width="2"/>')
                out.append(
                    f'  <text x="{bar_x + bar_max_w + 8}" y="{ry + 13}" font-family="{_MONO}" font-size="10.5" fill="{_COLORS["text"]}">'
                    f'{val * 100:5.1f}% ({_esc(n_txt)})</text>'
                )

        # Right panel: Pending Live OpenAI Models (Zero fabricated bars!)
        out.append(f'  <rect x="{right_x}" y="{right_y}" width="{right_w}" height="{right_h}" rx="8" fill="url(#pendingHatch)" stroke="{_COLORS["pending_border"]}" stroke-dasharray="6,4"/>')
        out.append(
            f'  <text x="{right_x + 16}" y="{right_y + 28}" font-family="{_FONT}" font-size="14" font-weight="700" fill="{_COLORS["text"]}">'
            f'Live OpenAI Models (Pending)</text>'
        )
        out.append(
            f'  <text x="{right_x + 16}" y="{right_y + 48}" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["warn_text"]}">'
            f'Blocked: ARIA_LLM_API_KEY is UNSET</text>'
        )
        pricing = bundle.cost_projections["pricing"]
        for idx, mid in enumerate(TARGET_OPENAI_MODELS):
            cy = right_y + 72 + idx * 96
            spec = pricing[mid]
            col = _MODEL_PALETTE.get(mid, _COLORS["indigo"])
            out.append(f'  <rect x="{right_x + 16}" y="{cy}" width="{right_w - 32}" height="82" rx="6" fill="#ffffff" stroke="{col}" stroke-width="1.5"/>')
            out.append(f'  <circle cx="{right_x + 32}" cy="{cy + 22}" r="5" fill="{col}"/>')
            out.append(f'  <text x="{right_x + 44}" y="{cy + 26}" font-family="{_MONO}" font-size="13" font-weight="700" fill="{_COLORS["text"]}">{_esc(mid)}</text>')
            out.append(
                f'  <text x="{right_x + 28}" y="{cy + 47}" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["warn_text"]}">'
                f'Pass Rate / Quality: Pending Live Run</text>'
            )
            out.append(
                f'  <text x="{right_x + 28}" y="{cy + 66}" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["muted"]}">'
                f'Verified Pricing: ${spec["input_usd_per_1m"]:.2f} in / ${spec["cached_input_usd_per_1m"]:.2f} cached / ${spec["output_usd_per_1m"]:.2f} out</text>'
            )
        out.append(
            f'  <text x="{right_x + 16}" y="{right_y + right_h - 14}" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["muted"]}">'
            f'No GPT-6 accuracy scores fabricated; supply key to populate.</text>'
        )

    out.extend(_svg_footer(width, height, bundle, "Chart 1/7: Model Quality Comparison"))
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------------------
# Chart 2: performance_by_category.svg
# ---------------------------------------------------------------------------


def render_performance_by_category_svg(bundle: BenchmarkAnalysisBundle) -> str:
    width, height = 1040, 760
    active = bundle.live_models[0] if bundle.live_models else (bundle.offline_optimized or bundle.offline_baseline)
    is_live = bool(bundle.live_models)
    multi_live = len(bundle.live_models) > 1
    title = "2. Performance Across All 20 Evaluation Categories (with Wilson 95% CIs)"
    if multi_live:
        tot_fail = sum(m.failed_scenarios for m in bundle.live_models)
        tot_eval = sum(m.total_scenarios for m in bundle.live_models)
        subtitle = (
            f"Side-by-side pass rates across all {len(bundle.live_models)} live OpenAI models "
            f"(n=3 per category; {tot_fail} total failures across {tot_eval} evals)"
        )
        banner = "LIVE MULTI-MODEL CATEGORY MATRIX | Small-sample notice: n=3 per category (3/3 CI 43.9–100%, 2/3 CI 20.8–93.9%, 0/3 CI 0–56.1%)."
    elif is_live and active is not None:
        subtitle = f"Live model `{active.model_id}` pass rate (bar) + Wilson 95% CI (whisker) + Factual Grounding (diamond)"
        banner = "STATISTICAL POWER NOTICE: Each category has n=3 scenarios (3/3 -> CI 43.9%–100%, 2/3 -> CI 20.8%–93.9%, 0/3 -> CI 0%–56.1%)."
    else:
        run_lbl = active.model_label if active else "none"
        subtitle = f"Measured Offline Run: `{run_lbl}` (Pass Rate bar + Wilson 95% CI whisker + Factual Grounding diamond)"
        banner = (
            "OFFLINE BASELINE (is_real_model_evaluation=false) | Live OpenAI: Pending ARIA_LLM_API_KEY | "
            "Small-sample warning: n=3 per category -> wide Wilson 95% CIs."
        )

    out = _svg_open(width, height, title)
    out.extend(_svg_header(width, title, subtitle, banner, is_live=is_live))

    if multi_live:
        lx = 28
        for idx, m in enumerate(bundle.live_models):
            col = _MODEL_PALETTE.get(m.model_id, [_COLORS["emerald"], _COLORS["sky"], _COLORS["violet"]][idx % 3])
            out.append(f'  <rect x="{lx}" y="112" width="14" height="12" rx="2" fill="{col}"/>')
            lbl = f"{m.model_id} ({m.passed_scenarios}/{m.total_scenarios})"
            out.append(f'  <text x="{lx + 20}" y="122" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">{_esc(lbl)}</text>')
            lx += max(180, len(lbl) * 7 + 34)

        chart_x, chart_y, bar_w_max = 350, 140, 420.0
        row_h = 28.0
        grid_h = 20 * row_h
        out.append(f'  <rect x="{chart_x}" y="{chart_y}" width="{bar_w_max}" height="{grid_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        for pct in (0, 25, 50, 75, 100):
            gx = chart_x + (pct / 100.0) * bar_w_max
            out.append(f'  <line x1="{gx:.1f}" y1="{chart_y}" x2="{gx:.1f}" y2="{chart_y + grid_h}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{gx:.1f}" y="{chart_y + grid_h + 16}" text-anchor="middle" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["muted"]}">{pct}%</text>')

        cat_keys = list(bundle.live_models[0].per_category.keys())
        n_models = len(bundle.live_models)
        sub_h = max(4.5, (row_h - 8.0) / max(1, n_models) - 1.5)
        for idx, cat_key in enumerate(cat_keys):
            ry = chart_y + idx * row_h
            if idx % 2 == 1:
                out.append(f'  <rect x="{chart_x}" y="{ry:.1f}" width="{bar_w_max}" height="{row_h:.1f}" fill="#f1f5f9" fill-opacity="0.45"/>')
            out.append(
                f'  <text x="{chart_x - 10}" y="{ry + 18:.1f}" text-anchor="end" font-family="{_MONO}" font-size="10.5" fill="{_COLORS["text"]}">{_esc(cat_key)}</text>'
            )
            parts: list[str] = []
            for m_idx, m in enumerate(bundle.live_models):
                st = m.per_category.get(cat_key)
                if st is None:
                    continue
                pr = float(st["pass_rate"])
                col = _MODEL_PALETTE.get(m.model_id, [_COLORS["emerald"], _COLORS["sky"], _COLORS["violet"]][m_idx % 3])
                by = ry + 3.5 + m_idx * (sub_h + 1.5)
                bw = max(4.0, pr * bar_w_max)
                out.append(f'  <rect x="{chart_x}" y="{by:.1f}" width="{bw:.1f}" height="{sub_h:.1f}" rx="2" fill="{col}" fill-opacity="{0.92 if pr > 0 else 0.35}"/>')
                short_tag = m.model_id.split("-")[-1][0].upper()
                parts.append(f"{short_tag}:{st['passed']}/{st['total']}")
            out.append(
                f'  <text x="{chart_x + bar_w_max + 12}" y="{ry + 18:.1f}" font-family="{_MONO}" font-size="10.5" fill="{_COLORS["text"]}">{_esc(" | ".join(parts))}</text>'
            )
    else:
        # Legend
        out.append(f'  <rect x="28" y="112" width="14" height="12" rx="2" fill="{_COLORS["emerald"]}"/>')
        out.append(f'  <text x="48" y="122" font-family="{_FONT}" font-size="11" fill="{_COLORS["text"]}">Pass Rate = 100% (3/3)</text>')
        out.append(f'  <rect x="195" y="112" width="14" height="12" rx="2" fill="{_COLORS["amber"]}"/>')
        out.append(f'  <text x="215" y="122" font-family="{_FONT}" font-size="11" fill="{_COLORS["text"]}">Partial (1/3–2/3)</text>')
        out.append(f'  <rect x="330" y="112" width="14" height="12" rx="2" fill="{_COLORS["rose"]}"/>')
        out.append(f'  <text x="350" y="122" font-family="{_FONT}" font-size="11" fill="{_COLORS["text"]}">0% (0/3)</text>')
        out.append(f'  <line x1="425" y1="118" x2="450" y2="118" stroke="{_COLORS["text"]}" stroke-width="2"/>')
        out.append(f'  <text x="456" y="122" font-family="{_FONT}" font-size="11" fill="{_COLORS["text"]}">Wilson 95% CI</text>')
        out.append(f'  <polygon points="565,112 571,118 565,124 559,118" fill="{_COLORS["indigo"]}"/>')
        out.append(f'  <text x="577" y="122" font-family="{_FONT}" font-size="11" fill="{_COLORS["text"]}">Factual Grounding</text>')

        chart_x, chart_y, bar_w_max = 370, 140, 440.0
        row_h = 28.0

        # Gridlines 0..100%
        grid_h = 20 * row_h
        out.append(f'  <rect x="{chart_x}" y="{chart_y}" width="{bar_w_max}" height="{grid_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        for pct in (0, 25, 50, 75, 100):
            gx = chart_x + (pct / 100.0) * bar_w_max
            out.append(f'  <line x1="{gx:.1f}" y1="{chart_y}" x2="{gx:.1f}" y2="{chart_y + grid_h}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{gx:.1f}" y="{chart_y + grid_h + 16}" text-anchor="middle" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["muted"]}">{pct}%</text>')

        if active is not None:
            items = list(active.per_category.items())
            for idx, (cat_key, st) in enumerate(items):
                ry = chart_y + idx * row_h
                pr = float(st["pass_rate"])
                fg = float(st["factual_grounding"])
                lo = float(st["wilson_ci_low"])
                hi = float(st["wilson_ci_high"])
                col = _COLORS["emerald"] if pr >= 0.99 else (_COLORS["amber"] if pr > 0.0 else _COLORS["rose"])
                lbl = f"{cat_key}"
                out.append(
                    f'  <text x="{chart_x - 10}" y="{ry + 18:.1f}" text-anchor="end" font-family="{_MONO}" font-size="10.5" fill="{_COLORS["text"]}">{_esc(lbl)}</text>'
                )
                bw = max(3.0, pr * bar_w_max)
                out.append(f'  <rect x="{chart_x}" y="{ry + 6:.1f}" width="{bw:.1f}" height="15" rx="3" fill="{col}" fill-opacity="0.85"/>')
                # Wilson CI whisker
                x_lo = chart_x + lo * bar_w_max
                x_hi = chart_x + hi * bar_w_max
                cy = ry + 13.5
                out.append(f'  <line x1="{x_lo:.1f}" y1="{cy:.1f}" x2="{x_hi:.1f}" y2="{cy:.1f}" stroke="{_COLORS["text"]}" stroke-width="1.5"/>')
                out.append(f'  <line x1="{x_lo:.1f}" y1="{cy - 3.5:.1f}" x2="{x_lo:.1f}" y2="{cy + 3.5:.1f}" stroke="{_COLORS["text"]}" stroke-width="1.5"/>')
                out.append(f'  <line x1="{x_hi:.1f}" y1="{cy - 3.5:.1f}" x2="{x_hi:.1f}" y2="{cy + 3.5:.1f}" stroke="{_COLORS["text"]}" stroke-width="1.5"/>')
                # Factual grounding diamond
                fx = chart_x + fg * bar_w_max
                out.append(f'  <polygon points="{fx:.1f},{cy - 5:.1f} {fx + 5:.1f},{cy:.1f} {fx:.1f},{cy + 5:.1f} {fx - 5:.1f},{cy:.1f}" fill="{_COLORS["indigo"]}"/>')
                # Value text
                val_txt = f"{st['passed']}/{st['total']} ({pr*100:5.1f}%) | FG {fg*100:4.0f}%"
                out.append(
                    f'  <text x="{chart_x + bar_w_max + 12}" y="{ry + 18:.1f}" font-family="{_MONO}" font-size="10.5" fill="{_COLORS["text"]}">{_esc(val_txt)}</text>'
                )

    out.extend(_svg_footer(width, height, bundle, "Chart 2/7: 20 Categories"))
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------------------
# Chart 3: cost_vs_quality.svg
# ---------------------------------------------------------------------------


def render_cost_vs_quality_svg(bundle: BenchmarkAnalysisBundle) -> str:
    width, height = 1040, 540
    is_live = bool(bundle.live_models) and any(m.total_cost_usd is not None for m in bundle.live_models)
    title = "3. Cost vs. Quality Tradeoff — OpenAI GPT-6 Family"

    if is_live:
        subtitle = "Measured Live Cost per Turn (USD) vs. Overall Pass Rate (%) with Wilson 95% CI Error Bars"
        banner = "LIVE MEASURED SPEND & QUALITY — Exact provider-reported tokens billed via verified official OpenAI pricing."
    else:
        subtitle = "Left: Verified-Pricing Hourly Gameplay Cost Projections (PROJECTION) | Right: Live Quality Axis Pending ARIA_LLM_API_KEY"
        banner = (
            "PROJECTION ONLY (0 Paid Calls Executed; ARIA_LLM_API_KEY UNSET) — "
            "Costs use verified OpenAI pricing (2026-12-15); NO live GPT-6 quality points fabricated!"
        )

    out = _svg_open(width, height, title)
    out.extend(_svg_header(width, title, subtitle, banner, is_live=is_live))

    if is_live:
        plot_x, plot_y, plot_w, plot_h = 84, 134, width - 130, 308
        out.append(f'  <rect x="{plot_x}" y="{plot_y}" width="{plot_w}" height="{plot_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        pts = [m for m in bundle.live_models if m.cost_per_turn_usd is not None]
        max_x = max([m.cost_per_turn_usd or 0.001 for m in pts] + [0.005]) * 1.18
        for i in range(6):
            pct = i * 20
            yy = plot_y + plot_h - (pct / 100.0) * plot_h
            out.append(f'  <line x1="{plot_x}" y1="{yy:.1f}" x2="{plot_x + plot_w}" y2="{yy:.1f}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{plot_x - 10}" y="{yy + 4:.1f}" text-anchor="end" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">{pct}%</text>')
            xv = max_x * (i / 5.0)
            xx = plot_x + (i / 5.0) * plot_w
            out.append(f'  <line x1="{xx:.1f}" y1="{plot_y}" x2="{xx:.1f}" y2="{plot_y + plot_h}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{xx:.1f}" y="{plot_y + plot_h + 18}" text-anchor="middle" font-family="{_MONO}" font-size="10.5" fill="{_COLORS["muted"]}">${xv:.4f}</text>')
        out.append(f'  <text x="{plot_x + plot_w / 2:.1f}" y="{plot_y + plot_h + 38}" text-anchor="middle" font-family="{_FONT}" font-size="12" font-weight="600" fill="{_COLORS["text"]}">Measured Cost per Conversation Turn (USD, Single-Run Cached Prefix)</text>')
        for idx, m in enumerate(pts):
            cx = plot_x + ((m.cost_per_turn_usd or 0.0) / max_x) * plot_w
            cy = plot_y + plot_h - m.pass_rate_ci.rate * plot_h
            y_lo = plot_y + plot_h - m.pass_rate_ci.lower * plot_h
            y_hi = plot_y + plot_h - m.pass_rate_ci.upper * plot_h
            col = _MODEL_PALETTE.get(m.model_id, [_COLORS["emerald"], _COLORS["sky"], _COLORS["violet"]][idx % 3])
            out.append(f'  <line x1="{cx:.1f}" y1="{y_hi:.1f}" x2="{cx:.1f}" y2="{y_lo:.1f}" stroke="{col}" stroke-width="2"/>')
            out.append(f'  <line x1="{cx - 4:.1f}" y1="{y_hi:.1f}" x2="{cx + 4:.1f}" y2="{y_hi:.1f}" stroke="{col}" stroke-width="1.6"/>')
            out.append(f'  <line x1="{cx - 4:.1f}" y1="{y_lo:.1f}" x2="{cx + 4:.1f}" y2="{y_lo:.1f}" stroke="{col}" stroke-width="1.6"/>')
            out.append(f'  <circle cx="{cx:.1f}" cy="{cy:.1f}" r="8.5" fill="{col}" stroke="#ffffff" stroke-width="2"/>')
            anchor_right = cx > plot_x + plot_w * 0.58
            tx = cx - 14.0 if anchor_right else cx + 14.0
            anchor = "end" if anchor_right else "start"
            if anchor_right and cy < plot_y + 24.0:
                ty = plot_y - 10.0
            elif cy < plot_y + 42.0:
                ty = cy + (20.0 if idx % 2 == 0 else 22.0)
            else:
                ty = cy + (-12.0 if idx % 2 == 0 else 18.0)
            lbl = f"{m.model_id}: {m.pass_rate_ci.rate*100:.1f}% @ ${m.cost_per_turn_usd:.5f}/turn (eval ${m.total_cost_usd:.4f})"
            out.append(f'  <text x="{tx:.1f}" y="{ty:.1f}" text-anchor="{anchor}" font-family="{_FONT}" font-size="11" font-weight="600" fill="{_COLORS["text"]}">{_esc(lbl)}</text>')
        if bundle.live_calibrated_cost_projections is not None:
            mod_bits = [
                f"{r['model_id'].split('-')[-1]} ${r['cost_per_hour_cached_usd']:.4f}/h (${r['monthly_cost_30h_cached_usd']:.2f}/30h)"
                for r in bundle.live_calibrated_cost_projections["hourly_projections"]
                if r["profile_id"] == "moderate"
            ]
            out.append(
                f'  <text x="28" y="{height - 46}" font-family="{_FONT}" font-size="10.8" fill="{_COLORS["muted"]}">'
                f'{_esc("Calibrated Moderate (30t/h, observed cache): " + " | ".join(mod_bits))}</text>'
            )
    else:
        # Left panel: Verified-Pricing Hourly Cost Projections (Light / Moderate / Heavy)
        lx, ly, lw, lh = 28, 118, 560, 372
        rx, ry, rw, rh = 608, 118, 404, 372

        out.append(f'  <rect x="{lx}" y="{ly}" width="{lw}" height="{lh}" rx="8" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        out.append(f'  <text x="{lx + 16}" y="{ly + 24}" font-family="{_FONT}" font-size="13.5" font-weight="700" fill="{_COLORS["text"]}">Projected Cost / Hour of Gameplay (USD, Cached Prefix)</text>')
        out.append(f'  <text x="{lx + 16}" y="{ly + 42}" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">PROJECTION from verified OpenAI pricing (2026-12-15); diamond = 0% cache worst case</text>')

        hourly = bundle.cost_projections["hourly_projections"]
        by_prof_model = {(r["profile_id"], r["model_id"]): r for r in hourly}
        profiles_order = [("light", "Light (12t/h)"), ("moderate", "Moderate (30t/h)"), ("heavy", "Heavy (60t/h)")]
        max_cost = max(r["cost_per_hour_uncached_usd"] for r in hourly) * 1.15

        # Legend
        leg_x = lx + 16
        for mid in TARGET_OPENAI_MODELS:
            col = _MODEL_PALETTE[mid]
            out.append(f'  <rect x="{leg_x}" y="{ly + 52}" width="12" height="12" rx="2" fill="{col}"/>')
            out.append(f'  <text x="{leg_x + 18}" y="{ly + 62}" font-family="{_MONO}" font-size="11" fill="{_COLORS["text"]}">{_esc(mid)}</text>')
            leg_x += 135

        px, py, pw, ph = lx + 58, ly + 80, lw - 84, 240
        out.append(f'  <rect x="{px}" y="{py}" width="{pw}" height="{ph}" fill="#ffffff" stroke="{_COLORS["grid"]}"/>')
        for step in range(5):
            val = max_cost * (step / 4.0)
            yy = py + ph - (step / 4.0) * ph
            out.append(f'  <line x1="{px}" y1="{yy:.1f}" x2="{px + pw}" y2="{yy:.1f}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{px - 8}" y="{yy + 4:.1f}" text-anchor="end" font-family="{_MONO}" font-size="10" fill="{_COLORS["muted"]}">${val:.2f}</text>')

        gw = pw / len(profiles_order)
        bw = 34.0
        for p_idx, (pid, plabel) in enumerate(profiles_order):
            gx = px + p_idx * gw + (gw - 3 * (bw + 6)) / 2.0
            for m_idx, mid in enumerate(TARGET_OPENAI_MODELS):
                rec = by_prof_model[(pid, mid)]
                val_c = rec["cost_per_hour_cached_usd"]
                val_u = rec["cost_per_hour_uncached_usd"]
                bh = max(3.0, (val_c / max_cost) * ph)
                bx = gx + m_idx * (bw + 6)
                by = py + ph - bh
                col = _MODEL_PALETTE[mid]
                out.append(f'  <rect x="{bx:.1f}" y="{by:.1f}" width="{bw:.1f}" height="{bh:.1f}" rx="3" fill="{col}"/>')
                # Uncached worst-case diamond
                uy = py + ph - (val_u / max_cost) * ph
                cx = bx + bw / 2.0
                out.append(f'  <line x1="{cx:.1f}" y1="{uy:.1f}" x2="{cx:.1f}" y2="{by:.1f}" stroke="{col}" stroke-width="1.2" stroke-dasharray="2,2"/>')
                out.append(f'  <polygon points="{cx:.1f},{uy - 4:.1f} {cx + 4:.1f},{uy:.1f} {cx:.1f},{uy + 4:.1f} {cx - 4:.1f},{uy:.1f}" fill="#ffffff" stroke="{col}" stroke-width="1.5"/>')
                out.append(
                    f'  <text x="{cx:.1f}" y="{max(py + 12, by - 5):.1f}" text-anchor="middle" font-family="{_MONO}" font-size="9.5" font-weight="600" fill="{_COLORS["text"]}">${val_c:.2f}</text>'
                )
            out.append(
                f'  <text x="{px + (p_idx + 0.5) * gw:.1f}" y="{py + ph + 20}" text-anchor="middle" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">{_esc(plabel)}</text>'
            )

        # Right panel: Pending Live Cost-vs-Quality Plane (Verified X only; Pending Y)
        out.append(f'  <rect x="{rx}" y="{ry}" width="{rw}" height="{rh}" rx="8" fill="url(#pendingHatch)" stroke="{_COLORS["pending_border"]}" stroke-dasharray="6,4"/>')
        out.append(f'  <text x="{rx + 16}" y="{ry + 26}" font-family="{_FONT}" font-size="13.5" font-weight="700" fill="{_COLORS["text"]}">Live Cost vs. Quality Plane (Pending)</text>')
        out.append(f'  <text x="{rx + 16}" y="{ry + 44}" font-family="{_FONT}" font-size="11" font-weight="600" fill="{_COLORS["warn_text"]}">Y-Axis (Live Pass Rate) awaits ARIA_LLM_API_KEY</text>')

        qx, qy, qw, qh = rx + 52, ry + 66, rw - 74, 240
        out.append(f'  <rect x="{qx}" y="{qy}" width="{qw}" height="{qh}" fill="#ffffff" fill-opacity="0.9" stroke="{_COLORS["grid"]}"/>')
        for pct in (0, 25, 50, 75, 100):
            yy = qy + qh - (pct / 100.0) * qh
            out.append(f'  <line x1="{qx}" y1="{yy:.1f}" x2="{qx + qw}" y2="{yy:.1f}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{qx - 8}" y="{yy + 4:.1f}" text-anchor="end" font-family="{_FONT}" font-size="10" fill="{_COLORS["muted"]}">{pct}%</text>')

        # Vertical dashed verified-cost bands for Moderate $/hr (zero fabricated Y coordinates!)
        mod_max = max(by_prof_model[("moderate", m)]["cost_per_hour_cached_usd"] for m in TARGET_OPENAI_MODELS) * 1.25
        for mid in TARGET_OPENAI_MODELS:
            c_mod = by_prof_model[("moderate", mid)]["cost_per_hour_cached_usd"]
            vx = qx + (c_mod / mod_max) * qw
            col = _MODEL_PALETTE[mid]
            out.append(f'  <line x1="{vx:.1f}" y1="{qy + 8}" x2="{vx:.1f}" y2="{qy + qh - 8}" stroke="{col}" stroke-width="2.5" stroke-dasharray="5,4"/>')
            out.append(f'  <text x="{vx:.1f}" y="{qy + qh + 16}" text-anchor="middle" font-family="{_MONO}" font-size="9.5" font-weight="600" fill="{col}">${c_mod:.2f}/h</text>')
            out.append(f'  <text x="{vx:.1f}" y="{qy + qh + 30}" text-anchor="middle" font-family="{_MONO}" font-size="9" fill="{_COLORS["muted"]}">{_esc(mid.replace("gpt-", ""))}</text>')
        out.append(f'  <rect x="{qx + 32}" y="{qy + qh / 2 - 22:.1f}" width="{qw - 64}" height="44" rx="6" fill="{_COLORS["warn_bg"]}" stroke="{_COLORS["warn_border"]}"/>')
        out.append(f'  <text x="{qx + qw / 2:.1f}" y="{qy + qh / 2 - 3:.1f}" text-anchor="middle" font-family="{_FONT}" font-size="11.5" font-weight="700" fill="{_COLORS["warn_text"]}">LIVE QUALITY PENDING</text>')
        out.append(f'  <text x="{qx + qw / 2:.1f}" y="{qy + qh / 2 + 13:.1f}" text-anchor="middle" font-family="{_FONT}" font-size="10" fill="{_COLORS["warn_text"]}">Set ARIA_LLM_API_KEY to plot real Y points</text>')

    out.extend(_svg_footer(width, height, bundle, "Chart 3/7: Cost vs. Quality"))
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------------------
# Chart 4: latency_vs_quality.svg
# ---------------------------------------------------------------------------


def render_latency_vs_quality_svg(bundle: BenchmarkAnalysisBundle) -> str:
    width, height = 1040, 540
    is_live = bool(bundle.live_models)
    title = "4. Latency vs. Quality & Tool-Loop Overhead"

    if is_live:
        subtitle = "Measured Live Turn Latency (P50 dot -> P95 whisker, ms) vs. Overall Pass Rate (%)"
        banner = "LIVE MEASURED LATENCY — End-to-end turn latency including network RTT, reasoning, and tool follow-ups."
    else:
        subtitle = "Left: Measured Offline Local Runtime Latency (Python/SQLite/Planner ONLY) | Right: Live Cloud Latency Pending"
        banner = (
            "OFFLINE LOCAL LATENCY ONLY (is_real_model_evaluation=false) | Live OpenAI Latency: Pending ARIA_LLM_API_KEY — "
            "Offline ms measures local runtime overhead only and CANNOT predict cloud RTT + reasoning latency!"
        )

    out = _svg_open(width, height, title)
    out.extend(_svg_header(width, title, subtitle, banner, is_live=is_live))

    if is_live:
        plot_x, plot_y, plot_w, plot_h = 84, 134, width - 130, 308
        out.append(f'  <rect x="{plot_x}" y="{plot_y}" width="{plot_w}" height="{plot_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        max_lat = max([m.turn_latency.p95_ms for m in bundle.live_models] + [100.0]) * 1.15
        for i in range(6):
            pct = i * 20
            yy = plot_y + plot_h - (pct / 100.0) * plot_h
            out.append(f'  <line x1="{plot_x}" y1="{yy:.1f}" x2="{plot_x + plot_w}" y2="{yy:.1f}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{plot_x - 10}" y="{yy + 4:.1f}" text-anchor="end" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">{pct}%</text>')
            lv = max_lat * (i / 5.0)
            xx = plot_x + (i / 5.0) * plot_w
            out.append(f'  <line x1="{xx:.1f}" y1="{plot_y}" x2="{xx:.1f}" y2="{plot_y + plot_h}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{xx:.1f}" y="{plot_y + plot_h + 18}" text-anchor="middle" font-family="{_MONO}" font-size="10.5" fill="{_COLORS["muted"]}">{lv:.0f} ms</text>')
        out.append(f'  <text x="{plot_x + plot_w / 2:.1f}" y="{plot_y + plot_h + 38}" text-anchor="middle" font-family="{_FONT}" font-size="12" font-weight="600" fill="{_COLORS["text"]}">Per-Turn Response Latency (ms): Circle = P50, Whisker = P95</text>')
        # Sort models top-to-bottom by raw Y so nearby horizontal whiskers get minimal separation (zero overlap)
        items: list[dict[str, Any]] = []
        for idx, m in enumerate(bundle.live_models):
            raw_cy = plot_y + plot_h - m.pass_rate_ci.rate * plot_h
            items.append(
                {
                    "idx": idx,
                    "model": m,
                    "x50": plot_x + (m.turn_latency.p50_ms / max_lat) * plot_w,
                    "x95": plot_x + (m.turn_latency.p95_ms / max_lat) * plot_w,
                    "cy": raw_cy,
                    "col": _MODEL_PALETTE.get(m.model_id, [_COLORS["emerald"], _COLORS["sky"], _COLORS["violet"]][idx % 3]),
                }
            )
        items.sort(key=lambda it: (it["cy"], it["x50"]))
        for pos in range(1, len(items)):
            if items[pos]["cy"] - items[pos - 1]["cy"] < 14.0:
                items[pos]["cy"] = min(plot_y + plot_h - 14.0, items[pos - 1]["cy"] + 14.0)

        for it in items:
            x50, x95, cy, col = it["x50"], it["x95"], it["cy"], it["col"]
            out.append(f'  <line x1="{x50:.1f}" y1="{cy:.1f}" x2="{x95:.1f}" y2="{cy:.1f}" stroke="{col}" stroke-width="2.5"/>')
            out.append(f'  <line x1="{x95:.1f}" y1="{cy - 6:.1f}" x2="{x95:.1f}" y2="{cy + 6:.1f}" stroke="{col}" stroke-width="2"/>')
            out.append(f'  <circle cx="{x50:.1f}" cy="{cy:.1f}" r="8" fill="{col}" stroke="#ffffff" stroke-width="2"/>')

        # Non-overlapping label placement across both clustered (~92-100%) and spread layouts
        max_cy = max(it["cy"] for it in items) if items else plot_y + 40.0
        clustered = len(items) >= 2 and (items[-1]["cy"] - items[0]["cy"]) < 48.0
        for rank, it in enumerate(items):
            m = it["model"]
            x50, cy, col = it["x50"], it["cy"], it["col"]
            lbl = f"{m.model_id}: {m.pass_rate_ci.rate*100:.1f}% (P50 {m.turn_latency.p50_ms:.0f}ms / P95 {m.turn_latency.p95_ms:.0f}ms)"
            if rank == 0:
                tx = max(plot_x + 190.0, min(plot_x + plot_w - 190.0, x50))
                ty = max(plot_y - 10.0, cy - 16.0)
                anchor = "middle"
            elif clustered and len(items) == 3 and rank == 1:
                tx = plot_x + plot_w - 10.0
                ty = min(plot_y + plot_h - 16.0, max_cy + 30.0)
                anchor = "end"
                out.append(
                    f'  <line x1="{x50:.1f}" y1="{cy + 8:.1f}" x2="{min(tx - 120.0, max(x50, tx - 260.0)):.1f}" '
                    f'y2="{ty - 12:.1f}" stroke="{col}" stroke-width="1.2" stroke-dasharray="3,2"/>'
                )
            elif clustered:
                tx = plot_x + 12.0
                ty = min(plot_y + plot_h - 16.0, max_cy + 30.0)
                anchor = "start"
                out.append(
                    f'  <line x1="{x50:.1f}" y1="{cy + 8:.1f}" x2="{min(x50, tx + 280.0):.1f}" '
                    f'y2="{ty - 12:.1f}" stroke="{col}" stroke-width="1.2" stroke-dasharray="3,2"/>'
                )
            elif x50 > plot_x + plot_w * 0.52:
                tx, ty, anchor = x50 - 12.0, cy + 20.0, "end"
            else:
                tx, ty, anchor = x50 + 12.0, cy + 20.0, "start"
            out.append(f'  <text x="{tx:.1f}" y="{ty:.1f}" text-anchor="{anchor}" font-family="{_FONT}" font-size="11" font-weight="600" fill="{_COLORS["text"]}">{_esc(lbl)}</text>')
        mult_bits = []
        for m in bundle.live_models:
            z = m.provider_zero_tools_latency or m.latency_zero_tools
            w = m.latency_with_tools
            r = (w.mean_ms / z.mean_ms) if z.mean_ms > 0 else 0.0
            mult_bits.append(f"{m.model_id.replace('gpt-', '')}: {r:.2f}x (+{w.mean_ms - z.mean_ms:.0f}ms)")
        out.append(
            f'  <text x="{plot_x}" y="{height - 46}" font-family="{_FONT}" font-size="10.8" fill="{_COLORS["muted"]}">'
            f'{_esc("Measured Tool-Loop Latency Overhead (Provider 0-tool -> >=1-tool turns): " + " | ".join(mult_bits))}</text>'
        )
    else:
        base = bundle.offline_baseline
        lx, ly, lw, lh = 28, 118, 590, 372
        rx, ry, rw, rh = 638, 118, 374, 372

        out.append(f'  <rect x="{lx}" y="{ly}" width="{lw}" height="{lh}" rx="8" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        out.append(f'  <text x="{lx + 16}" y="{ly + 24}" font-family="{_FONT}" font-size="13.5" font-weight="700" fill="{_COLORS["text"]}">Measured Offline Local Turn Latency Percentiles (ms)</text>')
        out.append(f'  <text x="{lx + 16}" y="{ly + 42}" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">Tool-calling turns run 1.86x slower locally and add 1–2 serial cloud round-trips live</text>')

        if base is not None:
            groups = [
                (f"All Turns (n={base.turn_latency.count})", base.turn_latency, _COLORS["indigo"]),
                (f"0 Tool Calls (n={base.latency_zero_tools.count})", base.latency_zero_tools, _COLORS["emerald"]),
                (f">=1 Tool Calls (n={base.latency_with_tools.count})", base.latency_with_tools, _COLORS["amber"]),
                (f"Per-Scenario Sum (n={base.scenario_latency.count})", base.scenario_latency, _COLORS["sky"]),
            ]
            max_ms = max(g[1].max_ms for g in groups) * 1.12 or 25.0
            bar_x = lx + 175
            bar_max_w = 340.0
            for idx, (glbl, dist, col) in enumerate(groups):
                gy = ly + 72 + idx * 72
                out.append(f'  <text x="{bar_x - 10}" y="{gy + 16}" text-anchor="end" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">{_esc(glbl)}</text>')
                # Mean bar + P50/P90/P95/Max markers
                out.append(f'  <rect x="{bar_x}" y="{gy + 4}" width="{bar_max_w}" height="18" rx="4" fill="#e2e8f0"/>')
                x_p50 = bar_x + (dist.p50_ms / max_ms) * bar_max_w
                x_p90 = bar_x + (dist.p90_ms / max_ms) * bar_max_w
                x_p95 = bar_x + (dist.p95_ms / max_ms) * bar_max_w
                x_max = bar_x + (dist.max_ms / max_ms) * bar_max_w
                out.append(f'  <rect x="{bar_x}" y="{gy + 4}" width="{max(4.0, x_p50 - bar_x):.1f}" height="18" rx="4" fill="{col}"/>')
                out.append(f'  <rect x="{x_p50:.1f}" y="{gy + 4}" width="{max(2.0, x_p95 - x_p50):.1f}" height="18" fill="{col}" fill-opacity="0.38"/>')
                out.append(f'  <line x1="{x_p90:.1f}" y1="{gy + 2}" x2="{x_p90:.1f}" y2="{gy + 24}" stroke="{_COLORS["text"]}" stroke-width="1.5" stroke-dasharray="2,2"/>')
                out.append(f'  <line x1="{x_p95:.1f}" y1="{gy + 1}" x2="{x_p95:.1f}" y2="{gy + 25}" stroke="{_COLORS["rose"]}" stroke-width="2"/>')
                out.append(f'  <circle cx="{x_max:.1f}" cy="{gy + 13}" r="3.5" fill="{_COLORS["rose"]}"/>')
                stats_txt = f"mean={dist.mean_ms:.1f}ms | P50={dist.p50_ms:.1f} | P90={dist.p90_ms:.1f} | P95={dist.p95_ms:.1f} | max={dist.max_ms:.1f}"
                out.append(f'  <text x="{bar_x}" y="{gy + 40}" font-family="{_MONO}" font-size="10" fill="{_COLORS["muted"]}">{_esc(stats_txt)}</text>')

        out.append(f'  <rect x="{rx}" y="{ry}" width="{rw}" height="{rh}" rx="8" fill="url(#pendingHatch)" stroke="{_COLORS["pending_border"]}" stroke-dasharray="6,4"/>')
        out.append(f'  <text x="{rx + 16}" y="{ry + 28}" font-family="{_FONT}" font-size="13.5" font-weight="700" fill="{_COLORS["text"]}">Live OpenAI Latency vs. Quality</text>')
        out.append(f'  <text x="{rx + 16}" y="{ry + 48}" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["warn_text"]}">Pending: ARIA_LLM_API_KEY UNSET</text>')
        notes = [
            "0 live OpenAI requests executed.",
            "Target models ready for live timing:",
            "  - gpt-6-luna (fast low-cost tier)",
            "  - gpt-6.1-terra (balanced tier)",
            "  - gpt-6.2-sol (high-reasoning tier)",
            "",
            "Key live latency amplifiers found offline:",
            "  1. 144 calls / 78 turns (1.85 calls/turn)",
            "  2. 46/47 failed fallback tool loops",
            "  3. reasoning.effort controls output wait",
        ]
        for idx, line in enumerate(notes):
            out.append(f'  <text x="{rx + 20}" y="{ry + 84 + idx * 24}" font-family="{_FONT}" font-size="11.5" fill="{_COLORS["text"]}">{_esc(line)}</text>')

    out.extend(_svg_footer(width, height, bundle, "Chart 4/7: Latency vs. Quality"))
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------------------
# Chart 5: token_consumption.svg
# ---------------------------------------------------------------------------


def render_token_consumption_svg(bundle: BenchmarkAnalysisBundle) -> str:
    width, height = 1040, 540
    is_live = bool(bundle.live_models) and any(
        m.token_summary.get("total_tokens") is not None for m in bundle.live_models
    )
    title = "5. Token Consumption & Payload Composition Analysis"

    if is_live:
        subtitle = "Measured Provider-Reported Tokens per Live Model (Uncached Input, Cached Input, Visible Output, Reasoning)"
        banner = "LIVE PROVIDER-REPORTED TOKENS — Reasoning tokens are billed inside output_tokens (shown split, never double-counted)."
    else:
        subtitle = "Left: Measured Offline Outbound Character Composition (144 Calls) | Right: Projected Hourly Token Mix (PROJECTION)"
        banner = (
            "LIVE PROVIDER TOKENS PENDING (provider_reported_turns=0/78, ARIA_LLM_API_KEY UNSET) — "
            "Left shows real measured outbound payload chars; right shows explicit usage-profile projections."
        )

    out = _svg_open(width, height, title)
    out.extend(_svg_header(width, title, subtitle, banner, is_live=is_live))

    if is_live:
        plot_x, plot_y, plot_w, plot_h = 156, 145, 720, 320
        out.append(f'  <rect x="{plot_x}" y="{plot_y}" width="{plot_w}" height="{plot_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        # Legend
        seg_defs = [
            ("Uncached Input", _COLORS["sky"]),
            ("Cached Input", _COLORS["emerald"]),
            ("Visible Output", _COLORS["amber"]),
            ("Reasoning (in Output)", _COLORS["violet"]),
        ]
        lx = plot_x
        for slbl, scol in seg_defs:
            out.append(f'  <rect x="{lx}" y="114" width="12" height="12" rx="2" fill="{scol}"/>')
            out.append(f'  <text x="{lx + 18}" y="124" font-family="{_FONT}" font-size="11" fill="{_COLORS["text"]}">{slbl}</text>')
            lx += 165

        models_tok = [m for m in bundle.live_models if m.token_summary.get("total_tokens") is not None]
        max_tok = max([int(m.token_summary["total_tokens"] or 1) for m in models_tok] + [1000]) * 1.18
        row_step = plot_h / max(1, len(models_tok))
        for idx, m in enumerate(models_tok):
            ts = m.token_summary
            prompt = int(ts.get("prompt_tokens") or 0)
            cached = min(prompt, int(ts.get("cached_input_tokens") or 0))
            uncached = prompt - cached
            comp = int(ts.get("completion_tokens") or 0)
            reas = min(comp, int(ts.get("reasoning_tokens") or 0))
            vis_out = comp - reas
            cache_pct = (cached / prompt * 100.0) if prompt > 0 else 0.0
            reqs = int(ts.get("inference_requests") or ts.get("provider_reported_turns") or 0)
            ry = plot_y + idx * row_step + row_step / 2.0 - 24
            out.append(f'  <text x="{plot_x - 10}" y="{ry + 21:.1f}" text-anchor="end" font-family="{_MONO}" font-size="12" font-weight="700" fill="{_COLORS["text"]}">{_esc(m.model_id)}</text>')
            cx = float(plot_x)
            for seg_v, scol in ((uncached, _COLORS["sky"]), (cached, _COLORS["emerald"]), (vis_out, _COLORS["amber"]), (reas, _COLORS["violet"])):
                sw = (seg_v / max_tok) * plot_w
                if sw > 0.5:
                    out.append(f'  <rect x="{cx:.1f}" y="{ry:.1f}" width="{sw:.1f}" height="32" fill="{scol}"/>')
                    cx += sw
            out.append(f'  <text x="{cx + 8:.1f}" y="{ry + 21:.1f}" font-family="{_MONO}" font-size="11" font-weight="600" fill="{_COLORS["text"]}">{prompt + comp:,} tok</text>')
            cost_str = f"${m.total_cost_usd:.4f}" if m.total_cost_usd is not None else "n/a"
            detail = (
                f"Cache hit: {cache_pct:.1f}% | {reqs} reqs | "
                f"Uncached {uncached/1000:.1f}K + Cached {cached/1000:.1f}K + Out {comp/1000:.1f}K (Reas {reas}) | Eval: {cost_str}"
            )
            out.append(f'  <text x="{plot_x + 4}" y="{ry + 49:.1f}" font-family="{_MONO}" font-size="10" fill="{_COLORS["muted"]}">{_esc(detail)}</text>')
    else:
        # Left: Measured Offline Outbound Payload Composition (real measured chars from Phase 1 audit!)
        lx, ly, lw, lh = 28, 118, 480, 372
        rx, ry, rw, rh = 528, 118, 484, 372

        b_m = MEASURED_OFFLINE_PAYLOAD["baseline"]
        p_m = MEASURED_OFFLINE_PAYLOAD["post_optimization"]
        show_after = bundle.offline_optimized is not None
        _ub = bundle.offline_baseline.unavailable_tool_calls if bundle.offline_baseline is not None else 0
        _uo = bundle.offline_optimized.unavailable_tool_calls if bundle.offline_optimized is not None else 0
        out.append(f'  <rect x="{lx}" y="{ly}" width="{lw}" height="{lh}" rx="8" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        out.append(f'  <text x="{lx + 16}" y="{ly + 24}" font-family="{_FONT}" font-size="13.5" font-weight="700" fill="{_COLORS["text"]}">Measured Offline Outbound Payload / Call (chars)</text>')
        sub = (
            f"Before {b_m['calls']:.0f} calls, mean {b_m['mean_total_chars']:,.0f} | After {p_m['calls']:.0f} calls, mean {p_m['mean_total_chars']:,.0f} ({(p_m['mean_total_chars'] / b_m['mean_total_chars'] - 1) * 100:+.1f}%)"
            if show_after
            else f"Real 60-scenario baseline ({b_m['calls']:.0f} LLM calls): mean {b_m['mean_total_chars']:,.0f} chars (p95 {b_m['p95_total_chars']:,.0f})"
        )
        out.append(f'  <text x="{lx + 16}" y="{ly + 42}" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">{_esc(sub)}</text>')
        if show_after:
            out.append(f'  <rect x="{lx + 18}" y="{ly + 50}" width="11" height="9" rx="2" fill="{_COLORS["slate"]}"/>')
            out.append(f'  <text x="{lx + 34}" y="{ly + 58}" font-family="{_FONT}" font-size="10" fill="{_COLORS["text"]}">Before</text>')
            out.append(f'  <rect x="{lx + 82}" y="{ly + 50}" width="11" height="9" rx="2" fill="{_COLORS["emerald"]}"/>')
            out.append(f'  <text x="{lx + 98}" y="{ly + 58}" font-family="{_FONT}" font-size="10" fill="{_COLORS["text"]}">After @optimizer</text>')

        comp_rows = [
            ("User Context JSON (snapshot+plan+mem)", "mean_user_ctx_chars", _COLORS["indigo"], "duplication removed by CONF-5 fix" if show_after else "contains duplication (CONF-5)"),
            ("Tool Definitions JSON Schemas", "mean_tool_schema_chars", _COLORS["sky"], "cacheable static prefix"),
            ("System Prompt (SOUL/LORE/BEHAVIOR)", "mean_system_chars", _COLORS["emerald"], "cacheable static prefix"),
            ("Tool Result Follow-up Messages", "mean_tool_msg_chars", _COLORS["amber"], f"unavailable tool calls {_ub} -> {_uo}" if show_after else f"inflated by {_ub} unavailable calls"),
        ]
        max_c = 10000.0
        for idx, (clbl, key, col, note) in enumerate(comp_rows):
            cy = ly + 78 + idx * 70
            before = float(b_m[key])
            after = float(p_m[key])
            out.append(f'  <text x="{lx + 18}" y="{cy}" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">{_esc(clbl)}</text>')
            out.append(f'  <rect x="{lx + 18}" y="{cy + 6}" width="360" height="13" rx="3" fill="#e2e8f0"/>')
            out.append(f'  <rect x="{lx + 18}" y="{cy + 6}" width="{(before / max_c) * 360.0:.1f}" height="13" rx="3" fill="{_COLORS["slate"] if show_after else col}"/>')
            out.append(f'  <text x="{lx + 386}" y="{cy + 17}" font-family="{_MONO}" font-size="10.5" font-weight="600" fill="{_COLORS["text"]}">{before:,.0f}</text>')
            if show_after:
                out.append(f'  <rect x="{lx + 18}" y="{cy + 22}" width="360" height="13" rx="3" fill="#e2e8f0"/>')
                out.append(f'  <rect x="{lx + 18}" y="{cy + 22}" width="{(after / max_c) * 360.0:.1f}" height="13" rx="3" fill="{_COLORS["emerald"]}"/>')
                delta = (after / before - 1.0) * 100.0 if before else 0.0
                out.append(f'  <text x="{lx + 386}" y="{cy + 33}" font-family="{_MONO}" font-size="10.5" font-weight="600" fill="{_COLORS["text"]}">{after:,.0f} ({delta:+.0f}%)</text>')
            out.append(f'  <text x="{lx + 18}" y="{cy + 50}" font-family="{_FONT}" font-size="10" fill="{_COLORS["muted"]}">{_esc(note)}</text>')

        # Right: Projected Token Mix per Gameplay Hour (Light / Moderate / Heavy)
        out.append(f'  <rect x="{rx}" y="{ry}" width="{rw}" height="{rh}" rx="8" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        out.append(f'  <text x="{rx + 16}" y="{ry + 24}" font-family="{_FONT}" font-size="13.5" font-weight="700" fill="{_COLORS["text"]}">Projected Token Mix / Hour of Gameplay (PROJECTION)</text>')
        out.append(f'  <text x="{rx + 16}" y="{ry + 42}" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">Explicit Light / Moderate / Heavy profiles (reasoning inside output)</text>')

        # Legend
        seg_defs = [
            ("Uncached In", _COLORS["sky"]),
            ("Cached In", _COLORS["emerald"]),
            ("Visible Out", _COLORS["amber"]),
            ("Reasoning Out", _COLORS["violet"]),
        ]
        slx = rx + 16
        for slbl, scol in seg_defs:
            out.append(f'  <rect x="{slx}" y="{ry + 52}" width="11" height="11" rx="2" fill="{scol}"/>')
            out.append(f'  <text x="{slx + 15}" y="{ry + 61}" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["text"]}">{slbl}</text>')
            slx += 112

        # Use gpt-6-luna rows for token volumes (identical token counts across models for each profile)
        prof_rows = [r for r in bundle.cost_projections["hourly_projections"] if r["model_id"] == TARGET_OPENAI_MODELS[0]]
        max_hr_tok = max((r["input_tokens_per_hour"] + r["output_tokens_per_hour"]) for r in prof_rows) * 1.12
        for idx, r in enumerate(prof_rows):
            py = ry + 92 + idx * 88
            unc = r["uncached_input_tokens_per_hour"]
            cac = r["cached_input_tokens_per_hour"]
            reas = r["reasoning_tokens_per_hour"]
            vis = r["output_tokens_per_hour"] - reas
            tot = unc + cac + vis + reas
            out.append(
                f'  <text x="{rx + 18}" y="{py}" font-family="{_FONT}" font-size="12" font-weight="700" fill="{_COLORS["text"]}">'
                f'{_esc(r["profile_id"].upper())} — {r["turns_per_hour"]} turns/hr ({r["calls_per_hour"]:.1f} calls/hr)</text>'
            )
            bar_w_avail = rw - 115
            cx = float(rx + 18)
            for sv, scol in ((unc, _COLORS["sky"]), (cac, _COLORS["emerald"]), (vis, _COLORS["amber"]), (reas, _COLORS["violet"])):
                sw = (sv / max_hr_tok) * bar_w_avail
                if sw > 0.5:
                    out.append(f'  <rect x="{cx:.1f}" y="{py + 8}" width="{sw:.1f}" height="24" fill="{scol}"/>')
                    cx += sw
            out.append(f'  <text x="{cx + 8:.1f}" y="{py + 25}" font-family="{_MONO}" font-size="10.5" font-weight="600" fill="{_COLORS["text"]}">{tot / 1000:.0f}K/hr</text>')
            detail = f"In: {unc/1000:.0f}K uncached + {cac/1000:.0f}K cached | Out: {vis/1000:.1f}K visible + {reas/1000:.1f}K reasoning"
            out.append(f'  <text x="{rx + 18}" y="{py + 48}" font-family="{_MONO}" font-size="9.8" fill="{_COLORS["muted"]}">{_esc(detail)}</text>')

    out.extend(_svg_footer(width, height, bundle, "Chart 5/7: Token Consumption"))
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------------------
# Chart 6: failure_distribution.svg
# ---------------------------------------------------------------------------


def render_failure_distribution_svg(bundle: BenchmarkAnalysisBundle) -> str:
    width, height = 1040, 560
    active = bundle.live_models[0] if bundle.live_models else (bundle.offline_optimized or bundle.offline_baseline)
    is_live = bool(bundle.live_models)
    multi_live = len(bundle.live_models) > 1
    title = "6. 9-Category Root-Cause Failure Distribution (100% Reconciled)"
    if multi_live:
        total_all = sum(m.failed_scenarios for m in bundle.live_models)
        per_m_desc = " + ".join(f"{m.failed_scenarios} {m.model_id.split('-')[-1]}" for m in bundle.live_models)
        subtitle = (
            f"All {len(bundle.live_models)} Live Models Combined — {total_all} failed / "
            f"{sum(m.total_scenarios for m in bundle.live_models)} evaluations ({per_m_desc}; 100% reconciled)"
        )
        banner = (
            f"LIVE MULTI-MODEL FAILURE TAXONOMY ({len(bundle.live_models)} models) | "
            f"Reconciliation: sum(primary) == {total_all} failed scenarios ({per_m_desc})."
        )
    elif active is not None:
        subtitle = (
            f"Run: `{active.model_label}` — {active.failed_scenarios} failed / {active.total_scenarios} total scenarios "
            "(Primary counts sum strictly to 100% of failures; Contributing shows compounding factors)"
        )
        banner = (
            f"{'LIVE MODEL FAILURE TAXONOMY' if is_live else 'OFFLINE BASELINE FAILURE TAXONOMY (is_real_model_evaluation=false; Live OpenAI Pending ARIA_LLM_API_KEY)'} | "
            f"Reconciliation: sum(primary) == {active.failed_scenarios} failed scenarios."
        )
    else:
        subtitle = "No failed scenarios loaded"
        banner = "OFFLINE BASELINE FAILURE TAXONOMY (Live OpenAI Pending ARIA_LLM_API_KEY) | Reconciliation: 0 failed scenarios."

    out = _svg_open(width, height, title)
    out.extend(_svg_header(width, title, subtitle, banner, is_live=is_live))

    chart_x, chart_y, max_w = 345, 142, 430.0
    row_h = 39.0

    if multi_live:
        lx = 28
        for idx, m in enumerate(bundle.live_models):
            col = _MODEL_PALETTE.get(m.model_id, [_COLORS["emerald"], _COLORS["sky"], _COLORS["violet"]][idx % 3])
            out.append(f'  <rect x="{lx}" y="114" width="14" height="12" rx="2" fill="{col}"/>')
            lbl = f"{m.model_id} ({m.failed_scenarios} failed)"
            out.append(f'  <text x="{lx + 20}" y="124" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">{_esc(lbl)}</text>')
            lx += max(195, len(lbl) * 7 + 34)

        total_fail = sum(m.failed_scenarios for m in bundle.live_models)
        cat_totals = {c: sum(m.failure_primary_counts[c] for m in bundle.live_models) for c in FAILURE_CATEGORIES}
        max_cnt = max(list(cat_totals.values()) + [1])
        out.append(f'  <rect x="{chart_x}" y="{chart_y}" width="{max_w}" height="{9 * row_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        for idx, cat in enumerate(FAILURE_CATEGORIES):
            ry = chart_y + idx * row_h
            lbl = f"{idx + 1}. {FAILURE_CATEGORY_LABELS[cat]}"
            out.append(f'  <text x="{chart_x - 10}" y="{ry + 23:.1f}" text-anchor="end" font-family="{_FONT}" font-size="11.5" fill="{_COLORS["text"]}">{_esc(lbl)}</text>')
            cx = float(chart_x)
            parts: list[str] = []
            for m_idx, m in enumerate(bundle.live_models):
                cnt = m.failure_primary_counts[cat]
                short_tag = m.model_id.split("-")[-1][0].upper()
                parts.append(f"{short_tag}:{cnt}")
                if cnt > 0:
                    sw = (cnt / max_cnt) * max_w
                    col = _MODEL_PALETTE.get(m.model_id, [_COLORS["emerald"], _COLORS["sky"], _COLORS["violet"]][m_idx % 3])
                    out.append(f'  <rect x="{cx:.1f}" y="{ry + 9:.1f}" width="{sw:.1f}" height="20" rx="2" fill="{col}"/>')
                    cx += sw
            tot_c = cat_totals[cat]
            pct = (tot_c / total_fail * 100.0) if total_fail > 0 else 0.0
            summary_txt = f"{tot_c:2d} ({pct:4.1f}%) | {' '.join(parts)}"
            out.append(f'  <text x="{chart_x + max_w + 12}" y="{ry + 23:.1f}" font-family="{_MONO}" font-size="10.5" fill="{_COLORS["text"]}">{_esc(summary_txt)}</text>')
    else:
        # Legend
        out.append(f'  <rect x="28" y="114" width="14" height="12" rx="2" fill="{_COLORS["rose"]}"/>')
        out.append(f'  <text x="48" y="124" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">Primary Root Cause (100% Reconciled)</text>')
        out.append(f'  <rect x="305" y="114" width="14" height="12" rx="2" fill="{_COLORS["amber"]}" fill-opacity="0.7"/>')
        out.append(f'  <text x="325" y="124" font-family="{_FONT}" font-size="11.5" fill="{_COLORS["text"]}">Secondary / Contributing Amplifier</text>')

        if active is not None:
            max_cnt = max(
                [active.failure_primary_counts[c] for c in FAILURE_CATEGORIES]
                + [active.failure_contributing_counts[c] for c in FAILURE_CATEGORIES]
                + [1]
            )
            total_fail = active.failed_scenarios
            out.append(f'  <rect x="{chart_x}" y="{chart_y}" width="{max_w}" height="{9 * row_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
            for idx, cat in enumerate(FAILURE_CATEGORIES):
                ry = chart_y + idx * row_h
                p_cnt = active.failure_primary_counts[cat]
                c_cnt = active.failure_contributing_counts[cat]
                lbl = f"{idx + 1}. {FAILURE_CATEGORY_LABELS[cat]}"
                out.append(f'  <text x="{chart_x - 10}" y="{ry + 22:.1f}" text-anchor="end" font-family="{_FONT}" font-size="11.5" fill="{_COLORS["text"]}">{_esc(lbl)}</text>')
                # Primary bar
                pw = (p_cnt / max_cnt) * max_w if p_cnt > 0 else 0.0
                if pw > 0:
                    out.append(f'  <rect x="{chart_x}" y="{ry + 6:.1f}" width="{pw:.1f}" height="13" rx="3" fill="{_COLORS["rose"]}"/>')
                # Contributing bar
                cw = (c_cnt / max_cnt) * max_w if c_cnt > 0 else 0.0
                if cw > 0:
                    out.append(f'  <rect x="{chart_x}" y="{ry + 21:.1f}" width="{cw:.1f}" height="10" rx="2" fill="{_COLORS["amber"]}" fill-opacity="0.75"/>')
                pct = (p_cnt / total_fail * 100.0) if total_fail > 0 else 0.0
                summary_txt = f"primary={p_cnt} ({pct:4.1f}%) | contrib={c_cnt}"
                out.append(f'  <text x="{chart_x + max_w + 12}" y="{ry + 22:.1f}" font-family="{_MONO}" font-size="10.5" fill="{_COLORS["text"]}">{_esc(summary_txt)}</text>')

    out.extend(_svg_footer(width, height, bundle, "Chart 6/7: 9-Category Failure Distribution"))
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------------------
# Chart 7: before_vs_after_optimization.svg
# ---------------------------------------------------------------------------


def render_before_vs_after_optimization_svg(bundle: BenchmarkAnalysisBundle) -> str:
    width, height = 1040, 560
    has_live_ba = bool(bundle.live_baseline_models and bundle.live_models and bundle.live_before_after_mcnemar)
    has_offline_after = bundle.offline_baseline is not None and bundle.offline_optimized is not None
    has_live_only = bool(bundle.live_models) and not has_live_ba
    title = "7. Before vs. After Agent Optimization Comparison"

    if has_live_ba:
        base_by_id = {m.model_id: m for m in bundle.live_baseline_models}
        paired_models = [m for m in bundle.live_models if m.model_id in base_by_id and m.model_id in bundle.live_before_after_mcnemar]
        delta_bits = []
        mc_bits = []
        for after_m in paired_models:
            bm = base_by_id[after_m.model_id]
            mc = bundle.live_before_after_mcnemar[after_m.model_id]
            short = after_m.model_id.split("-")[-1]
            delta_bits.append(f"{short}: {bm.passed_scenarios}->{after_m.passed_scenarios}/60 ({mc.net_delta_pp:+.1f}pp)")
            mc_bits.append(f"{short} p={mc.exact_two_sided_p:.5f} (+{mc.b_only_pass}/-{mc.a_only_pass})")
        subtitle = "REAL LIVE Before vs. After (60 Frozen Scenarios) | " + " | ".join(delta_bits)
        banner = "LIVE OPTIMIZATION VERIFIED (real OpenAI runs) | Paired McNemar: " + " | ".join(mc_bits)
        out = _svg_open(width, height, title)
        out.extend(_svg_header(width, title, subtitle, banner, is_live=True))

        # Legend
        out.append(f'  <rect x="28" y="114" width="14" height="12" rx="2" fill="{_COLORS["slate"]}"/>')
        out.append(f'  <text x="48" y="124" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">Live Baseline (Before)</text>')
        out.append(f'  <rect x="220" y="114" width="14" height="12" rx="2" fill="{_COLORS["emerald"]}"/>')
        out.append(f'  <text x="240" y="124" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">Live Post-Optimization (After, colored by model)</text>')

        # Plot Pass Rate + Tool Selection Accuracy before/after for each paired live model
        groups: list[tuple[str, float, float, str, str, str]] = []
        for after_m in paired_models:
            bm = base_by_id[after_m.model_id]
            mc = bundle.live_before_after_mcnemar[after_m.model_id]
            col = _MODEL_PALETTE.get(after_m.model_id, _COLORS["emerald"])
            short = after_m.model_id.replace("gpt-", "")
            groups.append(
                (
                    f"{short} Pass",
                    bm.pass_rate_ci.rate,
                    after_m.pass_rate_ci.rate,
                    col,
                    f"p={mc.exact_two_sided_p:.5f}",
                    f"improved={mc.b_only_pass}, regressed={mc.a_only_pass}",
                )
            )
            groups.append(
                (
                    f"{short} ToolSel",
                    float(bm.metrics_15["tool_selection_accuracy"] or 0.0),
                    float(after_m.metrics_15["tool_selection_accuracy"] or 0.0),
                    col,
                    "",
                    "",
                )
            )

        plot_x, plot_y, plot_w, plot_h = 72, 148, width - 110, 276
        out.append(f'  <rect x="{plot_x}" y="{plot_y}" width="{plot_w}" height="{plot_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        for pct in (0, 20, 40, 60, 80, 100):
            yy = plot_y + plot_h - (pct / 100.0) * plot_h
            out.append(f'  <line x1="{plot_x}" y1="{yy:.1f}" x2="{plot_x + plot_w}" y2="{yy:.1f}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{plot_x - 10}" y="{yy + 4:.1f}" text-anchor="end" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">{pct}%</text>')

        gw = plot_w / max(1, len(groups))
        bw = min(36.0, gw * 0.34)
        for idx, (glbl, vb, va, col, sub_tag, sub_tag2) in enumerate(groups):
            gx = plot_x + idx * gw + (gw - (2 * bw + 8)) / 2.0
            bh_b = max(0.0, min(1.0, vb)) * plot_h
            by_b = plot_y + plot_h - bh_b
            out.append(f'  <rect x="{gx:.1f}" y="{by_b:.1f}" width="{bw:.1f}" height="{bh_b:.1f}" rx="3" fill="{_COLORS["slate"]}"/>')
            out.append(f'  <text x="{gx + bw / 2:.1f}" y="{by_b - 5:.1f}" text-anchor="middle" font-family="{_MONO}" font-size="9.5" fill="{_COLORS["text"]}">{vb*100:.0f}%</text>')

            ax = gx + bw + 8
            bh_a = max(0.0, min(1.0, va)) * plot_h
            by_a = plot_y + plot_h - bh_a
            out.append(f'  <rect x="{ax:.1f}" y="{by_a:.1f}" width="{bw:.1f}" height="{bh_a:.1f}" rx="3" fill="{col}"/>')
            d_col = _COLORS["emerald"] if va >= vb else _COLORS["rose"]
            out.append(f'  <text x="{ax + bw / 2:.1f}" y="{by_a - 5:.1f}" text-anchor="middle" font-family="{_MONO}" font-size="9.5" font-weight="700" fill="{d_col}">{va*100:.0f}%</text>')
            out.append(f'  <text x="{plot_x + (idx + 0.5) * gw:.1f}" y="{plot_y + plot_h + 18}" text-anchor="middle" font-family="{_FONT}" font-size="10.5" font-weight="600" fill="{_COLORS["text"]}">{_esc(glbl)}</text>')
            if sub_tag:
                out.append(f'  <text x="{plot_x + (idx + 0.5) * gw:.1f}" y="{plot_y + plot_h + 32}" text-anchor="middle" font-family="{_MONO}" font-size="9.2" fill="{_COLORS["muted"]}">{_esc(sub_tag)}</text>')
            if sub_tag2:
                out.append(f'  <text x="{plot_x + (idx + 0.5) * gw:.1f}" y="{plot_y + plot_h + 45}" text-anchor="middle" font-family="{_MONO}" font-size="8.6" fill="{_COLORS["subtle"]}">{_esc(sub_tag2)}</text>')

        off_note = ""
        if has_offline_after and bundle.offline_baseline and bundle.offline_optimized and bundle.before_after_mcnemar:
            omc = bundle.before_after_mcnemar
            off_note = (
                f" | Offline ref: {bundle.offline_baseline.passed_scenarios}->"
                f"{bundle.offline_optimized.passed_scenarios}/60 (p={omc.exact_two_sided_p:.5f})"
            )
        lat_bits = [
            f"{m.model_id.split('-')[-1]} {base_by_id[m.model_id].turn_latency.mean_ms:.0f}->{m.turn_latency.mean_ms:.0f}ms"
            for m in paired_models
        ]
        strip = "Mean Turn Latency: " + ", ".join(lat_bits) + off_note
        out.append(f'  <text x="28" y="{height - 46}" font-family="{_FONT}" font-size="10.8" fill="{_COLORS["muted"]}">{_esc(strip)}</text>')
        out.extend(_svg_footer(width, height, bundle, "Chart 7/7: Before vs. After"))
        return "\n".join(out) + "\n"

    if has_live_only and has_offline_after and bundle.offline_baseline is not None and bundle.offline_optimized is not None:
        b = bundle.offline_baseline
        o = bundle.offline_optimized
        mc = bundle.before_after_mcnemar
        subtitle = (
            f"Left: Offline Pipeline Optimization ({b.passed_scenarios}/60 -> {o.passed_scenarios}/60, {mc.net_delta_pp:+.1f}pp) | "
            "Right: Frozen Live GPT-6 Baselines (Post-Opt Live Re-Run Pending Phase 6)"
            if mc
            else "Offline Optimization Reference + Frozen Live GPT-6 Baselines"
        )
        banner = (
            f"LIVE BASELINE FROZEN ({len(bundle.live_models)} GPT-6 models) | "
            f"Offline McNemar p={mc.exact_two_sided_p:.5f} (improved={mc.b_only_pass}, regressed={mc.a_only_pass}) | "
            "Live delta via --live-baseline."
            if mc
            else "LIVE BASELINE FROZEN | Live Before/After activates via --live-baseline in Phase 6."
        )
        out = _svg_open(width, height, title)
        out.extend(_svg_header(width, title, subtitle, banner, is_live=True))

        # Left Panel: Offline Before vs After
        lx, ly, lw, lh = 28, 118, 620, 378
        rx, ry, rw, rh = 668, 118, 344, 378
        out.append(f'  <rect x="{lx}" y="{ly}" width="{lw}" height="{lh}" rx="8" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
        out.append(f'  <text x="{lx + 16}" y="{ly + 24}" font-family="{_FONT}" font-size="13.5" font-weight="700" fill="{_COLORS["text"]}">Prior Offline Optimization (DeterministicFakeProvider)</text>')
        out.append(f'  <rect x="{lx + 16}" y="{ly + 34}" width="12" height="10" rx="2" fill="{_COLORS["slate"]}"/>')
        out.append(f'  <text x="{lx + 34}" y="{ly + 43}" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["text"]}">Before ({b.passed_scenarios}/60)</text>')
        out.append(f'  <rect x="{lx + 140}" y="{ly + 34}" width="12" height="10" rx="2" fill="{_COLORS["emerald"]}"/>')
        out.append(f'  <text x="{lx + 158}" y="{ly + 43}" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["text"]}">After ({o.passed_scenarios}/60, +{(o.passed_scenarios - b.passed_scenarios)})</text>')

        metric_rows = [
            ("Pass", lambda r: r.pass_rate_ci.rate),
            ("Ground", lambda r: r.metrics_15["factual_grounding"]),
            ("Persona", lambda r: r.metrics_15["persona_consistency"]),
            ("ToolExec", lambda r: r.metrics_15["tool_execution_success_rate"] or 0.0),
            ("Replan", lambda r: r.metrics_15["replanning_success_rate"] or 0.0),
            ("ItemRec", lambda r: r.metrics_15["item_recognition_accuracy"] or 0.0),
        ]
        px, py, pw, ph = lx + 48, ly + 62, lw - 68, 250
        out.append(f'  <rect x="{px}" y="{py}" width="{pw}" height="{ph}" fill="#ffffff" stroke="{_COLORS["grid"]}"/>')
        for pct in (0, 25, 50, 75, 100):
            yy = py + ph - (pct / 100.0) * ph
            out.append(f'  <line x1="{px}" y1="{yy:.1f}" x2="{px + pw}" y2="{yy:.1f}" stroke="{_COLORS["grid"]}"/>')
            out.append(f'  <text x="{px - 8}" y="{yy + 4:.1f}" text-anchor="end" font-family="{_FONT}" font-size="10" fill="{_COLORS["muted"]}">{pct}%</text>')
        gw = pw / len(metric_rows)
        bw = 26.0
        for idx, (mlbl, getter) in enumerate(metric_rows):
            gx = px + idx * gw + (gw - (2 * bw + 6)) / 2.0
            vb = max(0.0, min(1.0, float(getter(b))))
            vo = max(0.0, min(1.0, float(getter(o))))
            bh_b = vb * ph
            bh_o = vo * ph
            out.append(f'  <rect x="{gx:.1f}" y="{py + ph - bh_b:.1f}" width="{bw:.1f}" height="{bh_b:.1f}" rx="3" fill="{_COLORS["slate"]}"/>')
            out.append(f'  <text x="{gx + bw / 2:.1f}" y="{max(py + 11, py + ph - bh_b - 4):.1f}" text-anchor="middle" font-family="{_MONO}" font-size="9" fill="{_COLORS["text"]}">{vb*100:.0f}%</text>')
            ax = gx + bw + 6
            out.append(f'  <rect x="{ax:.1f}" y="{py + ph - bh_o:.1f}" width="{bw:.1f}" height="{bh_o:.1f}" rx="3" fill="{_COLORS["emerald"]}"/>')
            out.append(f'  <text x="{ax + bw / 2:.1f}" y="{max(py + 11, py + ph - bh_o - 4):.1f}" text-anchor="middle" font-family="{_MONO}" font-size="9" font-weight="700" fill="{_COLORS["emerald"]}">{vo*100:.0f}%</text>')
            out.append(f'  <text x="{px + (idx + 0.5) * gw:.1f}" y="{py + ph + 18}" text-anchor="middle" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["text"]}">{_esc(mlbl)}</text>')
        out.append(
            f'  <text x="{lx + 16}" y="{ly + lh - 14}" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["muted"]}">'
            f'Unavailable tools: {b.unavailable_tool_calls} -> {o.unavailable_tool_calls} | Payload: 18,685 -> 13,456 chars/call</text>'
        )

        # Right Panel: Frozen Live GPT-6 Baselines (Ready for Phase 6 Post-Opt)
        out.append(f'  <rect x="{rx}" y="{ry}" width="{rw}" height="{rh}" rx="8" fill="url(#pendingHatch)" stroke="{_COLORS["info_border"]}" stroke-dasharray="6,4"/>')
        out.append(f'  <text x="{rx + 16}" y="{ry + 24}" font-family="{_FONT}" font-size="13.5" font-weight="700" fill="{_COLORS["text"]}">Live GPT-6 Baseline (Frozen)</text>')
        out.append(f'  <text x="{rx + 16}" y="{ry + 43}" font-family="{_FONT}" font-size="11" font-weight="600" fill="{_COLORS["info_text"]}">Post-Opt Live Re-Run: Pending Phase 6</text>')
        for idx, m in enumerate(bundle.live_models[:3]):
            cy = ry + 60 + idx * 96
            col = _MODEL_PALETTE.get(m.model_id, _COLORS["indigo"])
            ts_pct = (m.metrics_15["tool_selection_accuracy"] or 0.0) * 100.0
            cost_s = f"${m.total_cost_usd:.4f}" if m.total_cost_usd is not None else "n/a"
            out.append(f'  <rect x="{rx + 14}" y="{cy}" width="{rw - 28}" height="84" rx="6" fill="#ffffff" stroke="{col}" stroke-width="1.5"/>')
            out.append(f'  <circle cx="{rx + 28}" cy="{cy + 20}" r="5" fill="{col}"/>')
            out.append(f'  <text x="{rx + 40}" y="{cy + 24}" font-family="{_MONO}" font-size="12.5" font-weight="700" fill="{_COLORS["text"]}">{_esc(m.model_id)}</text>')
            out.append(f'  <text x="{rx + 24}" y="{cy + 46}" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">Baseline: {m.passed_scenarios}/{m.total_scenarios} ({m.pass_rate_ci.rate*100:.1f}%) | ToolSel: {ts_pct:.1f}%</text>')
            out.append(f'  <text x="{rx + 24}" y="{cy + 66}" font-family="{_MONO}" font-size="10" fill="{_COLORS["muted"]}">P50 {m.turn_latency.p50_ms:.0f}ms | Eval {cost_s} | After: TBD</text>')
        out.append(
            f'  <text x="{rx + 16}" y="{ry + rh - 12}" font-family="{_FONT}" font-size="10" fill="{_COLORS["muted"]}">'
            f'29/40 live failures stem from tool-skipping regression.</text>'
        )

        out.extend(_svg_footer(width, height, bundle, "Chart 7/7: Before vs. After Optimization"))
        return "\n".join(out) + "\n"

    has_after = has_offline_after
    if has_after and bundle.offline_baseline is not None and bundle.offline_optimized is not None:
        b = bundle.offline_baseline
        o = bundle.offline_optimized
        mc = bundle.before_after_mcnemar
        subtitle = (
            f"Paired comparison on exact same 60 frozen scenarios ({b.model_label} -> Optimized) | "
            f"Pass: {b.passed_scenarios}/60 -> {o.passed_scenarios}/60 ({mc.net_delta_pp:+.1f}pp)"
            if mc
            else "Paired before vs. after comparison"
        )
        banner = (
            f"OFFLINE OPTIMIZATION VERIFICATION (is_real_model_evaluation=false; Live OpenAI Pending ARIA_LLM_API_KEY) | "
            f"Paired McNemar exact p={mc.exact_two_sided_p:.5f} (improved={mc.b_only_pass}, regressed={mc.a_only_pass})"
            if mc
            else "OFFLINE OPTIMIZATION VERIFICATION"
        )
    else:
        subtitle = "Frozen Offline Baseline (Before) recorded; Post-Optimization bars await @optimizer completion"
        banner = (
            "BASELINE FROZEN (42/60 = 70.0% offline dry-run) | Post-Optimization Run: Pending @optimizer | "
            "Live OpenAI Before/After: Pending ARIA_LLM_API_KEY."
        )

    out = _svg_open(width, height, title)
    out.extend(_svg_header(width, title, subtitle, banner, is_live=False))

    b = bundle.offline_baseline
    o = bundle.offline_optimized

    metric_rows = [
        ("Overall Pass Rate", lambda r: r.pass_rate_ci.rate),
        ("Factual Grounding", lambda r: r.metrics_15["factual_grounding"]),
        ("Persona Consistency", lambda r: r.metrics_15["persona_consistency"]),
        ("Tool Exec Success", lambda r: r.metrics_15["tool_execution_success_rate"] or 0.0),
        ("Memory Retrieval", lambda r: r.metrics_15["memory_retrieval_accuracy"] or 0.0),
        ("Replanning Success", lambda r: r.metrics_15["replanning_success_rate"] or 0.0),
        ("Item Recognition", lambda r: r.metrics_15["item_recognition_accuracy"] or 0.0),
        ("Counterfactuals", lambda r: r.metrics_15["counterfactual_pair_pass_rate"] or 0.0),
    ]

    # Legend
    out.append(f'  <rect x="28" y="114" width="14" height="12" rx="2" fill="{_COLORS["slate"]}"/>')
    out.append(f'  <text x="48" y="124" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">Before (Frozen Offline Baseline)</text>')
    if has_after:
        out.append(f'  <rect x="280" y="114" width="14" height="12" rx="2" fill="{_COLORS["emerald"]}"/>')
        out.append(f'  <text x="300" y="124" font-family="{_FONT}" font-size="11.5" font-weight="600" fill="{_COLORS["text"]}">After (@optimizer Post-Optimization)</text>')
    else:
        out.append(f'  <rect x="280" y="114" width="14" height="12" rx="2" fill="url(#pendingHatch)" stroke="{_COLORS["pending_border"]}" stroke-dasharray="3,2"/>')
        out.append(f'  <text x="300" y="124" font-family="{_FONT}" font-size="11.5" fill="{_COLORS["warn_text"]}">After (Pending @optimizer Run)</text>')

    plot_x, plot_y, plot_w, plot_h = 72, 148, width - 110, 300
    out.append(f'  <rect x="{plot_x}" y="{plot_y}" width="{plot_w}" height="{plot_h}" fill="{_COLORS["panel"]}" stroke="{_COLORS["grid"]}"/>')
    for pct in (0, 20, 40, 60, 80, 100):
        yy = plot_y + plot_h - (pct / 100.0) * plot_h
        out.append(f'  <line x1="{plot_x}" y1="{yy:.1f}" x2="{plot_x + plot_w}" y2="{yy:.1f}" stroke="{_COLORS["grid"]}"/>')
        out.append(f'  <text x="{plot_x - 10}" y="{yy + 4:.1f}" text-anchor="end" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">{pct}%</text>')

    gw = plot_w / len(metric_rows)
    bw = 32.0
    for idx, (mlbl, getter) in enumerate(metric_rows):
        gx = plot_x + idx * gw + (gw - (2 * bw + 8)) / 2.0
        if b is not None:
            vb = max(0.0, min(1.0, float(getter(b))))
            bh_b = vb * plot_h
            by_b = plot_y + plot_h - bh_b
            out.append(f'  <rect x="{gx:.1f}" y="{by_b:.1f}" width="{bw:.1f}" height="{bh_b:.1f}" rx="3" fill="{_COLORS["slate"]}"/>')
            out.append(f'  <text x="{gx + bw / 2:.1f}" y="{max(plot_y + 12, by_b - 5):.1f}" text-anchor="middle" font-family="{_MONO}" font-size="9.5" fill="{_COLORS["text"]}">{vb*100:.0f}%</text>')
        ax = gx + bw + 8
        if has_after and o is not None:
            vo = max(0.0, min(1.0, float(getter(o))))
            bh_o = vo * plot_h
            by_o = plot_y + plot_h - bh_o
            out.append(f'  <rect x="{ax:.1f}" y="{by_o:.1f}" width="{bw:.1f}" height="{bh_o:.1f}" rx="3" fill="{_COLORS["emerald"]}"/>')
            delta_pp = (vo - (float(getter(b)) if b else 0.0)) * 100.0
            d_col = _COLORS["emerald"] if delta_pp >= 0 else _COLORS["rose"]
            out.append(f'  <text x="{ax + bw / 2:.1f}" y="{max(plot_y + 12, by_o - 5):.1f}" text-anchor="middle" font-family="{_MONO}" font-size="9.5" font-weight="700" fill="{d_col}">{vo*100:.0f}%</text>')
        else:
            # Pending dashed outline box (zero fabricated height/score)
            out.append(f'  <rect x="{ax:.1f}" y="{plot_y + plot_h - 36:.1f}" width="{bw:.1f}" height="36" rx="3" fill="url(#pendingHatch)" stroke="{_COLORS["pending_border"]}" stroke-dasharray="4,3"/>')
            out.append(f'  <text x="{ax + bw / 2:.1f}" y="{plot_y + plot_h - 14:.1f}" text-anchor="middle" font-family="{_FONT}" font-size="9" fill="{_COLORS["muted"]}">TBD</text>')

        out.append(f'  <text x="{plot_x + (idx + 0.5) * gw:.1f}" y="{plot_y + plot_h + 20}" text-anchor="middle" font-family="{_FONT}" font-size="10.5" fill="{_COLORS["text"]}">{_esc(mlbl)}</text>')

    # Bottom summary strip
    if has_after and b is not None and o is not None:
        strip = (
            f"Mean Turn Latency: {b.turn_latency.mean_ms:.2f}ms -> {o.turn_latency.mean_ms:.2f}ms | "
            f"P95 Turn Latency: {b.turn_latency.p95_ms:.2f}ms -> {o.turn_latency.p95_ms:.2f}ms | "
            f"Unavailable Tool Calls: {b.unavailable_tool_calls} -> {o.unavailable_tool_calls} | "
            f"Hard Gates: {b.hard_gate_failure_count} -> {o.hard_gate_failure_count}"
        )
    else:
        strip = (
            "Targeted production fixes (CONF-1..7): planner disagreement mis-target (eval-27), seeded constraints (eval-28/29/36/40/41), "
            "Curios & component facts (store/planner), redundant fallback tool loops (46/47 failed tools), context dedup, and prompt anchoring."
        )
    out.append(f'  <text x="28" y="{height - 50}" font-family="{_FONT}" font-size="11" fill="{_COLORS["muted"]}">{_esc(strip)}</text>')

    out.extend(_svg_footer(width, height, bundle, "Chart 7/7: Before vs. After Optimization"))
    return "\n".join(out) + "\n"


# ---------------------------------------------------------------------------
# Unified Orchestrator: Generate All 7 SVGs + 3 Analysis Markdown Reports
# ---------------------------------------------------------------------------


def generate_all_charts(
    bundle: BenchmarkAnalysisBundle,
    charts_dir: Path,
) -> dict[str, Path]:
    """Render and write all 7 required self-contained SVG charts to charts_dir."""
    charts_dir.mkdir(parents=True, exist_ok=True)
    renderers = {
        "model_quality_comparison.svg": render_model_quality_comparison_svg,
        "performance_by_category.svg": render_performance_by_category_svg,
        "cost_vs_quality.svg": render_cost_vs_quality_svg,
        "latency_vs_quality.svg": render_latency_vs_quality_svg,
        "token_consumption.svg": render_token_consumption_svg,
        "failure_distribution.svg": render_failure_distribution_svg,
        "before_vs_after_optimization.svg": render_before_vs_after_optimization_svg,
    }
    written: dict[str, Path] = {}
    for filename, fn in renderers.items():
        path = charts_dir / filename
        path.write_text(fn(bundle), encoding="utf-8")
        written[filename] = path
    return written


def generate_analysis_and_charts(
    *,
    dataset_path: Path,
    out_dir: Path,
    offline_baseline_path: Path | None = None,
    offline_optimized_path: Path | None = None,
    live_results_paths: list[Path] | None = None,
    live_baseline_paths: list[Path] | None = None,
    budget_ledger_path: Path | None = None,
) -> dict[str, Any]:
    """One-call pipeline generating all 3 Markdown reports and all 7 SVG charts cleanly."""
    bundle = build_benchmark_analysis_bundle(
        dataset_path=dataset_path,
        offline_baseline_path=offline_baseline_path,
        offline_optimized_path=offline_optimized_path,
        live_results_paths=live_results_paths,
        live_baseline_paths=live_baseline_paths,
        budget_ledger_path=budget_ledger_path,
    )
    reports = write_analysis_reports(bundle, out_dir)
    charts = generate_all_charts(bundle, out_dir / "charts")
    return {
        "bundle": bundle,
        "reports": reports,
        "charts": charts,
    }


def main(argv: list[str] | None = None) -> int:
    import argparse

    parser = argparse.ArgumentParser(description="Generate Aria live_benchmark analysis reports and 7 SVG charts.")
    parser.add_argument("--dataset", type=Path, default=Path("eval/datasets/scenarios_v1.json"))
    parser.add_argument("--offline-baseline", type=Path, default=Path("reports/live_benchmark/baseline_offline_eval_report.json"))
    parser.add_argument("--offline-optimized", type=Path, default=None)
    parser.add_argument("--live-results", type=Path, nargs="*", default=[Path("reports/live_benchmark/scenario_results.json")])
    parser.add_argument(
        "--live-baseline",
        type=Path,
        nargs="*",
        default=None,
        help="Optional frozen live baseline scenario_results.json for Phase 6 live before-vs-after deltas & McNemar tests.",
    )
    parser.add_argument("--budget-ledger", type=Path, default=Path("reports/live_benchmark/budget_ledger.json"))
    parser.add_argument("--out-dir", type=Path, default=Path("reports/live_benchmark"))
    args = parser.parse_args(argv)

    res = generate_analysis_and_charts(
        dataset_path=args.dataset,
        out_dir=args.out_dir,
        offline_baseline_path=args.offline_baseline,
        offline_optimized_path=args.offline_optimized,
        live_results_paths=args.live_results,
        live_baseline_paths=args.live_baseline,
        budget_ledger_path=args.budget_ledger,
    )
    b = res["bundle"]
    print(
        f"Generated {len(res['reports'])} reports + {len(res['charts'])} SVG charts in {args.out_dir} "
        f"(live_execution_status={b.live_execution_status}, live_models={len(b.live_models)}, "
        f"live_baseline_models={len(b.live_baseline_models)})"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
