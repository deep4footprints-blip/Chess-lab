#!/usr/bin/env bash
# Builds Stockfish for Android arm64 (armv8, NEON) with the NDK and installs it as a native library.
# The binary is NOT committed to git (see .gitignore); CI builds it from the official source tag.
set -euo pipefail

TAG="${STOCKFISH_TAG:-sf_17.1}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WORK="$ROOT/build-stockfish"
DEST="$ROOT/app/src/main/jniLibs/arm64-v8a"

NDK="${ANDROID_NDK_LATEST_HOME:-${ANDROID_NDK_ROOT:-${ANDROID_NDK_HOME:-}}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  echo "Android NDK not found. Set ANDROID_NDK_LATEST_HOME or ANDROID_NDK_ROOT." >&2
  exit 1
fi
BIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
export PATH="$BIN:$PATH"

if [ ! -x "$WORK/stockfish" ]; then
  rm -rf "$WORK"
  mkdir -p "$WORK"
  git clone --depth 1 --branch "$TAG" https://github.com/official-stockfish/Stockfish.git "$WORK/src"
  cd "$WORK/src/src"
  make -j"$(nproc)" net                      # downloads the NNUE networks that get embedded in the binary
  make -j"$(nproc)" build ARCH=armv8 COMP=ndk
  llvm-strip stockfish
  cp stockfish "$WORK/stockfish"
fi

# Validate before we package it: right architecture and plausible size (embedded nets are tens of MB).
readelf -h "$WORK/stockfish" | grep -q "AArch64" || { echo "stockfish is not an AArch64 binary" >&2; readelf -h "$WORK/stockfish" >&2; exit 1; }
SIZE=$(stat -c %s "$WORK/stockfish")
[ "$SIZE" -gt 5000000 ] || { echo "stockfish binary is suspiciously small ($SIZE bytes)" >&2; exit 1; }

mkdir -p "$DEST"
cp "$WORK/stockfish" "$DEST/libstockfish.so"
sha256sum "$DEST/libstockfish.so"
echo "Installed $DEST/libstockfish.so ($SIZE bytes, Stockfish $TAG)"
