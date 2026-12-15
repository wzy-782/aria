"""Command-line interface for Aria L4 behavioral evaluation.

Subcommands:
- `validate`  : Validate dataset schema, Aria contracts, 20-category coverage, and counterfactual pairs.
- `dry-run`   : Execute offline pipeline dry-run via DeterministicFakeProvider (0 paid API calls).
- `run`       : Execute opt-in live cloud model evaluation (refuses without `--live` + API key).
- `compare`   : Compare multiple models (`--models-config ... --live` or offline `--from-results a.json b.json`).
- `report`    : Regenerate JSON/CSV/Markdown reports from an existing results JSON file.
"""

from __future__ import annotations

import argparse
import asyncio
import json
import sys
from pathlib import Path
from typing import Sequence

from eval import REPO_ROOT
from eval.datasets import DEFAULT_DATASET_PATH
from eval.metrics import validate_dataset
from eval.reports import write_comparison_reports, write_eval_run_reports
from eval.runner import (
    LiveSafetyError,
    assert_live_authorized,
    build_comparison_report,
    load_dataset,
    run_live_evaluation,
    run_offline_dry_run,
)
from eval.schemas import (
    EvalRunReport,
    JudgeConfig,
    ModelComparisonReport,
    ModelEvalTarget,
    ModelPricingConfig,
    MultiModelComparisonConfig,
)

DEFAULT_OUT_DIR = REPO_ROOT / "reports" / "evaluation"


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        prog="python -m eval.cli",
        description="Aria L4 Behavioral Evaluation Framework CLI (zero accidental paid API calls).",
    )
    sub = parser.add_subparsers(dest="command", required=True)

    # 1. validate
    p_val = sub.add_parser("validate", help="Validate frozen evaluation dataset schema & coverage.")
    p_val.add_argument("--dataset", type=Path, default=DEFAULT_DATASET_PATH)

    # 2. dry-run
    p_dry = sub.add_parser(
        "dry-run",
        help="Offline pipeline dry-run using deterministic fake provider (0 paid API calls).",
    )
    p_dry.add_argument("--dataset", type=Path, default=DEFAULT_DATASET_PATH)
    p_dry.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR)
    p_dry.add_argument("--categories", nargs="*", default=None)
    p_dry.add_argument("--limit", type=int, default=None)

    # 3. run (live single model — strictly opt-in)
    p_run = sub.add_parser(
        "run",
        help="Opt-in live cloud model evaluation (refuses without --live and non-empty API key).",
    )
    p_run.add_argument("--dataset", type=Path, default=DEFAULT_DATASET_PATH)
    p_run.add_argument("--model", required=True, help="Cloud model ID.")
    p_run.add_argument("--label", default=None, help="Display label for the model (defaults to --model).")
    p_run.add_argument("--endpoint", required=True, help="OpenAI-compatible base URL.")
    p_run.add_argument("--api-key-env", default="ARIA_LLM_API_KEY", help="Env var holding the API key.")
    p_run.add_argument("--live", action="store_true", help="Explicit opt-in required for paid cloud calls.")
    p_run.add_argument("--timeout-s", type=float, default=30.0)
    p_run.add_argument("--max-output-tokens", type=int, default=500)
    p_run.add_argument("--pricing-input", type=float, default=None, help="Explicit USD per 1M input tokens.")
    p_run.add_argument("--pricing-output", type=float, default=None, help="Explicit USD per 1M output tokens.")
    p_run.add_argument("--enable-judge", action="store_true", help="Opt-in LLM-as-a-judge for subjective dimensions.")
    p_run.add_argument("--judge-model", default="gpt-4.1-mini")
    p_run.add_argument("--judge-endpoint", default="https://api.openai.com/v1")
    p_run.add_argument("--judge-api-key-env", default="ARIA_JUDGE_API_KEY")
    p_run.add_argument("--categories", nargs="*", default=None)
    p_run.add_argument("--limit", type=int, default=None)
    p_run.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR / "live_run")

    # 4. compare
    p_cmp = sub.add_parser(
        "compare",
        help="Multi-model comparison (--models-config + --live, OR offline --from-results a.json b.json).",
    )
    p_cmp.add_argument("--dataset", type=Path, default=DEFAULT_DATASET_PATH)
    p_cmp.add_argument("--models-config", type=Path, default=None, help="JSON config describing models to evaluate live.")
    p_cmp.add_argument("--live", action="store_true", help="Explicit opt-in required when using --models-config.")
    p_cmp.add_argument(
        "--from-results",
        nargs="+",
        type=Path,
        default=None,
        help="Offline comparison from 2+ existing eval_report.json files (zero network calls).",
    )
    p_cmp.add_argument("--categories", nargs="*", default=None)
    p_cmp.add_argument("--limit", type=int, default=None)
    p_cmp.add_argument("--out-dir", type=Path, default=DEFAULT_OUT_DIR / "comparison")

    # 5. report
    p_rep = sub.add_parser(
        "report",
        help="Generate JSON, CSV, and Markdown summary reports from an existing results JSON.",
    )
    p_rep.add_argument("--input", type=Path, required=True, help="Path to eval_report.json or comparison_report.json.")
    p_rep.add_argument("--out-dir", type=Path, required=True)

    return parser


