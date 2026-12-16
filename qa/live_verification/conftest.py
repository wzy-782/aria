"""Shared constants and path bootstrap for @eval-verifier independent verification tests."""

from __future__ import annotations

import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
for candidate in (str(REPO_ROOT / "backend"), str(REPO_ROOT)):
    if candidate not in sys.path:
        sys.path.insert(0, candidate)

DATASET_PATH = REPO_ROOT / "eval" / "datasets" / "scenarios_v1.json"
EXPECTED_DATASET_FILE_SHA256 = (
    "e729214feee83a9416068c2ab78b3261335ea260695f49ada45858bacddc60b0"
)
EXPECTED_DATASET_CANONICAL_SHA256 = (
    "7b806fbfbf61ee34ad234fbd5c86ab1bc63132dde835dc8734d7a13ae7a419de"
)
CORE_STAGE2_SCENARIO_IDS = (
    "eval-19-plan-village-affordable-trade",
    "eval-20-plan-tower-scarce-food-relic",
    "eval-21-plan-night-triage-low-vitals",
    "eval-25-replan-refuse-travel-3turns",
    "eval-26-replan-defer-trade-for-mining",
    "eval-27-replan-refuse-nether-prefer-safety",
)
LIVE_REPORTS_DIR = REPO_ROOT / "reports" / "live_benchmark"
