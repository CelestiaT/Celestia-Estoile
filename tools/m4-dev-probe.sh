#!/usr/bin/env bash
# Binary compatibility only. This disposable directory never supplies dpkg state.
set -euo pipefail
cd "$(dirname "$0")/.."
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
sha256sum -c desktop/m4-addons.sha256 >&2
mkdir -p build/m4c
tmp=$(mktemp -d "$PWD/build/m4c/dev.XXXXXXXX")
echo "$tmp"
root=$tmp/root
mkdir "$root"
lib=$root/usr/lib/aarch64-linux-gnu
python3 tools/m4-copy-core.py "${1:?configured host core}" "$root"
source tools/m4-qemu.sh
# Avoid installing or running maintainer scripts in the configured root.
cut -d" " -f1 desktop/m4-core.lock >"$tmp/core-names"
for manifest in desktop/m4-system.lock build/m4/dev.lock; do
    while read -r name sha _; do
        grep -Fxq "$name" "$tmp/core-names" && continue
        deb=build/m4/debs/$name.deb
        echo "$sha  $deb" | sha256sum --quiet -c -
        ar p "$deb" data.tar.xz | tar --no-same-owner --no-overwrite-dir -xJf - -C "$root"
    done <"$manifest"
done
# gcc's postinst normally registers the cc alternative.
ln -s gcc "$root/usr/bin/cc"
cd "$root"
guest_env=(DDNATV_USER=app USER=celestia)
guest bash -se <"$OLDPWD/tests/m4-dev.sh"
