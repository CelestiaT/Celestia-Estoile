#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
apk=app/build/outputs/apk/debug/app-debug.apk
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
root=$tmp/probe
lib=$root/usr/lib/aarch64-linux-gnu
ld=$lib/ld-linux-aarch64.so.1
unzip -q "$apk" 'assets/trixie.zip' 'lib/arm64-v8a/libddexec.so' -d "$tmp"
unzip -q "$tmp/assets/trixie.zip" -d "$root"
execfile=$tmp/lib/arm64-v8a/libddexec.so
chmod +x "$execfile" "$root/usr/bin/"*
ln -s usr/bin "$root/bin"
ln -s usr/lib "$root/lib"
ln -s bash "$root/usr/bin/sh"
mkdir -p "$root"/{tmp,root,run,home/celestia}
mkdir -p "$root/dev/shm"
stdlib=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-2*.jar' -print -quit)
java -cp "app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes:$stdlib" tests/PatchTest.java "$ld" "$lib/libc.so.6"
# Host kernels without binfmt need a relay to re-enter QEMU for ARM64 children.
gcc -static -nostdlib -DQEMU_PATH="\"$qemu\"" -DLOADER_PATH="\"$execfile\"" tests/relay.S -o "$tmp/relay"
guest() {
    local name=$1
    shift
    env -i PATH=/usr/bin:/bin HOME=/root LANG=C TERM=dumb \
        DDNATV_ROOT="$root" DDNATV_BINDS="$root/dev/shm:/dev/shm" DDNATV_EXEC="$tmp/relay" DDNATV_REAL_EXE="$root/usr/bin/$name" \
        "$qemu" -E LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" "$execfile" "$ld" "$ld" \
        --library-path "$lib:$root/usr/lib" --argv0 "$name" "$root/usr/bin/$name" "$@"
}
guest true
os=$(guest bash --noprofile --norc -c '. /etc/os-release && echo "$ID $VERSION_ID"')
echo "guest os=$os"
[[ "$os" == 'debian 13' ]]
uid=$(guest env -i PATH=/usr/bin:/bin /bin/bash -c '/usr/bin/id -u')
echo "guest uid=$uid"
[[ "$uid" == 0 ]]
user=$(guest bash -c 'DDNATV_BECOME=app /usr/bin/id -u')
echo "guest ordinary uid=$user"
[[ "$user" == "$(id -u)" ]]
guest estoile-probe
