"""Frozen evaluation datasets for Aria L4 behavioral evaluation."""

from pathlib import Path

DATASETS_DIR = Path(__file__).resolve().parent
DEFAULT_DATASET_PATH = DATASETS_DIR / "scenarios_v1.json"

__all__ = ["DATASETS_DIR", "DEFAULT_DATASET_PATH"]
