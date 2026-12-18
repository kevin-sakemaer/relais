#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SRC_DIR="$ROOT_DIR/native/relais-vpx"
OUT_DIR="$ROOT_DIR/desktop/build/relais-vpx-resources/natives/linux-x86_64"
mkdir -p "$OUT_DIR"

podman run --rm \
  -v "$SRC_DIR:/src:Z" \
  -v "$OUT_DIR:/out:Z" \
  docker.io/library/ubuntu:24.04 \
  bash -c '
    set -euo pipefail
    apt-get update -qq
    DEBIAN_FRONTEND=noninteractive apt-get install -y -qq gcc cmake pkg-config libvpx-dev openjdk-17-jdk-headless >/dev/null
    export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64
    rm -rf /tmp/build && mkdir -p /tmp/build
    cmake -S /src -B /tmp/build -DCMAKE_BUILD_TYPE=Release
    cmake --build /tmp/build -j"$(nproc)"
    cp /tmp/build/librelais_vpx.so /out/librelais_vpx.so
    ls -lh /out/librelais_vpx.so
  '
