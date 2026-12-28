#!/usr/bin/env bash
set -Eeuo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CONFIG_FILE="$ROOT_DIR/ffmpeg-runtime/ffmpeg.properties"
BUILD_ROOT="$ROOT_DIR/build/ffmpeg"
DOWNLOAD_DIR="$BUILD_ROOT/downloads"
SOURCE_DIR="$BUILD_ROOT/source"
INSTALL_DIR="$BUILD_ROOT/install"
OUTPUT_LIB_DIR="$BUILD_ROOT/android/arm64-v8a/lib"
TOOLCHAIN_VERSION="27.3.13750724"

fail() {
  echo "::error::$*" >&2
  exit 1
}

require_nonempty_file() {
  [[ -f "$1" && -s "$1" ]] || fail "Required output is missing or empty: $1"
}

read_property() {
  local key="$1"
  local value
  value="$(sed -n "s/^$key=//p" "$CONFIG_FILE" | tail -n 1)"
  [[ -n "$value" ]] || fail "Missing property '$key' in $CONFIG_FILE"
  printf '%s' "$value"
}

require_nonempty_file "$CONFIG_FILE"
FFMPEG_VERSION="$(read_property version)"
SOURCE_URL="$(read_property source_url)"
SOURCE_SHA256="$(read_property source_sha256)"
LICENSE_PROFILE="$(read_property license_profile)"
SIGNING_FINGERPRINT="$(read_property release_signing_fingerprint)"
TARGET_ABI="$(read_property android_abi)"
ANDROID_API="$(read_property android_api)"

[[ "$FFMPEG_VERSION" =~ ^[0-9]+\.[0-9]+([.][0-9]+)?$ ]] || fail "Invalid FFmpeg version: $FFMPEG_VERSION"
[[ "$SOURCE_SHA256" =~ ^[a-fA-F0-9]{64}$ ]] || fail "Invalid FFmpeg source SHA-256."
[[ "$TARGET_ABI" == "arm64-v8a" ]] || fail "Only the product ABI arm64-v8a is supported; got $TARGET_ABI."
[[ "$ANDROID_API" =~ ^[0-9]+$ ]] || fail "Invalid Android API level: $ANDROID_API"
[[ "$LICENSE_PROFILE" == "LGPL-2.1-or-later" ]] || fail "This build profile only permits LGPL-2.1-or-later."
[[ "$SIGNING_FINGERPRINT" =~ ^[A-Fa-f0-9]{40}$ ]] || fail "Invalid FFmpeg release signing fingerprint."

NDK_ROOT="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-$ANDROID_HOME/ndk/$TOOLCHAIN_VERSION}}"
TOOLCHAIN="$NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64"
BIN="$TOOLCHAIN/bin"
SYSROOT="$TOOLCHAIN/sysroot"
CC="$BIN/aarch64-linux-android${ANDROID_API}-clang"
CXX="$BIN/aarch64-linux-android${ANDROID_API}-clang++"

[[ -x "$CC" ]] || fail "Android ARM64 clang is missing: $CC"
[[ -x "$BIN/llvm-ar" && -x "$BIN/llvm-ranlib" && -x "$BIN/llvm-strip" && -x "$BIN/llvm-nm" ]] || fail "Pinned NDK LLVM binutils are incomplete."
[[ -d "$SYSROOT" ]] || fail "Android NDK sysroot is missing: $SYSROOT"

mkdir -p "$DOWNLOAD_DIR" "$BUILD_ROOT" "$OUTPUT_LIB_DIR"
ARCHIVE="$DOWNLOAD_DIR/ffmpeg-$FFMPEG_VERSION.tar.xz"
SIGNATURE="$ARCHIVE.asc"
KEY_FILE="$DOWNLOAD_DIR/ffmpeg-release-key.asc"

if [[ ! -s "$ARCHIVE" ]]; then
  curl --fail --location --retry 3 --retry-all-errors --connect-timeout 20 "$SOURCE_URL" --output "$ARCHIVE"
fi
require_nonempty_file "$ARCHIVE"
printf '%s  %s\n' "$SOURCE_SHA256" "$ARCHIVE" | sha256sum --check --strict || fail "FFmpeg source SHA-256 verification failed."

if [[ ! -s "$SIGNATURE" ]]; then
  curl --fail --location --retry 3 --retry-all-errors --connect-timeout 20 "$SOURCE_URL.asc" --output "$SIGNATURE"
fi
require_nonempty_file "$SIGNATURE"
if [[ ! -s "$KEY_FILE" ]]; then
  curl --fail --location --retry 3 --retry-all-errors --connect-timeout 20 https://ffmpeg.org/ffmpeg-devel.asc --output "$KEY_FILE"
fi
require_nonempty_file "$KEY_FILE"

GNUPGHOME="$BUILD_ROOT/gnupg"
mkdir -p "$GNUPGHOME"
chmod 700 "$GNUPGHOME"
export GNUPGHOME
gpg --batch --import "$KEY_FILE"
ACTUAL_FINGERPRINT="$(gpg --batch --with-colons --fingerprint "$SIGNING_FINGERPRINT" | awk -F: '$1 == "fpr" {print toupper($10); exit}')"
[[ "$ACTUAL_FINGERPRINT" == "${SIGNING_FINGERPRINT^^}" ]] || fail "FFmpeg release key fingerprint mismatch: ${ACTUAL_FINGERPRINT:-missing}"
gpg --batch --verify "$SIGNATURE" "$ARCHIVE" || fail "FFmpeg upstream PGP signature verification failed."

