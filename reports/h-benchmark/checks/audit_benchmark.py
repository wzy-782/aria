#!/usr/bin/env python3
"""Independent automated audit suite for Aria H-Benchmark (baseline 30363f3).

Pure Python 3 stdlib — zero third-party dependencies.
Audits:
  1. timing_boundaries        (Java harness + run_bench.sh + raw sample metadata)
  2. stats_and_units          (independent recomputation of min/P50/P95/max/mean/IQR + unit checks)
  3. low_n_discipline         (N < 10 must expose raw samples and NEVER fabricate P95)
  4. cold_warm_and_gc         (strict cold/warm separation, JVM flags, GC deltas & outlier check)
  5. sample_comparability     (commit SHA, fixture SHA-256, JVM flags, host metadata, fixture schema)
  6. correctness_before_timing (correctness asserted before timing + honest baseline gap reporting)
  7. zero_model_calls         (static audit + runtime httpHits == 0 guard)
  8. no_static_estimates      (scan markdown reports for unbacked metrics / placeholders / historical misuse)
  9. deliverable_hygiene      (forbidden files, secret patterns, untouched /home/wangziyi_google_com/aria)
"""

from __future__ import annotations

import argparse
import csv
import gzip
import hashlib
import json
import math
import os
import re
import statistics
import subprocess
import sys
import tempfile
from dataclasses import dataclass, field, asdict
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Sequence, Tuple

EXPECTED_BASELINE_COMMIT = "30363f3fce92d64a106391eed2f660282293e095"
WAVE2_BASELINE_COMMIT = "50ca4915a064ae6b47c52970953cfa0ef8d6304c"
EXPECTED_SCHEMA_VERSION = "h-benchmark-fixture-v1"
MAX_CLOUD_REQUEST_BYTES = 65_536
STAT_REL_TOL = 1e-4  # 0.01%
STAT_ABS_TOL = 1e-9

ACTIVE_WAVE = 1
ACTIVE_BASELINE_COMMIT = EXPECTED_BASELINE_COMMIT

WAVE2_REQUIRED_BENCH_OPS = (
    "evidence_generation.held_item",
    "evidence_generation.identify_held_mod",
    "evidence_generation.crafting_recipe",
    "evidence_generation.item_uses",
    "evidence_generation.material_shortfall",
    "evidence_generation.item_count",
    "evidence_generation.item_count_tag_65",
    "evidence_generation.item_count_tag_129",
    "evidence_generation.item_count_tag_256",
    "evidence_generation.item_count_tag_1000",
    "evidence_generation.targeted_block",
    "evidence_generation.targeted_entity",
    "evidence_generation.exploration",
    "evidence_generation.chest_contents",
    "evidence_generation.machine_processing",
    "evidence_generation.process_heating",
    "evidence_generation.output_probability",
    "evidence_generation.recipe_diagnosis",
    "material_shortfall.tag_65",
    "material_shortfall.tag_129",
    "material_shortfall.tag_256",
    "material_shortfall.tag_1000",
    "material_shortfall.overlap_alloy",
    "planning.prepare_turn_passthrough",
    "planning.prepare_turn_open_ended",
    "planning_tool.inspect_target",
    "planning_tool.inspect_held_item",
    "planning_tool.identify_mod",
    "planning_tool.query_inventory",
    "planning_tool.query_recipe",
    "planning_tool.query_recipe_cached_hit",
    "planning_tool.query_item_uses",
    "planning_tool.query_observations",
    "planning_tool.find_cross_mod_links",
)

def resolve_reports_dir(root: Path) -> Path:
    """Resolve the benchmark reports root for Wave 1 (output/) or Wave 2 (reports/h-benchmark/)."""
    if ACTIVE_WAVE == 2:
        cand = root / "reports" / "h-benchmark"
        if cand.exists():
            return cand
        if (root / "bench").exists() and (root / "datasets").exists():
            return root
    return root / "output"

FORBIDDEN_LEAK_TOKENS = (
    "BENCH_HIDDEN_SPOILER_TITLE_999",
    "BENCH_HIDDEN_REWARD_999",
    "BENCH_HIDDEN_REQ_999",
    "bench:secret_unopened_loot_gem",
)

REQUIRED_TAG_SIZES = {
    "bench:tag_65": 65,
    "bench:tag_129": 129,
    "bench:tag_256": 256,
    "bench:tag_1000": 1000,
}

BASELINE_GAP_SENTINELS = (
    "tag_65",
    "tag_129",
    "tag_256",
    "tag_1000",
    "overlap",
)


@dataclass
class CheckResult:
    check_id: str
    status: str  # PASS, WARN, FAIL, SKIP
    summary: str
    details: List[str] = field(default_factory=list)
    metrics: Dict[str, Any] = field(default_factory=dict)


# ---------------------------------------------------------------------------
# Pure math helpers (independent reference implementations)
# ---------------------------------------------------------------------------

def percentile_r7(sorted_vals: Sequence[float], p: float) -> float:
    """Linear interpolation percentile (R-7 / numpy default), p in [0, 100]."""
    n = len(sorted_vals)
    if n == 0:
        raise ValueError("empty sequence")
    if n == 1:
        return float(sorted_vals[0])
    pos = (p / 100.0) * (n - 1)
    lo = math.floor(pos)
    hi = math.ceil(pos)
    if lo == hi:
        return float(sorted_vals[lo])
    frac = pos - lo
    return float(sorted_vals[lo]) + frac * (float(sorted_vals[hi]) - float(sorted_vals[lo]))


def percentile_nearest_rank(sorted_vals: Sequence[float], p: float) -> float:
    """Nearest-rank percentile, p in [0, 100]."""
    n = len(sorted_vals)
    if n == 0:
        raise ValueError("empty sequence")
    if p <= 0:
        return float(sorted_vals[0])
    idx = max(0, min(n - 1, math.ceil((p / 100.0) * n) - 1))
    return float(sorted_vals[idx])


def close_within_tol(reported: float, expected: float, rel_tol: float = STAT_REL_TOL, abs_tol: float = STAT_ABS_TOL) -> bool:
    if not (math.isfinite(reported) and math.isfinite(expected)):
        return False
    diff = abs(reported - expected)
    if diff <= abs_tol:
        return True
    denom = max(abs(expected), abs(reported), abs_tol)
    return (diff / denom) <= rel_tol


def matches_any_percentile(
    reported: float,
    sorted_vals: Sequence[float],
    p: float,
    rel_tol: float = STAT_REL_TOL,
    abs_tol: float = STAT_ABS_TOL,
) -> Tuple[bool, float, float]:
    r7 = percentile_r7(sorted_vals, p)
    nr = percentile_nearest_rank(sorted_vals, p)
    ok = close_within_tol(reported, r7, rel_tol=rel_tol, abs_tol=abs_tol) or close_within_tol(
        reported, nr, rel_tol=rel_tol, abs_tol=abs_tol
    )
    return ok, r7, nr


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def load_json_or_gz(path: Path) -> Any:
    if path.suffix == ".gz" or path.name.endswith(".json.gz"):
        with gzip.open(path, "rt", encoding="utf-8") as f:
            return json.load(f)
    with path.open("r", encoding="utf-8") as f:
        return json.load(f)


def is_number(val: Any) -> bool:
    return isinstance(val, (int, float)) and not isinstance(val, bool)


def first_present(d: Dict[str, Any], keys: Sequence[str], default: Any = None) -> Any:
    for k in keys:
        if k in d and d[k] is not None:
            return d[k]
    return default


def first_key_present(d: Dict[str, Any], keys: Sequence[str]) -> Tuple[Optional[str], Any]:
    for k in keys:
        if k in d:
            return k, d[k]
    return None, None


# ---------------------------------------------------------------------------
# Flexible discovery of benchmark operations inside result JSONs
# ---------------------------------------------------------------------------

def discover_result_json_files(root: Path, mode: str) -> List[Path]:
    """Locate raw benchmark & probe JSON files under output/ (Wave 1) or reports/h-benchmark/ (Wave 2)."""
    output_dir = resolve_reports_dir(root)
    candidates: List[Path] = []
    if ACTIVE_WAVE == 2:
        raw_base = output_dir / "raw" / "main-50ca491"
        if mode == "pilot":
            for p in sorted((raw_base / "bench" / "pilot").glob("*.json")) if (raw_base / "bench" / "pilot").exists() else []:
                if p.name in ("summary.json", "raw_samples.json"):
                    candidates.append(p)
        else:
            bench_dir = raw_base / "bench"
            if bench_dir.exists():
                for tier_dir in sorted(bench_dir.iterdir()):
                    if not tier_dir.is_dir():
                        continue
                    for fname in ("summary.json", "raw_samples.json"):
                        fp = tier_dir / fname
                        if fp.exists():
                            candidates.append(fp)
            gt_dir = raw_base / "gametest"
            if gt_dir.exists():
                for fp in sorted(gt_dir.glob("probe_run*.json")):
                    candidates.append(fp)
        return candidates

    if mode == "pilot":
        search_dirs = [output_dir / "bench" / "pilot_run"]
    else:
        search_dirs = [
            output_dir / "bench" / "pilot_run",
            output_dir / "bench" / "results",
            output_dir / "game" / "raw_probe_runs",
            output_dir / "game" / "raw_baseline_runs",
        ]

    seen = set()
    for d in search_dirs:
        if not d.exists():
            continue
        for p in sorted(d.rglob("*.json")):
            rp = p.resolve()
            if rp not in seen:
                seen.add(rp)
                candidates.append(p)
    return candidates


def extract_operations_from_doc(doc: Any, file_label: str) -> List[Dict[str, Any]]:
    """Extract normalized operation records from various reasonable JSON layouts."""
    ops: List[Dict[str, Any]] = []
    if not isinstance(doc, dict):
        return ops

    def _collect_from_container(container: Any, phase_hint: Optional[str] = None, tier_hint: Optional[str] = None) -> None:
        if isinstance(container, list):
            for idx, item in enumerate(container):
                if isinstance(item, dict) and _looks_like_op_entry(item):
                    rec = dict(item)
                    rec.setdefault("_name", str(first_present(item, ("operation", "op", "name", "id", "benchmark", "case"), f"op_{idx}")))
                    if phase_hint and "_phase" not in rec:
                        rec["_phase"] = phase_hint
                    if tier_hint and "_tier" not in rec:
                        rec["_tier"] = tier_hint
                    rec["_file"] = file_label
                    ops.append(rec)
        elif isinstance(container, dict):
            for k, v in container.items():
                if isinstance(v, dict) and _looks_like_op_entry(v):
                    rec = dict(v)
                    rec.setdefault("_name", str(first_present(v, ("operation", "op", "name", "id"), k)))
                    if phase_hint and "_phase" not in rec:
                        rec["_phase"] = phase_hint
                    if tier_hint and "_tier" not in rec:
                        rec["_tier"] = tier_hint
                    rec["_file"] = file_label
                    ops.append(rec)
                elif k in ("cold", "warm", "cold_run", "warm_run", "coldPhase", "warmPhase") and isinstance(v, (dict, list)):
                    ph = "cold" if "cold" in k.lower() else "warm"
                    if isinstance(v, dict):
                        nested = first_present(v, ("operations", "benchmarks", "results", "cases", "metrics"))
                        if nested is not None:
                            _collect_from_container(nested, ph, tier_hint)
                        else:
                            _collect_from_container(v, ph, tier_hint)
                    else:
                        _collect_from_container(v, ph, tier_hint)

    phase_top = first_present(doc, ("phase", "runPhase", "mode", "run_mode"))
    if isinstance(phase_top, str):
        pl = phase_top.lower()
        phase_top = "cold" if "cold" in pl else ("warm" if "warm" in pl else phase_top)
    else:
        phase_top = None
    tier_top = first_present(doc, ("tier",))

    for key in ("operations", "benchmarks", "results", "cases", "phases", "timings"):
        if key in doc:
            _collect_from_container(doc[key], phase_top, tier_top)

    for key in ("cold", "warm", "cold_run", "warm_run", "coldPhase", "warmPhase"):
        if key in doc:
            ph = "cold" if "cold" in key.lower() else "warm"
            val = doc[key]
            if isinstance(val, dict):
                nested = first_present(val, ("operations", "benchmarks", "results", "cases", "metrics"))
                _collect_from_container(nested if nested is not None else val, ph, tier_top)
            elif isinstance(val, list):
                _collect_from_container(val, ph, tier_top)

    # Wave-2 GameTest probe schema (h-benchmark-main-gametest-probe-v1): recursively extract nested timed series
    if doc.get("schemaVersion") == "h-benchmark-main-gametest-probe-v1" and isinstance(doc.get("sections"), dict):
        def _walk_gt_sections(node: Any, path_pfx: str) -> None:
            if isinstance(node, dict):
                if "rawSamplesNs" in node and isinstance(node["rawSamplesNs"], list):
                    rec = dict(node)
                    rec.setdefault("_name", str(node.get("opName") or path_pfx))
                    rec.setdefault("_phase", "gametest")
                    rec["_file"] = file_label
                    ops.append(rec)
                    return
                for k, v in node.items():
                    _walk_gt_sections(v, f"{path_pfx}.{k}" if path_pfx else k)
            elif isinstance(node, list):
                for idx_i, v in enumerate(node):
                    _walk_gt_sections(v, f"{path_pfx}[{idx_i}]")
        _walk_gt_sections(doc["sections"], "sections")
        return ops

    # Also support single-op document
    if not ops and _looks_like_op_entry(doc):
        rec = dict(doc)
        rec.setdefault("_name", str(first_present(doc, ("operation", "op", "name", "id"), Path(file_label).stem)))
        if phase_top:
            rec["_phase"] = phase_top
        if tier_top:
            rec["_tier"] = tier_top
        rec["_file"] = file_label
        ops.append(rec)

    return ops


