#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
src=${1:?audited m4-image output}
[[ -f $src/integrated && -f $src/provisioned && -f $src/reuse && ! -s $src/reuse ]]
name=Celestia-Estoile-0.28.0-preview
mkdir -p build/distribution
stage=$(mktemp -d build/distribution/.pack.XXXXXXXX)
out=$stage/$name
mkdir "$out"
cp "$src/delta.tar.gz" "$out/desktop.tar.gz"
cp "$src"/{files.sha256,required-bytes,installed-project} tools/{plasma-guest,install-preview}.sh "$out/"
cp app/build/outputs/apk/debug/app-debug.apk "$out/Celestia-Estoile.apk"
cp DISTRIBUTION-preview.md "$out/DISTRIBUTION.md"
cp LICENSE compositor/NOTICE-{ffi,wayland} "$out/"
cp runtime/nativeguest/LICENSE "$out/LICENSE-NativeGuest"
(cd "$out"; sha256sum *.sh *.md *.apk LICENSE* NOTICE-* desktop.tar.gz files.sha256 required-bytes installed-project >SHA256SUMS)
tar -C "$stage" -cf "$stage/$name.tar" "$name"
(cd "$stage"; sha256sum "$name.tar" >"$name.tar.sha256")
mv "$stage/$name.tar" "$stage/$name.tar.sha256" build/distribution/
# Only remove the private scratch tree created by this invocation.
rm -rf -- "$stage"
echo "build/distribution/$name.tar"
