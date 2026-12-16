#!/usr/bin/env bash
set -euo pipefail

PROBE_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JDK21="/home/wangziyi_google_com/aria/.tools/jdk-21"
JAVAC="${JDK21}/bin/javac"
JAVA="${JDK21}/bin/java"
GRADLE_CACHE="/home/wangziyi_google_com/.gradle/caches"

if [[ ! -x "${JAVAC}" || ! -x "${JAVA}" ]]; then
  echo "ERROR: Expected JDK 21 at ${JDK21}" >&2
  exit 1
fi

NF_COMPILED_JAR="${GRADLE_CACHE}/neoformruntime/intermediate_results/compiledWithNeoForge_125e5c2dd1b450928afdb22cda3d202603115aa6_output.jar"
MC_RES_JAR="${GRADLE_CACHE}/neoformruntime/intermediate_results/stripServer_b03b69831685df4e7cd18a88e7f006587d0b8d99_resourcesOutput.jar"
if [[ ! -f "${NF_COMPILED_JAR}" || ! -f "${MC_RES_JAR}" ]]; then
  echo "ERROR: Missing cached NeoForge/MC JARs" >&2
  exit 1
fi

BUILD_DIR="${PROBE_DIR}/build"
MAIN_CLASSES="${BUILD_DIR}/classes/main"
TEST_CLASSES="${BUILD_DIR}/classes/test"
REPORT_DIR="${BUILD_DIR}/reports"

rm -rf "${BUILD_DIR}"
mkdir -p "${MAIN_CLASSES}" "${TEST_CLASSES}" "${REPORT_DIR}"

# Resolve exact read-only dependency classpath from ~/.gradle/caches without modifying ~/.gradle.
CP="$(python3 - <<'PY'
import glob, json, os

cache = "/home/wangziyi_google_com/.gradle/caches"
nf_jar = f"{cache}/neoformruntime/intermediate_results/compiledWithNeoForge_125e5c2dd1b450928afdb22cda3d202603115aa6_output.jar"
mc_res_jar = f"{cache}/neoformruntime/intermediate_results/stripServer_b03b69831685df4e7cd18a88e7f006587d0b8d99_resourcesOutput.jar"

def collect(mod_glob, variants=None):
    matches = sorted(glob.glob(mod_glob))
    if not matches:
        raise SystemExit(f"Missing module metadata: {mod_glob}")
    data = json.load(open(matches[0]))
    deps = set()
    for v in data.get("variants", []):
        if variants and v.get("name") not in variants:
            continue
        for d in v.get("dependencies", []):
            ver = d.get("version", {}).get("requires") or d.get("version", {}).get("strictly") or ""
            if ver:
                deps.add((d["group"], d["module"], ver))
    out = []
    for g, m, ver in sorted(deps):
        pat = f"{cache}/modules-2/files-2.1/{g}/{m}/{ver}/*/*.jar"
        for j in glob.glob(pat):
            if "junit-fml" in os.path.basename(j):
                continue
            if any(j.endswith(s) for s in ("-sources.jar", "-javadoc.jar", "-natives-windows.jar", "-natives-macos.jar", "-natives-osx.jar", "-aarch_64.jar")):
                continue
            out.append(j)
    return out

mc = collect(
    f"{cache}/modules-2/files-2.1/net.neoforged/minecraft-dependencies/1.21.1/*/minecraft-dependencies-1.21.1.module",
    {"serverCompileDependencies", "serverRuntimeDependencies", "platformDependencies", "platformRuntimeDependencies"},
)
nf = collect(f"{cache}/modules-2/files-2.1/net.neoforged/neoforge/21.1.268/*/neoforge-21.1.268.module")
junit = []
for g, m in [
    ("org.junit.jupiter", "junit-jupiter-api"),
    ("org.junit.jupiter", "junit-jupiter-engine"),
    ("org.junit.jupiter", "junit-jupiter-params"),
    ("org.junit.platform", "junit-platform-commons"),
    ("org.junit.platform", "junit-platform-engine"),
    ("org.junit.platform", "junit-platform-launcher"),
    ("org.opentest4j", "opentest4j"),
    ("org.apiguardian", "apiguardian-api"),
]:
    junit.extend(glob.glob(f"{cache}/modules-2/files-2.1/{g}/{m}/*/*/*.jar"))

ordered = [nf_jar, mc_res_jar] + sorted(set(mc + nf + junit))
print(":".join(ordered))
PY
)"

echo "[probe] Compiling main sources..."
find "${PROBE_DIR}/src/main/java" -name "*.java" > "${BUILD_DIR}/main_sources.txt"
"${JAVAC}" -proc:none --release 21 -encoding UTF-8 -Xlint:unchecked -cp "${CP}" -d "${MAIN_CLASSES}" @"${BUILD_DIR}/main_sources.txt"

echo "[probe] Compiling test sources..."
find "${PROBE_DIR}/src/test/java" -name "*.java" > "${BUILD_DIR}/test_sources.txt"
"${JAVAC}" -proc:none --release 21 -encoding UTF-8 -Xlint:unchecked -cp "${MAIN_CLASSES}:${CP}" -d "${TEST_CLASSES}" @"${BUILD_DIR}/test_sources.txt"

echo "[probe] Running JUnit 5 verification suite..."
"${JAVA}" \
  -Dprobe.dir="${PROBE_DIR}" \
  -Dprobe.reportDir="${REPORT_DIR}" \
  -Dprobe.modsDir="/home/wangziyi_google_com/aria/mod/.gametest_mods" \
  -cp "${TEST_CLASSES}:${MAIN_CLASSES}:${CP}" \
  com.aria.probe.ProbeJUnitRunner
