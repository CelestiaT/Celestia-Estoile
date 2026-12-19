#!/usr/bin/env bash
# Build in a new private host directory. Do not use an active device root.
set -euo pipefail
cd "$(dirname "$0")/.."
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
mkdir -p build/m4c
tmp=$(mktemp -d "$PWD/build/m4c/system.XXXXXXXX")
echo "$tmp"
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
mkdir -p "$root"/{dev/shm,proc,sys,root,tmp,run,home/celestia,packages,var/lib/dpkg/{info,updates,triggers},var/lib/apt/lists/partial,var/cache/apt/archives/partial,etc/apt/apt.conf.d}
touch "$root/var/lib/dpkg/status"
while read -r name version; do
    deb=build/m4/debs/$name.deb
    awk -v n="$name" -v v="$version" -v f="$deb" '$1==n && $4==v {print $2 "  " f}' desktop/m4-system.lock | sha256sum --quiet -c -
    ar p "$deb" data.tar.xz | tar --no-same-owner --no-overwrite-dir -xJf - -C "$root"
    cp "$deb" "$root/packages/"
done <desktop/m4-core.lock
cp "$root/usr/share/base-passwd/passwd.master" "$root/etc/passwd"
cp "$root/usr/share/base-passwd/group.master" "$root/etc/group"
unzip -p app/build/base/debian.zip f/etc/apt/apt.conf.d/90estoile >"$root/etc/apt/apt.conf.d/90estoile"
source tools/m4-qemu.sh
cd "$root"
guest bash -se <<'GUEST'
cd /
# Bootstrap cyclic Pre-Depends only during unpack. Configure without overrides.
dpkg --force-depends --unpack /packages/*.deb
dpkg --configure -a
dpkg --audit >/tmp/audit
test ! -s /tmp/audit
apt-get check
dpkg-query -W -f='${Package} ${Version}\n' > /tmp/versions
GUEST
LC_ALL=C sort "$root/tmp/versions" >"$tmp/installed"
LC_ALL=C sort "$OLDPWD/desktop/m4-core.lock" | diff -u - "$tmp/installed"
touch "$tmp/configured"
