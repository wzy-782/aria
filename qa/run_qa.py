#!/usr/bin/env python3
"""Single-command QA runner for Aria black-box tests.

Executes `qa/tests/` via project-local pytest, parses exact JUnit results, and writes
a structured summary to `qa/results.md` distinguishing:
- Written (total collected cases)
- Run (executed cases = Passed + Failed)
- Passed
- Failed (failures + errors)
- Blocked (cases skipped with `BLOCKED_` prefix, e.g. pending Stage 2 wiring)

Never counts blocked or skipped checks as passing.
"""

from __future__ import annotations

import argparse
import subprocess
import sys
import tempfile
import xml.etree.ElementTree as ET
from collections import defaultdict
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
for candidate in (str(REPO_ROOT / "backend"), str(REPO_ROOT)):
    if candidate not in sys.path:
        sys.path.insert(0, candidate)

from aria.shared.schemas import SCHEMA_VERSION
from qa.tests._integration import probe_wiring_status


@dataclass(slots=True)
class TestCaseOutcome:
    module: str
    name: str
    status: str  # "passed" | "failed" | "blocked" | "skipped"
    message: str = ""
    duration_s: float = 0.0


def parse_junit_xml(xml_path: Path) -> list[TestCaseOutcome]:
    tree = ET.parse(xml_path)
    root = tree.getroot()
    cases: list[TestCaseOutcome] = []

    for tc in root.iter("testcase"):
        classname = tc.attrib.get("classname", "unknown")
        name = tc.attrib.get("name", "unknown")
        duration = float(tc.attrib.get("time", "0") or 0.0)
        failure = tc.find("failure")
        error = tc.find("error")
        skipped = tc.find("skipped")

        if failure is not None or error is not None:
            node = failure if failure is not None else error
            msg = (node.attrib.get("message", "") if node is not None else "").strip()
            if not msg and node is not None and node.text:
                msg = node.text.strip().splitlines()[-1]
            cases.append(TestCaseOutcome(classname, name, "failed", msg, duration))
        elif skipped is not None:
            msg = (skipped.attrib.get("message", "") or (skipped.text or "")).strip()
            status = "blocked" if "BLOCKED_" in msg else "skipped"
            cases.append(TestCaseOutcome(classname, name, status, msg, duration))
        else:
            cases.append(TestCaseOutcome(classname, name, "passed", "", duration))

    return cases