rm -rf "$SOURCE_DIR" "$INSTALL_DIR"
mkdir -p "$SOURCE_DIR" "$INSTALL_DIR"
tar --extract --xz --file "$ARCHIVE" --directory "$SOURCE_DIR" --strip-components=1 --no-same-owner --no-same-permissions
for required_source_file in configure LICENSE.md COPYING.LGPLv2.1 CREDITS; do
  require_nonempty_file "$SOURCE_DIR/$required_source_file"
done

pushd "$SOURCE_DIR" >/dev/null
CONFIGURE_ARGS=(
  "--prefix=$INSTALL_DIR"
  "--target-os=android"
  "--arch=aarch64"
  "--cpu=armv8-a"
  "--enable-cross-compile"
  "--cc=$CC"
  "--cxx=$CXX"
  "--ar=$BIN/llvm-ar"
  "--ranlib=$BIN/llvm-ranlib"
  "--strip=$BIN/llvm-strip"
  "--nm=$BIN/llvm-nm"
  "--sysroot=$SYSROOT"
  "--enable-shared"
  "--disable-static"
  "--disable-programs"
  "--disable-doc"
  "--disable-debug"
  "--disable-autodetect"
  "--disable-gpl"
  "--disable-version3"
  "--disable-nonfree"
  "--disable-avdevice"
  "--enable-pic"
  "--extra-cflags=-fPIC"
  "--extra-ldflags=-Wl,-z,max-page-size=16384"
)
printf '%s\n' "${CONFIGURE_ARGS[@]}" > "$BUILD_ROOT/configure-args.txt"
./configure "${CONFIGURE_ARGS[@]}" 2>&1 | tee "$BUILD_ROOT/configure.log"
CONFIG_HEADER="$SOURCE_DIR/config.h"
require_nonempty_file "$CONFIG_HEADER"
for disabled_feature in GPL VERSION3 NONFREE; do
  if ! grep -Eq "^#define CONFIG_${disabled_feature} 0$" "$CONFIG_HEADER"; then
    fail "FFmpeg configure did not disable CONFIG_${disabled_feature}; refusing a non-LGPL-only build."
  fi
done
make -j"$(nproc)" 2>&1 | tee "$BUILD_ROOT/build.log"
make install 2>&1 | tee "$BUILD_ROOT/install.log"
popd >/dev/null

mkdir -p "$OUTPUT_LIB_DIR"
rm -f "$OUTPUT_LIB_DIR"/*.so*
for library in avcodec avformat avutil avfilter swscale swresample; do
  # FFmpeg 9.1 的 Android install target 產生未帶版本尾碼的實體 .so。
  # 明確要求唯一、非空的 ELF 檔案，不把缺檔誤判成成功。
  source_library="$INSTALL_DIR/lib/lib${library}.so"
  require_nonempty_file "$source_library"
  destination="$OUTPUT_LIB_DIR/lib${library}.so"
  install -m 0644 "$source_library" "$destination"
  require_nonempty_file "$destination"
  machine="$(readelf -h "$destination" | sed -n 's/^[[:space:]]*Machine:[[:space:]]*//p')"
  [[ "$machine" == "AArch64" ]] || fail "Wrong ELF machine in $destination: $machine"
  patchelf --set-soname "lib${library}.so" "$destination"
done

# 將 FFmpeg 內部 DT_NEEDED 改用穩定名稱，升級時不把主版本號洩漏到 CMake/JNI。
for library in "$OUTPUT_LIB_DIR"/*.so; do
  while IFS= read -r needed; do
    case "$needed" in
      libavcodec.so.*|libavformat.so.*|libavutil.so.*|libavfilter.so.*|libswscale.so.*|libswresample.so.*)
        stable_name="${needed%%.so.*}.so"
        patchelf --replace-needed "$needed" "$stable_name" "$library"
        ;;
    esac
  done < <(patchelf --print-needed "$library")
done

for library in "$OUTPUT_LIB_DIR"/*.so; do
  require_nonempty_file "$library"
  soname="$(patchelf --print-soname "$library")"
  [[ "$soname" == "$(basename "$library")" ]] || fail "Unstable FFmpeg SONAME in $library: $soname"
  readelf -h "$library" | grep -Fq 'AArch64' || fail "Non-ARM64 FFmpeg library: $library"
done

for header in libavcodec/avcodec.h libavformat/avformat.h libavutil/avutil.h libavfilter/avfilter.h libswscale/swscale.h libswresample/swresample.h; do
  require_nonempty_file "$INSTALL_DIR/include/$header"
done

mkdir -p "$BUILD_ROOT/notices"
for notice in LICENSE.md COPYING.LGPLv2.1 CREDITS; do
  require_nonempty_file "$SOURCE_DIR/$notice"
  install -m 0644 "$SOURCE_DIR/$notice" "$BUILD_ROOT/notices/$notice"
  require_nonempty_file "$BUILD_ROOT/notices/$notice"
done
cp "$ARCHIVE" "$BUILD_ROOT/ffmpeg-source-$FFMPEG_VERSION.tar.xz"
printf 'version=%s\nsource_sha256=%s\nlicense_profile=%s\nabi=%s\nandroid_api=%s\n' \
  "$FFMPEG_VERSION" "$SOURCE_SHA256" "$LICENSE_PROFILE" "$TARGET_ABI" "$ANDROID_API" > "$BUILD_ROOT/provenance.properties"
require_nonempty_file "$BUILD_ROOT/provenance.properties"

library_count="$(find "$OUTPUT_LIB_DIR" -maxdepth 1 -type f -name '*.so' | wc -l)"
[[ "$library_count" -eq 6 ]] || fail "Expected 6 FFmpeg shared libraries, found $library_count."
echo "FFmpeg $FFMPEG_VERSION ARM64 shared-library build completed."
echo "Output: $OUTPUT_LIB_DIR ($library_count libraries)"
sha256sum "$OUTPUT_LIB_DIR"/*.so
