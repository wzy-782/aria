#!/usr/bin/env python3
"""
Aria H-Benchmark Python 3 CLI orchestrator, statistical aggregator, comparator, and self-test.

Pure Python 3 standard library only (ZERO third-party packages; `--self-test` requires ZERO
Java, JAR, or Gradle dependencies).
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import gzip
import hashlib
import json
import math
import os
import platform
import shlex
import shutil
import statistics
import subprocess
import sys
import tempfile
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence, Tuple

LOW_SAMPLE_P95_THRESHOLD = 10
LOW_SAMPLE_P99_THRESHOLD = 20
PERCENTILE_METHOD = "linear_r7"
SCHEMA_SUMMARY_VERSION = "h-benchmark-summary-v1"
SCHEMA_RAW_VERSION = "h-benchmark-raw-merged-v1"
SCHEMA_COMPARE_VERSION = "h-benchmark-compare-v1"

DEFAULT_JVM_ARGS = ["-Xms512m", "-Xmx2g", "-XX:+UseG1GC"]

# Tier default iteration schedules:
# cold_runs=5 (<10 -> explicitly exercises low_sample_raw_only & p95=null across 5 distinct fresh JVMs).
# warm heavy/tag-stress iters >= 10 -> real warm P50/P95 while keeping large-tier runtime predictable.
TIER_PROFILES: Dict[str, Dict[str, int]] = {
    "pilot": {
        "cold_runs": 5,
        "warmup_heavy": 3,
        "iters_heavy": 15,
        "warmup_medium": 5,
        "iters_medium": 30,
        "warmup_fast": 50,
        "iters_fast": 100,
        "warmup_tag_stress": 5,
        "iters_tag_stress": 20,
    },
    "small": {
        "cold_runs": 5,
        "warmup_heavy": 3,
        "iters_heavy": 15,
        "warmup_medium": 5,
        "iters_medium": 30,
        "warmup_fast": 50,
        "iters_fast": 100,
        "warmup_tag_stress": 5,
        "iters_tag_stress": 20,
    },
    "medium": {
        "cold_runs": 5,
        "warmup_heavy": 2,
        "iters_heavy": 12,
        "warmup_medium": 5,
        "iters_medium": 25,
        "warmup_fast": 35,
        "iters_fast": 60,
        "warmup_tag_stress": 4,
        "iters_tag_stress": 15,
    },
    "large": {
        "cold_runs": 5,
        "warmup_heavy": 2,
        "iters_heavy": 10,
        "warmup_medium": 3,
        "iters_medium": 15,
        "warmup_fast": 25,
        "iters_fast": 40,
        "warmup_tag_stress": 3,
        "iters_tag_stress": 12,
    },
}


# ---------------------------------------------------------------------------
# Statistical & Unit Conversion Primitives
# ---------------------------------------------------------------------------

def ns_to_us(ns: float) -> float:
    return ns / 1_000.0


def ns_to_ms(ns: float) -> float:
    return ns / 1_000_000.0


def percentile_linear_r7(sorted_values: Sequence[float], q: float) -> float:
    """
    Linear interpolation percentile (Hyndman & Fan Type 7; matches NumPy default).
    Caller must supply non-empty sorted_values and 0.0 <= q <= 1.0.
    """
    if not sorted_values:
        raise ValueError("Cannot compute percentile of empty sequence")
    if not (0.0 <= q <= 1.0):
        raise ValueError(f"Quantile q must be in [0, 1], got {q}")
    n = len(sorted_values)
    if n == 1:
        return float(sorted_values[0])
    pos = (n - 1) * q
    lo = math.floor(pos)
    hi = math.ceil(pos)
    if lo == hi:
        return float(sorted_values[lo])
    frac = pos - lo
    return float(sorted_values[lo]) + frac * (float(sorted_values[hi]) - float(sorted_values[lo]))


def compute_latency_stats(
    samples_ns: Sequence[int],
    gc_count_deltas: Optional[Sequence[int]] = None,
    gc_time_ms_deltas: Optional[Sequence[int]] = None,
) -> Dict[str, Any]:
    if not samples_ns:
        raise ValueError("samples_ns must not be empty")
    ints = [int(v) for v in samples_ns]
    if any(v < 0 for v in ints):
        raise ValueError("samples_ns contains negative duration")

    n = len(ints)
    s = sorted(ints)
    low_sample_raw_only = n < LOW_SAMPLE_P95_THRESHOLD

    min_ns = float(s[0])
    max_ns = float(s[-1])
    mean_ns = sum(ints) / float(n)
    p25_ns = percentile_linear_r7(s, 0.25)
    p50_ns = percentile_linear_r7(s, 0.50)
    p75_ns = percentile_linear_r7(s, 0.75)
    iqr_ns = p75_ns - p25_ns
    stddev_ns = statistics.stdev(ints) if n >= 2 else 0.0
    p95_ns: Optional[float] = None if low_sample_raw_only else percentile_linear_r7(s, 0.95)
    p99_ns: Optional[float] = None if n < LOW_SAMPLE_P99_THRESHOLD else percentile_linear_r7(s, 0.99)

    gc_counts = [int(x) for x in gc_count_deltas] if gc_count_deltas is not None else [0] * n
    gc_times = [int(x) for x in gc_time_ms_deltas] if gc_time_ms_deltas is not None else [0] * n
    if len(gc_counts) != n or len(gc_times) != n:
        raise ValueError("GC delta arrays must match length of samples_ns")

    gc_affected_indices = [idx for idx, c in enumerate(gc_counts) if c > 0]

    return {
        "sample_count": n,
        "low_sample_raw_only": low_sample_raw_only,
        "low_sample_p95_threshold": LOW_SAMPLE_P95_THRESHOLD,
        "percentile_method": PERCENTILE_METHOD,
        "raw_samples_ns": ints,
        "raw_samples_us": [round(ns_to_us(v), 3) for v in ints],
        "raw_samples_ms": [round(ns_to_ms(v), 6) for v in ints],
        "min_ns": min_ns,
        "median_ns": p50_ns,
        "p50_ns": p50_ns,
        "p95_ns": p95_ns,
        "p99_ns": p99_ns,
        "max_ns": max_ns,
        "mean_ns": mean_ns,
        "stddev_ns": stddev_ns,
        "p25_ns": p25_ns,
        "p75_ns": p75_ns,
        "iqr_ns": iqr_ns,
        "min_us": ns_to_us(min_ns),
        "median_us": ns_to_us(p50_ns),
        "p50_us": ns_to_us(p50_ns),
        "p95_us": None if p95_ns is None else ns_to_us(p95_ns),
        "p99_us": None if p99_ns is None else ns_to_us(p99_ns),
        "max_us": ns_to_us(max_ns),
        "mean_us": ns_to_us(mean_ns),
        "stddev_us": ns_to_us(stddev_ns),
        "iqr_us": ns_to_us(iqr_ns),
        "min_ms": ns_to_ms(min_ns),
        "median_ms": ns_to_ms(p50_ns),
        "p50_ms": ns_to_ms(p50_ns),
        "p95_ms": None if p95_ns is None else ns_to_ms(p95_ns),
        "p99_ms": None if p99_ns is None else ns_to_ms(p99_ns),
        "max_ms": ns_to_ms(max_ns),
        "mean_ms": ns_to_ms(mean_ns),
        "stddev_ms": ns_to_ms(stddev_ns),
        "iqr_ms": ns_to_ms(iqr_ns),
        "gc_sample_count_deltas": gc_counts,
        "gc_sample_time_ms_deltas": gc_times,
        "gc_total_count": sum(gc_counts),
        "gc_total_time_ms": sum(gc_times),
        "gc_affected_sample_count": len(gc_affected_indices),
        "gc_affected_sample_indices": gc_affected_indices,
    }


# ---------------------------------------------------------------------------
# Correctness-Before-Timing & Fixture Schema Validators
# ---------------------------------------------------------------------------

def validate_op_record(op_name: str, rec: Dict[str, Any]) -> None:
    if not isinstance(rec, dict):
        raise RuntimeError(f"Operation '{op_name}' record is not an object")
    if rec.get("verified_before_recording") is not True:
        raise RuntimeError(
            f"Correctness-before-timing violation on '{op_name}': "
            f"verified_before_recording={rec.get('verified_before_recording')!r}"
        )
    status = rec.get("correctness_status")
    if status not in ("PASS", "BASELINE_GAP_OBSERVED"):
        raise RuntimeError(
            f"Correctness failure on '{op_name}': status={status!r}, "
            f"summary={rec.get('correctness_summary')!r}"
        )
    if rec.get("timer_clock") != "System.nanoTime":
        raise RuntimeError(
            f"Invalid timer_clock on '{op_name}': {rec.get('timer_clock')!r} (expected 'System.nanoTime')"
        )
    samples = rec.get("samples_ns")
    if not isinstance(samples, list) or not samples:
        raise RuntimeError(f"Operation '{op_name}' has empty or missing samples_ns")
    expected_iters = rec.get("measured_iterations")
    if expected_iters != len(samples):
        raise RuntimeError(
            f"Operation '{op_name}' measured_iterations={expected_iters} != len(samples_ns)={len(samples)}"
        )


def validate_fixture_schema(data: Dict[str, Any]) -> List[str]:
    """Validate an in-memory h-benchmark-fixture-v1 object. Returns list of error strings (empty = valid)."""
    errors: List[str] = []
    if not isinstance(data, dict):
        return ["Fixture root must be a JSON object"]

    if data.get("schemaVersion") != "h-benchmark-fixture-v1":
        errors.append(f"schemaVersion must be 'h-benchmark-fixture-v1', got {data.get('schemaVersion')!r}")

    for req_key in ("metadata", "baselineCapture", "reloadPatch", "inventoryFixture", "expectedAnswers"):
        if not isinstance(data.get(req_key), dict):
            errors.append(f"Missing or non-object top-level key: {req_key}")
    if errors:
        return errors

    meta = data["metadata"]
    if meta.get("synthetic") is not True:
        errors.append("metadata.synthetic must be true")
    if meta.get("tier") not in ("pilot", "small", "medium", "large"):
        errors.append(f"metadata.tier invalid: {meta.get('tier')!r}")
    if not isinstance(meta.get("seed"), int):
        errors.append("metadata.seed must be an integer")

    bc = data["baselineCapture"]
    if not isinstance(bc.get("registeredItems"), list) or not bc["registeredItems"]:
        errors.append("baselineCapture.registeredItems must be a non-empty list")
    if not isinstance(bc.get("loadedRecipes"), list) or not bc["loadedRecipes"]:
        errors.append("baselineCapture.loadedRecipes must be a non-empty list")
    tags = bc.get("tagToItemIds")
    if not isinstance(tags, dict):
        errors.append("baselineCapture.tagToItemIds must be an object")
    else:
        for expected_tag, expected_len in (
            ("bench:tag_65", 65),
            ("bench:tag_129", 129),
            ("bench:tag_256", 256),
            ("bench:tag_1000", 1000),
        ):
            members = tags.get(expected_tag)
            if not isinstance(members, list) or len(members) != expected_len:
                actual_len = len(members) if isinstance(members, list) else None
                errors.append(f"tag {expected_tag} expected {expected_len} members, got {actual_len}")

    rp = data["reloadPatch"]
    if not isinstance(rp.get("upsertRecipes"), list) or not rp["upsertRecipes"]:
        errors.append("reloadPatch.upsertRecipes must be a non-empty list")
    if not isinstance(rp.get("removeRecipeIds"), list) or not rp["removeRecipeIds"]:
        errors.append("reloadPatch.removeRecipeIds must be a non-empty list")

    inv = data["inventoryFixture"]
    for sub in ("session", "secondarySession", "mainHandItem"):
        if not isinstance(inv.get(sub), dict):
            errors.append(f"inventoryFixture.{sub} must be an object")
    for sub in ("carriedStacks", "containerObservations", "progressionEntries"):
        if not isinstance(inv.get(sub), list):
            errors.append(f"inventoryFixture.{sub} must be a list")

    exp = data["expectedAnswers"]
    for sub in ("indexBuildGen1", "reloadGen2", "sentinelInventoryCounts", "sentinelShortfalls"):
        if not isinstance(exp.get(sub), dict):
            errors.append(f"expectedAnswers.{sub} must be an object")
    leaks = exp.get("forbiddenLeakTokens")
    if not isinstance(leaks, list) or not leaks:
        errors.append("expectedAnswers.forbiddenLeakTokens must be a non-empty list")

    return errors


def load_json_or_gz(path: Path) -> Dict[str, Any]:
    if str(path).endswith(".gz"):
        with gzip.open(path, "rt", encoding="utf-8") as fh:
            return json.load(fh)
    with path.open("r", encoding="utf-8") as fh:
        return json.load(fh)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        while True:
            chunk = fh.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


# ---------------------------------------------------------------------------
# Host Environment Capture
# ---------------------------------------------------------------------------

def collect_host_environment() -> Dict[str, Any]:
    cpu_model = platform.processor() or ""
    if os.path.isfile("/proc/cpuinfo"):
        try:
            with open("/proc/cpuinfo", "r", encoding="utf-8", errors="ignore") as fh:
                for line in fh:
                    if line.lower().startswith("model name"):
                        cpu_model = line.split(":", 1)[1].strip()
                        break
        except OSError:
            pass

    mem_total_bytes: Optional[int] = None
    if os.path.isfile("/proc/meminfo"):
        try:
            with open("/proc/meminfo", "r", encoding="utf-8", errors="ignore") as fh:
                for line in fh:
                    if line.startswith("MemTotal:"):
                        parts = line.split()
                        if len(parts) >= 2 and parts[1].isdigit():
                            mem_total_bytes = int(parts[1]) * 1024
                        break
        except OSError:
            pass

    return {
        "os_system": platform.system(),
        "os_release": platform.release(),
        "os_version": platform.version(),
        "architecture": platform.machine(),
        "cpu_model": cpu_model or "unknown",
        "cpu_logical_cores": os.cpu_count() or 0,
        "ram_total_bytes": mem_total_bytes,
        "ram_total_mib": round(mem_total_bytes / (1024 * 1024), 1) if mem_total_bytes else None,
        "python_version": platform.python_version(),
    }


def detect_git_commit(repo_dir: Optional[Path]) -> str:
    if not repo_dir or not repo_dir.exists():
        return "unknown"
    try:
        out = subprocess.check_output(
            ["git", "-C", str(repo_dir), "rev-parse", "HEAD"],
            stderr=subprocess.DEVNULL,
            text=True,
        ).strip()
        return out or "unknown"
    except Exception:
        return "unknown"


# ---------------------------------------------------------------------------
# Aggregation of Cold (N Fresh JVMs) + Warm (1 JVM) Raw Outputs
# ---------------------------------------------------------------------------

def aggregate_runs(
    cold_runs: Sequence[Dict[str, Any]],
    warm_run: Optional[Dict[str, Any]],
    host_env: Dict[str, Any],
    jvm_args: Sequence[str],
) -> Tuple[Dict[str, Any], Dict[str, Any], List[Dict[str, Any]]]:
    """
    Validate and merge cold_runs (fresh JVMs) and warm_run into:
      1) summary_json (schema h-benchmark-summary-v1)
      2) merged_raw_json (schema h-benchmark-raw-merged-v1)
      3) csv_rows (flat sample rows for raw_samples.csv)
    """
    if not cold_runs and warm_run is None:
        raise RuntimeError("At least one of cold_runs or warm_run is required")

    ref = warm_run if warm_run is not None else cold_runs[0]
    tier = ref.get("tier", "unknown")
    commit_sha = ref.get("commit_sha", "unknown")
    fixture_sha256 = ref.get("fixture_sha256", "")
    jar_sha256 = ref.get("jar_sha256", "")

    # Verify comparability & distinct OS JVM PIDs across all cold runs and warm run
    cold_jvm_pids: List[int] = []
    for idx, cr in enumerate(cold_runs):
        if cr.get("fixture_sha256") != fixture_sha256:
            raise RuntimeError(f"Cold run {idx + 1} fixture_sha256 mismatch")
        if cr.get("commit_sha") != commit_sha:
            raise RuntimeError(f"Cold run {idx + 1} commit_sha mismatch")
        if cr.get("mode") != "cold":
            raise RuntimeError(f"Cold run {idx + 1} mode is {cr.get('mode')!r}, expected 'cold'")
        cr_pid = cr.get("jvm_environment", {}).get("jvm_pid")
        if not isinstance(cr_pid, int) or cr_pid <= 0:
            raise RuntimeError(f"Cold run {idx + 1} missing positive jvm_environment.jvm_pid: {cr_pid!r}")
        cold_jvm_pids.append(cr_pid)
        cr_guard = cr.get("zero_model_calls_guard", {})
        if cr_guard and (cr_guard.get("passed") is not True or cr_guard.get("http_hits") != 0):
            raise RuntimeError(f"Cold run {idx + 1} zero_model_calls_guard failed: {cr_guard}")

    if len(set(cold_jvm_pids)) != len(cold_jvm_pids):
        raise RuntimeError(f"Cold runs must execute in distinct OS JVM processes, got PIDs: {cold_jvm_pids}")

    warm_jvm_pid: Optional[int] = None
    if warm_run is not None:
        if warm_run.get("mode") != "warm":
            raise RuntimeError(f"Warm run mode is {warm_run.get('mode')!r}, expected 'warm'")
        wp = warm_run.get("jvm_environment", {}).get("jvm_pid")
        if not isinstance(wp, int) or wp <= 0:
            raise RuntimeError(f"Warm run missing positive jvm_environment.jvm_pid: {wp!r}")
        warm_jvm_pid = wp
        if warm_jvm_pid in cold_jvm_pids:
            raise RuntimeError(f"Warm JVM PID {warm_jvm_pid} collided with cold_jvm_pids {cold_jvm_pids}")

    cold_summary: Dict[str, Any] = {}
    warm_summary: Dict[str, Any] = {}
    csv_rows: List[Dict[str, Any]] = []

    # Aggregate cold ops across N fresh JVMs
    if cold_runs:
        op_names = list(cold_runs[0].get("operations", {}).keys())
        for op_name in op_names:
            samples_ns: List[int] = []
            gc_counts: List[int] = []
            gc_times: List[int] = []
            heap_before: List[int] = []
            heap_after: List[int] = []
            statuses: List[str] = []
            last_rec: Dict[str, Any] = {}

            for run_idx, cr in enumerate(cold_runs):
                rec = cr["operations"].get(op_name)
                if rec is None:
                    raise RuntimeError(f"Cold run {run_idx + 1} missing op '{op_name}'")
                validate_op_record(f"cold.{op_name}", rec)
                if rec.get("warmup_iterations") != 0:
                    raise RuntimeError(f"Cold run op '{op_name}' must have warmup_iterations=0")
                if len(rec["samples_ns"]) != 1:
                    raise RuntimeError(f"Cold run op '{op_name}' must record exactly 1 sample per JVM")
                val_ns = int(rec["samples_ns"][0])
                gc_c = int(rec.get("sample_gc_count_deltas", [0])[0])
                gc_t = int(rec.get("sample_gc_time_ms_deltas", [0])[0])
                samples_ns.append(val_ns)
                gc_counts.append(gc_c)
                gc_times.append(gc_t)
                heap_before.append(int(rec.get("heap_before_bytes", 0)))
                heap_after.append(int(rec.get("heap_after_bytes", 0)))
                statuses.append(str(rec["correctness_status"]))
                last_rec = rec

                csv_rows.append({
                    "tier": tier,
                    "commit_sha": commit_sha,
                    "fixture_sha256": fixture_sha256,
                    "phase": "cold",
                    "op_name": op_name,
                    "sample_index": run_idx,
                    "duration_ns": val_ns,
                    "duration_us": round(ns_to_us(val_ns), 3),
                    "duration_ms": round(ns_to_ms(val_ns), 6),
                    "gc_count_delta": gc_c,
                    "gc_time_ms_delta": gc_t,
                    "correctness_status": rec["correctness_status"],
                })

            stats = compute_latency_stats(samples_ns, gc_counts, gc_times)
            unique_statuses = sorted(set(statuses))
            cold_summary[op_name] = {
                "phase": "cold",
                "fresh_jvm_per_sample": True,
                "warmup_iterations": 0,
                "timer_clock": "System.nanoTime",
                "verified_before_recording": True,
                "correctness_status": unique_statuses[0] if len(unique_statuses) == 1 else ",".join(unique_statuses),
                "correctness_summary": last_rec.get("correctness_summary", ""),
                "correctness_details": last_rec.get("correctness_details"),
                "heap_before_bytes_per_jvm": heap_before,
                "heap_after_bytes_per_jvm": heap_after,
                **stats,
            }

    # Aggregate warm ops from warm_run
    if warm_run is not None:
        for op_name, rec in warm_run.get("operations", {}).items():
            validate_op_record(f"warm.{op_name}", rec)
            if int(rec.get("warmup_iterations", 0)) <= 0:
                raise RuntimeError(
                    f"Warm phase op '{op_name}' must have warmup_iterations > 0, got {rec.get('warmup_iterations')!r}"
                )
            samples_ns = [int(x) for x in rec["samples_ns"]]
            gc_counts = [int(x) for x in rec.get("sample_gc_count_deltas", [0] * len(samples_ns))]
            gc_times = [int(x) for x in rec.get("sample_gc_time_ms_deltas", [0] * len(samples_ns))]
            stats = compute_latency_stats(samples_ns, gc_counts, gc_times)

            for idx, val_ns in enumerate(samples_ns):
                csv_rows.append({
                    "tier": tier,
                    "commit_sha": commit_sha,
                    "fixture_sha256": fixture_sha256,
                    "phase": "warm",
                    "op_name": op_name,
                    "sample_index": idx,
                    "duration_ns": val_ns,
                    "duration_us": round(ns_to_us(val_ns), 3),
                    "duration_ms": round(ns_to_ms(val_ns), 6),
                    "gc_count_delta": gc_counts[idx],
                    "gc_time_ms_delta": gc_times[idx],
                    "correctness_status": rec["correctness_status"],
                })

            warm_summary[op_name] = {
                "phase": "warm",
                "fresh_jvm_per_sample": False,
                "warmup_iterations": int(rec.get("warmup_iterations", 0)),
                "timer_clock": "System.nanoTime",
                "verified_before_recording": True,
                "correctness_status": rec["correctness_status"],
                "correctness_summary": rec.get("correctness_summary", ""),
                "correctness_details": rec.get("correctness_details"),
                "heap_before_bytes": int(rec.get("heap_before_bytes", 0)),
                "heap_after_bytes": int(rec.get("heap_after_bytes", 0)),
                "heap_total_after_bytes": int(rec.get("heap_total_after_bytes", 0)),
                "heap_max_bytes": int(rec.get("heap_max_bytes", 0)),
                **stats,
            }

    # Verify 0-model-calls guard passed in every run
    guard = ref.get("zero_model_calls_guard", {})
    if guard and (guard.get("passed") is not True or guard.get("http_hits") != 0):
        raise RuntimeError(f"Zero-model-calls guard failed: {guard}")

    # Verify payload sizes under cap with zero leaks
    payload_sizes = ref.get("payload_sizes", {})
    if payload_sizes and (
        payload_sizes.get("all_under_cap") is not True
        or payload_sizes.get("zero_hidden_leaks_verified") is not True
    ):
        raise RuntimeError(f"Payload size / leak invariant failed: {payload_sizes}")

    # Aggregate GC-settled retained heap of LocalModpackKnowledgeService (cold fresh-JVM trials + warm trials)
    retained_heap_summary: Dict[str, Any] = {}
    cold_rh_bytes: List[int] = []
    cold_rh_trials: List[Dict[str, Any]] = []
    rh_method = ""
    rh_meta: Dict[str, Any] = {}
    for run_idx, cr in enumerate(cold_runs):
        rh = cr.get("retained_heap")
        if isinstance(rh, dict) and rh.get("trials"):
            rh_method = rh.get("method", rh_method)
            rh_meta = {
                "target_component": rh.get("target_component", "LocalModpackKnowledgeService(gen1Capture)"),
                "indexed_items": rh.get("indexed_items"),
                "indexed_recipes": rh.get("indexed_recipes"),
                "indexed_tags": rh.get("indexed_tags"),
            }
            for tr in rh["trials"]:
                b = int(tr.get("retained_heap_bytes", 0))
                cold_rh_bytes.append(b)
                cold_rh_trials.append({"cold_jvm_index": run_idx + 1, **tr})

    warm_rh = warm_run.get("retained_heap") if (warm_run and isinstance(warm_run.get("retained_heap"), dict)) else None
    if warm_rh and warm_rh.get("trials"):
        rh_method = warm_rh.get("method", rh_method)
        if not rh_meta:
            rh_meta = {
                "target_component": warm_rh.get("target_component", "LocalModpackKnowledgeService(gen1Capture)"),
                "indexed_items": warm_rh.get("indexed_items"),
                "indexed_recipes": warm_rh.get("indexed_recipes"),
                "indexed_tags": warm_rh.get("indexed_tags"),
            }

    if cold_rh_bytes or (warm_rh and warm_rh.get("trials")):
        retained_heap_summary = {
            "method": rh_method or "gc_settled_jvm_heap_delta",
            **rh_meta,
        }
        if cold_rh_bytes:
            s_cold = sorted(cold_rh_bytes)
            med_b = int(round(percentile_linear_r7(s_cold, 0.50)))
            retained_heap_summary["cold_fresh_jvm"] = {
                "sample_count": len(cold_rh_bytes),
                "raw_bytes": cold_rh_bytes,
                "raw_mib": [round(b / (1024.0 * 1024.0), 3) for b in cold_rh_bytes],
                "min_bytes": s_cold[0],
                "median_bytes": med_b,
                "max_bytes": s_cold[-1],
                "min_mib": round(s_cold[0] / (1024.0 * 1024.0), 3),
                "median_mib": round(med_b / (1024.0 * 1024.0), 3),
                "max_mib": round(s_cold[-1] / (1024.0 * 1024.0), 3),
                "trials": cold_rh_trials,
            }
        if warm_rh and warm_rh.get("trials"):
            warm_bytes = [int(tr.get("retained_heap_bytes", 0)) for tr in warm_rh["trials"]]
            s_warm = sorted(warm_bytes)
            med_wb = int(round(percentile_linear_r7(s_warm, 0.50)))
            retained_heap_summary["warm_jvm"] = {
                "sample_count": len(warm_bytes),
                "raw_bytes": warm_bytes,
                "raw_mib": [round(b / (1024.0 * 1024.0), 3) for b in warm_bytes],
                "min_bytes": s_warm[0],
                "median_bytes": med_wb,
                "max_bytes": s_warm[-1],
                "min_mib": round(s_warm[0] / (1024.0 * 1024.0), 3),
                "median_mib": round(med_wb / (1024.0 * 1024.0), 3),
                "max_mib": round(s_warm[-1] / (1024.0 * 1024.0), 3),
                "trials": warm_rh["trials"],
            }

    environment = {
        "host": host_env,
        "jvm": ref.get("jvm_environment", {}),
        "configured_jvm_args": list(jvm_args),
    }

    summary = {
        "schema_version": SCHEMA_SUMMARY_VERSION,
        "generated_at_utc": dt.datetime.now(dt.timezone.utc).isoformat(),
        "tier": tier,
        "commit_sha": commit_sha,
        "jar_path": ref.get("jar_path", ""),
        "jar_sha256": jar_sha256,
        "fixture_path": ref.get("fixture_path", ""),
        "fixture_sha256": fixture_sha256,
        "fixture_schema_version": ref.get("fixture_schema_version", ""),
        "fixture_synthetic": ref.get("fixture_synthetic", True),
        "fixture_disclaimer": ref.get("fixture_disclaimer", ""),
        "fixture_seed": ref.get("fixture_seed"),
        "fixture_scale_summary": ref.get("fixture_scale_summary", {}),
        "untimed_fixture_load_ms": {
            "cold_runs_ms": [round(float(cr.get("untimed_fixture_load_ms", 0.0)), 3) for cr in cold_runs],
            "warm_run_ms": round(float(warm_run.get("untimed_fixture_load_ms", 0.0)), 3) if warm_run else None,
        },
        "cold_jvm_process_count": len(cold_runs),
        "cold_jvm_pids": cold_jvm_pids,
        "cold_jvm_pids_distinct": len(set(cold_jvm_pids)) == len(cold_jvm_pids),
        "warm_jvm_pid": warm_jvm_pid,
        "cold_execution_order": cold_runs[0].get("iteration_plan", {}).get("cold_execution_order", "") if cold_runs else "",
        "cold_execution_note": cold_runs[0].get("iteration_plan", {}).get("cold_execution_note", "") if cold_runs else "",
        "warm_iteration_plan": warm_run.get("iteration_plan", {}) if warm_run else {},
        "environment": environment,
        "zero_model_calls_guard": guard,
        "payload_sizes": payload_sizes,
        "retained_heap": retained_heap_summary,
        "boundary_gap_summary": ref.get("boundary_gap_summary", {}),
        "cold": cold_summary,
        "warm": warm_summary,
    }

    merged_raw = {
        "schema_version": SCHEMA_RAW_VERSION,
        "generated_at_utc": summary["generated_at_utc"],
        "tier": tier,
        "commit_sha": commit_sha,
        "jar_sha256": jar_sha256,
        "fixture_sha256": fixture_sha256,
        "environment": environment,
        "cold_runs_raw": list(cold_runs),
        "warm_run_raw": warm_run,
    }

    return summary, merged_raw, csv_rows


def render_summary_markdown(summary: Dict[str, Any]) -> str:
    lines: List[str] = []
    lines.append(f"# Aria H-Benchmark Summary — Tier `{summary['tier']}`")
    lines.append("")
    lines.append(f"- **Commit SHA**: `{summary['commit_sha']}`")
    lines.append(f"- **JAR SHA-256**: `{summary.get('jar_sha256', '')}`")
    lines.append(f"- **Fixture SHA-256**: `{summary['fixture_sha256']}` (synthetic={summary.get('fixture_synthetic')})")
    lines.append(f"- **Disclaimer**: {summary.get('fixture_disclaimer', '')}")
    env = summary.get("environment", {})
    host = env.get("host", {})
    jvm = env.get("jvm", {})
    lines.append(
        f"- **Host**: {host.get('os_system')} {host.get('os_release')} ({host.get('architecture')}), "
        f"CPU={host.get('cpu_model')} ({host.get('cpu_logical_cores')} threads), RAM={host.get('ram_total_mib')} MiB"
    )
    lines.append(
        f"- **JDK**: {jvm.get('java_vendor')} {jvm.get('java_runtime_version')} | "
        f"JVM args: `{' '.join(env.get('configured_jvm_args', []))}`"
    )
    lines.append(
        f"- **JVM Process Isolation**: `{summary.get('cold_jvm_process_count', 0)}` distinct cold JVM PIDs "
        f"`{summary.get('cold_jvm_pids', [])}` (distinct=`{summary.get('cold_jvm_pids_distinct')}`), "
        f"warm JVM PID=`{summary.get('warm_jvm_pid')}`"
    )
    if summary.get("cold_execution_order"):
        lines.append(f"- **Cold JVM Subsystem Order**: `{summary['cold_execution_order']}`")
    if summary.get("cold_execution_note"):
        lines.append(f"- **Cold Mode Note**: {summary['cold_execution_note']}")
    guard = summary.get("zero_model_calls_guard", {})
    lines.append(
        f"- **Zero-Model-Calls Guard**: passed=`{guard.get('passed')}`, http_hits=`{guard.get('http_hits')}` "
        f"(functional guard verified in every cold & warm JVM; excluded from steady-state latency tables)"
    )
    ps = summary.get("payload_sizes", {})
    lines.append(
        f"- **Payload Size Guard**: max GSON bundle=`{ps.get('gson_bundle_max_utf8_bytes')}` B "
        f"({ps.get('gson_bundle_max_archetype')}), max OpenAI HTTP body=`{ps.get('openai_http_request_max_utf8_bytes')}` B "
        f"({ps.get('openai_http_request_max_archetype')}) <= `{ps.get('openai_max_request_bytes_cap')}` B, "
        f"zero_hidden_leaks=`{ps.get('zero_hidden_leaks_verified')}`"
    )
    lines.append("")

    for phase_label, key in (("Cold Start (Fresh JVM per sample, 0 warmup)", "cold"), ("Warmed Steady-State", "warm")):
        ops = summary.get(key, {})
        if not ops:
            continue
        lines.append(f"## {phase_label}")
        lines.append("")
        lines.append("| Operation | N | Warmup | Min (ms) | Median/P50 (ms) | P95 (ms) | Max (ms) | Mean (ms) | GC Hits (ms) | Status |")
        lines.append("|---|---:|---:|---:|---:|---:|---:|---:|---:|---|")
        for op_name, st in ops.items():
            p95_str = (
                f"N/A (raw only, N={st['sample_count']})"
                if st["low_sample_raw_only"] or st["p95_ms"] is None
                else f"{st['p95_ms']:.3f}"
            )
            gc_str = f"{st['gc_total_count']} ({st['gc_total_time_ms']} ms)"
            lines.append(
                f"| `{op_name}` | {st['sample_count']} | {st['warmup_iterations']} | "
                f"{st['min_ms']:.3f} | {st['median_ms']:.3f} | {p95_str} | {st['max_ms']:.3f} | "
                f"{st['mean_ms']:.3f} | {gc_str} | `{st['correctness_status']}` |"
            )
        lines.append("")

        # Explicitly list raw sample arrays for low-N ops
        low_n_ops = [(k, v) for k, v in ops.items() if v.get("low_sample_raw_only")]
        if low_n_ops:
            lines.append(f"### Raw Samples for Low-N Operations (`N < {LOW_SAMPLE_P95_THRESHOLD}`, no fabricated P95)")
            lines.append("")
            for op_name, st in low_n_ops:
                raw_ms_str = ", ".join(f"{x:.3f}" for x in st["raw_samples_ms"])
                lines.append(f"- `{op_name}` (N={st['sample_count']}): `[{raw_ms_str}]` ms")
            lines.append("")

    rh = summary.get("retained_heap", {})
    if rh:
        lines.append("## Knowledge Index Retained Heap (GC-Settled JVM Heap Delta)")
        lines.append("")
        lines.append(f"- **Method**: `{rh.get('method')}`")
        lines.append(
            f"- **Target**: `{rh.get('target_component')}` "
            f"(items={rh.get('indexed_items')}, recipes={rh.get('indexed_recipes')}, tags={rh.get('indexed_tags')})"
        )
        if isinstance(rh.get("cold_fresh_jvm"), dict):
            c = rh["cold_fresh_jvm"]
            lines.append(
                f"- **Cold Fresh JVMs (N={c['sample_count']})**: median=`{c['median_mib']:.3f} MiB` "
                f"(`{c['median_bytes']}` B), range=`[{c['min_mib']:.3f}, {c['max_mib']:.3f}] MiB`, "
                f"raw=`{c['raw_mib']}` MiB"
            )
        if isinstance(rh.get("warm_jvm"), dict):
            w = rh["warm_jvm"]
            lines.append(
                f"- **Warm JVM Trials (N={w['sample_count']})**: median=`{w['median_mib']:.3f} MiB` "
                f"(`{w['median_bytes']}` B), range=`[{w['min_mib']:.3f}, {w['max_mib']:.3f}] MiB`, "
                f"raw=`{w['raw_mib']}` MiB"
            )
        lines.append("")

    gaps = summary.get("boundary_gap_summary", {})
    if gaps:
        lines.append("## Boundary & Functional Gap Observations")
        lines.append("")
        for k, v in gaps.items():
            lines.append(f"- `{k}`: status=`{v.get('status')}` — `{json.dumps(v, ensure_ascii=False)}`")
        lines.append("")

    return "\n".join(lines)


# ---------------------------------------------------------------------------
# Commit Comparison Mode (--compare dirA dirB)
# ---------------------------------------------------------------------------

def compare_summaries(
    summary_a: Dict[str, Any],
    summary_b: Dict[str, Any],
    label_a: str = "baseline",
    label_b: str = "candidate",
) -> Dict[str, Any]:
    warnings: List[str] = []
    if summary_a.get("tier") != summary_b.get("tier"):
        warnings.append(f"Tier mismatch: {summary_a.get('tier')} vs {summary_b.get('tier')}")
    if summary_a.get("fixture_sha256") != summary_b.get("fixture_sha256"):
        warnings.append(
            f"Fixture SHA-256 mismatch: {summary_a.get('fixture_sha256')} vs {summary_b.get('fixture_sha256')}"
        )
    env_a = summary_a.get("environment", {})
    env_b = summary_b.get("environment", {})
    if env_a.get("configured_jvm_args") != env_b.get("configured_jvm_args"):
        warnings.append(
            f"JVM args mismatch: {env_a.get('configured_jvm_args')} vs {env_b.get('configured_jvm_args')}"
        )
    if env_a.get("jvm", {}).get("java_runtime_version") != env_b.get("jvm", {}).get("java_runtime_version"):
        warnings.append("JDK runtime version mismatch")
    if env_a.get("host", {}).get("cpu_model") != env_b.get("host", {}).get("cpu_model"):
        warnings.append("Host CPU model mismatch")

    phases_out: Dict[str, Any] = {}
    correctness_transitions: List[Dict[str, Any]] = []

    for phase in ("cold", "warm"):
        ops_a = summary_a.get(phase, {})
        ops_b = summary_b.get(phase, {})
        common_ops = [op for op in ops_a.keys() if op in ops_b]
        phase_cmp: Dict[str, Any] = {}

        for op in common_ops:
            a = ops_a[op]
            b = ops_b[op]
            med_a = float(a["median_ms"])
            med_b = float(b["median_ms"])
            delta_med_ms = med_b - med_a
            pct_med = ((med_b - med_a) / med_a * 100.0) if med_a > 0 else None
            speedup_med = (med_a / med_b) if med_b > 0 else None

            p95_a = a.get("p95_ms")
            p95_b = b.get("p95_ms")
            if p95_a is not None and p95_b is not None:
                delta_p95_ms: Optional[float] = float(p95_b) - float(p95_a)
                pct_p95: Optional[float] = ((float(p95_b) - float(p95_a)) / float(p95_a) * 100.0) if p95_a > 0 else None
            else:
                delta_p95_ms = None
                pct_p95 = None

            status_a = a.get("correctness_status")
            status_b = b.get("correctness_status")
            if status_a != status_b:
                correctness_transitions.append({
                    "phase": phase,
                    "op_name": op,
                    "from": status_a,
                    "to": status_b,
                })

            phase_cmp[op] = {
                "sample_count_a": a["sample_count"],
                "sample_count_b": b["sample_count"],
                "median_a_ms": med_a,
                "median_b_ms": med_b,
                "median_delta_ms": delta_med_ms,
                "median_pct_change": pct_med,
                "median_speedup_x": speedup_med,
                "p95_a_ms": p95_a,
                "p95_b_ms": p95_b,
                "p95_delta_ms": delta_p95_ms,
                "p95_pct_change": pct_p95,
                "mean_a_ms": a["mean_ms"],
                "mean_b_ms": b["mean_ms"],
                "gc_time_a_ms": a["gc_total_time_ms"],
                "gc_time_b_ms": b["gc_total_time_ms"],
                "status_a": status_a,
                "status_b": status_b,
            }
        phases_out[phase] = phase_cmp

    return {
        "schema_version": SCHEMA_COMPARE_VERSION,
        "generated_at_utc": dt.datetime.now(dt.timezone.utc).isoformat(),
        "label_a": label_a,
        "label_b": label_b,
        "commit_a": summary_a.get("commit_sha"),
        "commit_b": summary_b.get("commit_sha"),
        "tier": summary_a.get("tier"),
        "fixture_sha256_a": summary_a.get("fixture_sha256"),
        "fixture_sha256_b": summary_b.get("fixture_sha256"),
        "comparable": len(warnings) == 0,
        "comparability_warnings": warnings,
        "correctness_transitions": correctness_transitions,
        "payload_bytes_a": summary_a.get("payload_sizes", {}),
        "payload_bytes_b": summary_b.get("payload_sizes", {}),
        "retained_heap_a": summary_a.get("retained_heap", {}),
        "retained_heap_b": summary_b.get("retained_heap", {}),
        "phases": phases_out,
    }


def render_compare_markdown(cmp_obj: Dict[str, Any]) -> str:
    lines: List[str] = []
    lines.append(
        f"# Aria H-Benchmark Comparison (`{cmp_obj['commit_a']}` vs `{cmp_obj['commit_b']}`, tier `{cmp_obj['tier']}`)"
    )
    lines.append("")
    lines.append(f"- **Comparable (same env/input/JVM args)**: `{cmp_obj['comparable']}`")
    for w in cmp_obj.get("comparability_warnings", []):
        lines.append(f"  - WARNING: {w}")
    if cmp_obj.get("correctness_transitions"):
        lines.append("- **Correctness Transitions**:")
        for tr in cmp_obj["correctness_transitions"]:
            lines.append(f"  - `{tr['phase']}.{tr['op_name']}`: `{tr['from']}` -> `{tr['to']}`")
    lines.append("")

    for phase in ("cold", "warm"):
        ops = cmp_obj["phases"].get(phase, {})
        if not ops:
            continue
        lines.append(f"## Phase: `{phase}`")
        lines.append("")
        lines.append("| Operation | Median A (ms) | Median B (ms) | Delta (ms) | Pct | P95 A (ms) | P95 B (ms) | Status A -> B |")
        lines.append("|---|---:|---:|---:|---:|---:|---:|---|")
        for op, row in ops.items():
            pct_s = "N/A" if row["median_pct_change"] is None else f"{row['median_pct_change']:+.1f}%"
            p95_a = "N/A" if row["p95_a_ms"] is None else f"{row['p95_a_ms']:.3f}"
            p95_b = "N/A" if row["p95_b_ms"] is None else f"{row['p95_b_ms']:.3f}"
            lines.append(
                f"| `{op}` | {row['median_a_ms']:.3f} | {row['median_b_ms']:.3f} | "
                f"{row['median_delta_ms']:+.3f} | {pct_s} | {p95_a} | {p95_b} | "
                f"`{row['status_a']}` -> `{row['status_b']}` |"
            )
        lines.append("")
    return "\n".join(lines)


# ---------------------------------------------------------------------------
# Java Compilation & Execution Orchestration
# ---------------------------------------------------------------------------

def run_benchmark_command(args: argparse.Namespace) -> int:
    fixture_path = Path(args.fixture).resolve()
    jar_path = Path(args.jar).resolve()
    gson_jar = Path(args.gson_jar).resolve()
    slf4j_jar = Path(args.slf4j_jar).resolve()
    out_dir = Path(args.out_dir).resolve()
    build_dir = Path(args.build_dir).resolve()
    java_src = Path(args.java_source).resolve()

    for label, p in (
        ("fixture", fixture_path),
        ("jar", jar_path),
        ("gson_jar", gson_jar),
        ("slf4j_jar", slf4j_jar),
        ("java_source", java_src),
    ):
        if not p.is_file():
            print(f"ERROR: missing {label} file: {p}", file=sys.stderr)
            return 2

    # Validate fixture schema BEFORE running Java harness
    fixture_data = load_json_or_gz(fixture_path)
    schema_errors = validate_fixture_schema(fixture_data)
    if schema_errors:
        print("ERROR: fixture schema validation failed:", file=sys.stderr)
        for err in schema_errors:
            print(f"  - {err}", file=sys.stderr)
        return 2

    tier = args.tier or fixture_data["metadata"]["tier"]
    profile = dict(TIER_PROFILES.get(tier, TIER_PROFILES["pilot"]))
    if args.cold_runs is not None:
        profile["cold_runs"] = args.cold_runs
    if args.warmup_heavy is not None:
        profile["warmup_heavy"] = args.warmup_heavy
    if args.iters_heavy is not None:
        profile["iters_heavy"] = args.iters_heavy
    if args.warmup_medium is not None:
        profile["warmup_medium"] = args.warmup_medium
    if args.iters_medium is not None:
        profile["iters_medium"] = args.iters_medium
    if args.warmup_fast is not None:
        profile["warmup_fast"] = args.warmup_fast
    if args.iters_fast is not None:
        profile["iters_fast"] = args.iters_fast
    if args.warmup_tag_stress is not None:
        profile["warmup_tag_stress"] = args.warmup_tag_stress
    if args.iters_tag_stress is not None:
        profile["iters_tag_stress"] = args.iters_tag_stress

    java_home = Path(args.java_home) if args.java_home else None
    javac_bin = str(java_home / "bin" / "javac") if java_home else (shutil.which("javac") or "javac")
    java_bin = str(java_home / "bin" / "java") if java_home else (shutil.which("java") or "java")

    compile_cp = os.pathsep.join([str(jar_path), str(gson_jar), str(slf4j_jar)])
    run_cp = os.pathsep.join([str(build_dir), str(jar_path), str(gson_jar), str(slf4j_jar)])
    jvm_args = shlex.split(args.jvm_args) if args.jvm_args else list(DEFAULT_JVM_ARGS)

    commit_sha = args.commit or detect_git_commit(Path(args.repo_dir) if args.repo_dir else None)

    # Compile AriaPerfBenchmark.java into scratch build_dir (never inside output/)
    build_dir.mkdir(parents=True, exist_ok=True)
    print(f"[bench] Compiling {java_src.name} -> {build_dir}")
    subprocess.run(
        [javac_bin, "-Xlint:all", "-d", str(build_dir), "-cp", compile_cp, str(java_src)],
        check=True,
    )

    out_dir.mkdir(parents=True, exist_ok=True)
    cold_dir = out_dir / "raw_cold"
    cold_dir.mkdir(parents=True, exist_ok=True)

    # Phase 1: Cold Runs (N independent fresh JVM processes, 0 warmup!)
    cold_runs: List[Dict[str, Any]] = []
    for k in range(1, profile["cold_runs"] + 1):
        cold_out = cold_dir / f"cold_run_{k}.json"
        cmd = [
            java_bin,
            *jvm_args,
            "-cp",
            run_cp,
            "AriaPerfBenchmark",
            "--mode",
            "cold",
            "--cold-sample-index",
            str(k),
            "--tier",
            tier,
            "--commit",
            commit_sha,
            "--jar",
            str(jar_path),
            "--fixture",
            str(fixture_path),
            "--out",
            str(cold_out),
        ]
        print(f"[bench] Running cold JVM {k}/{profile['cold_runs']} (tier={tier})...")
        subprocess.run(cmd, check=True)
        cold_runs.append(load_json_or_gz(cold_out))

    # Phase 2: Warmed Steady-State Run (explicit warmup + measured iterations)
    warm_out = out_dir / "raw_warm.json"
    warm_cmd = [
        java_bin,
        *jvm_args,
        "-cp",
        run_cp,
        "AriaPerfBenchmark",
        "--mode",
        "warm",
        "--tier",
        tier,
        "--commit",
        commit_sha,
        "--jar",
        str(jar_path),
        "--fixture",
        str(fixture_path),
        "--out",
        str(warm_out),
        "--warmup-heavy",
        str(profile["warmup_heavy"]),
        "--iters-heavy",
        str(profile["iters_heavy"]),
        "--warmup-medium",
        str(profile["warmup_medium"]),
        "--iters-medium",
        str(profile["iters_medium"]),
        "--warmup-fast",
        str(profile["warmup_fast"]),
        "--iters-fast",
        str(profile["iters_fast"]),
        "--warmup-tag-stress",
        str(profile["warmup_tag_stress"]),
        "--iters-tag-stress",
        str(profile["iters_tag_stress"]),
    ]
    print(f"[bench] Running warm JVM (tier={tier}, heavy={profile['warmup_heavy']}/{profile['iters_heavy']}, "
          f"med={profile['warmup_medium']}/{profile['iters_medium']}, "
          f"fast={profile['warmup_fast']}/{profile['iters_fast']}, "
          f"tag_stress={profile['warmup_tag_stress']}/{profile['iters_tag_stress']})...")
    subprocess.run(warm_cmd, check=True)
    warm_run = load_json_or_gz(warm_out)

    host_env = collect_host_environment()
    summary, merged_raw, csv_rows = aggregate_runs(cold_runs, warm_run, host_env, jvm_args)

    (out_dir / "summary.json").write_text(
        json.dumps(summary, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    (out_dir / "raw_samples.json").write_text(
        json.dumps(merged_raw, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    csv_fields = [
        "tier",
        "commit_sha",
        "fixture_sha256",
        "phase",
        "op_name",
        "sample_index",
        "duration_ns",
        "duration_us",
        "duration_ms",
        "gc_count_delta",
        "gc_time_ms_delta",
        "correctness_status",
    ]
    with (out_dir / "raw_samples.csv").open("w", encoding="utf-8", newline="") as fh:
        writer = csv.DictWriter(fh, fieldnames=csv_fields)
        writer.writeheader()
        writer.writerows(csv_rows)

    md_text = render_summary_markdown(summary)
    (out_dir / "summary.md").write_text(md_text + "\n", encoding="utf-8")

    print(f"[bench] Done! Outputs written to {out_dir}:")
    print(f"  - {out_dir / 'summary.json'}")
    print(f"  - {out_dir / 'summary.md'}")
    print(f"  - {out_dir / 'raw_samples.json'}")
    print(f"  - {out_dir / 'raw_samples.csv'}")
    return 0


def run_compare_command(args: argparse.Namespace) -> int:
    dir_a = Path(args.compare[0]).resolve()
    dir_b = Path(args.compare[1]).resolve()
    path_a = dir_a / "summary.json" if dir_a.is_dir() else dir_a
    path_b = dir_b / "summary.json" if dir_b.is_dir() else dir_b
    summary_a = load_json_or_gz(path_a)
    summary_b = load_json_or_gz(path_b)
    cmp_obj = compare_summaries(summary_a, summary_b, label_a=dir_a.name, label_b=dir_b.name)
    md = render_compare_markdown(cmp_obj)

    if args.strict_compare and not cmp_obj["comparable"]:
        print("ERROR: strict comparability check failed:", file=sys.stderr)
        for w in cmp_obj["comparability_warnings"]:
            print(f"  - {w}", file=sys.stderr)
        return 3

    if args.out:
        out_path = Path(args.out).resolve()
        out_path.parent.mkdir(parents=True, exist_ok=True)
        if out_path.suffix == ".json":
            out_path.write_text(json.dumps(cmp_obj, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
            out_path.with_suffix(".md").write_text(md + "\n", encoding="utf-8")
        else:
            out_path.write_text(md + "\n", encoding="utf-8")
            out_path.with_suffix(".json").write_text(
                json.dumps(cmp_obj, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
            )
        print(f"[bench] Comparison written to {out_path}")
    else:
        print(md)
    return 0


# ---------------------------------------------------------------------------
# Pure Python Stdlib Self-Test (ZERO Java / JAR / Gradle dependencies)
# ---------------------------------------------------------------------------

def run_self_test() -> int:
    checks_passed = 0

    # 1. Exact percentile & summary math (unsorted input, odd & even lengths)
    vec = [10_000_000, 1_000_000, 5_000_000, 2_000_000, 8_000_000,
           3_000_000, 9_000_000, 4_000_000, 7_000_000, 6_000_000]  # 1..10 ms
    st = compute_latency_stats(vec)
    assert st["sample_count"] == 10
    assert st["low_sample_raw_only"] is False
    assert math.isclose(st["min_ms"], 1.0, rel_tol=1e-12)
    assert math.isclose(st["max_ms"], 10.0, rel_tol=1e-12)
    assert math.isclose(st["median_ms"], 5.5, rel_tol=1e-12)
    assert math.isclose(st["mean_ms"], 5.5, rel_tol=1e-12)
    # R-7 P95 on [1..10]: pos = 9 * 0.95 = 8.55 -> 9 + 0.55*(10-9) = 9.55 ms
    assert st["p95_ms"] is not None and math.isclose(st["p95_ms"], 9.55, rel_tol=1e-12)
    # R-7 P25=3.25, P75=7.75 -> IQR=4.5
    assert math.isclose(st["iqr_ms"], 4.5, rel_tol=1e-12)
    # N=10 < 20 -> p99 must be None
    assert st["p99_ms"] is None
    checks_passed += 1

    # 2. Exact unit conversion checks (ns -> us -> ms)
    assert math.isclose(st["min_us"], 1_000.0, rel_tol=1e-12)
    assert math.isclose(st["median_us"], 5_500.0, rel_tol=1e-12)
    assert math.isclose(st["p95_us"], 9_550.0, rel_tol=1e-12)
    assert math.isclose(ns_to_us(123_456), 123.456, rel_tol=1e-12)
    assert math.isclose(ns_to_ms(123_456_789), 123.456789, rel_tol=1e-12)
    checks_passed += 1

    # 3. Low-N raw-only policy (N < 10 MUST emit p95=None & low_sample_raw_only=True)
    for n in (1, 3, 5, 9):
        raw = [(i + 1) * 1_000_000 for i in range(n)]
        low_st = compute_latency_stats(raw)
        assert low_st["low_sample_raw_only"] is True, f"N={n} must be low_sample_raw_only"
        assert low_st["p95_ns"] is None and low_st["p95_us"] is None and low_st["p95_ms"] is None
        assert low_st["raw_samples_ns"] == raw
    for n in (10, 15, 25):
        raw = [(i + 1) * 1_000_000 for i in range(n)]
        hi_st = compute_latency_stats(raw)
        assert hi_st["low_sample_raw_only"] is False
        assert hi_st["p95_ms"] is not None
    checks_passed += 1

    # 4. GC attribution math
    gc_st = compute_latency_stats(
        [1_000_000, 2_000_000, 9_000_000, 1_500_000, 1_200_000],
        gc_count_deltas=[0, 0, 2, 0, 1],
        gc_time_ms_deltas=[0, 0, 7, 0, 1],
    )
    assert gc_st["gc_total_count"] == 3
    assert gc_st["gc_total_time_ms"] == 8
    assert gc_st["gc_affected_sample_count"] == 2
    assert gc_st["gc_affected_sample_indices"] == [2, 4]
    checks_passed += 1

    # 5. Correctness-before-timing guard (positive, BASELINE_GAP_OBSERVED, and negative rejection)
    good_rec = {
        "verified_before_recording": True,
        "correctness_status": "PASS",
        "timer_clock": "System.nanoTime",
        "measured_iterations": 2,
        "samples_ns": [1000, 2000],
    }
    validate_op_record("good", good_rec)

    gap_rec = dict(good_rec, correctness_status="BASELINE_GAP_OBSERVED")
    validate_op_record("gap", gap_rec)

    for bad_name, bad_patch in (
        ("unverified", {"verified_before_recording": False}),
        ("hard_fail", {"correctness_status": "HARD_FAIL"}),
        ("bad_clock", {"timer_clock": "System.currentTimeMillis"}),
        ("count_mismatch", {"measured_iterations": 5}),
    ):
        failed = False
        try:
            validate_op_record(bad_name, dict(good_rec, **bad_patch))
        except RuntimeError:
            failed = True
        assert failed, f"Expected validate_op_record to reject {bad_name}"
    checks_passed += 1

    # 6. Fixture schema validator (valid + negative tests)
    valid_fixture = {
        "schemaVersion": "h-benchmark-fixture-v1",
        "metadata": {"tier": "pilot", "synthetic": True, "seed": 202612160},
        "baselineCapture": {
            "registeredItems": [{"itemId": "minecraft:iron_ingot"}],
            "loadedRecipes": [{"recipeId": "minecraft:iron_pickaxe"}],
            "tagToItemIds": {
                "bench:tag_65": [f"bench:t65_{i}" for i in range(65)],
                "bench:tag_129": [f"bench:t129_{i}" for i in range(129)],
                "bench:tag_256": [f"bench:t256_{i}" for i in range(256)],
                "bench:tag_1000": [f"bench:t1000_{i}" for i in range(1000)],
            },
        },
        "reloadPatch": {
            "removeRecipeIds": ["bench:removable_legacy_recipe"],
            "upsertRecipes": [{"recipeId": "minecraft:shield"}],
        },
        "inventoryFixture": {
            "session": {"sessionId": "s1", "saveId": "w1", "playerUuid": "p1"},
            "secondarySession": {"sessionId": "s2", "saveId": "w2", "playerUuid": "p1"},
            "mainHandItem": {"itemId": "create:brass_hand"},
            "carriedStacks": [],
            "containerObservations": [],
            "progressionEntries": [],
        },
        "expectedAnswers": {
            "indexBuildGen1": {},
            "reloadGen2": {},
            "sentinelInventoryCounts": {},
            "sentinelShortfalls": {},
            "forbiddenLeakTokens": ["BENCH_HIDDEN_SPOILER_TITLE_999"],
        },
    }
    assert validate_fixture_schema(valid_fixture) == []
    bad_fixture = dict(valid_fixture, schemaVersion="wrong-v0")
    assert len(validate_fixture_schema(bad_fixture)) >= 1
    bad_tag_fixture = json.loads(json.dumps(valid_fixture))
    bad_tag_fixture["baselineCapture"]["tagToItemIds"]["bench:tag_65"].pop()
    assert any("bench:tag_65" in e for e in validate_fixture_schema(bad_tag_fixture))
    checks_passed += 1

    # 7. Full aggregation + compare workflow in isolated temp dir (zero Java needed)
    with tempfile.TemporaryDirectory(prefix="aria_bench_selftest_") as tmp:
        cold_samples = []
        for idx, dur in enumerate((50_000_000, 48_000_000, 52_000_000)):
            cold_samples.append({
                "mode": "cold",
                "tier": "pilot",
                "commit_sha": "30363f3",
                "fixture_sha256": "abc123",
                "jar_sha256": "jarA",
                "untimed_fixture_load_ms": 12.0,
                "jvm_environment": {"java_runtime_version": "21.0.13", "jvm_pid": 10001 + idx},
                "zero_model_calls_guard": {"passed": True, "http_hits": 0},
                "payload_sizes": {"all_under_cap": True, "zero_hidden_leaks_verified": True},
                "retained_heap": {
                    "method": "gc_settled_jvm_heap_delta",
                    "target_component": "LocalModpackKnowledgeService(gen1Capture)",
                    "indexed_items": 1600,
                    "indexed_recipes": 1500,
                    "indexed_tags": 60,
                    "trials": [{"trial_index": 0, "retained_heap_bytes": (10 + idx) * 1024 * 1024}],
                },
                "operations": {
                    "index_build": {
                        "warmup_iterations": 0,
                        "measured_iterations": 1,
                        "timer_clock": "System.nanoTime",
                        "verified_before_recording": True,
                        "correctness_status": "PASS",
                        "correctness_summary": "ok",
                        "samples_ns": [dur],
                        "sample_gc_count_deltas": [1 if idx == 0 else 0],
                        "sample_gc_time_ms_deltas": [4 if idx == 0 else 0],
                    },
                    "material_shortfall.tag_65": {
                        "warmup_iterations": 0,
                        "measured_iterations": 1,
                        "timer_clock": "System.nanoTime",
                        "verified_before_recording": True,
                        "correctness_status": "BASELINE_GAP_OBSERVED",
                        "correctness_summary": "tail truncated",
                        "samples_ns": [1_200_000],
                        "sample_gc_count_deltas": [0],
                        "sample_gc_time_ms_deltas": [0],
                    },
                },
            })
        warm_a = {
            "mode": "warm",
            "tier": "pilot",
            "commit_sha": "30363f3",
            "fixture_sha256": "abc123",
            "jar_sha256": "jarA",
            "untimed_fixture_load_ms": 11.0,
            "jvm_environment": {"java_runtime_version": "21.0.13", "jvm_pid": 20001},
            "zero_model_calls_guard": {"passed": True, "http_hits": 0},
            "payload_sizes": {"all_under_cap": True, "zero_hidden_leaks_verified": True},
            "operations": {
                "index_build": {
                    "warmup_iterations": 3,
                    "measured_iterations": 10,
                    "timer_clock": "System.nanoTime",
                    "verified_before_recording": True,
                    "correctness_status": "PASS",
                    "correctness_summary": "ok",
                    "samples_ns": [20_000_000 + i * 1_000_000 for i in range(10)],
                    "sample_gc_count_deltas": [0] * 10,
                    "sample_gc_time_ms_deltas": [0] * 10,
                },
                "material_shortfall.tag_65": {
                    "warmup_iterations": 5,
                    "measured_iterations": 10,
                    "timer_clock": "System.nanoTime",
                    "verified_before_recording": True,
                    "correctness_status": "BASELINE_GAP_OBSERVED",
                    "correctness_summary": "tail truncated",
                    "samples_ns": [500_000] * 10,
                    "sample_gc_count_deltas": [0] * 10,
                    "sample_gc_time_ms_deltas": [0] * 10,
                },
            },
        }
        host_env = collect_host_environment()
        sum_a, _, rows_a = aggregate_runs(cold_samples, warm_a, host_env, DEFAULT_JVM_ARGS)
        assert sum_a["cold"]["index_build"]["low_sample_raw_only"] is True
        assert sum_a["cold"]["index_build"]["p95_ms"] is None
        assert sum_a["cold_jvm_pids"] == [10001, 10002, 10003]
        assert sum_a["cold_jvm_pids_distinct"] is True
        assert sum_a["warm_jvm_pid"] == 20001
        assert sum_a["warm"]["index_build"]["low_sample_raw_only"] is False
        assert sum_a["warm"]["index_build"]["p95_ms"] is not None
        assert sum_a["retained_heap"]["cold_fresh_jvm"]["sample_count"] == 3
        assert math.isclose(sum_a["retained_heap"]["cold_fresh_jvm"]["median_mib"], 11.0, rel_tol=1e-9)
        assert len(rows_a) == 3 * 2 + 10 * 2

        # Negative test: duplicate cold PIDs MUST be rejected
        dup_cold = json.loads(json.dumps(cold_samples))
        dup_cold[1]["jvm_environment"]["jvm_pid"] = dup_cold[0]["jvm_environment"]["jvm_pid"]
        dup_rejected = False
        try:
            aggregate_runs(dup_cold, warm_a, host_env, DEFAULT_JVM_ARGS)
        except RuntimeError:
            dup_rejected = True
        assert dup_rejected, "Expected duplicate cold_jvm_pids to be rejected"

        # Negative test: warm op with warmup_iterations=0 MUST be rejected
        bad_warm = json.loads(json.dumps(warm_a))
        bad_warm["operations"]["index_build"]["warmup_iterations"] = 0
        bad_warm_rejected = False
        try:
            aggregate_runs(cold_samples, bad_warm, host_env, DEFAULT_JVM_ARGS)
        except RuntimeError:
            bad_warm_rejected = True
        assert bad_warm_rejected, "Expected warm op with warmup_iterations=0 to be rejected"

        # Candidate run where tag_65 gap is fixed (BASELINE_GAP_OBSERVED -> PASS) and index_build is 2x faster
        warm_b = json.loads(json.dumps(warm_a))
        warm_b["commit_sha"] = "candidate1"
        warm_b["operations"]["index_build"]["samples_ns"] = [10_000_000 + i * 500_000 for i in range(10)]
        warm_b["operations"]["material_shortfall.tag_65"]["correctness_status"] = "PASS"
        cold_b = json.loads(json.dumps(cold_samples))
        for cr in cold_b:
            cr["commit_sha"] = "candidate1"
            cr["operations"]["material_shortfall.tag_65"]["correctness_status"] = "PASS"
        sum_b, _, _ = aggregate_runs(cold_b, warm_b, host_env, DEFAULT_JVM_ARGS)

        cmp_res = compare_summaries(sum_a, sum_b, "base", "cand")
        assert cmp_res["comparable"] is True
        assert len(cmp_res["correctness_transitions"]) == 2
        assert math.isclose(cmp_res["phases"]["warm"]["index_build"]["median_speedup_x"], 2.0, rel_tol=1e-9)
        md = render_compare_markdown(cmp_res)
        assert "BASELINE_GAP_OBSERVED" in md and "PASS" in md
        _ = Path(tmp)  # temp dir verified
    checks_passed += 1

    print(f"SELF-TEST PASSED ({checks_passed}/7 check groups verified with ZERO Java/JAR/Gradle dependencies)")
    return 0


# ---------------------------------------------------------------------------
# Entrypoint
# ---------------------------------------------------------------------------

def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(
        description="Aria H-Benchmark runner, stats aggregator, commit comparator, and self-test"
    )
    p.add_argument("--self-test", action="store_true", help="Run dependency-free Python stdlib self-test")
    p.add_argument("--compare", nargs=2, metavar=("DIR_A", "DIR_B"), help="Compare two benchmark output directories")
    p.add_argument("--strict-compare", action="store_true", help="Fail compare if env/fixture/JVM args differ")
    p.add_argument("--out", help="Output path for --compare report (.md or .json)")

    p.add_argument("--tier", choices=["pilot", "small", "medium", "large"], help="Benchmark tier")
    p.add_argument("--jar", help="Path to unmodified target Aria mod JAR")
    p.add_argument("--fixture", help="Path to h-benchmark-fixture-v1 .json or .json.gz")
    p.add_argument("--out-dir", help="Output directory for benchmark results")
    p.add_argument("--build-dir", help="Scratch directory for compiled AriaPerfBenchmark.class files")
    p.add_argument("--java-source", help="Path to AriaPerfBenchmark.java")
    p.add_argument("--java-home", help="Path to JDK 21 home")
    p.add_argument("--gson-jar", help="Path to gson-2.10.1.jar")
    p.add_argument("--slf4j-jar", help="Path to slf4j-api-2.0.13.jar")
    p.add_argument("--jvm-args", help="Space-separated JVM flags (default: '-Xms512m -Xmx2g -XX:+UseG1GC')")
    p.add_argument("--commit", help="Git commit SHA label to record in outputs")
    p.add_argument("--repo-dir", help="Git repository directory used to detect commit SHA if --commit omitted")

    p.add_argument("--cold-runs", type=int, help="Number of fresh-JVM cold runs (default per tier: 5)")
    p.add_argument("--warmup-heavy", type=int, help="Warmup iterations for index_build/reload_index")
    p.add_argument("--iters-heavy", type=int, help="Measured iterations for index_build/reload_index")
    p.add_argument("--warmup-medium", type=int, help="Warmup iterations for medium ops")
    p.add_argument("--iters-medium", type=int, help="Measured iterations for medium ops")
    p.add_argument("--warmup-fast", type=int, help="Warmup iterations for fast query ops")
    p.add_argument("--iters-fast", type=int, help="Measured iterations for fast query ops")
    p.add_argument("--warmup-tag-stress", type=int, help="Warmup iterations for heavy tag shortfall/count ops")
    p.add_argument("--iters-tag-stress", type=int, help="Measured iterations for heavy tag shortfall/count ops")
    return p


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)

    if args.self_test:
        return run_self_test()
    if args.compare:
        return run_compare_command(args)

    missing = [name for name in ("jar", "fixture", "out_dir") if not getattr(args, name)]
    if missing:
        parser.error(f"Missing required arguments for benchmark run: {', '.join('--' + m.replace('_', '-') for m in missing)}")
    return run_benchmark_command(args)


if __name__ == "__main__":
    raise SystemExit(main())
