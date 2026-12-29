#!/bin/bash
# 用法：ANDROID_JAR=<android-all 或带 org.json 的 jar> tools/playlist_harness/run.sh
set -e
cd "$(dirname "$0")/../.."
: "${ANDROID_JAR:?请设 ANDROID_JAR}"
OUT=$(mktemp -d)
CP="$ANDROID_JAR"
[ -f tools/model_harness/lib/json-20231013.jar ] && CP="tools/model_harness/lib/json-20231013.jar:$CP"
javac -nowarn -encoding UTF-8 -cp "$CP" -sourcepath app/src/main/java -d "$OUT" tools/playlist_harness/PlaylistHarness.java
java -cp "$OUT:$CP" PlaylistHarness
rm -rf "$OUT"
