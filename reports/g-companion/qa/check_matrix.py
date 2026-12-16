#!/usr/bin/env python3
"""Offline pure-Python standard-library validator for G-Companion behavior matrix CSV files.

Checks:
  1. Exact frozen 12-column header (BOARD_CONTRACT.md Section 2).
  2. Strict RFC 4180 parsing and exact 12-column row width (catches unquoted commas).
  3. Non-empty fields, valid/unique case_id across checked rows.
  4. Frozen enums: domain, baseline_status, verification_layer.
  5. Hard invariant: cloud_requests_max == 0 (for ordinary companion behaviors).
  6. Evidence-level consistency (prevents claiming headless runs proved manual GUI observation).
  7. CSV double-quoting hygiene on multi-clause/punctuated/Chinese text fields.
  8. Optional --repo-root verification of referenced Java source files and line numbers.
  9. Optional scope-creep lint against forbidden mechanics unless explicitly negated.
"""

from __future__ import annotations

import argparse
import csv
import json
import re
import sys
from collections import Counter
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

EXPECTED_HEADER: List[str] = [
    "case_id",
    "domain",
    "scenario",
    "precondition",
    "action_trigger",
    "expected_result",
    "baseline_status",
    "verification_layer",
    "observables",
    "cloud_requests_max",
    "owner",
    "repro_ref",
]

ALLOWED_DOMAINS = {
    "move",
    "combat",
    "lifecycle",
    "offline_no_key",
    "ui_observation",
}

ALLOWED_BASELINE_STATUS = {
    "observed_pass",
    "observed_fail",
    "static_code_gap",
    "unimplemented",
    "manual_unverified",
}

ALLOWED_VERIFICATION_LAYERS = {
    "unit_test",
    "gametest",
    "manual_observation",
}

TEXT_COLUMNS_REQUIRING_QUOTES = {
    2,  # scenario
    3,  # precondition
    4,  # action_trigger
    5,  # expected_result
    8,  # observables
    11,  # repro_ref
}

CASE_ID_RE = re.compile(r"^[A-Z][A-Z0-9_-]{2,47}$")
JAVA_REF_RE = re.compile(
    r"(?P<path>(?:[A-Za-z0-9_.-]+/)*[A-Z][A-Za-z0-9_]*\.java)"
    r"(?:(?:#L|:)(?P<lines>[0-9L,\-]+))?"
)
LINE_NUM_RE = re.compile(r"\d+")
FORBIDDEN_SCOPE_TOKENS = [
    "技能树",
    "转职系统",
    "情绪拒绝",
    "好感度拒绝",
    "房屋识别",
    "床位识别",
    "LLM战斗决策",
    "LLM移动决策",
]
NEGATION_HINTS = ("不", "无", "禁", "严禁", "非", "避免", "排除", "未", "无需", "不得")


def split_raw_csv_records(raw_text: str) -> List[Tuple[int, List[Tuple[str, bool]]]]:
    """Lightweight RFC 4180 tokenizer returning (start_line_no, [(field_text, was_quoted), ...])."""
    records: List[Tuple[int, List[Tuple[str, bool]]]] = []
    i = 0
    n = len(raw_text)
    line_no = 1

    while i < n:
        rec_start_line = line_no
        fields: List[Tuple[str, bool]] = []
        while True:
            if i < n and raw_text[i] == '"':
                i += 1
                buf: List[str] = []
                closed = False
                while i < n:
                    ch = raw_text[i]
                    if ch == '"':
                        if i + 1 < n and raw_text[i + 1] == '"':
                            buf.append('"')
                            i += 2
                        else:
                            i += 1
                            closed = True
                            break
                    else:
                        if ch == "\n":
                            line_no += 1
                        buf.append(ch)
                        i += 1
                if not closed:
                    raise ValueError(f"Unclosed double quote starting near line {rec_start_line}")
                fields.append(("".join(buf), True))
                if i < n and raw_text[i] == ",":
                    i += 1
                    continue
                if i < n and raw_text[i] == "\r":
                    i += 1
                if i < n and raw_text[i] == "\n":
                    i += 1
                    line_no += 1
                    break
                if i >= n:
                    break
                raise ValueError(
                    f"Unexpected character {raw_text[i]!r} after closing quote on line {line_no}"
                )
            else:
                buf = []
                while i < n and raw_text[i] not in (",", "\r", "\n"):
                    buf.append(raw_text[i])
                    i += 1
                fields.append(("".join(buf), False))
                if i < n and raw_text[i] == ",":
                    i += 1
                    continue
                if i < n and raw_text[i] == "\r":
                    i += 1
                if i < n and raw_text[i] == "\n":
                    i += 1
                    line_no += 1
                    break
                if i >= n:
                    break
        if len(fields) == 1 and fields[0] == ("", False):
            # Ignore trailing blank line
            continue
        records.append((rec_start_line, fields))
    return records


