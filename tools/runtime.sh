#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
out=$PWD/app/build/runtime
cross=$PWD/build/cross
mkdir -p "$out"/{assets,jniLibs/arm64-v8a} "$cross"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
(cd build/debian && sha256sum -c packages.sha256)
while read -r hash package; do
  case "$package" in
    amd64-*) dest=$cross ;;
    arm64-*) dest=$tmp ;;
    *) exit 1 ;;
  esac
  ar p "build/debian/$package" data.tar.xz | tar -xJ -C "$dest" --no-same-owner
done <build/debian/packages.sha256
export PATH=$cross/usr/bin:$PATH
export LD_LIBRARY_PATH=$cross/usr/lib/x86_64-linux-gnu
ln -sf aarch64-linux-gnu-gcc-14 "$cross/usr/bin/aarch64-linux-gnu-gcc"
cat > "$cross/usr/bin/guest-gcc" <<COMPILER
#!/bin/sh
exec aarch64-linux-gnu-gcc --sysroot="$cross" "\$@"
COMPILER
chmod +x "$cross/usr/bin/guest-gcc"
ln -sf aarch64-linux-gnu-strip "$cross/usr/bin/guest-strip"
guest-gcc -shared -fPIC -O2 -ffreestanding -fno-builtin -fno-stack-protector \
  -fno-asynchronous-unwind-tables -nostdlib -Wl,-e,_start,-z,noexecstack,--no-undefined,-Bsymbolic,-z,max-page-size=16384 \
  runtime/exec/ddexec.c -o "$out/jniLibs/arm64-v8a/libddexec.so"
bash runtime/nativeguest/build.sh "$tmp/usr/lib/libddnatv-hook.so" guest-gcc
guest-gcc -shared -fPIC -O2 -fno-delete-null-pointer-checks -Wl,-z,max-page-size=16384 runtime/flatpak.c -ldl -o "$out/assets/estoile-flatpak.so"
guest-gcc -shared -fPIC -O2 -Wall -Werror -Wl,-z,max-page-size=16384 runtime/wps-net.c -ldl -o "$out/assets/estoile-wps-net.so"
guest-gcc -O2 -Wall -Werror -Wl,-z,max-page-size=16384 runtime/x11-launch.c -o "$out/assets/x11-launch"
guest-gcc -O2 -Wall -pthread -Wl,-z,max-page-size=16384 runtime/probe.c -o "$tmp/usr/bin/estoile-probe"
cp "$tmp/usr/lib/libddnatv-hook.so" "$out/assets/libddnatv-hook.so"
python3 tools/pack.py "$tmp" "$out/assets/trixie.zip"
