#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/termux
layer=48fb00926fe468d83ca04ee6775f36350d17e0f328dfcb03aadb5de0c52ae3f6
if [[ ! -f build/trixie-oci/$layer ]]; then
  skopeo --override-arch arm64 copy docker://docker.io/library/debian@sha256:65d15c0ac2dd6639a130a05ffaf36b9d60697ef8d07125d79aecaaa9871bc97b dir:build/trixie-oci
fi
for m in terminal-view terminal-emulator; do
  if [[ ! -f build/termux/$m.aar ]]; then
    curl -fLsS --retry 2 "https://jitpack.io/com/termux/termux-app/$m/0.118.0/$m-0.118.0.aar" -o "build/termux/$m.aar"
  fi
done
if [[ ! -f build/ca-certificates.deb ]]; then
  curl -fLsS --retry 2 https://deb.debian.org/debian/pool/main/c/ca-certificates/ca-certificates_20250419+deb13u1_all.deb -o build/ca-certificates.deb
fi
sha256sum -c tools/base.sha256
