#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

INCLUDE_GAMETEST=false
DOWNLOAD_MODS=false
INCLUDE_BRIDGE=false
SKIP_JAVA=false
EVAL_OUT_DIR="reports/evaluation"

for arg in "$@"; do
  case "$arg" in
    --gametest) INCLUDE_GAMETEST=true ;;
    --download-mods) DOWNLOAD_MODS=true ;;
    --bridge-e2e) INCLUDE_BRIDGE=true ;;
    --skip-java) SKIP_JAVA=true ;;
    *) echo "Unknown option: $arg" >&2; exit 2 ;;
  esac
done

if [ -z "${JAVA_HOME:-}" ] && [ -d "$REPO_ROOT/.tools/jdk-21" ]; then
  export JAVA_HOME="$REPO_ROOT/.tools/jdk-21"
fi
export PYTHONPATH="$REPO_ROOT/backend:$REPO_ROOT"
export ARIA_MODE="fake"

echo "=== [1/5] L1 & L2 Python Unit, Fidelity & Integration Tests ==="
.venv/bin/pytest -v backend/tests/

echo ""
echo "=== [2/5] QA Strict Black-Box Suite (Scenarios A-H) & Verifier Counterexamples ==="
.venv/bin/python qa/run_qa.py --strict
if [ -d "$REPO_ROOT/qa/verification" ]; then
  .venv/bin/pytest -v qa/verification/
fi

echo ""
echo "=== [3/5] L4 Evaluation Framework Tests, Dataset Validation & Offline Dry-Run ==="
.venv/bin/pytest -v eval/tests/
.venv/bin/python -m eval.cli validate
.venv/bin/python -m eval.cli dry-run --out-dir "$EVAL_OUT_DIR"

if [ "$SKIP_JAVA" = false ]; then
  echo ""
  echo "=== [4/5] Java 21 / NeoForge 1.21.1 Unit & Fidelity Tests ==="
  (cd "$REPO_ROOT/mod" && ./gradlew verifyJavaToolchain test --no-daemon)

  if [ "$INCLUDE_GAMETEST" = true ]; then
    if [ "$DOWNLOAD_MODS" = true ]; then
      echo ""
      echo "=== [4b] Downloading isolated NeoForge 1.21.1 GameTest mods (gitignored) ==="
      .venv/bin/python scripts/setup_gametest_mods.py
    fi
    echo ""
    echo "=== [4c] L3 Real Minecraft NeoForge 1.21.1 GameTestServer ==="
    (cd "$REPO_ROOT/mod" && ./gradlew runGameTestServer --no-daemon)
  fi
fi

if [ "$INCLUDE_BRIDGE" = true ]; then
  echo ""
  echo "=== [5/5] Cross-Process Java Mod JAR <-> Python FastAPI Loopback Bridge E2E ==="
  (cd "$REPO_ROOT/mod" && ./gradlew jar --no-daemon)
  .venv/bin/python scripts/verify_bridge_roundtrip.py
fi

echo ""
echo "[Aria] All requested automated test tiers passed (0 paid cloud API calls executed)."
