#!/usr/bin/env bash
# Create the offline Android release directory without copying development or user state.
set -euo pipefail
cd "$(dirname "$0")/.."
version=0.30.4
name=Celestia-Estoile-$version
apk=build/m5/$name.apk
image=Estoile-Sid-20261218-r2-arm64.estoile
source_image=${1:-build/m5/$image}
packages=${2:-build/distribution/Celestia-Estoile-0.28.0-preview/installed-project}
sdk=${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0
out=build/distribution/$name
[[ ! -e $out ]] || { echo "Move existing $out before repacking" >&2; exit 1; }
mkdir -p build/distribution
stage=$(mktemp -d build/distribution/.local.XXXXXXXX)
cp "$apk" "$stage/$name.apk"
cp "$source_image" "$stage/$image"
cp "$packages" "$stage/installed-project"
cp INSTALL.md AUDIO.md LICENSE compositor/NOTICE-{ffi,wayland} "$stage/"
cp runtime/nativeguest/LICENSE "$stage/LICENSE-NativeGuest"
cp build/audio/pa13/LICENSE "$stage/NOTICE-PulseAudio"
cp build/audio/pa13/LGPL "$stage/LICENSE-PulseAudio"
cp DroidDeck/tools/directaudio/sink/COPYING "$stage/LICENSE-DirectAudio"
apk=$stage/$name.apk
python3 tests/audio.py "$apk"
"$sdk/apksigner" verify --print-certs "$apk" | grep 'certificate SHA-256 digest' >"$stage/CERTIFICATE.txt"
badging=$("$sdk/aapt2" dump badging "$apk")
[[ $badging == *"package: name='org.celestia.estoile' versionCode='46' versionName='$version'"* ]]
[[ $badging != *application-debuggable* && $badging == *"native-code: 'arm64-v8a'"* ]]
manifest=$("$sdk/aapt2" dump xmltree "$apk" --file AndroidManifest.xml)
[[ $manifest == *InstallService* && $manifest != *TerminalActivity* && $manifest != *instrumentation* ]]
python3 tools/check-local-image.py "$stage/$image" --apk "$apk"
(cd "$stage"; sha256sum *.apk *.estoile *.md CERTIFICATE.txt LICENSE* NOTICE-* installed-project > SHA256SUMS; sha256sum -c SHA256SUMS)
mv -T "$stage" "$out"
echo "$out"