def _cmd_validate(args: argparse.Namespace) -> int:
    dataset = load_dataset(args.dataset)
    summary = validate_dataset(dataset)
    print(f"Dataset: {summary['dataset_id']} ({args.dataset})")
    print(f"SHA-256: {summary['dataset_sha256']}")
    print(
        f"Scenarios: {summary['total_scenarios']} | Categories: {summary['categories_covered']}/{summary['required_categories']} | "
        f"Multi-turn: {summary['multi_turn_scenarios']} | Counterfactual groups: {summary['counterfactual_groups']} "
        f"({summary['counterfactual_scenarios']} scenarios)"
    )
    if not summary["valid"]:
        print("VALIDATION FAILED:", file=sys.stderr)
        for err in summary["errors"]:
            print(f"  - {err}", file=sys.stderr)
        return 1
    print("VALIDATION OK: All schema, Aria WorldSnapshot/GameEvent contracts, and 20-category checks passed.")
    return 0


def _cmd_dry_run(args: argparse.Namespace) -> int:
    dataset = load_dataset(args.dataset)
    val = validate_dataset(dataset)
    if not val["valid"]:
        print("Refusing dry-run on invalid dataset:", file=sys.stderr)
        for err in val["errors"]:
            print(f"  - {err}", file=sys.stderr)
        return 1

    report = asyncio.run(
        run_offline_dry_run(
            dataset,
            dataset_path=args.dataset,
            categories=args.categories,
            limit=args.limit,
        )
    )
    paths = write_eval_run_reports(report, args.out_dir)
    print(
        f"[OFFLINE DRY-RUN COMPLETE] is_real_model_evaluation=false | "
        f"scenarios={report.total_scenarios} | passed={report.passed_scenarios} | "
        f"hard_gate_failures={report.hard_gate_failure_count} | "
        f"counterfactual_groups_passed={sum(1 for g in report.counterfactual_groups if g.passed)}/{len(report.counterfactual_groups)}"
    )
    print(f"Reports written: json={paths['json']}, csv={paths['csv']}, md={paths['markdown']}")
    return 0


def _cmd_run(args: argparse.Namespace) -> int:
    pricing: ModelPricingConfig | None = None
    if args.pricing_input is not None or args.pricing_output is not None:
        if args.pricing_input is None or args.pricing_output is None:
            print("ERROR: Both --pricing-input and --pricing-output must be provided together.", file=sys.stderr)
            return 2
        pricing = ModelPricingConfig(
            input_cost_per_1m_tokens_usd=args.pricing_input,
            output_cost_per_1m_tokens_usd=args.pricing_output,
        )

    target = ModelEvalTarget(
        label=args.label or args.model,
        model=args.model,
        endpoint=args.endpoint,
        api_key_env=args.api_key_env,
        timeout_s=args.timeout_s,
        max_output_tokens=args.max_output_tokens,
        pricing=pricing,
    )

    try:
        assert_live_authorized(target, live=args.live)
    except LiveSafetyError as exc:
        print(f"SAFETY BLOCK: {exc}", file=sys.stderr)
        return 2

    judge_cfg: JudgeConfig | None = None
    if args.enable_judge:
        judge_cfg = JudgeConfig(
            enabled=True,
            model=args.judge_model,
            endpoint=args.judge_endpoint,
            api_key_env=args.judge_api_key_env,
        )

    dataset = load_dataset(args.dataset)
    val = validate_dataset(dataset)
    if not val["valid"]:
        print("Refusing live run on invalid dataset.", file=sys.stderr)
        return 1

    try:
        report = asyncio.run(
            run_live_evaluation(
                dataset,
                target,
                dataset_path=args.dataset,
                live=args.live,
                judge_config=judge_cfg,
                categories=args.categories,
                limit=args.limit,
            )
        )
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 2

    paths = write_eval_run_reports(report, args.out_dir)
    print(
        f"[LIVE EVAL COMPLETE] model={report.model_label} | "
        f"passed={report.passed_scenarios}/{report.total_scenarios} | "
        f"hard_gate_failures={report.hard_gate_failure_count}"
    )
    print(f"Reports written: json={paths['json']}, csv={paths['csv']}, md={paths['markdown']}")
    return 0


