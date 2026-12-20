#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

INCLUDE_GAMETEST=false
DOWNLOAD_MODS=false
BUILD_JAR=false

for arg in "$@"; do
  case "$arg" in
    --gametest) INCLUDE_GAMETEST=true ;;
    --download-mods) DOWNLOAD_MODS=true ;;
    --build) BUILD_JAR=true ;;
    -h|--help)
      cat <<'EOF'
Usage: ./scripts/run_tests.sh [--gametest] [--download-mods] [--build]

Runs Aria's pure-Java automated test suite (0 paid cloud API calls; opt-in and API key env vars are unset):
  Default          Java 21 toolchain check + JUnit 5 unit & black-box tests
  --build          Also build the distributable NeoForge 1.21.1 mod JAR
  --download-mods  Download isolated 22-mod NeoForge 1.21.1 GameTest fixture into mod/.gametest_mods/
  --gametest       Run headless NeoForge 1.21.1 runGameTestServer
EOF
      exit 0
      ;;
    *)
      echo "Unknown option: $arg (use --help for usage)" >&2
      exit 2
      ;;
  esac
done

if [ -z "${JAVA_HOME:-}" ] && [ -d "$REPO_ROOT/.tools/jdk-21" ]; then
  export JAVA_HOME="$REPO_ROOT/.tools/jdk-21"
fi

ENV_UNSET_ARGS=(
  -u ARIA_W3_CONTINUITY_STRICT
  -u ARIA_LIVE_EVAL
  -u ARIA_LLM_API_KEY
  -u ARIA_UPDATE_GOLDENS
  -u ARIA_EXTERNAL_LIVE_SMOKE
  -u OPENAI_API_KEY
  -u DEEPSEEK_API_KEY
)

GRADLE_TASKS=(verifyJavaToolchain test)
if [ "$BUILD_JAR" = true ]; then
  GRADLE_TASKS+=(build)
fi

echo "=== [1/2] Java 21 / NeoForge 1.21.1 Unit & Integration Tests ==="
(cd "$REPO_ROOT/mod" && env "${ENV_UNSET_ARGS[@]}" ./gradlew "${GRADLE_TASKS[@]}" --no-daemon)

if [ "$DOWNLOAD_MODS" = true ]; then
  echo ""
  echo "=== [1b] Downloading isolated NeoForge 1.21.1 GameTest mods (gitignored) ==="
  python3 "$REPO_ROOT/scripts/setup_gametest_mods.py"
fi

if [ "$INCLUDE_GAMETEST" = true ]; then
  echo ""
  echo "=== [2/2] Real Minecraft NeoForge 1.21.1 GameTestServer ==="
  (cd "$REPO_ROOT/mod" && env "${ENV_UNSET_ARGS[@]}" ./gradlew runGameTestServer --no-daemon)
fi

echo ""
echo "[Aria] Requested pure-Java test tiers passed (0 paid cloud API calls executed)."
