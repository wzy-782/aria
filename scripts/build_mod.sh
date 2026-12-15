#!/usr/bin/env bash
set -euo pipefail

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
if [ -z "${JAVA_HOME:-}" ] && [ -d "$REPO_ROOT/.tools/jdk-21" ]; then
  export JAVA_HOME="$REPO_ROOT/.tools/jdk-21"
fi

cd "$REPO_ROOT/mod"
./gradlew test build --no-daemon
ls -la build/libs/*.jar
