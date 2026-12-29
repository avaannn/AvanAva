#!/usr/bin/env bash
# Build avanava-1.6-universal.apk without Gradle: cargo (Rust staticlib per ABI)
# + NDK clang (JNI .so per ABI) + aapt2/javac/d8/zipalign/apksigner.
# Universal: arm64-v8a + armeabi-v7a + x86_64 + x86 in one APK.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
BASE="$(dirname "$ROOT")"
TC="$BASE/toolchain"
export JAVA_HOME="$TC/jdk"
export RUSTUP_HOME="$TC/rustup" CARGO_HOME="$TC/cargo"
export PATH="$JAVA_HOME/bin:$CARGO_HOME/bin:$PATH"
SDK="$TC/android-sdk"
NDK="$(ls -d "$TC"/android-ndk-r* 2>/dev/null | grep -v '\.zip$' | sort -V | tail -1)"
BT="$(ls -d "$SDK"/build-tools/* | sort -V | tail -1)"
PLATFORM="$SDK/platforms/android-34/android.jar"
API=26
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
OUT="$ROOT/build"
mkdir -p "$OUT" "$ROOT/app/src/main/assets"
cp -n "$BASE/repo/models/fa.tzf.gz" "$ROOT/app/src/main/assets/" 2>/dev/null || true
cp -n "$BASE/repo/models/en.tzf.gz" "$ROOT/app/src/main/assets/" 2>/dev/null || true
[ -f "$ROOT/app/src/main/assets/silero_vad.onnx.gz" ] || \
  curl -sL -o "$ROOT/app/src/main/assets/silero_vad.onnx.gz" \
  https://raw.githubusercontent.com/dkaraush/tinyasr/main/models/silero_vad.onnx.gz

# abi:rust-target:clang-prefix
ABIS=(
  "arm64-v8a:aarch64-linux-android:aarch64-linux-android"
  "armeabi-v7a:armv7-linux-androideabi:armv7a-linux-androideabi"
  "x86_64:x86_64-linux-android:x86_64-linux-android"
  "x86:i686-linux-android:i686-linux-android"
)
cd "$BASE/repo"
mkdir -p .cargo
: > .cargo/config.toml
for entry in "${ABIS[@]}"; do
  IFS=: read -r abi target prefix <<<"$entry"
  cat >> .cargo/config.toml <<EOF
[target.$target]
linker = "$BIN/${prefix}${API}-clang"
EOF
done
for entry in "${ABIS[@]}"; do
  IFS=: read -r abi target prefix <<<"$entry"
  echo "== $abi ($target)"
  if [ "$abi" = "armeabi-v7a" ]; then
    # tinyasr ARM kernels use NEON + d16-d31 (VFPv4); enable explicitly.
    RUSTFLAGS="-C target-feature=+neon,+vfp4" cargo build --release --features c-api --target "$target"
  else
    cargo build --release --features c-api --target "$target"
  fi
  mkdir -p "$OUT/lib/$abi"
  # 16KB page alignment for 64-bit; harmless flag for 32-bit too
  "$BIN/${prefix}${API}-clang++" -O2 -fPIC -shared -static-libstdc++ \
    -Wl,-z,max-page-size=16384 \
    -I"$BASE/repo/include" \
    "$ROOT/app/src/main/cpp/jni_bridge.cpp" \
    "target/$target/release/libtinyasr.a" -llog -landroid -lm -ldl \
    -o "$OUT/lib/$abi/libtinyasrfa.so"
  "$BIN/llvm-strip" "$OUT/lib/$abi/libtinyasrfa.so"
done

cd "$OUT"
"$BT/aapt2" compile --dir "$ROOT/app/src/main/res" -o res.zip
rm -rf gen && mkdir -p gen
"$BT/aapt2" link -o unsigned.apk -I "$PLATFORM" \
  --manifest "$ROOT/app/src/main/AndroidManifest.xml" \
  -A "$ROOT/app/src/main/assets" \
  --java gen \
  --min-sdk-version $API --target-sdk-version 34 \
  --version-code 11 --version-name 1.6 res.zip
rm -rf classes dex && mkdir -p classes dex
javac -encoding UTF-8 -source 17 -target 17 -cp "$PLATFORM" -d classes \
  $(find "$ROOT/app/src/main/java" -name '*.java') \
  $(find gen -name '*.java')
"$BT/d8" --lib "$PLATFORM" --min-api $API --output dex \
  $(find classes -name '*.class')
cp unsigned.apk packaged.apk
(cd dex && zip -q ../packaged.apk classes.dex)
for entry in "${ABIS[@]}"; do
  IFS=: read -r abi target prefix <<<"$entry"
  (cd "$OUT" && zip -q -0 packaged.apk "lib/$abi/libtinyasrfa.so")
done
"$BT/zipalign" -f -p 16 packaged.apk aligned.apk
mkdir -p "$HOME/workspace/your_files/tinyasr-fa" \
  "$HOME/workspace/goals/persian-tinyasr-android-app/files"
"$BT/apksigner" sign --ks "$OUT/debug.keystore" --ks-pass pass:android \
  --out "$HOME/workspace/your_files/tinyasr-fa/avanava-1.6-universal.apk" aligned.apk
"$BT/apksigner" verify --verbose "$HOME/workspace/your_files/tinyasr-fa/avanava-1.6-universal.apk"
cp "$HOME/workspace/your_files/tinyasr-fa/avanava-1.6-universal.apk" \
  "$HOME/workspace/goals/persian-tinyasr-android-app/files/avanava-1.6-universal.apk"
ls -lh "$HOME/workspace/your_files/tinyasr-fa/avanava-1.6-universal.apk"
