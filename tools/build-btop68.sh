#!/usr/bin/env bash
# The Debian binary always reads /proc/stat, unavailable to this Android UID.
set -euo pipefail
cd "$(dirname "$0")/.."
out=$PWD/build/k68
src=$out/btop.tar
sha=aea0bed87518c9f9a93276c546fec235184025500c8f4c1768df25aa3013f6a7
if ! echo "$sha  $src" | sha256sum --status -c - 2>/dev/null; then
    curl -fsSL --retry 2 https://deb.debian.org/debian/pool/main/b/btop/btop_1.4.8.orig.tar.gz -o "$src.part"
    echo "$sha  $src.part" | sha256sum -c -
    mv "$src.part" "$src"
fi
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
awk '/^(g\+\+|libstdc)/ {print $2 "  build/kwin/" $1 ".deb"}' desktop/pen.lock | sha256sum --quiet -c -
for package in g++-14-aarch64-linux-gnu libstdc++-14-dev-arm64-cross; do
    ar p "build/kwin/$package.deb" data.tar.xz | tar -xJ -C "$tmp"
done
export PATH=$PWD/build/cross/usr/bin:$PATH
export LD_LIBRARY_PATH=$PWD/build/cross/usr/lib/x86_64-linux-gnu
tar xf "$src" -C "$tmp" --strip-components=1
patch -s -p1 -d "$tmp" <desktop/btop-android.patch
cd "$tmp"
sed -e 's/@GIT_COMMIT@/842fa7f/' -e 's/@CONFIGURE_COMMAND@/tools\/build-btop68.sh/' \
    -e 's/@COMPILER@/gcc/' -e 's/@COMPILER_VERSION@/14/' src/config.h.in >config.h
export cpp="$tmp/usr/aarch64-linux-gnu/include/c++/14"
export compiler=$(dirname "$(find "$tmp/usr" -name cc1plus -print -quit)")
printf '%s\n' src/*.cpp src/linux/btop_collect.cpp | xargs -n1 -P6 bash -c '
    guest-gcc -B"$compiler/" -nostdinc++ -isystem "$cpp" -isystem "$cpp/aarch64-linux-gnu" \
        -std=c++23 -DFMT_HEADER_ONLY -D_FILE_OFFSET_BITS=64 -pthread -I. -Isrc -isystem include -O1 -c "$1"
' _
guest-gcc -pthread -s *.o "$(find "$tmp/usr" -name libstdc++.a -print -quit)" -lm -o "$out/btop-estoile"
