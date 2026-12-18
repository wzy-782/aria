#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
SRC_DIR="${SCRIPT_DIR}/src"
if [[ -d "${SCRIPT_DIR}/../../scratch" ]]; then
  DEFAULT_BUILD_DIR="${SCRIPT_DIR}/../../scratch/probe_build"
else
  DEFAULT_BUILD_DIR="${TMPDIR:-/tmp}/aria-fsearch-probe-build"
fi
DEFAULT_ARIA_JDK="${SCRIPT_DIR}/../../../.tools/jdk-21"
DEFAULT_PILOT_CASE="${SCRIPT_DIR}/../../scratch/pilot_sample_case.json"

BUILD_DIR="${DEFAULT_BUILD_DIR}"
JAVA_HOME_OPT=""
SUITE="all"
PILOT_CASE="${DEFAULT_PILOT_CASE}"
JSON_OUT=""

usage() {
  cat <<'EOF'
Usage: run_probe.sh [OPTIONS]

Compiles and runs the pure JDK 21 zero-dependency Aria F-Search offline PoC.
Compiled .class files are placed strictly under --build-dir (never inside output/probe/).

Options:
  --build-dir <dir>    Build output directory (default: ../../scratch/probe_build or $TMPDIR/aria-fsearch-probe-build)
  --java-home <dir>    JDK 21 home containing bin/javac and bin/java
  --suite <name>       Scenario suite to run: all (default, 9 full scenarios) | pilot (4 Gate 1 scenarios)
  --pilot-case <file>  Path to pilot_sample_case.json (default: ../../scratch/pilot_sample_case.json if present)
  --json-out <file>    Path to write structured JSON results (default: <build-dir>/probe-results.json)
  -h, --help           Show this help message
EOF
}

resolve_path_no_create() {
  local target="$1"
  if command -v realpath >/dev/null 2>&1; then
    realpath -m -- "${target}"
    return 0
  fi
  # Portable fallback: walk up to nearest existing parent without creating directories.
  local dir="${target}"
  local suffix=""
  while [[ ! -d "${dir}" ]]; do
    local base
    base="$(basename -- "${dir}")"
    local parent
    parent="$(dirname -- "${dir}")"
    if [[ "${parent}" == "${dir}" ]]; then
      break
    fi
    suffix="/${base}${suffix}"
    dir="${parent}"
  done
  local resolved_parent
  resolved_parent="$(cd -- "${dir}" && pwd -P)"
  echo "${resolved_parent}${suffix}"
}

while [[ $# -gt 0 ]]; do
  case "$1" in
    --build-dir)
      BUILD_DIR="$2"
      shift 2
      ;;
    --java-home)
      JAVA_HOME_OPT="$2"
      shift 2
      ;;
    --suite)
      SUITE="$2"
      shift 2
      ;;
    --pilot-case)
      PILOT_CASE="$2"
      shift 2
      ;;
    --json-out)
      JSON_OUT="$2"
      shift 2
      ;;
    -h|--help)
      usage
      exit 0
      ;;
    *)
      echo "ERROR: Unknown option: $1" >&2
      usage >&2
      exit 2
      ;;
  esac
done

# Resolve JDK 21 binaries (strictly read-only invocation)
if [[ -n "${JAVA_HOME_OPT}" ]]; then
  JAVAC_BIN="${JAVA_HOME_OPT}/bin/javac"
  JAVA_BIN="${JAVA_HOME_OPT}/bin/java"
elif [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/javac" && -x "${JAVA_HOME}/bin/java" ]]; then
  JAVAC_BIN="${JAVA_HOME}/bin/javac"
  JAVA_BIN="${JAVA_HOME}/bin/java"
elif [[ -x "${DEFAULT_ARIA_JDK}/bin/javac" && -x "${DEFAULT_ARIA_JDK}/bin/java" ]]; then
  JAVAC_BIN="${DEFAULT_ARIA_JDK}/bin/javac"
  JAVA_BIN="${DEFAULT_ARIA_JDK}/bin/java"
else
  JAVAC_BIN="$(command -v javac || true)"
  JAVA_BIN="$(command -v java || true)"
fi

if [[ -z "${JAVAC_BIN}" || ! -x "${JAVAC_BIN}" || -z "${JAVA_BIN}" || ! -x "${JAVA_BIN}" ]]; then
  echo "ERROR: JDK 21 javac/java not found. Pass --java-home <path-to-jdk-21>." >&2
  exit 1
fi

# Guardrail (m-01 fix): check boundary BEFORE mkdir -p so rejected paths never create dirs in output/probe/.
ABS_SCRIPT_DIR="$(cd -- "${SCRIPT_DIR}" && pwd -P)"
ABS_BUILD_DIR="$(resolve_path_no_create "${BUILD_DIR}")"
if [[ "${ABS_BUILD_DIR}" == "${ABS_SCRIPT_DIR}" || "${ABS_BUILD_DIR}" == "${ABS_SCRIPT_DIR}/"* ]]; then
  echo "ERROR: --build-dir (${ABS_BUILD_DIR}) must not be inside ${ABS_SCRIPT_DIR}." >&2
  exit 2
fi

mkdir -p "${ABS_BUILD_DIR}"
CLASSES_DIR="${ABS_BUILD_DIR}/classes"
rm -rf "${CLASSES_DIR}"
mkdir -p "${CLASSES_DIR}"

if [[ -z "${JSON_OUT}" ]]; then
  JSON_OUT="${ABS_BUILD_DIR}/probe-results.json"
fi

mapfile -t JAVA_SOURCES < <(find "${SRC_DIR}" -type f -name '*.java' | sort)
if [[ ${#JAVA_SOURCES[@]} -eq 0 ]]; then
  echo "ERROR: No Java sources found under ${SRC_DIR}" >&2
  exit 1
fi

echo "[probe] javac   : ${JAVAC_BIN}"
echo "[probe] java    : ${JAVA_BIN}"
echo "[probe] sources : ${#JAVA_SOURCES[@]} files from ${SRC_DIR}"
echo "[probe] classes : ${CLASSES_DIR}"
echo "[probe] suite   : ${SUITE}"

"${JAVAC_BIN}" --release 21 -encoding UTF-8 -Xlint:all -Werror -d "${CLASSES_DIR}" "${JAVA_SOURCES[@]}"

RUNNER_ARGS=(--suite "${SUITE}" --json-out "${JSON_OUT}")
if [[ -f "${PILOT_CASE}" ]]; then
  RUNNER_ARGS+=(--pilot-case "${PILOT_CASE}")
fi

"${JAVA_BIN}" -cp "${CLASSES_DIR}" com.aria.fsearch.probe.PilotProbeRunner "${RUNNER_ARGS[@]}"
