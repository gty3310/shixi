#!/bin/bash
# 手动构建管线（本机 Gradle 守护进程 IPC 被沙箱拦截，故用 SDK build-tools 直连构建）
# 产物与 Gradle assembleDebug 等价：debug 签名的可安装 APK
set -e
cd "$(dirname "$0")"

# JDK 17 若装在 workspace 持久目录，自动加入 PATH（系统 PATH 无 java 时靠它）
if [ -d "$HOME/workspace/tools/jdk17/bin" ]; then
  export PATH="$HOME/workspace/tools/jdk17/bin:$PATH"
fi

SDK=${ANDROID_HOME:-$HOME/workspace/tools/android-sdk}
BT=$SDK/build-tools/34.0.0
AJAR=$SDK/platforms/android-34/android.jar
SRC=app/src/main
B=build/manual

# 签名钥匙预检（fail-fast）：开工先查钥匙在不在、指纹记录在不在，缺一立即退出。
# 绝不自动生成新钥匙——换钥匙等于所有已装用户无法更新、只能卸载重装（见 WORKFLOW.md「签名钥匙」）。
KS=$HOME/workspace/tools/debug.keystore
if [ ! -f "$KS" ]; then
  echo "❌ 签名钥匙不存在：$KS" >&2
  echo "   请向所有者索取钥匙文件（母本在 Drive 项目备份文件夹，取法同 store_token.txt），放回上述路径再构建。" >&2
  exit 1
fi
EXPECTED_FP=$(grep 'SHA-256 指纹' WORKFLOW.md | grep -oE '([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}' | head -1 | tr -d ':' | tr 'A-F' 'a-f')
if [ -z "$EXPECTED_FP" ]; then
  echo "❌ WORKFLOW.md 里没找到签名证书 SHA-256 指纹记录，无法核对钥匙；先补记录再构建。" >&2
  exit 1
fi

rm -rf $B
mkdir -p $B/gen $B/classes $B/dex

echo "[0/6] shared（安卓与苹果共用的 Kotlin 模块，见 docs/kmp/）"
tools/kmp/build_shared.sh > $B/shared.log 2>&1 || { tail -40 $B/shared.log >&2; echo "❌ shared 模块没编过" >&2; exit 1; }
SHARED_JARS=$(find shared/build/app-libs -name '*.jar' | sort)
SHARED_CP=$(echo "$SHARED_JARS" | tr '\n' ':')

echo "[1/6] aapt2 compile"
$BT/aapt2 compile --dir $SRC/res -o $B/compiled.zip

echo "[2/6] aapt2 link"
$BT/aapt2 link -o $B/base.apk -I $AJAR \
  --manifest $SRC/AndroidManifest.xml \
  --java $B/gen \
  -A $SRC/assets \
  --min-sdk-version 26 --target-sdk-version 34 \
  --version-code 84 --version-name 1.53.1 \
  $B/compiled.zip

echo "[2.5/6] gen BuildInfo（构建提交短号：从 git HEAD 注入，不手写）"
GIT_SHORT=$(git rev-parse --short HEAD 2>/dev/null || echo unknown)
mkdir -p $B/gen/com/ti/songdu
cat > $B/gen/com/ti/songdu/BuildInfo.java <<EOF
package com.ti.songdu;
// 构建时由 build-manual.sh 生成；源文件在 build 目录内，永不提交。
public final class BuildInfo {
    public static final String VERSION_NAME = "1.53.1";
    public static final int VERSION_CODE = 84;
    public static final String GIT_SHORT = "$GIT_SHORT";
    private BuildInfo() {}
}
EOF

echo "[2.5/6] gen StoreSecrets（书库令牌：只进 build 目录，永不入库）"
if [ -f store_token.txt ]; then
  TOK=$(tr -d '[:space:]' < store_token.txt | tr -d '"\\')
else
  TOK=""
fi
mkdir -p $B/gen/com/ti/songdu
cat > $B/gen/com/ti/songdu/StoreSecrets.java <<EOF
package com.ti.songdu;
// 构建时由 build-manual.sh 从 store_token.txt 生成；源文件在 build 目录内，永不提交。
public final class StoreSecrets {
    public static final String GITEE_TOKEN = "$TOK";
    private StoreSecrets() {}
}
EOF

