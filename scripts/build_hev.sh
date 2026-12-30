#!/usr/bin/env bash
set -euo pipefail

NDK_DIR=$(ls -d "${ANDROID_HOME}/ndk/"* 2>/dev/null | sort -V | tail -n 1 || true)
if [ -z "${NDK_DIR}" ] || [ ! -x "${NDK_DIR}/ndk-build" ]; then
  echo "Installing Android NDK 26.3.11579264..."
  yes | "${ANDROID_HOME}/cmdline-tools/latest/bin/sdkmanager" "ndk;26.3.11579264" >/dev/null
  NDK_DIR="${ANDROID_HOME}/ndk/26.3.11579264"
fi
echo "Using NDK: ${NDK_DIR}"

WORK_DIR="/tmp/hev_build"
rm -rf "${WORK_DIR}"
mkdir -p "${WORK_DIR}/jni"

git clone --depth 1 --recursive https://github.com/heiher/hev-socks5-tunnel.git "${WORK_DIR}/jni/hev-socks5-tunnel"

cat << 'EOF' > "${WORK_DIR}/jni/Android.mk"
include $(call all-subdir-makefiles)
EOF

cat << 'EOF' > "${WORK_DIR}/jni/Application.mk"
APP_ABI := arm64-v8a
APP_PLATFORM := android-24
APP_OPTIM := release
EOF

"${NDK_DIR}/ndk-build" \
  -C "${WORK_DIR}" \
  PKGNAME=com/haider/vpn/core \
  CLSNAME=TProxyService \
  ENABLE_JNI=1 \
  -j"$(nproc)"

mkdir -p app/src/main/jniLibs/arm64-v8a
cp "${WORK_DIR}/libs/arm64-v8a/libhev-socks5-tunnel.so" app/src/main/jniLibs/arm64-v8a/
ls -lh app/src/main/jniLibs/arm64-v8a/