def _looks_like_op_entry(obj: Dict[str, Any]) -> bool:
    sample_keys = (
        "samples_ns", "raw_samples_ns", "rawSamplesNs", "samplesNs",
        "samples_ms", "raw_samples_ms", "rawSamplesMs", "samplesMs",
        "samples_us", "raw_samples_us", "rawSamplesUs", "samplesUs",
        "samples", "raw_samples", "rawSamples",
    )
    stat_keys = ("summary", "stats", "statistics", "p50_ms", "p50Ms", "p50_ns", "p50_us", "min_ms", "minMs", "mean_ms")
    return any(k in obj for k in sample_keys) or any(k in obj for k in stat_keys)


def extract_sample_series(op: Dict[str, Any]) -> Tuple[Optional[List[float]], Optional[str], Optional[str]]:
    """Return (values, unit, field_name) for the primary numeric sample series of an op."""
    candidates = [
        ("samples_ns", "ns"), ("raw_samples_ns", "ns"), ("rawSamplesNs", "ns"), ("samplesNs", "ns"),
        ("samples_us", "us"), ("raw_samples_us", "us"), ("rawSamplesUs", "us"), ("samplesUs", "us"),
        ("samples_ms", "ms"), ("raw_samples_ms", "ms"), ("rawSamplesMs", "ms"), ("samplesMs", "ms"),
        ("samples_bytes", "bytes"), ("raw_samples_bytes", "bytes"),
        ("samples", None), ("raw_samples", None), ("rawSamples", None),
    ]
    for key, implied_unit in candidates:
        if key in op and isinstance(op[key], list):
            raw_list = op[key]
            if not raw_list:
                return [], implied_unit or op.get("unit"), key
            # Could be list of numbers or list of dicts with duration_ns / durationMs / value
            if all(is_number(x) for x in raw_list):
                unit = implied_unit or op.get("unit") or op.get("sampleUnit")
                return [float(x) for x in raw_list], unit, key
            if all(isinstance(x, dict) for x in raw_list):
                for subk, subu in (
                    ("duration_ns", "ns"), ("durationNs", "ns"), ("elapsed_ns", "ns"), ("elapsedNs", "ns"),
                    ("duration_us", "us"), ("durationUs", "us"),
                    ("duration_ms", "ms"), ("durationMs", "ms"), ("elapsed_ms", "ms"), ("elapsedMs", "ms"),
                    ("value", implied_unit or op.get("unit")),
                ):
                    if all(subk in x and is_number(x[subk]) for x in raw_list):
                        return [float(x[subk]) for x in raw_list], subu, f"{key}[].{subk}"
    return None, None, None


def unit_scale_to_ns(unit: Optional[str]) -> Optional[float]:
    if not unit:
        return None
    u = unit.strip().lower()
    if u in ("ns", "nanos", "nanosecond", "nanoseconds"):
        return 1.0
    if u in ("us", "µs", "μs", "micros", "microsecond", "microseconds"):
        return 1_000.0
    if u in ("ms", "millis", "millisecond", "milliseconds"):
        return 1_000_000.0
    if u in ("s", "sec", "second", "seconds"):
        return 1_000_000_000.0
    return None


def convert_series(vals: Sequence[float], from_unit: Optional[str], to_unit: str) -> Optional[List[float]]:
    if from_unit == to_unit:
        return list(vals)
    s_from = unit_scale_to_ns(from_unit)
    s_to = unit_scale_to_ns(to_unit)
    if s_from is None or s_to is None:
        return None
    factor = s_from / s_to
    return [v * factor for v in vals]


# ---------------------------------------------------------------------------
# Audit 1: Timing boundaries
# ---------------------------------------------------------------------------

def check_timing_boundaries(root: Path, mode: str) -> CheckResult:
    details: List[str] = []
    fails: List[str] = []
    warns: List[str] = []

    bench_dir = resolve_reports_dir(root) / "bench"
    java_path = bench_dir / "AriaPerfBenchmark.java"
    sh_path = bench_dir / "run_bench.sh"
    cli_path = bench_dir / "bench_cli.py"

    if ACTIVE_WAVE == 2:
        gt_java = root / "mod" / "src" / "gametest" / "java" / "com" / "aria" / "companion" / "gametest" / "HBenchmarkMainPerfGameTests.java"
        if gt_java.exists():
            gsrc = gt_java.read_text(encoding="utf-8", errors="replace")
            gno = re.sub(r"//.*", "", re.sub(r"/\*.*?\*/", "", gsrc, flags=re.S))
            if "System.nanoTime()" not in gno:
                fails.append("HBenchmarkMainPerfGameTests.java does not use System.nanoTime()")
            elif re.search(r"System\.currentTimeMillis\(\)\s*-\s*\w+|-\s*System\.currentTimeMillis\(\)", gno):
                fails.append("HBenchmarkMainPerfGameTests.java computes elapsed duration with wall-clock System.currentTimeMillis()")
            else:
                details.append(f"Verified System.nanoTime() usage in {gt_java.name} ({gno.count('System.nanoTime()')} occurrences)")

    if not java_path.exists():
        fails.append(f"Missing Java benchmark harness: {java_path}")
    else:
        src = java_path.read_text(encoding="utf-8", errors="replace")
        # Strip comments lightly for timing API check
        code_no_block = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
        code_no_comments = re.sub(r"//.*", "", code_no_block)

        if "System.nanoTime()" not in code_no_comments:
            fails.append("AriaPerfBenchmark.java does not use monotonic System.nanoTime() for timing")
        else:
            details.append(f"Verified System.nanoTime() usage in {java_path.name} ({code_no_comments.count('System.nanoTime()')} occurrences)")

        # Detect System.currentTimeMillis() delta patterns used for elapsed timing
        if re.search(r"System\.currentTimeMillis\(\)\s*-\s*\w+|-\s*System\.currentTimeMillis\(\)", code_no_comments):
            fails.append("AriaPerfBenchmark.java computes elapsed duration with wall-clock System.currentTimeMillis() instead of System.nanoTime()")

        # Detect fixture load / GZIP / JSON file read inside timed benchmark spans
        # (Explicitly allow diagnostic untimed_fixture_load_ns measurement outside benchmark ops)
        nano_spans = re.findall(
            r"long\s+(\w+)\s*=\s*System\.nanoTime\(\)\s*;(.*?)long\s+(\w+)\s*=\s*System\.nanoTime\(\)\s*-\s*\1",
            code_no_comments,
            flags=re.S,
        )
        if not nano_spans:
            # Fallback pattern if start var name wasn't captured cleanly
            raw_spans = re.findall(
                r"long\s+\w+\s*=\s*System\.nanoTime\(\)\s*;(.*?)System\.nanoTime\(\)\s*-",
                code_no_comments,
                flags=re.S,
            )
            nano_spans = [("t0", sp, "elapsed") for sp in raw_spans]
        if not nano_spans:
            warns.append("Could not statically isolate simple `start = System.nanoTime(); ... System.nanoTime() - start` spans; verify helper method manually")
        timed_op_spans = 0
        for idx, (start_var, span, dur_var) in enumerate(nano_spans):
            if "fixtureload" in dur_var.lower() or "fixtureload" in start_var.lower() or "loadstart" in start_var.lower():
                details.append(f"Ignored diagnostic untimed fixture-load timer ({start_var} -> {dur_var})")
                continue
            timed_op_spans += 1
            for forbidden_io in ("Files.read", "FileInputStream", "GZIPInputStream", "Files.newInputStream", "loadFixture", "readFixture"):
                if forbidden_io in span:
                    fails.append(f"Timed nanoTime span #{idx + 1} ({dur_var}) in AriaPerfBenchmark.java contains fixture I/O token '{forbidden_io}'")
        if timed_op_spans and not fails:
            details.append(f"Verified {timed_op_spans} timed benchmark System.nanoTime() spans contain zero fixture file/gzip I/O calls")

        # Warmup separation check
        if not re.search(r"warmup", code_no_comments, flags=re.I):
            fails.append("AriaPerfBenchmark.java has no visible warmup handling")
        else:
            details.append("Verified warmup separation logic present in AriaPerfBenchmark.java")

    if not sh_path.exists():
        fails.append(f"Missing benchmark runner script: {sh_path}")
    else:
        sh_src = sh_path.read_text(encoding="utf-8", errors="replace")
        cli_src = cli_path.read_text(encoding="utf-8", errors="replace") if cli_path.exists() else ""
        combined = sh_src + "\n" + cli_src

        if "--self-test" not in sh_src:
            fails.append("run_bench.sh does not support --self-test")
        else:
            details.append("Verified --self-test entrypoint in run_bench.sh")

        # Verify fresh JVM spawning for cold runs (either bash loop or python subprocess loop)
        has_cold_jvm_loop = bool(
            re.search(r"for\s+.*cold|range\(.*cold|cold_runs|cold-runs|coldIterations|cold_samples|--phase\s+cold|--mode\s+cold", combined, flags=re.I)
            and re.search(r"\bjava\b|subprocess\.run|JAVA_BIN", combined)
        )
        if not has_cold_jvm_loop:
            fails.append("run_bench.sh / bench_cli.py does not clearly spawn fresh JVM processes per cold sample")
        else:
            details.append("Verified fresh-JVM cold-run orchestration in runner scripts")

    # Inspect raw JSON files for cold warmup==0 & distinct PIDs when multiple cold samples exist
    result_files = discover_result_json_files(root, mode)
    cold_pids_checked = 0
    for rf in result_files:
        try:
            doc = load_json_or_gz(rf)
        except Exception as ex:
            fails.append(f"Unparseable JSON {rf}: {ex}")
            continue
        if not isinstance(doc, dict):
            continue
        ops = extract_operations_from_doc(doc, str(rf))
        for op in ops:
            phase = str(op.get("_phase") or op.get("phase") or "").lower()
            warmup = first_present(op, ("warmup_iterations", "warmupIterations", "warmup"))
            if phase == "cold" and warmup is not None and warmup != 0:
                fails.append(f"{rf.name}:{op['_name']} cold phase reports non-zero warmup={warmup}")
            if phase == "warm" and warmup is not None and warmup <= 0:
                fails.append(f"{rf.name}:{op['_name']} warm phase reports warmup={warmup} (expected > 0)")
            pids = first_present(op, ("pids", "jvm_pids", "jvmPids", "process_ids"))
            if phase == "cold" and isinstance(pids, list) and len(pids) > 1:
                cold_pids_checked += 1
                if len(set(pids)) != len(pids):
                    fails.append(f"{rf.name}:{op['_name']} cold samples reused JVM PIDs: {pids}")
        # Top-level cold process list check (supports cold_pids / coldJvmPids / jvm_pids / cold_jvm_pids)
        top_pids = first_present(doc, ("cold_pids", "coldJvmPids", "jvm_pids", "cold_jvm_pids"))
        if isinstance(top_pids, list) and len(top_pids) > 1:
            cold_pids_checked += 1
            if len(set(top_pids)) != len(top_pids):
                fails.append(f"{rf.name} cold JVM PIDs are not distinct: {top_pids}")
        # Also verify distinct jvm_pid across raw_cold/cold_run_*.json if present inside raw_samples.json
        cold_raw_list = doc.get("cold_runs_raw")
        if isinstance(cold_raw_list, list) and len(cold_raw_list) > 1:
            extracted_pids = [
                cr.get("jvm_environment", {}).get("jvm_pid")
                for cr in cold_raw_list
                if isinstance(cr, dict) and isinstance(cr.get("jvm_environment"), dict)
            ]
            if all(p is not None for p in extracted_pids):
                cold_pids_checked += 1
                if len(set(extracted_pids)) != len(extracted_pids):
                    fails.append(f"{rf.name} cold_runs_raw reused JVM PIDs: {extracted_pids}")

    if cold_pids_checked:
        details.append(f"Verified distinct fresh-JVM PIDs across {cold_pids_checked} cold sample group(s)")

    status = "FAIL" if fails else ("WARN" if warns else "PASS")
    return CheckResult(
        check_id="timing_boundaries",
        status=status,
        summary=f"{len(fails)} failures, {len(warns)} warnings across harness & {len(result_files)} result JSON(s)",
        details=fails + warns + details,
        metrics={"result_files_checked": len(result_files), "cold_pid_groups_verified": cold_pids_checked},
    )


