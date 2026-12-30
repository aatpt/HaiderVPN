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

python3 - << 'PYEOF'
import re
from pathlib import Path

jni = Path("/tmp/hev_build/jni/hev-socks5-tunnel/src/hev-jni.c")
assert jni.exists(), f"Missing {jni}"
txt = jni.read_text(encoding="utf-8")
txt, count = re.subn(
    r'FindClass\s*\([^;]+;',
    'FindClass (env, "com/haider/vpn/core/TProxyService");',
    txt,
)
assert count >= 1, "FindClass call not found in hev-jni.c"
jni.write_text(txt, encoding="utf-8")
for line in txt.splitlines():
    if "FindClass" in line:
        print("PATCHED JNI LINE:", line.strip())
PYEOF

cat << 'MK' > "${WORK_DIR}/jni/Android.mk"
include $(call all-subdir-makefiles)
MK

cat << 'MK' > "${WORK_DIR}/jni/Application.mk"
APP_ABI := arm64-v8a
APP_PLATFORM := android-24
APP_OPTIM := release
MK

"${NDK_DIR}/ndk-build" \
  -C "${WORK_DIR}" \
  ENABLE_JNI=1 \
  PKGNAME=com/haider/vpn/core \
  CLSNAME=TProxyService \
  -j"$(nproc)"

mkdir -p app/src/main/jniLibs/arm64-v8a
cp "${WORK_DIR}/libs/arm64-v8a/libhev-socks5-tunnel.so" app/src/main/jniLibs/arm64-v8a/
ls -lh app/src/main/jniLibs/arm64-v8a/

strings app/src/main/jniLibs/arm64-v8a/libhev-socks5-tunnel.so | grep -F "com/haider/vpn/core/TProxyService"
echo "JNI_CLASS_VERIFIED_OK"