def _cmd_compare(args: argparse.Namespace) -> int:
    if args.from_results:
        if len(args.from_results) < 2:
            print("ERROR: --from-results requires at least 2 eval_report.json paths.", file=sys.stderr)
            return 2
        reports = [
            EvalRunReport.model_validate(json.loads(p.read_text(encoding="utf-8")))
            for p in args.from_results
        ]
        cmp_report = build_comparison_report(reports)
        paths = write_comparison_reports(cmp_report, args.out_dir)
        print(
            f"[OFFLINE COMPARISON COMPLETE] compared={len(reports)} runs | "
            f"all_real_models={cmp_report.all_runs_are_real_models}"
        )
        print(f"Reports written: json={paths['json']}, csv={paths['csv']}, md={paths['markdown']}")
        return 0

    if not args.models_config:
        print("ERROR: Specify either --from-results <a.json> <b.json> or --models-config <json> --live.", file=sys.stderr)
        return 2

    cfg = MultiModelComparisonConfig.model_validate(
        json.loads(args.models_config.read_text(encoding="utf-8"))
    )
    # Validate ALL model & optional judge API keys upfront before spending any tokens
    for target in cfg.models:
        try:
            assert_live_authorized(target, live=args.live)
        except LiveSafetyError as exc:
            print(f"SAFETY BLOCK: {exc}", file=sys.stderr)
            return 2

    if cfg.judge is not None and cfg.judge.enabled:
        from eval.judge import JudgeSafetyError, LLMJudge

        try:
            LLMJudge(cfg.judge, live_enabled=args.live)._require_authorized_api_key()
        except JudgeSafetyError as exc:
            print(f"SAFETY BLOCK: {exc}", file=sys.stderr)
            return 2

    dataset = load_dataset(args.dataset)
    val = validate_dataset(dataset)
    if not val["valid"]:
        print("Refusing live comparison on invalid dataset.", file=sys.stderr)
        return 1

    async def _run_all() -> list[EvalRunReport]:
        out: list[EvalRunReport] = []
        for target in cfg.models:
            rep = await run_live_evaluation(
                dataset,
                target,
                dataset_path=args.dataset,
                live=args.live,
                judge_config=cfg.judge,
                categories=args.categories,
                limit=args.limit,
            )
            slug = "".join(ch if ch.isalnum() or ch in "-_" else "_" for ch in target.label)
            write_eval_run_reports(rep, args.out_dir / slug)
            out.append(rep)
        return out

    try:
        reports = asyncio.run(_run_all())
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 2

    cmp_report = build_comparison_report(reports)
    paths = write_comparison_reports(cmp_report, args.out_dir)
    print(f"[LIVE COMPARISON COMPLETE] compared={len(reports)} models")
    print(f"Reports written: json={paths['json']}, csv={paths['csv']}, md={paths['markdown']}")
    return 0


def _cmd_report(args: argparse.Namespace) -> int:
    raw = json.loads(args.input.read_text(encoding="utf-8"))
    if "scenario_results" in raw:
        rep = EvalRunReport.model_validate(raw)
        paths = write_eval_run_reports(rep, args.out_dir)
        print(f"[REPORT GENERATED] single-run -> {paths['markdown']}")
        return 0
    if "per_scenario_deltas" in raw:
        cmp_rep = ModelComparisonReport.model_validate(raw)
        paths = write_comparison_reports(cmp_rep, args.out_dir)
        print(f"[REPORT GENERATED] comparison -> {paths['markdown']}")
        return 0
    print("ERROR: Unrecognized report JSON format.", file=sys.stderr)
    return 2


def main(argv: Sequence[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    if args.command == "validate":
        return _cmd_validate(args)
    if args.command == "dry-run":
        return _cmd_dry_run(args)
    if args.command == "run":
        return _cmd_run(args)
    if args.command == "compare":
        return _cmd_compare(args)
    if args.command == "report":
        return _cmd_report(args)
    return 2


if __name__ == "__main__":
    raise SystemExit(main())