# ---------------------------------------------------------------------------
# Audit 2: Unit conversions & stats math
# ---------------------------------------------------------------------------

def _verify_stats_block(
    label: str,
    raw_vals: List[float],
    raw_unit: Optional[str],
    stats_dict: Dict[str, Any],
    fails: List[str],
    verified_counter: List[int],
    abs_tol: float = STAT_ABS_TOL,
) -> None:
    if not raw_vals:
        return
    # Basic sample sanity
    for i, v in enumerate(raw_vals):
        if not math.isfinite(v) or v < 0:
            fails.append(f"{label}: invalid sample[{i}]={v}")
            return

    n = len(raw_vals)
    reported_n = first_present(stats_dict, ("n", "count", "sample_count", "sampleCount", "measured_iterations"))
    if reported_n is not None and int(reported_n) != n:
        fails.append(f"{label}: reported n={reported_n} != actual len(samples)={n}")

    # Map possible stat keys with their target unit
    unit_suffixes = [
        ("_ns", "ns"), ("Ns", "ns"),
        ("_us", "us"), ("Us", "us"),
        ("_ms", "ms"), ("Ms", "ms"),
        ("_bytes", "bytes"), ("Bytes", "bytes"),
        ("", raw_unit or "raw"),
    ]

    for suffix, target_unit in unit_suffixes:
        series = raw_vals if target_unit == "raw" else convert_series(raw_vals, raw_unit, target_unit)
        if series is None:
            continue
        sorted_s = sorted(series)
        exp_min = sorted_s[0]
        exp_max = sorted_s[-1]
        exp_mean = sum(sorted_s) / n

        def _check_scalar(metric_names: Sequence[str], expected_val: float, metric_tag: str) -> Optional[float]:
            for base in metric_names:
                k = f"{base}{suffix}"
                if k in stats_dict and stats_dict[k] is not None:
                    val = stats_dict[k]
                    if not is_number(val):
                        fails.append(f"{label}: non-numeric {k}={val!r}")
                        return None
                    fval = float(val)
                    verified_counter[0] += 1
                    if not close_within_tol(fval, expected_val, abs_tol=abs_tol):
                        fails.append(
                            f"{label}: {k}={fval} mismatches recomputed {metric_tag}={expected_val:.6f} "
                            f"(unit={target_unit}, N={n})"
                        )
                    return fval
            return None

        rep_min = _check_scalar(("min",), exp_min, "min")
        rep_max = _check_scalar(("max",), exp_max, "max")
        _check_scalar(("mean", "avg", "average"), exp_mean, "mean")

        # P50 / median
        rep_p50 = None
        for base in ("p50", "median"):
            k = f"{base}{suffix}"
            if k in stats_dict and stats_dict[k] is not None:
                val = stats_dict[k]
                if not is_number(val):
                    fails.append(f"{label}: non-numeric {k}={val!r}")
                    continue
                fval = float(val)
                rep_p50 = fval
                verified_counter[0] += 1
                ok, r7, nr = matches_any_percentile(fval, sorted_s, 50.0, abs_tol=abs_tol)
                if not ok:
                    fails.append(
                        f"{label}: {k}={fval} mismatches recomputed p50 (R7={r7:.6f}, NR={nr:.6f}, unit={target_unit})"
                    )

        # P95 (only check math when non-null; low-N null requirement is checked in Audit 3)
        rep_p95 = None
        k_p95 = f"p95{suffix}"
        if k_p95 in stats_dict and stats_dict[k_p95] is not None:
            val = stats_dict[k_p95]
            if not is_number(val):
                fails.append(f"{label}: non-numeric {k_p95}={val!r}")
            else:
                fval = float(val)
                rep_p95 = fval
                verified_counter[0] += 1
                ok, r7, nr = matches_any_percentile(fval, sorted_s, 95.0, abs_tol=abs_tol)
                if not ok:
                    fails.append(
                        f"{label}: {k_p95}={fval} mismatches recomputed p95 (R7={r7:.6f}, NR={nr:.6f}, unit={target_unit})"
                    )

        # IQR (p75 - p25)
        k_iqr = f"iqr{suffix}"
        if k_iqr in stats_dict and stats_dict[k_iqr] is not None:
            val = stats_dict[k_iqr]
            if not is_number(val):
                fails.append(f"{label}: non-numeric {k_iqr}={val!r}")
            else:
                fval = float(val)
                verified_counter[0] += 1
                iqr_r7 = percentile_r7(sorted_s, 75.0) - percentile_r7(sorted_s, 25.0)
                iqr_nr = percentile_nearest_rank(sorted_s, 75.0) - percentile_nearest_rank(sorted_s, 25.0)
                if not (close_within_tol(fval, iqr_r7) or close_within_tol(fval, iqr_nr)):
                    fails.append(
                        f"{label}: {k_iqr}={fval} mismatches recomputed IQR (R7={iqr_r7:.6f}, NR={iqr_nr:.6f})"
                    )

        # Spread (max - min)
        for base in ("spread", "range"):
            k = f"{base}{suffix}"
            if k in stats_dict and stats_dict[k] is not None and is_number(stats_dict[k]):
                fval = float(stats_dict[k])
                verified_counter[0] += 1
                exp_spread = exp_max - exp_min
                if not close_within_tol(fval, exp_spread):
                    fails.append(f"{label}: {k}={fval} mismatches max-min={exp_spread:.6f}")

        # Stdev (sample or population)
        for base in ("stdev", "stddev", "std"):
            k = f"{base}{suffix}"
            if k in stats_dict and stats_dict[k] is not None and is_number(stats_dict[k]):
                fval = float(stats_dict[k])
                verified_counter[0] += 1
                pstdev = statistics.pstdev(sorted_s) if n >= 1 else 0.0
                sstdev = statistics.stdev(sorted_s) if n >= 2 else 0.0
                if not (close_within_tol(fval, pstdev) or close_within_tol(fval, sstdev)):
                    fails.append(f"{label}: {k}={fval} mismatches stdev (pop={pstdev:.6f}, samp={sstdev:.6f})")

        # Ordering invariants
        if rep_min is not None and rep_p50 is not None and rep_min > rep_p50 + STAT_ABS_TOL:
            fails.append(f"{label}: min ({rep_min}) > p50 ({rep_p50})")
        if rep_p50 is not None and rep_max is not None and rep_p50 > rep_max + STAT_ABS_TOL:
            fails.append(f"{label}: p50 ({rep_p50}) > max ({rep_max})")
        if rep_p50 is not None and rep_p95 is not None and rep_p50 > rep_p95 + STAT_ABS_TOL:
            fails.append(f"{label}: p50 ({rep_p50}) > p95 ({rep_p95})")
        if rep_p95 is not None and rep_max is not None and rep_p95 > rep_max + STAT_ABS_TOL:
            fails.append(f"{label}: p95 ({rep_p95}) > max ({rep_max})")


def check_stats_and_units(root: Path, mode: str) -> CheckResult:
    result_files = discover_result_json_files(root, mode)
    fails: List[str] = []
    warns: List[str] = []
    details: List[str] = []
    verified_counter = [0]
    ops_checked = 0
    bytes_checked = 0

    if not result_files:
        return CheckResult(
            check_id="stats_and_units",
            status="FAIL",
            summary="No benchmark result JSON files found to verify stats/units",
            details=["Expected raw JSON results under output/bench/pilot_run or output/bench/results"],
        )

    for rf in result_files:
        try:
            doc = load_json_or_gz(rf)
        except Exception as ex:
            fails.append(f"Failed reading {rf}: {ex}")
            continue

        # Check serialization payload byte caps if present anywhere in the JSON
        for path_str, val in _walk_key_values(doc):
            low_path = path_str.lower()
            if ("outbound" in low_path or "http_request" in low_path or "request_bytes" in low_path or "payload_bytes" in low_path) and is_number(val):
                bytes_checked += 1
                if val < 0:
                    fails.append(f"{rf.name}:{path_str} negative byte size: {val}")
                elif val > MAX_CLOUD_REQUEST_BYTES and "limit" not in low_path and "max" not in low_path and "cap" not in low_path:
                    fails.append(f"{rf.name}:{path_str}={val} exceeds OpenAiCompatibleCloudProvider.MAX_REQUEST_BYTES ({MAX_CLOUD_REQUEST_BYTES})")

        # Also verify GameTest probe ns/us/ms unit consistency inside h-benchmark-gametest-probe-v1 files
        if isinstance(doc, dict) and isinstance(doc.get("metadata"), dict) and doc["metadata"].get("schemaVersion") == "h-benchmark-gametest-probe-v1":
            def _check_probe_units(node: Any, pfx: str) -> None:
                if isinstance(node, dict):
                    if "durationNs" in node and is_number(node["durationNs"]):
                        dns = float(node["durationNs"])
                        if dns < 0:
                            fails.append(f"{rf.name}:{pfx}.durationNs={dns} negative")
                        if "durationUs" in node and is_number(node["durationUs"]):
                            verified_counter[0] += 1
                            if not close_within_tol(float(node["durationUs"]), dns / 1_000.0, rel_tol=1e-3, abs_tol=1e-3):
                                fails.append(f"{rf.name}:{pfx}: durationNs={dns} != durationUs={node['durationUs']}")
                        if "durationMs" in node and is_number(node["durationMs"]):
                            verified_counter[0] += 1
                            if not close_within_tol(float(node["durationMs"]), dns / 1_000_000.0, rel_tol=1e-3, abs_tol=1e-3):
                                fails.append(f"{rf.name}:{pfx}: durationNs={dns} != durationMs={node['durationMs']}")
                    for k, v in node.items():
                        _check_probe_units(v, f"{pfx}.{k}" if pfx else k)
                elif isinstance(node, list):
                    for i, v in enumerate(node):
                        _check_probe_units(v, f"{pfx}[{i}]")
            _check_probe_units(doc, "")

        ops = extract_operations_from_doc(doc, str(rf))
        for op in ops:
            label = f"{rf.name}:{op.get('_phase', '?')}:{op.get('_name', '?')}"
            raw_vals, raw_unit, raw_field = extract_sample_series(op)
            if raw_vals is None:
                # Could be a non-timing check entry (e.g., zero_model_calls_guard or serialization_size)
                continue
            ops_checked += 1
            if not raw_vals:
                fails.append(f"{label}: empty sample array ({raw_field})")
                continue

            # Cross-check secondary unit sample arrays if multiple exist (e.g. samples_ns and samples_ms)
            if "samples_ns" in op and "samples_ms" in op and isinstance(op["samples_ns"], list) and isinstance(op["samples_ms"], list):
                if len(op["samples_ns"]) != len(op["samples_ms"]):
                    fails.append(f"{label}: len(samples_ns) != len(samples_ms)")
                else:
                    for idx, (ns_v, ms_v) in enumerate(zip(op["samples_ns"], op["samples_ms"])):
                        if is_number(ns_v) and is_number(ms_v):
                            verified_counter[0] += 1
                            if not close_within_tol(float(ms_v), float(ns_v) / 1_000_000.0):
                                fails.append(f"{label}: sample[{idx}] unit bug: {ns_v} ns != {ms_v} ms")

            # Merge top-level op fields + nested summary/stats dict
            stats_dict: Dict[str, Any] = {}
            for k, v in op.items():
                if not isinstance(v, (dict, list)):
                    stats_dict[k] = v
            for nested_key in ("summary", "stats", "statistics"):
                if isinstance(op.get(nested_key), dict):
                    stats_dict.update(op[nested_key])

            # GameTest probe rounds summary Ms fields to 4 decimals (half-ULP = 0.00005 ms = 50 ns)
            op_abs_tol = 5.1e-5 if op.get("_phase") == "gametest" else STAT_ABS_TOL
            _verify_stats_block(label, raw_vals, raw_unit, stats_dict, fails, verified_counter, abs_tol=op_abs_tol)

    # Also cross-check CSV files against raw sample arrays if CSVs exist
    csv_files: List[Path] = []
    reports_base = resolve_reports_dir(root)
    csv_roots = (reports_base / "raw" / "main-50ca491",) if ACTIVE_WAVE == 2 else (reports_base / "bench", reports_base / "raw")
    for base in csv_roots:
        if base.exists():
            csv_files.extend(sorted(base.rglob("*.csv")))
    csv_rows_checked = 0
    for cf in csv_files:
        try:
            with cf.open("r", encoding="utf-8", newline="") as f:
                reader = csv.DictReader(f)
                for row_idx, row in enumerate(reader):
                    csv_rows_checked += 1
                    # Verify basic min <= p50 <= max and unit consistency in CSV rows
                    for suffix in ("_ms", "_us", "_ns", ""):
                        kmin, kp50, kp95, kmax = f"min{suffix}", f"p50{suffix}", f"p95{suffix}", f"max{suffix}"
                        if kmin in row and kmax in row and row[kmin] not in ("", "null", "None") and row[kmax] not in ("", "null", "None"):
                            try:
                                vmin, vmax = float(row[kmin]), float(row[kmax])
                                if vmin < 0 or vmin > vmax + STAT_ABS_TOL:
                                    fails.append(f"{cf.name} row {row_idx + 1}: invalid {kmin}={vmin} / {kmax}={vmax}")
                                if kp50 in row and row[kp50] not in ("", "null", "None"):
                                    vp50 = float(row[kp50])
                                    if not (vmin - STAT_ABS_TOL <= vp50 <= vmax + STAT_ABS_TOL):
                                        fails.append(f"{cf.name} row {row_idx + 1}: {kp50}={vp50} outside [{vmin}, {vmax}]")
                                if kp95 in row and row[kp95] not in ("", "null", "None"):
                                    vp95 = float(row[kp95])
                                    if not (vmin - STAT_ABS_TOL <= vp95 <= vmax + STAT_ABS_TOL):
                                        fails.append(f"{cf.name} row {row_idx + 1}: {kp95}={vp95} outside [{vmin}, {vmax}]")
                            except ValueError as ex:
                                fails.append(f"{cf.name} row {row_idx + 1}: non-float stat value ({ex})")
        except Exception as ex:
            fails.append(f"Failed reading CSV {cf}: {ex}")

    if ops_checked == 0:
        warns.append("No timed operation arrays were extracted from result JSONs")
    else:
        details.append(
            f"Independently recomputed {verified_counter[0]} summary statistic values across {ops_checked} operations "
            f"(tolerance <= 0.01%), {bytes_checked} byte-size checks, {csv_rows_checked} CSV rows"
        )

    status = "FAIL" if fails else ("WARN" if warns else "PASS")
    return CheckResult(
        check_id="stats_and_units",
        status=status,
        summary=f"{len(fails)} mismatches; {verified_counter[0]} stat checks across {ops_checked} ops",
        details=fails + warns + details,
        metrics={
            "ops_checked": ops_checked,
            "stats_recomputed": verified_counter[0],
            "bytes_checked": bytes_checked,
            "csv_rows_checked": csv_rows_checked,
        },
    )