def needs_quoting(value: str) -> bool:
    if any(ch in value for ch in (",", ";", '"', "\n", "\r", "|")):
        return True
    if any(ord(ch) > 127 for ch in value):
        return True
    return False


def build_java_file_index(repo_root: Path) -> Tuple[Dict[str, Path], Dict[str, List[Path]]]:
    rel_index: Dict[str, Path] = {}
    basename_index: Dict[str, List[Path]] = {}
    for p in repo_root.rglob("*.java"):
        if ".git" in p.parts or "build" in p.parts:
            continue
        rel = p.relative_to(repo_root).as_posix()
        rel_index[rel] = p
        basename_index.setdefault(p.name, []).append(p)
    return rel_index, basename_index


def count_file_lines(path: Path, cache: Dict[Path, int]) -> int:
    if path not in cache:
        with path.open("r", encoding="utf-8", errors="replace") as f:
            cache[path] = sum(1 for _ in f)
    return cache[path]


def validate_repro_refs(
    repro_ref: str,
    row_tag: str,
    rel_index: Dict[str, Path],
    basename_index: Dict[str, List[Path]],
    line_count_cache: Dict[Path, int],
    errors: List[str],
    warnings: List[str],
) -> None:
    matches = list(JAVA_REF_RE.finditer(repro_ref))
    if not matches:
        warnings.append(f"{row_tag}: repro_ref does not reference any *.java file")
        return
    for match in matches:
        ref_path = match.group("path")
        lines_spec = match.group("lines") or ""
        resolved: Optional[Path] = None
        if ref_path in rel_index:
            resolved = rel_index[ref_path]
        elif "/" in ref_path:
            # Allow suffix match when a shorter relative path is used
            suffix_matches = [p for rel, p in rel_index.items() if rel.endswith("/" + ref_path) or rel == ref_path]
            if len(suffix_matches) == 1:
                resolved = suffix_matches[0]
            elif len(suffix_matches) > 1:
                warnings.append(f"{row_tag}: ambiguous repro_ref path '{ref_path}'")
                continue
        else:
            candidates = basename_index.get(ref_path, [])
            if len(candidates) == 1:
                resolved = candidates[0]
            elif len(candidates) > 1:
                warnings.append(f"{row_tag}: ambiguous bare Java filename '{ref_path}' in repro_ref")
                continue

        if resolved is None:
            # Skip known future test classes explicitly marked as planned in repro_ref
            if ref_path.endswith("BehaviorGameTests.java") or ref_path.endswith("SafeLandingUnitTest.java"):
                warnings.append(f"{row_tag}: referenced planned test file not yet in repo: '{ref_path}'")
            else:
                errors.append(f"{row_tag}: referenced Java source file not found in repo: '{ref_path}'")
            continue

        if lines_spec:
            max_lines = count_file_lines(resolved, line_count_cache)
            for num_str in LINE_NUM_RE.findall(lines_spec):
                ln = int(num_str)
                if ln < 1 or ln > max_lines:
                    errors.append(
                        f"{row_tag}: line {ln} out of bounds for '{ref_path}' (actual lines: {max_lines})"
                    )


def check_scope_creep(row_values: Sequence[str], row_tag: str, warnings: List[str]) -> None:
    combined = " ".join(row_values[2:6])
    for token in FORBIDDEN_SCOPE_TOKENS:
        for m in re.finditer(re.escape(token), combined):
            start = max(0, m.start() - 12)
            window = combined[start : m.start()]
            if not any(neg in window for neg in NEGATION_HINTS):
                warnings.append(
                    f"{row_tag}: potential out-of-scope token '{token}' without nearby negation"
                )