def render_results_markdown(
    cases: list[TestCaseOutcome],
    command_str: str,
    wiring: dict[str, bool],
    exit_code: int,
) -> str:
    written = len(cases)
    passed = sum(1 for c in cases if c.status == "passed")
    failed = sum(1 for c in cases if c.status == "failed")
    blocked = sum(1 for c in cases if c.status == "blocked")
    other_skipped = sum(1 for c in cases if c.status == "skipped")
    run_count = passed + failed

    by_module: dict[str, list[TestCaseOutcome]] = defaultdict(list)
    for case in cases:
        by_module[case.module].append(case)

    ts = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M:%SZ")
    lines = [
        "# Aria QA Execution Results",
        "",
        f"- **Timestamp (UTC)**: {ts}",
        f"- **Contract Revision**: `v{SCHEMA_VERSION}`",
        f"- **Command**: `{command_str}`",
        f"- **Pytest Exit Code**: `{exit_code}`",
        "",
        "## Summary Counts",
        "",
        "| Metric | Count | Notes |",
        "|---|---:|---|",
        f"| **Written** | {written} | Total test cases collected under `qa/tests/` |",
        f"| **Run** | {run_count} | Executed assertions (`Passed + Failed`) |",
        f"| **Passed** | {passed} | Verified passing assertions |",
        f"| **Failed** | {failed} | Failures or runtime errors |",
        f"| **Blocked** | {blocked} | Blocked on unwired Stage 2 modules or unavailable boundary (never counted as Passed) |",
        f"| **Skipped (Other)** | {other_skipped} | Non-blocked skips |",
        "",
        "## Backend Integration Wiring Probe",
        "",
        "| Module | Available |",
        "|---|---|",
    ]
    for mod_name, present in wiring.items():
        lines.append(f"| `{mod_name}` | {'yes' if present else 'no (pending wiring)'} |")

    lines.extend(
        [
            "",
            "## Results by Test Module",
            "",
            "| Module | Written | Run | Passed | Failed | Blocked |",
            "|---|---:|---:|---:|---:|---:|",
        ]
    )
    for mod in sorted(by_module.keys()):
        group = by_module[mod]
        m_w = len(group)
        m_p = sum(1 for c in group if c.status == "passed")
        m_f = sum(1 for c in group if c.status == "failed")
        m_b = sum(1 for c in group if c.status == "blocked")
        m_r = m_p + m_f
        lines.append(f"| `{mod}` | {m_w} | {m_r} | {m_p} | {m_f} | {m_b} |")

    failures = [c for c in cases if c.status == "failed"]
    if failures:
        lines.extend(["", "## Failures", ""])
        for c in failures:
            lines.append(f"- **`{c.module}::{c.name}`**: {c.message}")

    blocked_cases = [c for c in cases if c.status == "blocked"]
    if blocked_cases:
        lines.extend(["", "## Blocked Cases", ""])
        for c in blocked_cases:
            lines.append(f"- **`{c.module}::{c.name}`**: {c.message}")

    lines.extend(
        [
            "",
            "## Verification Boundary Reminder",
            "",
            "- Automated tests in `qa/tests/` verify contract schemas, security invariants, synthetic worlds, and (once wired) the real integrated Python backend using deterministic fake/injected boundaries.",
            "- Live cloud LLM quality requires opt-in execution of `qa/eval_live.py --run-live` with `ARIA_LLM_API_KEY` and scoring via `qa/rubric.md`.",
            "- Live Minecraft 1.21.1 NeoForge GUI gameplay requires manual verification on Windows 11 via `qa/live_checklist.md`.",
            "",
        ]
    )
    return "\n".join(lines)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run Aria QA suite and write qa/results.md.")
    parser.add_argument(
        "--output",
        type=Path,
        default=REPO_ROOT / "qa" / "results.md",
        help="Path for structured Markdown results summary (default: qa/results.md).",
    )
    parser.add_argument(
        "--strict",
        action="store_true",
        help="Exit non-zero if ANY test is blocked (use for Stage 2/3 integration gate).",
    )
    parser.add_argument(
        "pytest_args",
        nargs=argparse.REMAINDER,
        help="Optional extra arguments forwarded to pytest.",
    )
    args = parser.parse_args(argv)

    venv_pytest = REPO_ROOT / ".venv" / "bin" / "pytest"
    pytest_cmd = [str(venv_pytest)] if venv_pytest.exists() else [sys.executable, "-m", "pytest"]

    with tempfile.TemporaryDirectory(prefix="aria_qa_junit_") as tmp_dir:
        junit_path = Path(tmp_dir) / "qa_junit.xml"
        cmd = [
            *pytest_cmd,
            "-v",
            "qa/tests",
            f"--junitxml={junit_path}",
            *(a for a in args.pytest_args if a != "--"),
        ]
        display_cmd = ".venv/bin/pytest -v qa/tests"
        proc = subprocess.run(cmd, cwd=REPO_ROOT, check=False)

        if not junit_path.exists():
            print("ERROR: pytest did not generate JUnit XML output.", file=sys.stderr)
            return proc.returncode or 1

        cases = parse_junit_xml(junit_path)

    wiring = probe_wiring_status()
    markdown = render_results_markdown(cases, display_cmd, wiring, proc.returncode)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(markdown, encoding="utf-8")

    written = len(cases)
    passed = sum(1 for c in cases if c.status == "passed")
    failed = sum(1 for c in cases if c.status == "failed")
    blocked = sum(1 for c in cases if c.status == "blocked")
    run_count = passed + failed

    print(
        f"QA Summary -> Written: {written} | Run: {run_count} | Passed: {passed} | "
        f"Failed: {failed} | Blocked: {blocked} -> {args.output}"
    )

    if failed > 0 or proc.returncode not in (0, 5):
        return 1
    if args.strict and blocked > 0:
        print("STRICT MODE FAILED: blocked tests remain.", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