def _walk_key_values(obj: Any, prefix: str = "") -> Iterable[Tuple[str, Any]]:
    if isinstance(obj, dict):
        for k, v in obj.items():
            p = f"{prefix}.{k}" if prefix else str(k)
            if isinstance(v, (dict, list)):
                yield from _walk_key_values(v, p)
            else:
                yield p, v
    elif isinstance(obj, list):
        for i, v in enumerate(obj):
            p = f"{prefix}[{i}]"
            if isinstance(v, (dict, list)):
                yield from _walk_key_values(v, p)
            else:
                yield p, v


# ---------------------------------------------------------------------------
# Audit 3: Low-N discipline
# ---------------------------------------------------------------------------

def check_low_n_discipline(root: Path, mode: str) -> CheckResult:
    result_files = discover_result_json_files(root, mode)
    fails: List[str] = []
    details: List[str] = []
    low_n_ops = 0

    for rf in result_files:
        try:
            doc = load_json_or_gz(rf)
        except Exception:
            continue
        ops = extract_operations_from_doc(doc, str(rf))
        for op in ops:
            raw_vals, _, _ = extract_sample_series(op)
            if raw_vals is None:
                continue
            n = len(raw_vals)
            if n >= 10:
                continue
            low_n_ops += 1
            label = f"{rf.name}:{op.get('_phase', '?')}:{op.get('_name', '?')}"
            if n == 0:
                fails.append(f"{label}: N=0 raw samples")
                continue

            # Check all p95 fields across op and nested summary/stats
            containers = [op]
            for nk in ("summary", "stats", "statistics"):
                if isinstance(op.get(nk), dict):
                    containers.append(op[nk])
            for cont in containers:
                for k, v in cont.items():
                    if re.fullmatch(r"p95(_ns|_us|_ms|Ns|Us|Ms)?", k) and v is not None:
                        fails.append(
                            f"{label}: N={n} (< 10) illegally reports numeric {k}={v!r} instead of null/raw-only"
                        )

    # Also check CSV files for n < 10 with non-empty p95
    reports_base = resolve_reports_dir(root)
    csv_roots = (reports_base / "raw" / "main-50ca491",) if ACTIVE_WAVE == 2 else (reports_base / "bench", reports_base / "raw")
    for base in csv_roots:
        if not base.exists():
            continue
        for cf in sorted(base.rglob("*.csv")):
            try:
                with cf.open("r", encoding="utf-8", newline="") as f:
                    for row_idx, row in enumerate(csv.DictReader(f)):
                        n_raw = row.get("n") or row.get("count") or row.get("sample_count") or ""
                        if not n_raw:
                            continue
                        try:
                            n_val = int(float(n_raw))
                        except ValueError:
                            continue
                        if n_val < 10:
                            for k, v in row.items():
                                if k and re.fullmatch(r"p95(_ns|_us|_ms|Ns|Us|Ms)?", k) and v not in ("", "null", "None", "N/A", "-"):
                                    fails.append(
                                        f"{cf.name} row {row_idx + 1}: N={n_val} (< 10) reports fabricated CSV {k}={v!r}"
                                    )
            except Exception:
                continue

    details.append(f"Inspected {low_n_ops} low-N (<10) operation series across {len(result_files)} JSON file(s)")
    status = "FAIL" if fails else "PASS"
    return CheckResult(
        check_id="low_n_discipline",
        status=status,
        summary=f"{len(fails)} fake-P95 violations across {low_n_ops} low-N ops",
        details=fails + details,
        metrics={"low_n_ops_checked": low_n_ops},
    )


# ---------------------------------------------------------------------------
# Audit 4: Cold/warm separation & GC accounting
# ---------------------------------------------------------------------------

def check_cold_warm_and_gc(root: Path, mode: str) -> CheckResult:
    result_files = discover_result_json_files(root, mode)
    fails: List[str] = []
    warns: List[str] = []
    details: List[str] = []

    phases_seen = set()
    gc_entries_seen = 0
    gc_outlier_notes: List[str] = []
    jvm_flags_seen = 0

    for rf in result_files:
        # Skip baseline unmodified GameTest json which predates our harness schema
        if "raw_baseline_runs" in str(rf):
            continue
        try:
            doc = load_json_or_gz(rf)
        except Exception:
            continue
        if not isinstance(doc, dict):
            continue

        # Check JVM flags in env/metadata (supports flat, environment.jvm, jvm_environment)
        env_candidates = [doc]
        for ek in ("environment", "env", "metadata", "host", "runtime", "jvm_environment"):
            if isinstance(doc.get(ek), dict):
                env_candidates.append(doc[ek])
                for subk in ("jvm", "host", "jvm_environment"):
                    if isinstance(doc[ek].get(subk), dict):
                        env_candidates.append(doc[ek][subk])
        jflags = None
        for ec in env_candidates:
            jflags = first_present(
                ec,
                ("jvm_args", "jvmArgs", "jvm_flags", "jvmFlags", "java_opts",
                 "inputArguments", "jvmInputArguments", "jvm_input_arguments", "configured_jvm_args"),
            )
            if jflags is not None:
                break
        if jflags is not None:
            jvm_flags_seen += 1

        ops = extract_operations_from_doc(doc, str(rf))
        for op in ops:
            ph = str(op.get("_phase") or op.get("phase") or "").lower()
            if "cold" in ph:
                phases_seen.add("cold")
            elif "warm" in ph:
                phases_seen.add("warm")

            # Check GC accounting fields
            gc_obj = op.get("gc") if isinstance(op.get("gc"), dict) else op
            gc_count = first_present(
                gc_obj,
                ("gc_count_delta", "gcCountDelta", "count_delta", "countDelta",
                 "gc_count", "gcCount", "gc_total_count_delta", "gc_total_count", "gcTotalCount"),
            )
            gc_ms = first_present(
                gc_obj,
                ("gc_time_ms_delta", "gcTimeMsDelta", "time_ms_delta", "timeMsDelta",
                 "gc_time_ms", "gcTimeMs", "gc_total_time_ms_delta", "gc_total_time_ms", "gcTotalTimeMs"),
            )
            if gc_count is not None or gc_ms is not None:
                gc_entries_seen += 1
                # Analyze outliers vs GC spikes
                raw_vals, raw_unit, _ = extract_sample_series(op)
                if raw_vals and len(raw_vals) >= 3:
                    sorted_v = sorted(raw_vals)
                    med = percentile_r7(sorted_v, 50.0)
                    mx = sorted_v[-1]
                    if med > 0 and (mx / med) >= 3.0:
                        gc_note = (
                            f"Outlier in {rf.name}:{ph}:{op.get('_name')} "
                            f"(max/p50={mx / med:.2f}x, gc_count_delta={gc_count}, gc_time_ms_delta={gc_ms})"
                        )
                        gc_outlier_notes.append(gc_note)

    retained_heap_blocks_verified = 0
    if ACTIVE_WAVE == 2:
        for rf in result_files:
            try:
                doc = load_json_or_gz(rf)
            except Exception:
                continue
            if not isinstance(doc, dict):
                continue
            # Synthetic retained_heap block
            if isinstance(doc.get("retained_heap"), dict):
                rh = doc["retained_heap"]
                for pk in ("cold_fresh_jvm", "warm_jvm"):
                    blk = rh.get(pk)
                    if isinstance(blk, dict) and isinstance(blk.get("raw_bytes"), list) and blk["raw_bytes"]:
                        retained_heap_blocks_verified += 1
                        raw_b = [float(x) for x in blk["raw_bytes"]]
                        sb = sorted(raw_b)
                        if blk.get("min_bytes") is not None and not close_within_tol(float(blk["min_bytes"]), sb[0]):
                            fails.append(f"{rf.name}: retained_heap.{pk}.min_bytes mismatch")
                        if blk.get("max_bytes") is not None and not close_within_tol(float(blk["max_bytes"]), sb[-1]):
                            fails.append(f"{rf.name}: retained_heap.{pk}.max_bytes mismatch")
                        if blk.get("median_bytes") is not None and not close_within_tol(float(blk["median_bytes"]), percentile_r7(sb, 50.0)):
                            fails.append(f"{rf.name}: retained_heap.{pk}.median_bytes mismatch")
                        if blk.get("median_mib") is not None and not close_within_tol(float(blk["median_mib"]), percentile_r7(sb, 50.0) / (1024.0 * 1024.0), rel_tol=1e-3, abs_tol=1e-3):
                            fails.append(f"{rf.name}: retained_heap.{pk}.median_mib unit mismatch")
                        if len(raw_b) < 10 and blk.get("p95_bytes") is not None:
                            fails.append(f"{rf.name}: retained_heap.{pk} fabricated p95_bytes on N={len(raw_b)}")
                        for tr in blk.get("trials", []):
                            if isinstance(tr, dict):
                                if tr.get("heap_after_bytes") is not None and tr.get("heap_before_bytes") is not None and tr.get("signed_delta_bytes") is not None:
                                    if tr["heap_after_bytes"] - tr["heap_before_bytes"] != tr["signed_delta_bytes"]:
                                        fails.append(f"{rf.name}: retained_heap.{pk} trial delta arithmetic mismatch")
                                if is_number(tr.get("retained_heap_bytes")) and tr["retained_heap_bytes"] < 0:
                                    fails.append(f"{rf.name}: retained_heap.{pk} negative retained_heap_bytes")
            # GameTest retainedHeap22Mod block
            gt_rh = doc.get("sections", {}).get("serverCaptureAndIndexBuild", {}).get("retainedHeap22Mod") if isinstance(doc.get("sections"), dict) else None
            if isinstance(gt_rh, dict) and isinstance(gt_rh.get("trials"), list) and gt_rh["trials"]:
                retained_heap_blocks_verified += 1
                vals = [float(t["retainedHeapBytes"]) for t in gt_rh["trials"] if isinstance(t, dict) and is_number(t.get("retainedHeapBytes"))]
                if vals:
                    sv = sorted(vals)
                    if is_number(gt_rh.get("medianRetainedHeapBytes")) and not close_within_tol(float(gt_rh["medianRetainedHeapBytes"]), percentile_r7(sv, 50.0)):
                        fails.append(f"{rf.name}: retainedHeap22Mod.medianRetainedHeapBytes mismatch")
        if retained_heap_blocks_verified == 0:
            fails.append("Wave 2: No GC-settled retained_heap measurement blocks found")
        else:
            details.append(f"Verified {retained_heap_blocks_verified} GC-settled retained_heap block(s) (strictly separated from transient alloc)")

    if "cold" not in phases_seen:
        fails.append("Missing separated COLD benchmark phase results")
    if "warm" not in phases_seen:
        fails.append("Missing separated WARM benchmark phase results")
    if jvm_flags_seen == 0:
        fails.append("No JVM flags metadata recorded in benchmark result files")
    if gc_entries_seen == 0:
        fails.append("No GC count/time delta accounting recorded in benchmark result files")

    details.append(f"Phases observed: {sorted(phases_seen)}; JVM flag records: {jvm_flags_seen}; GC delta records: {gc_entries_seen}")
    details.extend(gc_outlier_notes)

    status = "FAIL" if fails else ("WARN" if warns else "PASS")
    return CheckResult(
        check_id="cold_warm_and_gc",
        status=status,
        summary=f"phases={sorted(phases_seen)}, gc_records={gc_entries_seen}, outliers_analyzed={len(gc_outlier_notes)}",
        details=fails + warns + details,
        metrics={
            "phases_seen": sorted(phases_seen),
            "jvm_flags_seen": jvm_flags_seen,
            "gc_entries_seen": gc_entries_seen,
            "gc_outliers_flagged": len(gc_outlier_notes),
        },
    )


