#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

# Clear stale AGP incremental resource proto caches after multi-branch switches to prevent
# InvalidProtocolBufferException in :app:shrinkReleaseRes while keeping Kotlin/DEX caches warm.
rm -rf \
    app/build/intermediates/converted_linked_resources_to_proto \
    app/build/intermediates/shrunk_resources_binary_format \
    app/build/intermediates/shrunk_processed_res

./gradlew :app:assembleRelease --console=plain "$@"

APK_PATH="app/build/outputs/apk/release/app-release.apk"
if [ ! -f "$APK_PATH" ]; then
    echo "Expected release APK missing at $APK_PATH" >&2
    exit 1
fi

SDK_DIR="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK_DIR" ] && [ -f "local.properties" ]; then
    SDK_DIR="$(sed -n 's/^sdk\.dir=//p' local.properties | head -n1 | tr -d '\r')"
fi

if [ -n "$SDK_DIR" ] && [ -d "$SDK_DIR/build-tools" ]; then
    BUILD_TOOLS="$(find "$SDK_DIR/build-tools" -maxdepth 1 -mindepth 1 | sort -V | tail -n1)"
    if [ -n "$BUILD_TOOLS" ] && [ -x "$BUILD_TOOLS/aapt2" ]; then
        "$BUILD_TOOLS/aapt2" dump badging "$APK_PATH" | head -n 5
    fi
    if [ -n "$BUILD_TOOLS" ] && [ -x "$BUILD_TOOLS/apksigner" ]; then
        "$BUILD_TOOLS/apksigner" verify --print-certs "$APK_PATH"
    fi
fi
