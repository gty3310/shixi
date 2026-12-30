#!/usr/bin/env bash
# 打 shared 模块：给安卓用的 jar（shared/build/app-libs/）；加 --ios 时另把同一份
# 代码按苹果目标编一遍（Linux 上只编到 klib，足以查出 commonMain 里混进了 java.*）。
set -euo pipefail
cd "$(dirname "$0")/../../shared"
tasks=(appLibs)
[ "${1:-}" = "--ios" ] && tasks+=(jvmTest compileKotlinIosArm64)
./gradlew --console=plain "${tasks[@]}"