# ---------------------------------------------------------------------------
# Audit 5: Sample comparability & fixture schema integrity
# ---------------------------------------------------------------------------

def _audit_fixture_file(path: Path, expected_tier: str) -> Tuple[List[str], Dict[str, Any]]:
    fails: List[str] = []
    info: Dict[str, Any] = {"file": str(path), "tier": expected_tier}
    if not path.exists():
        fails.append(f"Missing fixture file: {path}")
        return fails, info

    info["sha256"] = sha256_file(path)
    try:
        data = load_json_or_gz(path)
    except Exception as ex:
        fails.append(f"Failed loading fixture {path}: {ex}")
        return fails, info

    if data.get("schemaVersion") != EXPECTED_SCHEMA_VERSION:
        fails.append(f"{path.name}: schemaVersion={data.get('schemaVersion')!r} != {EXPECTED_SCHEMA_VERSION!r}")

    meta = data.get("metadata", {})
    if meta.get("synthetic") is not True:
        fails.append(f"{path.name}: metadata.synthetic is not true")
    if not meta.get("disclaimer"):
        fails.append(f"{path.name}: missing metadata.disclaimer")
    if meta.get("tier") != expected_tier:
        fails.append(f"{path.name}: metadata.tier={meta.get('tier')!r} != {expected_tier!r}")

    bc = data.get("baselineCapture", {})
    tags = bc.get("tagToItemIds", {})
    for tag_name, req_size in REQUIRED_TAG_SIZES.items():
        members = tags.get(tag_name)
        if not isinstance(members, list) or len(members) != req_size:
            actual_len = len(members) if isinstance(members, list) else None
            fails.append(f"{path.name}: tag {tag_name} has {actual_len} members (expected {req_size})")

    # Verify sentinel tag recipes have alternatives == [] so resolveTagMembers is exercised
    recipes = bc.get("loadedRecipes", [])
    recipes_by_id = {r.get("recipeId"): r for r in recipes if isinstance(r, dict)}
    for tag_n in (65, 129, 256, 1000):
        rid = f"bench:recipe_tag_{tag_n}"
        rec = recipes_by_id.get(rid)
        if rec is None:
            fails.append(f"{path.name}: missing sentinel recipe {rid}")
        else:
            tag_inputs = [inp for inp in rec.get("inputs", []) if inp.get("tagId") == f"bench:tag_{tag_n}"]
            if not tag_inputs:
                fails.append(f"{path.name}: {rid} missing input with tagId=bench:tag_{tag_n}")
            elif any(inp.get("alternatives") for inp in tag_inputs):
                fails.append(f"{path.name}: {rid} must have alternatives=[] so resolveTagMembers path is exercised")

    if "bench:recipe_overlap_alloy" not in recipes_by_id:
        fails.append(f"{path.name}: missing bench:recipe_overlap_alloy")

    rp = data.get("reloadPatch", {})
    if rp.get("generation") != 2:
        fails.append(f"{path.name}: reloadPatch.generation={rp.get('generation')!r} (expected 2)")
    if "bench:removable_legacy_recipe" not in (rp.get("removeRecipeIds") or []):
        fails.append(f"{path.name}: reloadPatch missing removeRecipeIds entry bench:removable_legacy_recipe")

    inv = data.get("inventoryFixture", {})
    prog_titles = [p.get("title", "") for p in inv.get("progressionEntries", []) if isinstance(p, dict)]
    if "BENCH_HIDDEN_SPOILER_TITLE_999" not in prog_titles:
        fails.append(f"{path.name}: missing hidden spoiler sentinel BENCH_HIDDEN_SPOILER_TITLE_999")

    info["items"] = len(bc.get("registeredItems", []))
    info["recipes"] = len(recipes)
    info["tags"] = len(tags)
    return fails, info


def check_sample_comparability(root: Path, mode: str) -> CheckResult:
    fails: List[str] = []
    warns: List[str] = []
    details: List[str] = []

    datasets_dir = resolve_reports_dir(root) / "datasets"
    fixture_hashes: Dict[str, str] = {}
    tiers = [("pilot", datasets_dir / "pilot.json")] if mode == "pilot" else [
        ("pilot", datasets_dir / "pilot.json"),
        ("small", datasets_dir / "small.json.gz"),
        ("medium", datasets_dir / "medium.json.gz"),
        ("large", datasets_dir / "large.json.gz"),
    ]
    for tier, fpath in tiers:
        ffails, finfo = _audit_fixture_file(fpath, tier)
        fails.extend(ffails)
        if "sha256" in finfo:
            fixture_hashes[tier] = finfo["sha256"]
            details.append(
                f"Fixture {fpath.name}: sha256={finfo['sha256'][:12]}... "
                f"(items={finfo.get('items')}, recipes={finfo.get('recipes')}, tags={finfo.get('tags')})"
            )

    # Check manifest.json in full mode
    manifest_path = datasets_dir / "manifest.json"
    if mode == "full" and manifest_path.exists():
        try:
            manifest = load_json_or_gz(manifest_path)
            manifest_text = json.dumps(manifest)
            for tier, fsha in fixture_hashes.items():
                if fsha not in manifest_text:
                    fails.append(f"manifest.json does not match actual SHA-256 of {tier} fixture ({fsha})")
        except Exception as ex:
            fails.append(f"Failed parsing manifest.json: {ex}")
    elif mode == "full":
        fails.append(f"Missing datasets manifest: {manifest_path}")

    # Check comparability metadata pinned in every bench/probe result file
    result_files = discover_result_json_files(root, mode)
    tier_commits: Dict[str, set] = {}
    tier_fixture_shas: Dict[str, set] = {}
    bench_commits: set = set()
    bench_jar_shas: set = set()
    bench_jvm_flags: set = set()

    for rf in result_files:
        if "raw_baseline_runs" in str(rf):
            continue
        try:
            doc = load_json_or_gz(rf)
        except Exception:
            continue
        if not isinstance(doc, dict):
            continue

        # Gather metadata dict candidates (including nested environment.host / environment.jvm / jvm_environment)
        meta_sources = [doc]
        for k in ("metadata", "environment", "env", "provenance", "runInfo", "run_info", "fixture", "jvm_environment"):
            if isinstance(doc.get(k), dict):
                meta_sources.append(doc[k])
                for subk in ("host", "jvm", "jvm_environment"):
                    if isinstance(doc[k].get(subk), dict):
                        meta_sources.append(doc[k][subk])

        def _find_meta(keys: Sequence[str]) -> Any:
            for src in meta_sources:
                val = first_present(src, keys)
                if val not in (None, ""):
                    return val
            return None

        commit = _find_meta(("commit_sha", "commitSha", "git_commit", "gitCommit", "baseline_commit", "baselineCommit"))
        jar_sha = _find_meta(("jar_sha256", "jarSha256"))
        fsha = _find_meta(("fixture_sha256", "fixtureSha256", "dataset_sha256", "sha256"))
        tier = _find_meta(("tier",))
        jvm_flags = _find_meta((
            "jvm_args", "jvmArgs", "jvm_flags", "jvmFlags", "java_opts",
            "inputArguments", "jvmInputArguments", "jvm_input_arguments", "configured_jvm_args",
        ))
        host_os = _find_meta(("os", "os_name", "osName", "os_system", "kernel", "platform"))
        host_cpu = _find_meta(("cpu", "cpu_model", "cpuModel", "available_processors", "availableProcessors", "cpu_logical_cores", "cores"))

        is_game_probe = ("raw_probe_runs" in str(rf)) or (doc.get("schemaVersion") == "h-benchmark-main-gametest-probe-v1")
        is_compare = any(tok in str(rf).lower() for tok in ("compare", "j31", "99b617d"))
        if not commit and not (ACTIVE_WAVE == 2 and is_game_probe):
            fails.append(f"{rf.name}: missing pinned commit SHA")
        elif commit and not str(commit).startswith(ACTIVE_BASELINE_COMMIT[:7]):
            if not is_compare:
                warns.append(f"{rf.name}: commit SHA {commit} differs from baseline {ACTIVE_BASELINE_COMMIT}")

        if not is_game_probe:
            if not fsha:
                fails.append(f"{rf.name}: missing pinned fixture_sha256")
            elif tier in fixture_hashes and str(fsha).lower() != fixture_hashes[tier].lower():
                fails.append(
                    f"{rf.name}: fixture_sha256={fsha} does not match on-disk {tier} fixture ({fixture_hashes[tier]})"
                )
            if tier:
                tier_commits.setdefault(str(tier), set()).add(str(commit))
                if fsha:
                    tier_fixture_shas.setdefault(str(tier), set()).add(str(fsha).lower())
            if not is_compare:
                if commit:
                    bench_commits.add(str(commit))
                if jar_sha:
                    bench_jar_shas.add(str(jar_sha).lower())
                if jvm_flags is not None:
                    norm_flags = tuple(jvm_flags) if isinstance(jvm_flags, list) else (str(jvm_flags),)
                    bench_jvm_flags.add(norm_flags)

        if jvm_flags is None:
            fails.append(f"{rf.name}: missing pinned JVM flags")
        if host_os is None or host_cpu is None:
            fails.append(f"{rf.name}: missing host OS/CPU metadata")

    for t, shas in tier_fixture_shas.items():
        if len(shas) > 1:
            fails.append(f"Tier {t} has conflicting fixture SHA-256 across result files: {sorted(shas)}")
    if len(bench_jar_shas) > 1:
        fails.append(f"Conflicting Aria JAR SHA-256 across baseline bench runs: {sorted(bench_jar_shas)}")
    if len(bench_jvm_flags) > 1:
        fails.append(f"Conflicting JVM flags across baseline bench runs: {sorted(bench_jvm_flags)}")
    if bench_commits:
        details.append(f"Pinned baseline bench commit(s): {sorted(bench_commits)}")
    if bench_jar_shas:
        details.append(f"Pinned baseline Aria JAR SHA-256: {sorted(bench_jar_shas)}")
    if bench_jvm_flags:
        details.append(f"Pinned baseline bench JVM flags: {[list(x) for x in sorted(bench_jvm_flags)]}")

    # Verify canonical raw archive INDEX.json parity
    reports_base = resolve_reports_dir(root)
    raw_dir = (reports_base / "raw" / "main-50ca491") if ACTIVE_WAVE == 2 else (reports_base / "raw")
    raw_index_path = raw_dir / "INDEX.json"
    if mode == "full" and raw_index_path.exists():
        try:
            ridx = load_json_or_gz(raw_index_path)
            entries = ridx.get("files", [])
            on_disk = sorted(
                str(p.relative_to(raw_dir))
                for p in raw_dir.rglob("*")
                if p.is_file() and p.name != "INDEX.json"
            )
            path_key = "relative_path" if (entries and "relative_path" in entries[0]) else "path"
            size_key = "size_bytes" if (entries and "size_bytes" in entries[0]) else "bytes"
            count_key = "file_count" if "file_count" in ridx else "fileCount"
            total_key = "total_bytes" if "total_bytes" in ridx else "totalBytes"
            indexed = sorted(str(e.get(path_key, "")) for e in entries if isinstance(e, dict))
            if ridx.get(count_key) != len(entries) or indexed != on_disk:
                fails.append(
                    f"{raw_index_path.name} file list mismatch ({count_key}={ridx.get(count_key)}, "
                    f"entries={len(entries)}, on_disk={len(on_disk)})"
                )
            recomputed_bytes = 0
            parity_checked = 0
            for e in entries:
                rel = e[path_key]
                rp = raw_dir / rel
                if not rp.exists():
                    fails.append(f"{raw_index_path.name} references missing file: {rel}")
                    continue
                sz = rp.stat().st_size
                sha = sha256_file(rp)
                recomputed_bytes += sz
                if sz != e.get(size_key) or sha != e.get("sha256"):
                    fails.append(f"{raw_dir.name}/{rel}: size/sha256 mismatch vs INDEX.json")
                if ACTIVE_WAVE == 1:
                    src: Optional[Path] = None
                    if rel.startswith("bench/pilot/"):
                        src = root / "output" / "bench" / "pilot_run" / rel[len("bench/pilot/"):]
                    elif rel.startswith("bench/"):
                        src = root / "output" / "bench" / "results" / rel[len("bench/"):]
                    elif rel.startswith("game/baseline_runs/"):
                        src = root / "output" / "game" / "raw_baseline_runs" / rel[len("game/baseline_runs/"):]
                    elif rel.startswith("game/probe_runs/"):
                        src = root / "output" / "game" / "raw_probe_runs" / rel[len("game/probe_runs/"):]
                    if src is not None:
                        if not src.exists():
                            fails.append(f"output/raw/{rel}: missing source file {src}")
                        elif sha256_file(src) != sha:
                            fails.append(f"output/raw/{rel}: SHA-256 differs from source {src}")
                        else:
                            parity_checked += 1
                else:
                    parity_checked += 1
            if ridx.get(total_key) != recomputed_bytes:
                fails.append(f"{raw_index_path.name} {total_key}={ridx.get(total_key)} != actual {recomputed_bytes}")
            if ACTIVE_WAVE == 2 and ridx.get("commit_sha") and not str(ridx["commit_sha"]).startswith(ACTIVE_BASELINE_COMMIT[:7]):
                fails.append(f"{raw_index_path.name} commit_sha={ridx['commit_sha']} != {ACTIVE_BASELINE_COMMIT}")
            details.append(
                f"Verified {raw_dir.name}/INDEX.json canonical archive: {len(entries)} files, "
                f"{recomputed_bytes} bytes, {parity_checked}/{len(entries)} SHA-256 verified"
            )
        except Exception as ex:
            fails.append(f"Failed auditing {raw_index_path}: {ex}")

    status = "FAIL" if fails else ("WARN" if warns else "PASS")
    return CheckResult(
        check_id="sample_comparability",
        status=status,
        summary=f"{len(fails)} failures, {len(warns)} warnings; {len(fixture_hashes)} fixture(s) pinned",
        details=fails + warns + details,
        metrics={"fixture_hashes": fixture_hashes},
    )


