#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
GO_SRC_DIR="$ROOT_DIR/core/src/main/golang"
OUT_ROOT="$ROOT_DIR/core/build-go"
JNILIBS_ROOT="$ROOT_DIR/core/src/main/jniLibs"
PATCH_FILE="$ROOT_DIR/patches/pidfd_linux_android_disabled.go"

export PATH="/opt/homebrew/bin:/usr/local/bin:$PATH"
export GOPROXY="${GOPROXY:-https://goproxy.cn,direct}"

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [[ -z "${ANDROID_NDK_HOME:-}" && -f "$ROOT_DIR/local.properties" ]]; then
  PROP_SDK="$(grep '^sdk.dir=' "$ROOT_DIR/local.properties" | cut -d'=' -f2- || true)"
  if [[ -n "$PROP_SDK" ]]; then
    SDK_DIR="$PROP_SDK"
  fi
fi
if [[ -z "$SDK_DIR" && -z "${ANDROID_NDK_HOME:-}" ]]; then
  echo "Set sdk.dir in local.properties or export ANDROID_HOME / ANDROID_NDK_HOME." >&2
  exit 1
fi
NDK_VERSION="${NDK_VERSION:-29.0.14206865}"
NDK_DIR="${ANDROID_NDK_HOME:-$SDK_DIR/ndk/$NDK_VERSION}"

TOOLCHAIN_BIN=""
for candidate in "$NDK_DIR"/toolchains/llvm/prebuilt/*/bin; do
  if [[ -d "$candidate" ]]; then
    TOOLCHAIN_BIN="$candidate"
    break
  fi
done

if [[ -z "$TOOLCHAIN_BIN" ]]; then
  echo "ERROR: Android NDK LLVM toolchain not found under $NDK_DIR" >&2
  exit 1
fi

GOROOT_DIR="$(go env GOROOT)"
mkdir -p "$OUT_ROOT"
OVERLAY_JSON="$OUT_ROOT/overlay.json"

cat > "$OVERLAY_JSON" <<EOF
{
  "Replace": {
    "$GOROOT_DIR/src/os/pidfd_linux.go": "$PATCH_FILE"
  }
}
EOF

TARGET_ABIS="${ABIS:-arm64-v8a x86_64}"

# Gradle tracks inputs and both outputs per ABI. Standalone invocations use Go's build cache.
cd "$GO_SRC_DIR"
stage="$(mktemp -d "$OUT_ROOT/mihomo.XXXXXXXX")"
trap 'rm -rf "$stage"' EXIT
"$SCRIPT_DIR/stage-mihomo.sh" "$stage"
for ABI in $TARGET_ABIS; do
  ABI_DIR="$OUT_ROOT/$ABI"
  JNI_ABI_DIR="$JNILIBS_ROOT/$ABI"
  SHARED_PATH="$JNI_ABI_DIR/libmyclash.so"
  HEADER_PATH="$ABI_DIR/libmyclash.h"
  mkdir -p "$ABI_DIR" "$JNI_ABI_DIR"

  case "$ABI" in
    arm64-v8a)
      GOARCH_VAL="arm64"
      GOARM_VAL=""
      CC_BIN="$TOOLCHAIN_BIN/aarch64-linux-android26-clang"
      ;;
    x86_64)
      GOARCH_VAL="amd64"
      GOARM_VAL=""
      CC_BIN="$TOOLCHAIN_BIN/x86_64-linux-android26-clang"
      ;;
    armeabi-v7a)
      GOARCH_VAL="arm"
      GOARM_VAL="7"
      CC_BIN="$TOOLCHAIN_BIN/armv7a-linux-androideabi26-clang"
      ;;
    *)
      echo "ERROR: Unsupported ABI $ABI" >&2
      exit 1
      ;;
  esac

  echo "[myclash-go] Compiling Mihomo v1.19.36 c-shared for $ABI (GOARCH=$GOARCH_VAL)..."
  CGO_ENABLED=1 \
  GOOS=android \
  GOARCH="$GOARCH_VAL" \
  GOARM="$GOARM_VAL" \
  CC="$CC_BIN" \
  CGO_CFLAGS="-O2 -fPIC" \
  CGO_LDFLAGS="-Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,-soname,libmyclash.so" \
  go build \
    -modfile="$stage/android.mod" \
    -overlay "$OVERLAY_JSON" \
    -trimpath \
    -tags "with_gvisor,cmfa" \
    -ldflags="-s -w -buildid=" \
    -buildmode=c-shared \
    -o "$SHARED_PATH" \
    ./cmd/libmyclash
  mv -f "$JNI_ABI_DIR/libmyclash.h" "$HEADER_PATH"
done
