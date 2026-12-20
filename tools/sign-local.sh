#!/usr/bin/env bash
# apksigner reads the password from the terminal or caller-supplied stdin only.
set -euo pipefail
cd "$(dirname "$0")/.."
sdk=${ANDROID_HOME:-$HOME/.local/share/android/sdk}
signer=$sdk/build-tools/36.0.0/apksigner
key=${ESTOILE_KEYSTORE:-$HOME/keystores/celestiat.jks}
out=build/m5/Celestia-Estoile-0.30.4.apk
mkdir -p build/m5
"$signer" sign --ks "$key" --ks-key-alias "${ESTOILE_ALIAS:-CelestiaT}" --out "$out" app/build/outputs/apk/release/app-release-unsigned.apk
"$signer" verify --verbose --print-certs "$out"