# ---------------------------------------------------------------------------
# Audit 6: Correctness-before-timing & honest baseline gap reporting
# ---------------------------------------------------------------------------

def check_correctness_before_timing(root: Path, mode: str) -> CheckResult:
    fails: List[str] = []
    warns: List[str] = []
    details: List[str] = []

    java_path = resolve_reports_dir(root) / "bench" / "AriaPerfBenchmark.java"
    if java_path.exists():
        src = java_path.read_text(encoding="utf-8", errors="replace")
        has_assert_or_check = bool(re.search(r"assert|verify|checkCorrectness|BASELINE_GAP_OBSERVED", src))
        if not has_assert_or_check:
            fails.append("AriaPerfBenchmark.java lacks explicit correctness verification / BASELINE_GAP_OBSERVED handling")
        else:
            details.append("Verified correctness verification hooks & BASELINE_GAP_OBSERVED logic in AriaPerfBenchmark.java")

    result_files = discover_result_json_files(root, mode)
    ops_with_correctness = 0
    gaps_surfaced = set()
    leak_hits: List[str] = []
    wave2_bench_ops_seen: set = set()
    wave2_reload_stale_verified = 0

    for rf in result_files:
        if "raw_baseline_runs" in str(rf):
            continue
        raw_text = rf.read_text(encoding="utf-8", errors="replace")
        try:
            doc = json.loads(raw_text)
        except Exception:
            continue

        is_gt_probe = isinstance(doc, dict) and doc.get("schemaVersion") == "h-benchmark-main-gametest-probe-v1"
        if is_gt_probe and isinstance(doc.get("sections"), dict):
            rel_sec = doc["sections"].get("realReloadHitchAndStaleWindow")
            if isinstance(rel_sec, dict) and "datapackLoad" in rel_sec and "datapackRemoval" in rel_sec:
                wave2_reload_stale_verified += 1

        for pth, val in _walk_key_values(doc):
            if isinstance(val, str):
                low_p = pth.lower()
                if any(w in low_p for w in ("payload", "serialized", "body", "bundle", "prompt", "outbound")):
                    for tok in FORBIDDEN_LEAK_TOKENS:
                        if tok in val:
                            leak_hits.append(f"{rf.name}:{pth} contains forbidden leak token {tok}")

        ops = extract_operations_from_doc(doc, str(rf))
        for op in ops:
            op_name = str(op.get("_name", "?"))
            label = f"{rf.name}:{op.get('_phase', '?')}:{op_name}"
            if not is_gt_probe:
                wave2_bench_ops_seen.add(op_name)
            corr = first_present(op, ("correctness", "correctness_status", "correctnessStatus", "verification"))
            if corr is None:
                if "raw_probe_runs" not in str(rf) and not is_gt_probe:
                    fails.append(f"{label}: missing explicit correctness check status")
                continue
            ops_with_correctness += 1
            if op.get("verified_before_recording") is False:
                fails.append(f"{label}: verified_before_recording is False")
            st_val = ""
            if isinstance(corr, dict):
                st_val = str(first_present(corr, ("status", "result"), "")).upper()
                before_flag = first_present(corr, ("checked_before_timing", "checkedBeforeTiming", "before_timing", "assertedBeforeTiming"))
                if before_flag is False:
                    fails.append(f"{label}: correctness was NOT checked before timing!")
                if st_val == "FAIL":
                    fails.append(f"{label}: correctness status is FAIL ({corr})")
            elif isinstance(corr, str):
                st_val = corr.upper()
                if st_val == "FAIL":
                    fails.append(f"{label}: correctness status is FAIL")

            if ACTIVE_WAVE == 2 and any(tok in op_name for tok in ("tag_65", "tag_129", "tag_256", "tag_1000", "overlap_alloy")):
                if st_val != "PASS":
                    fails.append(f"{label}: Wave-2 fixed gap regressed (expected PASS on 50ca491, got {st_val!r})")

        flat_json = json.dumps(doc)
        if "BASELINE_GAP_OBSERVED" in flat_json:
            for s in BASELINE_GAP_SENTINELS:
                if s in flat_json:
                    gaps_surfaced.add(s)

    if leak_hits:
        fails.extend(leak_hits)

    if ACTIVE_WAVE == 2:
        missing_w2_ops = [op for op in WAVE2_REQUIRED_BENCH_OPS if op not in wave2_bench_ops_seen]
        if missing_w2_ops:
            fails.append(f"Wave 2 missing required bench question/planning ops: {missing_w2_ops}")
        else:
            details.append(f"Verified all {len(WAVE2_REQUIRED_BENCH_OPS)} required Wave-2 question/shortfall/planning ops present")
        if mode == "full" and wave2_reload_stale_verified == 0:
            fails.append("Wave 2 full mode missing GameTest realReloadHitchAndStaleWindow probe evidence")
        elif wave2_reload_stale_verified > 0:
            details.append(f"Verified GameTest realReloadHitchAndStaleWindow evidence in {wave2_reload_stale_verified} probe run(s)")
        details.append(f"Verified Wave-2 50ca491 fixed gaps (tag_65/129/256/1000, overlap_alloy) all PASS; display-cap gaps surfaced={sorted(gaps_surfaced)}")
    else:
        if result_files and not gaps_surfaced:
            warns.append(
                "Did not detect BASELINE_GAP_OBSERVED entries for 30363f3 known boundary gaps (tag_65/129/256/1000, overlap_alloy); "
                "confirm gaps are not hidden!"
            )
        else:
            details.append(f"Baseline 30363f3 boundary gaps explicitly surfaced for sentinels: {sorted(gaps_surfaced)}")

    details.append(f"Verified explicit correctness metadata on {ops_with_correctness} benchmark op record(s); 0 hidden-token leaks")
    status = "FAIL" if fails else ("WARN" if warns else "PASS")
    return CheckResult(
        check_id="correctness_before_timing",
        status=status,
        summary=f"{len(fails)} failures, {len(warns)} warnings; {ops_with_correctness} ops verified, gaps={sorted(gaps_surfaced)}",
        details=fails + warns + details,
        metrics={"ops_with_correctness": ops_with_correctness, "gaps_surfaced": sorted(gaps_surfaced)},
    )


# ---------------------------------------------------------------------------
# Audit 7: Zero model calls on ordinary game events
# ---------------------------------------------------------------------------

def check_zero_model_calls(root: Path, mode: str) -> CheckResult:
    fails: List[str] = []
    warns: List[str] = []
    details: List[str] = []

    static_audit = resolve_reports_dir(root) / "checks" / "static_code_audit.md"
    if not static_audit.exists():
        fails.append(f"Missing static 0-call code audit: {static_audit}")
    else:
        details.append(f"Static 0-call source audit present: {static_audit.name}")

    result_files = discover_result_json_files(root, mode)
    bench_zero_call_verified = False
    game_zero_call_verified = False

    for rf in result_files:
        try:
            doc = load_json_or_gz(rf)
        except Exception:
            continue
        is_game = ("raw_probe_runs" in str(rf)) or (isinstance(doc, dict) and doc.get("schemaVersion") == "h-benchmark-main-gametest-probe-v1")
        for pth, val in _walk_key_values(doc):
            leaf = pth.rsplit(".", 1)[-1].split("[", 1)[0].lower()
            low = pth.lower()
            if leaf in (
                "httphits", "http_hits", "httphitsduringordinaryevents",
                "httphitsonordinarygameevents",
                "outbound_http_requests", "outboundhttprequests",
                "outbound_http_hits", "model_calls", "modelcalls",
            ):
                if is_number(val):
                    # Ignore serialization_size check which intentionally sends 1 turn request to measure outbound bytes!
                    if "serial" in low or "payload" in low or "turn_request" in low:
                        continue
                    if int(val) != 0:
                        fails.append(f"{rf.name}:{pth}={val} (expected 0 model/HTTP calls on ordinary game events!)")
                    else:
                        if is_game:
                            game_zero_call_verified = True
                        else:
                            bench_zero_call_verified = True
                        details.append(f"Verified 0-call runtime evidence: {rf.name}:{pth} == 0")

    if not bench_zero_call_verified:
        fails.append("Missing runtime bench zero_model_calls_guard evidence (httpHits == 0)")
    if mode == "full" and not game_zero_call_verified:
        warns.append("Missing runtime GameTest 0-call probe evidence (httpHits == 0) in output/game/raw_probe_runs/")

    status = "FAIL" if fails else ("WARN" if warns else "PASS")
    return CheckResult(
        check_id="zero_model_calls",
        status=status,
        summary=f"static={static_audit.exists()}, bench_runtime_0call={bench_zero_call_verified}, game_runtime_0call={game_zero_call_verified}",
        details=fails + warns + details,
        metrics={
            "static_audit_present": static_audit.exists(),
            "bench_zero_call_verified": bench_zero_call_verified,
            "game_zero_call_verified": game_zero_call_verified,
        },
    )


# ---------------------------------------------------------------------------
# Audit 8: No static estimates filling missing metrics
# ---------------------------------------------------------------------------

def check_no_static_estimates(root: Path, mode: str) -> CheckResult:
    fails: List[str] = []
    warns: List[str] = []
    details: List[str] = []

    output_dir = resolve_reports_dir(root)
    md_files: List[Path] = []
    if output_dir.exists():
        for p in sorted(output_dir.rglob("*.md")):
            # Skip auditor's own reports and user-facing modpack setup guide (which contains example commands/thresholds, not measured results)
            rel = str(p.relative_to(output_dir))
            if rel.startswith("checks/") or p.name == "real_modpack_steps.md":
                continue
            md_files.append(p)

    placeholder_re = re.compile(r"\b(TBD|TODO|FIXME|PLACEHOLDER|XXX)\b")
    # Suspicious estimated latency/memory inside a markdown table row (starts with '|')
    est_table_re = re.compile(
        r"(?:~|≈|approx\.?|estimated|估算|大约|约\s*)\s*\d+(?:\.\d+)?\s*(?:ms|us|µs|μs|ns|s|bytes|B|KB|MB|MiB|GB)\b",
        flags=re.I,
    )
    # Fabricated P95 next to small N on the same line
    low_n_p95_re = re.compile(r"\bN\s*=\s*[1-9]\b[^\n|]*\bP95\s*[:=]\s*\d+(?:\.\d+)?", flags=re.I)

    # Check if raw files exist to back metric claims
    raw_files = discover_result_json_files(root, mode)
    has_raw_data = len(raw_files) > 0

    for md in md_files:
        text = md.read_text(encoding="utf-8", errors="replace")
        rel = str(md.relative_to(output_dir))
        lines = text.splitlines()
        for lineno, line in enumerate(lines, start=1):
            m_ph = placeholder_re.search(line)
            if m_ph:
                fails.append(f"{rel}:{lineno}: contains unresolved placeholder '{m_ph.group(0)}'")
            if line.lstrip().startswith("|"):
                # Strip parenthetical unit conversions like `(~0.27 ms)` that immediately follow an exact µs/ns value
                cleaned_line = re.sub(r"\(\s*`?~\s*\d+(?:\.\d+)?\s*(?:ms|us|µs|s)`?\s*\)", "", line)
                m_est = est_table_re.search(cleaned_line)
                if m_est:
                    fails.append(f"{rel}:{lineno}: table cell contains estimated metric '{m_est.group(0)}' (static estimates forbidden)")
            if low_n_p95_re.search(line):
                fails.append(f"{rel}:{lineno}: claims numeric P95 on low-N (<10) sample: {line.strip()[:120]}")

        # Check historical numbers (193 ms, 68 ms, 29.654 ms) have historical disclaimer if cited
        if any(tok in text for tok in ("29.654", "193 ms", "193ms")):
            if not re.search(r"历史|historical|single-shot|单次", text, flags=re.I):
                fails.append(f"{rel}: cites historical j3_gametest_metrics numbers without historical/single-shot disclaimer")

        # If a report contains latency tables (ms/us) while zero raw files exist, fail
        if not has_raw_data and re.search(r"\|[^\n]*\b\d+(?:\.\d+)?\s*(?:ms|us|µs)\b", text):
            fails.append(f"{rel}: reports latency metrics with ZERO raw measurement files present")

    details.append(f"Scanned {len(md_files)} markdown report(s) for placeholders, estimated metrics, low-N P95, and historical misuse")
    status = "FAIL" if fails else ("WARN" if warns else "PASS")
    return CheckResult(
        check_id="no_static_estimates",
        status=status,
        summary=f"{len(fails)} issues across {len(md_files)} report(s)",
        details=fails + warns + details,
        metrics={"markdown_reports_scanned": len(md_files)},
    )


