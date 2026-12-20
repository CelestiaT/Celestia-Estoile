#!/usr/bin/env bash
# Desktop-only PulseAudio host. See AUDIO.md for source and cache preparation.
set -euo pipefail
cd "$(dirname "$0")/.."
ref=DroidDeck
base=$ref/app/src/main
out=app/build/audio/jniLibs/arm64-v8a
cache=build/audio
mkdir -p "$out" "$cache/include/pulse" "$cache/pa13"
echo 'bd7980bc9bd44bd3b3363545dabd19476ebf4d6bb6d2527e7d179256394a6758  build/audio/pa.tar.gz' | sha256sum -c -
tar -xzf "$cache/pa.tar.gz" --strip-components=1 -C "$cache/pa13"
cp "$base"/jniLibs/arm64-v8a/lib{pulse,pulseaudio,pulsecommon-13.0,pulsecore-13.0,ltdl,sndfile}.so "$out/"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
tar --zstd -xf "$base/assets/pulseaudio.tzst" -C "$tmp" ./pactl ./modules/arm64/{libprotocol-native,module-native-protocol-unix}.so
cp "$tmp/pactl" "$out/libestoile-pactl.so"
cp "$tmp/modules/arm64/libprotocol-native.so" "$out/"
cp "$tmp/modules/arm64/module-native-protocol-unix.so" "$out/libmodule-native-protocol-unix.so"
if [[ -n ${NDK:-} ]]; then
    bash "$ref/tools/aaudio-sink/build.sh" "$PWD/$cache/pa13" "$PWD/$tmp"
else
    # 0.7.11 has identical output sources. Its idle module is glibc/PA17, never use it.
    unzip -p "$cache/reference.apk" assets/pulseaudio.tzst > "$tmp/ref.tzst"
    echo "173922d044148af00d9915954405caff01e1c384799a09e2e1a384472911822e  $tmp/ref.tzst" | sha256sum -c -
    tar --zstd -xf "$tmp/ref.tzst" -C "$tmp" --strip-components=3 ./modules/arm64/module-{directaudio-native,aaudio}-sink.so
    export PATH="$PWD/build/cross/usr/bin:$PATH" LD_LIBRARY_PATH="$PWD/build/cross/usr/lib/x86_64-linux-gnu"
    sed -e 's/@PA_MAJOR@/13/g' -e 's/@PA_MINOR@/0/g' -e 's/@PA_API_VERSION@/12/g' -e 's/@PA_PROTOCOL_VERSION@/33/g' "$cache/pa13/src/pulse/version.h.in" > "$cache/include/pulse/version.h"
    guest-gcc -shared -nostdlib -fPIC -O2 -ffixed-x18 -fno-stack-protector -fno-builtin -mno-outline-atomics \
        -DHAVE_CONFIG_H -DPA_MODULE_NAME=module_suspend_on_idle -include sys/socket.h \
        -I"$cache/include" -I"$ref/tools/aaudio-sink" -I"$cache/pa13/src" \
        "$cache/pa13/src/modules/module-suspend-on-idle.c" -L"$out" \
        -l:libpulsecore-13.0.so -l:libpulsecommon-13.0.so -l:libpulse.so -o "$tmp/module-suspend-on-idle.so"
fi
for name in directaudio-native-sink aaudio-sink suspend-on-idle; do
    cp "$tmp/module-$name.so" "$out/libmodule-$name.so"
done
for file in "$out"/*.so; do
    readelf -h "$file" | grep -q AArch64
    for dep in $(readelf -d "$file" | sed -n 's/.*NEEDED.*\[\(.*\)\]/\1/p'); do
        case $dep in libc.so|libm.so|libdl.so|libaaudio.so|libffi.so) continue;; esac
        [[ -f $out/$dep ]] || { echo "Missing $dep for $file" >&2; exit 1; }
    done
done