echo "[2.6/6] gen AiChatSecrets（AI 记遍数 publishable key：只进 build 目录，永不入库）"
if [ -f ai_chat_key.txt ]; then
  AKEY=$(tr -d '[:space:]' < ai_chat_key.txt | tr -d '"\\')
else
  AKEY=""
fi
cat > $B/gen/com/ti/songdu/AiChatSecrets.java <<EOF
package com.ti.songdu;
// 构建时由 build-manual.sh 从 ai_chat_key.txt 生成；源文件在 build 目录内，永不提交。
public final class AiChatSecrets {
    public static final String SUPABASE_PUBLISHABLE_KEY = "$AKEY";
    private AiChatSecrets() {}
}
EOF

echo "[3/6] javac"
find $SRC/java $B/gen -name '*.java' > $B/sources.txt
javac --release 8 -encoding UTF-8 -cp "$SHARED_CP$AJAR" -d $B/classes @$B/sources.txt

echo "[4/6] d8"
(cd $B/classes && jar cf ../classes.jar .)
# 34.0.0 自带的 d8 读不懂新版 Kotlin 的元数据，用固定版本的 R8（钉死 sha256）
R8=build/r8-9.6.3.jar
R8_SHA=1b6a1ae2e088c7821256c71e1e5df7b0d0b1e4ed397bede779bfe116754895ac
[ -s $R8 ] || curl -fsSL --retry 3 -o $R8 https://dl.google.com/dl/android/maven2/com/android/tools/r8/9.6.3/r8-9.6.3.jar
echo "$R8_SHA  $R8" | sha256sum -c --quiet || { echo "❌ R8 校验不符，删掉 $R8 重来" >&2; exit 1; }
java -cp $R8 com.android.tools.r8.D8 --min-api 26 --lib $AJAR --output $B/dex $B/classes.jar $SHARED_JARS

echo "[5/6] package + zipalign"
cp $B/base.apk $B/unsigned.apk
(cd $B/dex && zip -q ../unsigned.apk classes*.dex)
# v1.16.0 识读原生库（sherpa-onnx JNI＋onnxruntime，仅 arm64-v8a）：
# 由 fetch-asr-deps.sh 拉到 asr-libs/（不入 git）；缺了也能构建出包，
# 但识读功能会在启动时报错——构建日志明确警告，不许静默出残缺包。
mkdir -p $B/nativelib/lib/arm64-v8a
if [ -f asr-libs/arm64-v8a/libsherpa-onnx-jni.so ] && [ -f asr-libs/arm64-v8a/libonnxruntime.so ]; then
  cp asr-libs/arm64-v8a/libsherpa-onnx-jni.so asr-libs/arm64-v8a/libonnxruntime.so $B/nativelib/lib/arm64-v8a/
  (cd $B/nativelib && zip -q ../unsigned.apk lib/arm64-v8a/libsherpa-onnx-jni.so lib/arm64-v8a/libonnxruntime.so)
  echo "    native libs 打入 APK（lib/arm64-v8a/）"
else
  echo "    ⚠️ 警告：asr-libs/arm64-v8a/*.so 缺失，本包识读功能不可用！先跑 ./fetch-asr-deps.sh"
fi
$BT/zipalign -f -p 4 $B/unsigned.apk $B/aligned.apk

echo "[6/6] sign (fixed key, prechecked)"
$BT/apksigner sign --ks "$KS" --ks-key-alias androiddebugkey \
  --ks-pass pass:android --key-pass pass:android \
  --out $B/songdu-player.apk $B/aligned.apk

echo "[6.5/6] verify signer fingerprint"
ACTUAL_FP=$($BT/apksigner verify --print-certs $B/songdu-player.apk | grep 'SHA-256 digest' | head -1 | grep -oE '[0-9a-fA-F]{64}' | tr 'A-F' 'a-f')
if [ "$ACTUAL_FP" != "$EXPECTED_FP" ]; then
  echo "❌ 产物证书指纹与 WORKFLOW.md 记录不符，拒绝出包（包已签出但不交付）。" >&2
  echo "   记录：$EXPECTED_FP" >&2
  echo "   实际：$ACTUAL_FP" >&2
  exit 1
fi
echo "    证书指纹与 WORKFLOW.md 记录一致"

cp $B/songdu-player.apk $HOME/workspace/your_files/songdu-player.apk
echo "DONE: $B/songdu-player.apk"
