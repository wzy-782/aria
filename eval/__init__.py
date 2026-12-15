"""Aria L4 Behavioral Evaluation Framework.

Evaluates Aria's item understanding, recipe/tool grounding, dynamic adventure planning,
replanning, memory isolation, persona consistency, and safety through the real Aria
backend (`aria.main.build_runtime_components`).

SAFETY & HONESTY INVARIANTS:
- Never executes paid cloud API calls without explicit opt-in (`--live` + non-empty API key).
- Offline dry-runs explicitly set `is_real_model_evaluation = False` and
  `evaluation_mode = "offline_dry_run"` and are never presented as real LLM intelligence.
- Token counts and inference costs are reported as `None` (`null`) unless actually supplied
  by the provider (and explicit per-model pricing config is provided for cost).
"""

from __future__ import annotations

import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
BACKEND_DIR = REPO_ROOT / "backend"
for _path in (str(BACKEND_DIR), str(REPO_ROOT)):
    if _path not in sys.path:
        sys.path.insert(0, _path)

__all__ = ["REPO_ROOT", "BACKEND_DIR"]
