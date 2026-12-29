#!/usr/bin/env bash
# Build avanava-1.5.apk without Gradle: cargo (Rust staticlib) + NDK clang (JNI .so)
# + aapt2 / javac / d8 / zipalign / apksigner from Android build-tools.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
BASE="$(dirname "$ROOT")"                 # ~/workspace/tinyasr-fa
TC="$BASE/toolchain"
export JAVA_HOME="$TC/jdk"
export RUSTUP_HOME="$TC/rustup" CARGO_HOME="$TC/cargo"
export PATH="$JAVA_HOME/bin:$CARGO_HOME/bin:$PATH"
SDK="$TC/android-sdk"
NDK="$(ls -d "$TC"/android-ndk-r* 2>/dev/null | grep -v '\.zip$' | sort -V | tail -1)"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
PLATFORM="$SDK/platforms/android-34/android.jar"
API=26
TARGET=aarch64-linux-android
CLANG="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android${API}-clang"
CLANGXX="${CLANG}++"
OUT="$ROOT/build"
mkdir -p "$OUT" "$ROOT/app/src/main/assets" "$OUT/lib/arm64-v8a"

# 1. Assets: Persian + English models + Silero VAD (gzipped, extracted on
# first run). English model is upstream models/en-ru-uk.tzf.gz (the model
# whose benchmark row is English/Russian/Ukrainian), bundled as en.tzf.gz;
# SHA-256 5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53.
cp -n "$BASE/repo/models/fa.tzf.gz" "$ROOT/app/src/main/assets/" 2>/dev/null || true
cp -n "$BASE/repo/models/en.tzf.gz" "$ROOT/app/src/main/assets/" 2>/dev/null || true
[ -f "$ROOT/app/src/main/assets/silero_vad.onnx.gz" ] || \
  curl -sL -o "$ROOT/app/src/main/assets/silero_vad.onnx.gz" \
  https://raw.githubusercontent.com/dkaraush/tinyasr/main/models/silero_vad.onnx.gz

# 2. Rust static library for arm64 Android
cd "$BASE/repo"
mkdir -p .cargo
cat > .cargo/config.toml <<EOF
[target.$TARGET]
linker = "$CLANG"
EOF
cargo build --release --features c-api --target $TARGET
cp "target/$TARGET/release/libtinyasr.a" "$OUT/"

# 3. JNI shared library
"$CLANGXX" -O2 -fPIC -shared -static-libstdc++ -Wl,-z,max-page-size=16384 \
  -I"$BASE/repo/include" \
  "$ROOT/app/src/main/cpp/jni_bridge.cpp" \
  "$OUT/libtinyasr.a" -llog -landroid -lm -ldl \
  -o "$OUT/lib/arm64-v8a/libtinyasrfa.so"
"$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-strip" \
  "$OUT/lib/arm64-v8a/libtinyasrfa.so"

# 4. Resources + manifest
cd "$OUT"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o res.zip
rm -rf gen && mkdir -p gen
"$BT/aapt2" link -o unsigned.apk -I "$PLATFORM" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  -A "$ROOT/app/src/main/assets" \
  --java gen \
  --min-sdk-version $API --target-sdk-version 34 \
  --version-code 10 --version-name 1.5 res.zip

# 5. Java -> dex
rm -rf classes dex
mkdir -p classes dex
javac -encoding UTF-8 -source 17 -target 17 -cp "$PLATFORM" -d classes \
  $(find "$ROOT/app/src/main/java" -name '*.java') \
  $(find gen -name '*.java')
"$BT/d8" --lib "$PLATFORM" --min-api $API --output dex \
  $(find classes -name '*.class')

# 6. Package, align, sign (debug key)
cp unsigned.apk packaged.apk
(cd dex && zip -q ../packaged.apk classes.dex)
(cd "$OUT" && zip -q -0 packaged.apk lib/arm64-v8a/libtinyasrfa.so)
"$BT/zipalign" -f -p 16 packaged.apk aligned.apk
if [ ! -f "$OUT/debug.keystore" ]; then
  keytool -genkeypair -keystore "$OUT/debug.keystore" -storepass android \
    -alias androiddebugkey -keypass android -keyalg RSA -keysize 2048 \
    -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
fi
mkdir -p "$HOME/workspace/your_files/tinyasr-fa"
"$BT/apksigner" sign --ks "$OUT/debug.keystore" --ks-pass pass:android \
  --out "$HOME/workspace/your_files/tinyasr-fa/avanava-1.5.apk" aligned.apk
"$BT/apksigner" verify --verbose "$HOME/workspace/your_files/tinyasr-fa/avanava-1.5.apk"
mkdir -p "$HOME/workspace/goals/persian-tinyasr-android-app/files"
cp "$HOME/workspace/your_files/tinyasr-fa/avanava-1.5.apk" \
  "$HOME/workspace/goals/persian-tinyasr-android-app/files/avanava-1.5.apk"
ls -lh "$HOME/workspace/your_files/tinyasr-fa/avanava-1.5.apk"