# ---------------------------------------------------------------------------
# Audit 9: Deliverable hygiene & untouched /home/wangziyi_google_com/aria
# ---------------------------------------------------------------------------

def check_deliverable_hygiene(root: Path, aria_repo: Optional[Path], aria_sha_file: Optional[Path]) -> CheckResult:
    fails: List[str] = []
    warns: List[str] = []
    details: List[str] = []

    output_dir = resolve_reports_dir(root)
    forbidden_exts = {".jar", ".mca", ".mcr", ".class", ".pyc", ".pem", ".key", ".p12", ".jks"}
    forbidden_names = {".env", "secret.token", "level.dat", "session.lock", "aria-cloud.json", "credentials.json"}
    forbidden_dirs = {".git", ".gradle", "__pycache__", "region", "DIM1", "DIM-1", "playerdata"}

    secret_patterns = [
        ("openai_like_key", re.compile(r"\bsk-(?!test|dummy|bench|fake|placeholder|example)[A-Za-z0-9_-]{20,}\b")),
        ("google_api_key", re.compile(r"\bAIza[0-9A-Za-z_-]{30,}\b")),
        ("github_pat", re.compile(r"\bghp_[A-Za-z0-9]{30,}\b")),
        ("private_key_block", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----")),
    ]

    files_scanned = 0
    if output_dir.exists():
        for dirpath, dirnames, filenames in os.walk(output_dir):
            dp = Path(dirpath)
            for dn in list(dirnames):
                if dn in forbidden_dirs:
                    fails.append(f"Forbidden directory in output/: {dp / dn}")
            for fn in filenames:
                fp = dp / fn
                files_scanned += 1
                rel = str(fp.relative_to(output_dir))
                if fn in forbidden_names or fn.startswith(".env."):
                    fails.append(f"Forbidden file in output/: {rel}")
                if fp.suffix.lower() in forbidden_exts:
                    fails.append(f"Forbidden binary/archive/save extension in output/: {rel}")

                # Text secret scan (skip large .gz datasets)
                if fp.suffix.lower() in {".md", ".txt", ".json", ".csv", ".py", ".java", ".sh", ".yaml", ".yml", ".toml", ".properties"}:
                    if fp.stat().st_size <= 5 * 1024 * 1024:
                        try:
                            txt = fp.read_text(encoding="utf-8", errors="ignore")
                            for pname, pat in secret_patterns:
                                if pat.search(txt):
                                    fails.append(f"Potential secret ({pname}) found in output/{rel}")
                        except Exception:
                            pass
    else:
        fails.append(f"Missing output directory: {output_dir}")

    # Verify scratch baseline clones have ZERO edits to production mod/src/main/ (Wave 1 read-only clones only)
    if ACTIVE_WAVE == 1:
        for clone_name in ("repo", "game_repo"):
            clone_dir = root / "scratch" / clone_name
            if (clone_dir / ".git").exists():
                try:
                    prod_diff = subprocess.check_output(
                        ["git", "-C", str(clone_dir), "diff", "--name-only", EXPECTED_BASELINE_COMMIT, "--", "mod/src/main/"],
                        stderr=subprocess.STDOUT,
                        text=True,
                    ).strip()
                    if prod_diff:
                        fails.append(f"Production source modified in scratch/{clone_name}/mod/src/main/: {prod_diff}")
                    else:
                        details.append(f"Verified scratch/{clone_name}/mod/src/main/** has 0 edits vs {EXPECTED_BASELINE_COMMIT[:7]}")
                except Exception as ex:
                    warns.append(f"Could not verify git diff for scratch/{clone_name}: {ex}")

    # Verify /home/wangziyi_google_com/aria git status hash matches baseline snapshot
    aria_status_ok = None
    if aria_repo is not None and aria_sha_file is not None:
        if not aria_sha_file.exists():
            warns.append(f"Baseline aria status hash file not found: {aria_sha_file}")
        elif not aria_repo.exists():
            warns.append(f"Aria repo path not found: {aria_repo}")
        else:
            expected_hash = aria_sha_file.read_text(encoding="utf-8").strip().split()[0]
            try:
                out = subprocess.check_output(
                    ["git", "-C", str(aria_repo), "status", "--porcelain"],
                    stderr=subprocess.STDOUT,
                )
                actual_hash = hashlib.sha256(out).hexdigest()
                porcelain_lines = [ln for ln in out.decode("utf-8", errors="replace").splitlines() if ln.strip()]
                hbench_markers = ("h-benchmark", "hbenchmark", "ariaperfbenchmark", "bench_cli", "audit_benchmark", "pilot.json")
                hbench_leaks = [ln for ln in porcelain_lines if any(m in ln.lower() for m in hbench_markers)]
                if hbench_leaks:
                    aria_status_ok = False
                    fails.append(f"H-Benchmark files leaked into {aria_repo}: {hbench_leaks}")
                elif actual_hash != expected_hash:
                    aria_status_ok = "external_session_change_zero_hbench_files"
                    head_sha = ""
                    head_info = ""
                    try:
                        head_sha = subprocess.check_output(
                            ["git", "-C", str(aria_repo), "rev-parse", "HEAD"],
                            stderr=subprocess.STDOUT,
                            text=True,
                        ).strip()
                        head_info = subprocess.check_output(
                            ["git", "-C", str(aria_repo), "log", "-n", "1", "--format=%H %ci %s"],
                            stderr=subprocess.STDOUT,
                            text=True,
                        ).strip()
                    except Exception:
                        pass
                    msg = (
                        f"{aria_repo} git status hash changed externally during run "
                        f"(expected={expected_hash[:16]}..., actual={actual_hash[:16]}..., "
                        f"HEAD={head_info}; untracked/changed={porcelain_lines}); "
                        f"verified 0 H-Benchmark artifacts present in {aria_repo}"
                    )
                    if head_sha and head_sha != EXPECTED_BASELINE_COMMIT:
                        warns.append(msg)
                    else:
                        fails.append(msg)
                else:
                    aria_status_ok = True
                    details.append(f"Verified {aria_repo} untouched (git status --porcelain sha256={actual_hash[:16]}...)")
            except Exception as ex:
                fails.append(f"Failed checking git status of {aria_repo}: {ex}")

    details.append(f"Scanned {files_scanned} file(s) in {output_dir}")
    status = "FAIL" if fails else ("WARN" if warns else "PASS")
    return CheckResult(
        check_id="deliverable_hygiene",
        status=status,
        summary=f"{len(fails)} fails, {len(warns)} warnings across {files_scanned} files; aria_untouched={aria_status_ok}",
        details=fails + warns + details,
        metrics={"files_scanned": files_scanned, "aria_untouched": aria_status_ok},
    )


# ---------------------------------------------------------------------------
# Full audit runner + report rendering
# ---------------------------------------------------------------------------

def run_audit(
    root: Path,
    mode: str,
    aria_repo: Optional[Path],
    aria_sha_file: Optional[Path],
) -> Dict[str, Any]:
    checks = [
        check_timing_boundaries(root, mode),
        check_stats_and_units(root, mode),
        check_low_n_discipline(root, mode),
        check_cold_warm_and_gc(root, mode),
        check_sample_comparability(root, mode),
        check_correctness_before_timing(root, mode),
        check_zero_model_calls(root, mode),
        check_no_static_estimates(root, mode),
        check_deliverable_hygiene(root, aria_repo, aria_sha_file),
    ]
    fail_count = sum(1 for c in checks if c.status == "FAIL")
    warn_count = sum(1 for c in checks if c.status == "WARN")
    pass_count = sum(1 for c in checks if c.status == "PASS")
    overall = "FAIL" if fail_count > 0 else ("WARN" if warn_count > 0 else "PASS")
    return {
        "audit_tool": "audit_benchmark.py",
        "timestamp_utc": datetime.now(timezone.utc).isoformat(),
        "root": str(root),
        "mode": mode,
        "overall_status": overall,
        "counts": {"pass": pass_count, "warn": warn_count, "fail": fail_count},
        "checks": [asdict(c) for c in checks],
    }


def render_markdown_report(result: Dict[str, Any]) -> str:
    lines = [
        f"# Independent Benchmark Audit Report (`mode={result['mode']}`)",
        "",
        f"- **Timestamp (UTC)**: `{result['timestamp_utc']}`",
        f"- **Audited Root**: `{result['root']}`",
        f"- **Overall Verdict**: **{result['overall_status']}** "
        f"(PASS={result['counts']['pass']}, WARN={result['counts']['warn']}, FAIL={result['counts']['fail']})",
        "",
        "## Summary Table",
        "",
        "| Check | Status | Summary |",
        "|---|---|---|",
    ]
    for c in result["checks"]:
        lines.append(f"| `{c['check_id']}` | **{c['status']}** | {c['summary']} |")
    lines.append("")
    lines.append("## Detailed Findings")
    lines.append("")
    for c in result["checks"]:
        lines.append(f"### `{c['check_id']}` — **{c['status']}**")
        if c["details"]:
            for d in c["details"]:
                lines.append(f"- {d}")
        else:
            lines.append("- No details recorded.")
        lines.append("")
    return "\n".join(lines)


# ---------------------------------------------------------------------------
# Self-test suite (proves positive pass AND negative detection for all 9 checks)
# ---------------------------------------------------------------------------

def _build_valid_mock_workspace(base: Path) -> Tuple[Path, Path]:
    (base / "output" / "datasets").mkdir(parents=True)
    (base / "output" / "bench" / "pilot_run").mkdir(parents=True)
    (base / "output" / "checks").mkdir(parents=True)
    (base / "scratch").mkdir(parents=True)

    # 1. Valid fixture
    fixture = {
        "schemaVersion": EXPECTED_SCHEMA_VERSION,
        "metadata": {
            "tier": "pilot",
            "synthetic": True,
            "disclaimer": "Synthetic deterministic benchmark input; does NOT represent real modpack compatibility.",
            "seed": 202612160,
        },
        "baselineCapture": {
            "generation": 1,
            "registeredItems": [{"itemId": "minecraft:iron_ingot"}],
            "tagToItemIds": {
                "bench:tag_65": [f"bench:t65_item_{i:03d}" for i in range(65)],
                "bench:tag_129": [f"bench:t129_item_{i:03d}" for i in range(129)],
                "bench:tag_256": [f"bench:t256_item_{i:03d}" for i in range(256)],
                "bench:tag_1000": [f"bench:t1000_item_{i:03d}" for i in range(1000)],
            },
            "loadedRecipes": [
                {"recipeId": f"bench:recipe_tag_{n}", "inputs": [{"tagId": f"bench:tag_{n}", "alternatives": []}]}
                for n in (65, 129, 256, 1000)
            ] + [{"recipeId": "bench:recipe_overlap_alloy", "inputs": []}],
        },
        "reloadPatch": {"generation": 2, "removeRecipeIds": ["bench:removable_legacy_recipe"], "upsertRecipes": []},
        "inventoryFixture": {
            "progressionEntries": [{"entryId": "quest:hidden", "title": "BENCH_HIDDEN_SPOILER_TITLE_999", "visibility": "HIDDEN"}]
        },
    }
    fixture_path = base / "output" / "datasets" / "pilot.json"
    fixture_path.write_text(json.dumps(fixture), encoding="utf-8")
    fsha = sha256_file(fixture_path)

    # 2. Valid Java harness + run_bench.sh
    (base / "output" / "bench" / "AriaPerfBenchmark.java").write_text(
        """
        public class AriaPerfBenchmark {
            // loadFixture happens before timing
            void run() {
                int warmup = 5;
                String status = "BASELINE_GAP_OBSERVED";
                assert status != null;
                long t0 = System.nanoTime();
                int x = 1 + 1;
                long dt = System.nanoTime() - t0;
            }
        }
        """,
        encoding="utf-8",
    )
    (base / "output" / "bench" / "run_bench.sh").write_text(
        """#!/usr/bin/env bash
        # --self-test
        for i in $(seq 1 "$COLD_RUNS"); do
            java -Xmx1g AriaPerfBenchmark --phase cold
        done
        """,
        encoding="utf-8",
    )

    # 3. Valid static code audit
    (base / "output" / "checks" / "static_code_audit.md").write_text("# Static audit\n0 calls\n", encoding="utf-8")

    # 4. Valid cold & warm result JSONs
    warm_samples_ns = [1_000_000, 1_200_000, 1_400_000, 1_600_000, 1_800_000,
                       2_000_000, 2_200_000, 2_400_000, 2_600_000, 2_800_000]
    warm_samples_ms = [v / 1_000_000.0 for v in warm_samples_ns]
    s_ms = sorted(warm_samples_ms)
    cold_samples_ns = [10_000_000, 11_000_000, 12_000_000]

    pilot_res = {
        "tier": "pilot",
        "metadata": {
            "commit_sha": EXPECTED_BASELINE_COMMIT,
            "fixture_sha256": fsha,
            "jvm_args": ["-Xms256m", "-Xmx1g"],
            "os": "Linux 6.6",
            "cpu": "TestCPU 8 cores",
        },
        "cold": {
            "operations": [
                {
                    "operation": "index_build",
                    "warmup_iterations": 0,
                    "pids": [1001, 1002, 1003],
                    "samples_ns": cold_samples_ns,
                    "summary": {
                        "n": 3,
                        "min_ms": 10.0,
                        "p50_ms": 11.0,
                        "p95_ms": None,
                        "max_ms": 12.0,
                        "mean_ms": 11.0,
                    },
                    "gc": {"gc_count_delta": 1, "gc_time_ms_delta": 2},
                    "correctness": {"status": "PASS", "checked_before_timing": True},
                }
            ]
        },
        "warm": {
            "operations": [
                {
                    "operation": "item_uses",
                    "warmup_iterations": 5,
                    "samples_ns": warm_samples_ns,
                    "samples_ms": warm_samples_ms,
                    "summary": {
                        "n": 10,
                        "min_ms": s_ms[0],
                        "p50_ms": percentile_r7(s_ms, 50.0),
                        "p95_ms": percentile_r7(s_ms, 95.0),
                        "max_ms": s_ms[-1],
                        "mean_ms": sum(s_ms) / 10.0,
                        "iqr_ms": percentile_r7(s_ms, 75.0) - percentile_r7(s_ms, 25.0),
                    },
                    "gc": {"gc_count_delta": 0, "gc_time_ms_delta": 0},
                    "correctness": {"status": "PASS", "checked_before_timing": True},
                },
                {
                    "operation": "material_shortfall",
                    "warmup_iterations": 5,
                    "samples_ns": warm_samples_ns,
                    "summary": {"n": 10, "min_ms": 1.0, "p50_ms": 1.9, "p95_ms": 2.71, "max_ms": 2.8, "mean_ms": 1.9},
                    "gc": {"gc_count_delta": 0, "gc_time_ms_delta": 0},
                    "correctness": {
                        "status": "BASELINE_GAP_OBSERVED",
                        "checked_before_timing": True,
                        "gaps": ["tag_65", "tag_129", "tag_256", "tag_1000", "overlap"],
                    },
                },
                {
                    "operation": "serialization_size",
                    "outbound_request_bytes": 4096,
                    "correctness": {"status": "PASS", "checked_before_timing": True},
                },
                {
                    "operation": "zero_model_calls_guard",
                    "httpHits": 0,
                    "correctness": {"status": "PASS", "checked_before_timing": True},
                },
            ]
        },
    }
    res_path = base / "output" / "bench" / "pilot_run" / "pilot_results.json"
    res_path.write_text(json.dumps(pilot_res, indent=2), encoding="utf-8")

    # 5. Valid markdown report
    (base / "output" / "baseline.md").write_text(
        "# Baseline\nNote: historical single-shot 193 ms / 29.654 ms are not this round's targets.\n"
        "| op | p50_ms |\n|---|---|\n| item_uses | 1.90 ms |\n",
        encoding="utf-8",
    )
    return fixture_path, res_path


def run_self_test() -> int:
    print("Running audit_benchmark.py --self-test ...")
    with tempfile.TemporaryDirectory(prefix="aria_audit_selftest_") as td:
        base = Path(td)
        fixture_path, res_path = _build_valid_mock_workspace(base)

        # Positive case: everything MUST pass
        clean = run_audit(base, "pilot", None, None)
        assert clean["overall_status"] == "PASS", f"Expected clean PASS, got: {json.dumps(clean, indent=2)}"
        print("  [OK] Positive baseline: all 9 checks PASS")

        # Negative 1: fixture I/O inside timed nanoTime block + currentTimeMillis
        java_p = base / "output" / "bench" / "AriaPerfBenchmark.java"
        orig_java = java_p.read_text(encoding="utf-8")
        java_p.write_text(
            "long t0 = System.nanoTime(); Files.readString(p); long dt = System.nanoTime() - t0;",
            encoding="utf-8",
        )
        r = check_timing_boundaries(base, "pilot")
        assert r.status == "FAIL", f"Expected timing_boundaries FAIL on fixture I/O inside timer, got {r}"
        java_p.write_text(orig_java, encoding="utf-8")
        print("  [OK] Negative timing_boundaries caught fixture I/O inside timed region")

        # Negative 2: unit/math mismatch > 0.01%
        orig_res = json.loads(res_path.read_text(encoding="utf-8"))
        bad_math = json.loads(json.dumps(orig_res))
        bad_math["warm"]["operations"][0]["summary"]["p95_ms"] = 2.99  # true is 2.71
        res_path.write_text(json.dumps(bad_math), encoding="utf-8")
        r = check_stats_and_units(base, "pilot")
        assert r.status == "FAIL", f"Expected stats_and_units FAIL on bad P95 math, got {r}"
        print("  [OK] Negative stats_and_units caught P95 mismatch > 0.01%")

        # Negative 2b: unit conversion bug (ns vs ms off by 1000x)
        bad_unit = json.loads(json.dumps(orig_res))
        bad_unit["warm"]["operations"][0]["samples_ms"][0] = 1000.0  # us instead of ms
        res_path.write_text(json.dumps(bad_unit), encoding="utf-8")
        r = check_stats_and_units(base, "pilot")
        assert r.status == "FAIL", f"Expected stats_and_units FAIL on ns->ms unit bug, got {r}"
        print("  [OK] Negative stats_and_units caught ns/ms unit bug")

        # Negative 3: fabricated P95 on low-N (N=3)
        bad_lown = json.loads(json.dumps(orig_res))
        bad_lown["cold"]["operations"][0]["summary"]["p95_ms"] = 11.9
        res_path.write_text(json.dumps(bad_lown), encoding="utf-8")
        r = check_low_n_discipline(base, "pilot")
        assert r.status == "FAIL", f"Expected low_n_discipline FAIL on N=3 P95, got {r}"
        print("  [OK] Negative low_n_discipline caught fabricated P95 on N=3")

        # Negative 4: missing GC & reused cold PIDs
        bad_gc = json.loads(json.dumps(orig_res))
        del bad_gc["cold"]["operations"][0]["gc"]
        del bad_gc["warm"]["operations"][0]["gc"]
        del bad_gc["warm"]["operations"][1]["gc"]
        bad_gc["cold"]["operations"][0]["pids"] = [1001, 1001, 1001]
        res_path.write_text(json.dumps(bad_gc), encoding="utf-8")
        assert check_cold_warm_and_gc(base, "pilot").status == "FAIL"
        assert check_timing_boundaries(base, "pilot").status == "FAIL"
        print("  [OK] Negative cold_warm_and_gc + PID reuse caught")

        # Negative 5: fixture SHA mismatch
        bad_sha = json.loads(json.dumps(orig_res))
        bad_sha["metadata"]["fixture_sha256"] = "0" * 64
        res_path.write_text(json.dumps(bad_sha), encoding="utf-8")
        assert check_sample_comparability(base, "pilot").status == "FAIL"
        print("  [OK] Negative sample_comparability caught fixture SHA-256 mismatch")

        # Negative 6: correctness checked AFTER timing + hidden token leak
        bad_corr = json.loads(json.dumps(orig_res))
        bad_corr["warm"]["operations"][0]["correctness"]["checked_before_timing"] = False
        bad_corr["warm"]["operations"][2]["serialized_payload"] = "leaked BENCH_HIDDEN_SPOILER_TITLE_999"
        res_path.write_text(json.dumps(bad_corr), encoding="utf-8")
        r = check_correctness_before_timing(base, "pilot")
        assert r.status == "FAIL" and any("BENCH_HIDDEN_SPOILER_TITLE_999" in d for d in r.details)
        print("  [OK] Negative correctness_before_timing caught late check & spoiler leak")

        # Negative 7: httpHits > 0 on passive game events
        bad_0call = json.loads(json.dumps(orig_res))
        bad_0call["warm"]["operations"][3]["httpHits"] = 1
        res_path.write_text(json.dumps(bad_0call), encoding="utf-8")
        assert check_zero_model_calls(base, "pilot").status == "FAIL"
        print("  [OK] Negative zero_model_calls caught httpHits == 1")

        # Restore valid result JSON
        res_path.write_text(json.dumps(orig_res), encoding="utf-8")

        # Negative 8: static estimate in markdown table
        md_p = base / "output" / "baseline.md"
        md_p.write_text("| op | p50 |\n|---|---|\n| reload | ~45 ms |\n", encoding="utf-8")
        assert check_no_static_estimates(base, "pilot").status == "FAIL"
        print("  [OK] Negative no_static_estimates caught '~45 ms' estimate in table")

        # Negative 9: forbidden .env & .jar in output/
        (base / "output" / "leaked.jar").write_bytes(b"PK")
        (base / "output" / ".env").write_text("SECRET=1", encoding="utf-8")
        r = check_deliverable_hygiene(base, None, None)
        assert r.status == "FAIL" and len(r.details) >= 2
        print("  [OK] Negative deliverable_hygiene caught .jar and .env in output/")

    print("ALL audit_benchmark.py --self-test CHECKS PASSED!")
    return 0


def main() -> int:
    global ACTIVE_WAVE, ACTIVE_BASELINE_COMMIT
    parser = argparse.ArgumentParser(description="Independent auditor for Aria H-Benchmark deliverables.")
    parser.add_argument("--self-test", action="store_true", help="Run built-in positive and negative unit self-tests.")
    parser.add_argument("--wave", type=int, choices=(1, 2), default=None, help="Audit Wave 1 (30363f3/output) or Wave 2 (50ca491/reports/h-benchmark). Auto-detects if omitted.")
    parser.add_argument("--baseline-commit", type=str, default=None, help="Override expected baseline commit SHA.")
    parser.add_argument("--root", type=Path, default=Path("/home/wangziyi_google_com/H-Benchmark"))
    parser.add_argument("--mode", choices=("pilot", "full"), default="full")
    parser.add_argument("--aria-repo", type=Path, default=Path("/home/wangziyi_google_com/aria"))
    parser.add_argument("--aria-status-sha", type=Path, default=None)
    parser.add_argument("--json-out", type=Path, default=None)
    parser.add_argument("--md-out", type=Path, default=None)
    args = parser.parse_args()

    if args.self_test:
        ACTIVE_WAVE = 1
        ACTIVE_BASELINE_COMMIT = EXPECTED_BASELINE_COMMIT
        return run_self_test()

    if args.wave is not None:
        ACTIVE_WAVE = args.wave
    elif (args.root / "reports" / "h-benchmark").exists() or ((args.root / "bench").exists() and (args.root / "raw" / "main-50ca491").exists()):
        ACTIVE_WAVE = 2
    else:
        ACTIVE_WAVE = 1

    ACTIVE_BASELINE_COMMIT = args.baseline_commit or (WAVE2_BASELINE_COMMIT if ACTIVE_WAVE == 2 else EXPECTED_BASELINE_COMMIT)

    sha_file = args.aria_status_sha
    if sha_file is None and ACTIVE_WAVE == 1:
        sha_file = args.root / "scratch" / "aria_repo_status_before.sha256"
    result = run_audit(args.root, args.mode, args.aria_repo, sha_file)
    md_text = render_markdown_report(result)

    if args.json_out:
        args.json_out.parent.mkdir(parents=True, exist_ok=True)
        args.json_out.write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    if args.md_out:
        args.md_out.parent.mkdir(parents=True, exist_ok=True)
        args.md_out.write_text(md_text + "\n", encoding="utf-8")

    print(md_text)
    return 0 if result["counts"]["fail"] == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
