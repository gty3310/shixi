#!/usr/bin/env bash
# 一条命令跑完全部桌面检查（KMP 迁移期间每次提交前必跑，见 docs/kmp/README.md）：
#   1) 打 shared 模块的 jar（有 shared/ 时）  2) 编译整个 App（占位 R，不需要 Android SDK）
#   3) 逐个编译并运行 tools/*/ 下的 harness   4) 单写入口检查
# 任一项失败退出码非 0。全部日志在 build/check/logs/，终端只打结论，省得刷屏。
#
# 用法：tools/check_all.sh            全跑
#       tools/check_all.sh Pass Loop  只跑类名含这些字样的 harness（编译与单写检查照做）
set -u
cd "$(dirname "$0")/.."
export LC_ALL=C.UTF-8
OUT=build/check
LIB=$OUT/lib
rm -rf "$OUT/gen" "$OUT/app" "$OUT/h" "$OUT/logs"
mkdir -p "$LIB" "$OUT/gen/com/ti/songdu" "$OUT/app" "$OUT/h" "$OUT/logs"
# 官方源会限流（429），谷歌的 Maven Central 镜像作后备
M2="https://repo1.maven.org/maven2 https://maven-central.storage-download.googleapis.com/maven2"
fail=0

fetch() { # 目标文件 仓内路径
  [ -s "$1" ] && return
  echo "下载 $(basename "$1")（只下一次）"
  for m in $M2; do
    curl -fsSL --retry 1 -o "$1.part" "$m/$2" && mv "$1.part" "$1" && return
  done
  echo "❌ 下载失败：$2" >&2; exit 2
}
AJAR=${ANDROID_JAR:-$LIB/android-all.jar}
[ -n "${ANDROID_JAR:-}" ] || fetch "$AJAR" "org/robolectric/android-all/14-robolectric-10818077/android-all-14-robolectric-10818077.jar"
fetch "$LIB/json.jar" "org/json/json/20231013/json-20231013.jar"

SHARED=""
if [ -f shared/build.gradle.kts ]; then
  if tools/kmp/build_shared.sh > "$OUT/logs/shared.log" 2>&1; then
    SHARED=$(find shared/build/app-libs -name '*.jar' | sort | tr '\n' ':')
    echo "✅ shared 模块"
  else
    grep -E '^e: |error:|What went wrong|FAILED' "$OUT/logs/shared.log" | head -20
    echo "❌ shared 模块没编过，详见 $OUT/logs/shared.log"; exit 1
  fi
fi

python3 tools/kmp/gen_r.py app/src/main/res "$OUT/gen/com/ti/songdu/R.java" || exit 1
G=$OUT/gen/com/ti/songdu
echo 'package com.ti.songdu; public final class BuildInfo { public static final String VERSION_NAME="dev"; public static final int VERSION_CODE=0; public static final String GIT_SHORT="dev"; }' > $G/BuildInfo.java
echo 'package com.ti.songdu; public final class AiChatSecrets { public static final String SUPABASE_PUBLISHABLE_KEY=""; }' > $G/AiChatSecrets.java
echo 'package com.ti.songdu; public final class StoreSecrets { public static final String GITEE_TOKEN=""; }' > $G/StoreSecrets.java
find app/src/main/java "$OUT/gen" -name '*.java' > "$OUT/sources.txt"
if javac --release 8 -encoding UTF-8 -nowarn -cp "$SHARED$AJAR" -d "$OUT/app" @"$OUT/sources.txt" > "$OUT/logs/app.log" 2>&1; then
  echo "✅ App 编译"
else
  grep -A2 'error:' "$OUT/logs/app.log" | head -40
  echo "❌ App 没编过，详见 $OUT/logs/app.log"; exit 1
fi

# 需要仓库外数据的 harness：没有数据就跳过并说明，不装作跑过
skip_reason() {
  case "$1" in
    ModelPlanHarness) echo "要用书库令牌取数，见其 run.sh" ;;
    NoteCueSliceHarness) echo "要书库本地克隆" ;;
    JudgeHarness) echo "要识读语料文件" ;;
    TtsHarness) echo "要朗读模型清单" ;;
    PassIntegrationHarness) [ -f "${LUNYU_JSON:-}" ] && [ -f "${ZHONGYONG_JSON:-}" ] \
      || echo "要书库内容包：设 LUNYU_JSON、ZHONGYONG_JSON 指向两本书的正文 json" ;;
  esac
}
run_one() { # 结果写进 h/<名>.result，供并行后汇总
  local f=$1 n why d log main args=()
  n=$(basename "$f" .java); d=$OUT/h/$n; log=$OUT/logs/$n.log
  why=$(skip_reason "$n")
  if [ -n "$why" ]; then echo "skip $n $why" > "$d.result"; return; fi
  mkdir -p "$d"; main=$n; grep -q '^package com.ti.songdu;' "$f" && main=com.ti.songdu.$n
  [ "$n" = PassIntegrationHarness ] && args=("$LUNYU_JSON" "$ZHONGYONG_JSON")
  if javac -encoding UTF-8 -nowarn -cp "$CP" -d "$d" "$f" > "$log" 2>&1 \
     && java -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -cp "$d:$CP" "$main" "${args[@]}" >> "$log" 2>&1
  then echo "pass $n" > "$d.result"; else echo "fail $n" > "$d.result"; fi
}
export OUT CP="$OUT/app:$LIB/json.jar:$SHARED$AJAR"
export -f run_one skip_reason
for f in tools/*/*Harness.java; do
  if [ $# -gt 0 ]; then hit=0; for w in "$@"; do [[ $(basename "$f") == *"$w"* ]] && hit=1; done; [ $hit = 1 ] || continue; fi
  echo "$f"
done > "$OUT/harness.txt"
[ -s "$OUT/harness.txt" ] || { echo "❌ 没有匹配的 harness：$*"; exit 1; }
xargs -P "$(nproc)" -I{} bash -c 'run_one "$1"' _ {} < "$OUT/harness.txt"

want=$(wc -l < "$OUT/harness.txt"); pass=0; skipped=0; done_n=0
for r in "$OUT"/h/*.result; do
  read -r st n why < "$r"; done_n=$((done_n+1))
  case $st in
    pass) pass=$((pass+1)) ;;
    skip) skipped=$((skipped+1)); echo "⏭  $n（$why）" ;;
    *) fail=$((fail+1)); echo "❌ $n，详见 $OUT/logs/$n.log"
       grep -iE 'fail|error|exception|✗|❌' "$OUT/logs/$n.log" | grep -v '^Picked up' | head -5 ;;
  esac
done
[ "$done_n" = "$want" ] || { echo "❌ 应跑 $want 套，只有 $done_n 套有结果"; fail=$((fail+1)); }
echo "harness：过 $pass，败 $fail，跳过 $skipped"

if tools/check_single_writer.sh > "$OUT/logs/single_writer.log" 2>&1; then echo "✅ 单写入口"; else
  cat "$OUT/logs/single_writer.log"; fail=$((fail+1)); fi
[ $fail = 0 ] && echo "全部通过" || { echo "有 $fail 项没过"; exit 1; }
