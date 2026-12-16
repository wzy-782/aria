#!/usr/bin/env bash
set -euo pipefail

# Aria H-Benchmark One-Click Runner
# Modes:
#   ./run_bench.sh --self-test
#   ./run_bench.sh --compare <dirA> <dirB> [--out <path>] [--strict-compare]
#   ./run_bench.sh --tier <pilot|small|medium|large> --jar <path> --fixture <path> --out-dir <path> [options...]

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
HBENCH_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
BENCH_CLI="$SCRIPT_DIR/bench_cli.py"
JAVA_SRC="$SCRIPT_DIR/AriaPerfBenchmark.java"

# Defense in depth: never inherit any real LLM API key into local benchmark runs.
unset ARIA_LLM_API_KEY || true

# Fast paths requiring ZERO Java/JAR/Gradle dependencies:
for arg in "$@"; do
  if [[ "$arg" == "--self-test" || "$arg" == "--compare" || "$arg" == "-h" || "$arg" == "--help" ]]; then
    exec python3 "$BENCH_CLI" "$@"
  fi
done

# Default paths for Java execution (all overridable via CLI flags):
DEFAULT_JAVA_HOME="/home/wangziyi_google_com/aria/.tools/jdk-21"
DEFAULT_GSON_JAR="/home/wangziyi_google_com/.gradle/caches/modules-2/files-2.1/com.google.code.gson/gson/2.10.1/b3add478d4382b78ea20b1671390a858002feb6c/gson-2.10.1.jar"
DEFAULT_SLF4J_JAR="/home/wangziyi_google_com/.gradle/caches/modules-2/files-2.1/org.slf4j/slf4j-api/2.0.13/80229737f704b121a318bba5d5deacbcf395bc77/slf4j-api-2.0.13.jar"
DEFAULT_BUILD_DIR="$HBENCH_ROOT/scratch/bench/classes"
DEFAULT_REPO_DIR="$HBENCH_ROOT/scratch/repo"

has_flag() {
  local needle="$1"
  shift
  for a in "$@"; do
    if [[ "$a" == "$needle" || "$a" == "$needle="* ]]; then
      return 0
    fi
  done
  return 1
}

EXTRA_ARGS=()
if ! has_flag "--java-source" "$@"; then
  EXTRA_ARGS+=(--java-source "$JAVA_SRC")
fi
if ! has_flag "--build-dir" "$@"; then
  EXTRA_ARGS+=(--build-dir "$DEFAULT_BUILD_DIR")
fi
if ! has_flag "--java-home" "$@"; then
  if [[ -x "$DEFAULT_JAVA_HOME/bin/java" ]]; then
    EXTRA_ARGS+=(--java-home "$DEFAULT_JAVA_HOME")
  elif [[ -n "${JAVA_HOME:-}" && -x "$JAVA_HOME/bin/java" ]]; then
    EXTRA_ARGS+=(--java-home "$JAVA_HOME")
  fi
fi
if ! has_flag "--gson-jar" "$@"; then
  EXTRA_ARGS+=(--gson-jar "$DEFAULT_GSON_JAR")
fi
if ! has_flag "--slf4j-jar" "$@"; then
  EXTRA_ARGS+=(--slf4j-jar "$DEFAULT_SLF4J_JAR")
fi
if ! has_flag "--repo-dir" "$@" && ! has_flag "--commit" "$@"; then
  if [[ -d "$DEFAULT_REPO_DIR/.git" ]]; then
    EXTRA_ARGS+=(--repo-dir "$DEFAULT_REPO_DIR")
  fi
fi

exec python3 "$BENCH_CLI" "${EXTRA_ARGS[@]}" "$@"
