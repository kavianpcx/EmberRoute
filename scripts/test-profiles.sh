#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
json="${EMBER_JSON_JAR:?Set EMBER_JSON_JAR to an org.json JVM JAR (e.g. 20250517)}"
mkdir -p build/test-classes build/test-configs
javac --release 11 -cp "$json" -d build/test-classes app/src/app/emberroute/{Profile,Version}.java tests/ProfileTest.java
java -cp "build/test-classes:$json" app.emberroute.ProfileTest build/test-configs
if [[ -n "${EMBER_SING_BOX:-}" ]];then
  for f in build/test-configs/*.json;do "$EMBER_SING_BOX" check -c "$f"; echo "core checks: $(basename "$f")";done
fi
