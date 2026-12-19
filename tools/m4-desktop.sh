#!/usr/bin/env bash
# Build only in a new private host tree. Never run on a live guest.
set -euo pipefail
cd "$(dirname "$0")/.."
awk '$2=="build/m4/system.lock" {print $1 "  desktop/m4-system.lock"}' desktop/m4.sha256 | sha256sum -c -
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
tmp=$(mktemp -d "$PWD/build/m4c/desktop.XXXXXXXX")
echo "$tmp"
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
mkdir "$root"
python3 tools/m4-copy-core.py "${1:?configured host core required}" "$root"
source tools/m4-qemu.sh
mkdir "$root/packages"
awk 'NR==FNR {core[$1]=1; next} !($1 in core) {print $2 "  build/m4/debs/" $1 ".deb"}' \
    desktop/m4-core.lock desktop/m4-system.lock >"$tmp/packages.sha256"
sha256sum --quiet -c "$tmp/packages.sha256"
awk '{print $2}' "$tmp/packages.sha256" | xargs cp -t "$root/packages"
printf '#!/bin/sh\nexit 101\n' >"$root/usr/sbin/policy-rc.d"
chmod 755 "$root/usr/sbin/policy-rc.d"
cd "$root"
guest bash -se <<'GUEST'
cd /
apt-get -y --no-remove --no-install-recommends install /packages/adduser.deb </dev/null
for account in messagebus polkitd; do
    getent passwd "$account" >/dev/null || adduser --system --group --no-create-home --home /nonexistent "$account"
    getent group "$account" >/dev/null
done
apt-get -y --no-remove --no-install-recommends install /packages/*.deb </dev/null
dpkg --audit >/tmp/audit
test ! -s /tmp/audit
apt-get check
dpkg-query -W -f='${Package} ${Version}\n' >/tmp/versions
GUEST
LC_ALL=C sort "$root/tmp/versions" >"$tmp/installed"
awk '{print $1,$4}' "$OLDPWD/desktop/m4-system.lock" | LC_ALL=C sort | diff -u - "$tmp/installed"
touch "$tmp/configured"
