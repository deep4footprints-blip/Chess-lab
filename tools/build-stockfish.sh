#!/usr/bin/env bash
# Builds Stockfish with the Android NDK and packages it as a native library, the one place Android
# lets an app run a program from. Usage: build-stockfish.sh <arm64-v8a|x86_64> (x86_64 is for the test emulator)
set -euo pipefail
ABI="$1"; TAG="${STOCKFISH_TAG:-sf_17.1}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"; OUT="$ROOT/build-stockfish/$ABI"
case "$ABI" in arm64-v8a) ARCH=armv8 ;; x86_64) ARCH=x86-64 ;; *) echo "unknown ABI $ABI" >&2; exit 1 ;; esac
NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:?NDK not found}}}"
export PATH="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin:$PATH"
if [ ! -x "$OUT/stockfish" ]; then
  mkdir -p "$OUT"; SRC="$(mktemp -d)"
  git clone -q --depth 1 --branch "$TAG" https://github.com/official-stockfish/Stockfish.git "$SRC"
  cd "$SRC/src"; make -j"$(nproc)" net >/dev/null; make -j"$(nproc)" build ARCH=$ARCH COMP=ndk >/dev/null
  llvm-strip stockfish; cp stockfish "$OUT/stockfish"
fi
DEST="$ROOT/app/src/main/jniLibs/$ABI"; mkdir -p "$DEST"; cp "$OUT/stockfish" "$DEST/libstockfish.so"; ls -la "$DEST"
