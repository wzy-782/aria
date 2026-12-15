#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

PY_BIN="${PYTHON_EXE:-python3.12}"
if ! command -v "$PY_BIN" >/dev/null 2>&1; then
  PY_BIN="python3.11"
fi
if ! command -v "$PY_BIN" >/dev/null 2>&1; then
  PY_BIN="python3"
fi

echo "[Aria] Using $("$PY_BIN" --version)"
if [ ! -d ".venv" ]; then
  "$PY_BIN" -m venv .venv
fi

.venv/bin/pip install --quiet -r requirements.lock
mkdir -p .aria_runtime
if [ ! -f config.json ]; then
  cp config.example.json config.json
fi
echo "[Aria] Local Linux setup ready."
