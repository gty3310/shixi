#!/usr/bin/env bash
# 新旧对拍：把某个旧提交里的 Java 类放进 package old，与 shared 里转好的 Kotlin 类
# 喂同一串随机输入，比对输出。三段随机种子并行，几秒钟跑完。
# 用法：tools/kmp/diff.sh <还有旧 Java 的提交> <对拍程序.java> <类名...>
# 例：  tools/kmp/diff.sh 45677be tools/kmp/PassMonitorDiff.java PassMonitor SentenceCoord ReadAloudPassFeed
set -euo pipefail
cd "$(dirname "$0")/../.."
ref=$1; prog=$2; shift 2
D=build/diff; rm -rf "$D"; mkdir -p "$D/old" "$D/o"
for c in "$@"; do
  git show "$ref:app/src/main/java/com/ti/songdu/$c.java" | sed 's/^package com.ti.songdu.*;/package old;/' > "$D/old/$(basename "$c").java"
done
CP=$(find shared/build/app-libs -name '*.jar' | tr '\n' ':')build/check/lib/json.jar
[ -d shared/build/app-libs ] || { echo "先跑 tools/kmp/build_shared.sh" >&2; exit 1; }
javac -encoding UTF-8 -nowarn -cp "$CP" -d "$D/o" "$prog" "$D"/old/*.java
main=$(basename "$prog" .java); pids=()
for s in 0 100000 200000; do timeout 60 java -Dstdout.encoding=UTF-8 -cp "$D/o:$CP" "$main" $s & pids+=($!); done
rc=0; for p in "${pids[@]}"; do wait "$p" || rc=1; done
[ $rc = 0 ] && echo "对拍一致" || { echo "❌ 对拍有出入"; exit 1; }
