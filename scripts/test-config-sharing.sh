#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
json="${EMBER_JSON_JAR:?Set EMBER_JSON_JAR to an org.json JVM JAR}"
zxing="${EMBER_ZXING_JAR:-$PWD/build/zxing-core-3.5.3.jar}"
printf '%s  %s\n' 8d8064c1636fdaef7189dd9055c7d59950a8940a12f2293956446ec3c109fd82 "$zxing" | sha256sum -c
mkdir -p build/test-sharing
javac --release 11 -cp "$json:$zxing" -d build/test-sharing app/src/app/emberroute/{Profile,Subscription}.java tests/ConfigSharingTest.java
java -cp "build/test-sharing:$json:$zxing" app.emberroute.ConfigSharingTest
