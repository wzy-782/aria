#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

MODE="${1:-fake}"
PORT="${ARIA_PORT:-8765}"
export ARIA_HOST="127.0.0.1"
export ARIA_PORT="$PORT"
export ARIA_MODE="$MODE"
export PYTHONPATH="$REPO_ROOT/backend"

exec .venv/bin/python -m aria.main serve --host 127.0.0.1 --port "$PORT" --mode "$MODE"
