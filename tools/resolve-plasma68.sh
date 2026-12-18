#!/usr/bin/env bash
# Maintainer-only refresh. The shipped preview consumes desktop/plasma68.lock.
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/k68
for suite in sid experimental; do
    url=https://mirrors.tuna.tsinghua.edu.cn/debian/dists/$suite
    curl -fsSL --retry 2 "$url/InRelease" -o "build/k68/$suite.release"
    curl -fsSL --retry 2 "$url/main/binary-arm64/Packages.xz" -o "build/k68/$suite.xz"
done
# desktop-check authenticates both releases and matches each index digest.
tools/desktop-check.sh plasma68
python3 tools/plasma-manifest.py plasma68
