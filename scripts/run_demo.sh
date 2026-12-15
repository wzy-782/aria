#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

export ARIA_MODE="fake"
export PYTHONPATH="$REPO_ROOT/backend"
exec .venv/bin/python -m aria.main demo --mode fake "$@"