def validate_csv_file(
    csv_path: Path,
    *,
    strict_quoting: bool = True,
    allow_live_manual: bool = False,
    allow_nonzero_cloud: bool = False,
    no_observed: bool = False,
    repo_index: Optional[Tuple[Dict[str, Path], Dict[str, List[Path]]]] = None,
    line_count_cache: Optional[Dict[Path, int]] = None,
    seen_case_ids: Optional[Dict[str, str]] = None,
) -> Dict[str, object]:
    errors: List[str] = []
    warnings: List[str] = []
    domain_counts: Counter[str] = Counter()
    layer_counts: Counter[str] = Counter()
    status_counts: Counter[str] = Counter()
    owner_counts: Counter[str] = Counter()
    row_count = 0

    if not csv_path.exists():
        return {
            "file": str(csv_path),
            "ok": False,
            "rows": 0,
            "errors": [f"File not found: {csv_path}"],
            "warnings": [],
            "counts": {},
        }

    try:
        raw_bytes = csv_path.read_bytes()
    except OSError as exc:
        return {
            "file": str(csv_path),
            "ok": False,
            "rows": 0,
            "errors": [f"Failed to read {csv_path}: {exc}"],
            "warnings": [],
            "counts": {},
        }

    if raw_bytes.startswith(b"\xef\xbb\xbf"):
        errors.append(f"{csv_path.name}: UTF-8 BOM detected; remove BOM to keep ASCII header clean")
        raw_bytes = raw_bytes[3:]

    try:
        raw_text = raw_bytes.decode("utf-8")
    except UnicodeDecodeError as exc:
        return {
            "file": str(csv_path),
            "ok": False,
            "rows": 0,
            "errors": [f"{csv_path.name}: invalid UTF-8 encoding: {exc}"],
            "warnings": [],
            "counts": {},
        }

    if not raw_text.strip():
        return {
            "file": str(csv_path),
            "ok": False,
            "rows": 0,
            "errors": [f"{csv_path.name}: file is empty"],
            "warnings": [],
            "counts": {},
        }

    # Verify with Python's standard csv.reader first
    std_rows = list(csv.reader(raw_text.splitlines()))
    std_rows = [r for r in std_rows if any(cell.strip() for cell in r)]

    try:
        raw_records = split_raw_csv_records(raw_text)
    except ValueError as exc:
        errors.append(f"{csv_path.name}: RFC 4180 quoting parse error: {exc}")
        raw_records = []

    if not std_rows:
        errors.append(f"{csv_path.name}: no rows found")
    else:
        header = std_rows[0]
        if header != EXPECTED_HEADER:
            errors.append(
                f"{csv_path.name}: header mismatch.\n"
                f"  expected: {EXPECTED_HEADER}\n"
                f"  actual  : {header}"
            )

    if len(std_rows) <= 1:
        errors.append(f"{csv_path.name}: matrix contains header only (0 data rows)")

    if raw_records and len(raw_records) != len(std_rows):
        errors.append(
            f"{csv_path.name}: raw CSV record count ({len(raw_records)}) != csv.reader row count ({len(std_rows)}); "
            "check for embedded unescaped newlines or malformed quotes"
        )

    local_case_ids: Dict[str, int] = {}

    for idx in range(1, len(std_rows)):
        row = std_rows[idx]
        line_no = raw_records[idx][0] if idx < len(raw_records) else idx + 1
        row_tag = f"{csv_path.name}:L{line_no}"

        if len(row) != len(EXPECTED_HEADER):
            errors.append(
                f"{row_tag}: expected {len(EXPECTED_HEADER)} columns, got {len(row)} "
                f"(possible unquoted comma or broken quotes)"
            )
            continue

        row_count += 1
        case_id, domain, scenario, precondition, action_trigger, expected_result, baseline_status, verification_layer, observables, cloud_max_raw, owner, repro_ref = row
        row_tag = f"{csv_path.name}:L{line_no}({case_id or '?'})"

        # Check empty cells and surrounding whitespace issues
        for col_idx, cell in enumerate(row):
            col_name = EXPECTED_HEADER[col_idx]
            if not cell or not cell.strip():
                errors.append(f"{row_tag}: column '{col_name}' is empty")
            elif "\n" in cell or "\r" in cell:
                errors.append(f"{row_tag}: column '{col_name}' contains raw newline")

        # Quoting audit
        if strict_quoting and idx < len(raw_records):
            raw_fields = raw_records[idx][1]
            if len(raw_fields) == len(EXPECTED_HEADER):
                for col_idx in TEXT_COLUMNS_REQUIRING_QUOTES:
                    val, was_quoted = raw_fields[col_idx]
                    if needs_quoting(val) and not was_quoted:
                        errors.append(
                            f"{row_tag}: text column '{EXPECTED_HEADER[col_idx]}' must be double-quoted"
                        )

        # case_id format & uniqueness
        if case_id:
            if not CASE_ID_RE.match(case_id):
                errors.append(f"{row_tag}: invalid case_id format '{case_id}'")
            if case_id in local_case_ids:
                errors.append(
                    f"{row_tag}: duplicate case_id '{case_id}' (first seen at line {local_case_ids[case_id]})"
                )
            else:
                local_case_ids[case_id] = line_no
            if seen_case_ids is not None:
                if case_id in seen_case_ids:
                    warnings.append(
                        f"{row_tag}: case_id '{case_id}' also appears in {seen_case_ids[case_id]}"
                    )
                else:
                    seen_case_ids[case_id] = str(csv_path)

        # Frozen enum checks
        if domain not in ALLOWED_DOMAINS:
            errors.append(
                f"{row_tag}: invalid domain '{domain}' (allowed: {sorted(ALLOWED_DOMAINS)})"
            )
        else:
            domain_counts[domain] += 1

        if baseline_status not in ALLOWED_BASELINE_STATUS:
            errors.append(
                f"{row_tag}: invalid baseline_status '{baseline_status}' "
                f"(allowed: {sorted(ALLOWED_BASELINE_STATUS)})"
            )
        else:
            status_counts[baseline_status] += 1

        if verification_layer not in ALLOWED_VERIFICATION_LAYERS:
            errors.append(
                f"{row_tag}: invalid verification_layer '{verification_layer}' "
                f"(allowed: {sorted(ALLOWED_VERIFICATION_LAYERS)})"
            )
        else:
            layer_counts[verification_layer] += 1

        if owner:
            owner_counts[owner] += 1

        # Evidence-level consistency rules
        if verification_layer == "manual_observation":
            if baseline_status in {"observed_pass", "observed_fail"} and not allow_live_manual:
                errors.append(
                    f"{row_tag}: verification_layer='manual_observation' cannot claim '{baseline_status}' "
                    "without --allow-live-manual (headless runs never prove live GUI)"
                )
        elif verification_layer in {"unit_test", "gametest"}:
            if baseline_status == "manual_unverified":
                errors.append(
                    f"{row_tag}: verification_layer='{verification_layer}' must not use "
                    "baseline_status='manual_unverified'"
                )

        if no_observed and baseline_status in {"observed_pass", "observed_fail"}:
            errors.append(
                f"{row_tag}: baseline_status='{baseline_status}' disallowed under --no-observed"
            )

        # cloud_requests_max hard gate
        try:
            cloud_max = int(cloud_max_raw.strip())
            if cloud_max < 0:
                errors.append(f"{row_tag}: cloud_requests_max must be >= 0, got {cloud_max}")
            elif cloud_max != 0 and not allow_nonzero_cloud:
                errors.append(
                    f"{row_tag}: cloud_requests_max must be 0 for ordinary companion behavior, got {cloud_max}"
                )
        except ValueError:
            errors.append(f"{row_tag}: cloud_requests_max is not an integer: '{cloud_max_raw}'")

        # Scope-creep warning check
        check_scope_creep(row, row_tag, warnings)

        # Optional repository source & line-number check
        if repo_index is not None and line_count_cache is not None:
            rel_index, basename_index = repo_index
            validate_repro_refs(
                repro_ref,
                row_tag,
                rel_index,
                basename_index,
                line_count_cache,
                errors,
                warnings,
            )

    return {
        "file": str(csv_path),
        "ok": len(errors) == 0,
        "rows": row_count,
        "errors": errors,
        "warnings": warnings,
        "counts": {
            "domain": dict(sorted(domain_counts.items())),
            "verification_layer": dict(sorted(layer_counts.items())),
            "baseline_status": dict(sorted(status_counts.items())),
            "owner": dict(sorted(owner_counts.items())),
        },
    }


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Validate G-Companion 12-column behavior matrix CSV files offline."
    )
    parser.add_argument(
        "csv_files",
        nargs="+",
        type=Path,
        help="One or more matrix CSV files to validate.",
    )
    parser.add_argument(
        "--repo-root",
        type=Path,
        default=None,
        help="Optional isolated repo root to verify Java files and line numbers cited in repro_ref.",
    )
    parser.add_argument(
        "--no-strict-quoting",
        action="store_true",
        help="Disable check requiring double quotes on punctuated/Chinese text columns.",
    )
    parser.add_argument(
        "--allow-live-manual",
        action="store_true",
        help="Permit manual_observation rows to have observed_pass/observed_fail (only after real GUI runs).",
    )
    parser.add_argument(
        "--allow-nonzero-cloud",
        action="store_true",
        help="Permit cloud_requests_max > 0 (disabled by default; ordinary behavior requires 0).",
    )
    parser.add_argument(
        "--no-observed",
        action="store_true",
        help="Reject observed_pass/observed_fail (useful when auditing static-only artifacts).",
    )
    parser.add_argument(
        "--fail-on-warnings",
        action="store_true",
        help="Exit non-zero if any warnings are emitted.",
    )
    parser.add_argument(
        "--json",
        action="store_true",
        help="Emit machine-readable JSON validation report.",
    )
    return parser.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)

    repo_index: Optional[Tuple[Dict[str, Path], Dict[str, List[Path]]]] = None
    line_count_cache: Optional[Dict[Path, int]] = None
    if args.repo_root is not None:
        if not args.repo_root.is_dir():
            print(f"ERROR: --repo-root does not exist or is not a directory: {args.repo_root}", file=sys.stderr)
            return 2
        repo_index = build_java_file_index(args.repo_root)
        line_count_cache = {}

    seen_case_ids: Dict[str, str] = {}
    results: List[Dict[str, object]] = []
    total_errors = 0
    total_warnings = 0

    for csv_file in args.csv_files:
        res = validate_csv_file(
            csv_file,
            strict_quoting=not args.no_strict_quoting,
            allow_live_manual=args.allow_live_manual,
            allow_nonzero_cloud=args.allow_nonzero_cloud,
            no_observed=args.no_observed,
            repo_index=repo_index,
            line_count_cache=line_count_cache,
            seen_case_ids=seen_case_ids if len(args.csv_files) > 1 else None,
        )
        results.append(res)
        total_errors += len(res["errors"])  # type: ignore[arg-type]
        total_warnings += len(res["warnings"])  # type: ignore[arg-type]

    overall_ok = total_errors == 0 and (not args.fail_on_warnings or total_warnings == 0)

    if args.json:
        print(
            json.dumps(
                {
                    "ok": overall_ok,
                    "total_errors": total_errors,
                    "total_warnings": total_warnings,
                    "results": results,
                },
                ensure_ascii=False,
                indent=2,
            )
        )
    else:
        for res in results:
            status = "PASS" if res["ok"] else "FAIL"
            print(f"[{status}] {res['file']} ({res['rows']} rows)")
            counts = res["counts"]
            if counts:
                print(f"  domain            : {counts['domain']}")
                print(f"  verification_layer: {counts['verification_layer']}")
                print(f"  baseline_status   : {counts['baseline_status']}")
                print(f"  owner             : {counts['owner']}")
            for err in res["errors"]:  # type: ignore[union-attr]
                print(f"  ERROR: {err}")
            for warn in res["warnings"]:  # type: ignore[union-attr]
                print(f"  WARN : {warn}")
        print(
            f"Summary: {'PASS' if overall_ok else 'FAIL'} "
            f"(files={len(results)}, errors={total_errors}, warnings={total_warnings})"
        )

    return 0 if overall_ok else 1


if __name__ == "__main__":
    raise SystemExit(main())
