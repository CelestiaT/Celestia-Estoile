#!/usr/bin/env bash
# Install the pinned local packages under the debug app UID. Never use the terminal root.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?ADB serial required}
app=org.celestia.estoile
device() { adb -s "$serial" shell -T "$@"; }
work=files/m3/plasma-v1.installing
target=files/m3/plasma-v1
device run-as "$app" test ! -e "$target" || { echo "Plasma v1 already installed"; exit 1; }
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
test -s desktop/plasma.lock
available=$(device run-as "$app" df -k . | awk 'NR==2 {print $4}')
if ! device run-as "$app" test -f "$work/.staged"; then
    (( available >= 3*1024*1024 )) || { echo "Need 3 GiB for staging"; exit 1; }
    device run-as "$app" mkdir -p files/m3
    python3 - "$tmp" <<'PY'
import sys
from pathlib import Path
from zipfile import ZipFile
root=Path(sys.argv[1])
with ZipFile('app/build/base/debian.zip') as z:
    for name in z.namelist():
        if name == 'links.tsv': continue
        if name.endswith('/'):
            (root/name).mkdir(parents=True,exist_ok=True)
            continue
        path=root/name[2:]
        path.parent.mkdir(parents=True,exist_ok=True)
        path.write_bytes(z.read(name))
        if name.startswith('x/'): path.chmod(0o755)
    for line in z.read('links.tsv').decode().splitlines():
        path,target=line.split('\t')
        (root/path).symlink_to(target)
PY
    lib=$tmp/usr/lib/aarch64-linux-gnu
    stdlib=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-2*.jar' -print -quit)
    java -cp "app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes:$stdlib" tests/PatchTest.java "$lib/ld-linux-aarch64.so.1" "$lib/libc.so.6"
    cp app/build/runtime/assets/libddnatv-hook.so "$tmp/usr/lib/"
    mkdir -p "$tmp"/{dev/shm,run,home/celestia,packages}
    printf '#!/bin/sh\nexit 101\n' > "$tmp/usr/sbin/policy-rc.d"
    chmod +x "$tmp/usr/sbin/policy-rc.d"
    while read -r name sha _; do
        cp "build/plasma-debs/$name.deb" "$tmp/packages/"
        echo "$sha  $name.deb" >> "$tmp/packages/SHA256SUMS"
    done <desktop/plasma.lock
    (cd "$tmp/packages" && sha256sum --quiet -c SHA256SUMS)
    device run-as "$app" mkdir "$work"
    tar -C "$tmp" -cf - . | device "run-as $app sh -c 'cd $work && tar -xf -'"
    device "run-as $app sh -c 'cd $work/packages && sha256sum -c SHA256SUMS > ../checks && touch ../.staged'"
fi
tools/plasma-guest.sh "$serial" stage <<'GUEST'
cd /
# NativeGuest suppresses systemd-sysusers. Supply the two service accounts
# needed by Debian's maintainer scripts before installing dbus and polkit.
if ! command -v adduser >/dev/null; then
    apt-get -y --no-install-recommends install /packages/adduser.deb
fi
for account in messagebus polkitd; do
    getent passwd "$account" >/dev/null || adduser --system --group --no-create-home --home /nonexistent "$account"
    getent group "$account" >/dev/null
done
if [ -n "$(ls /var/lib/dpkg/updates/)" ]; then
    dpkg --configure -a
fi
apt-get -y --no-install-recommends -o Dpkg::Options::=--force-unsafe-io install /packages/*.deb
dpkg --audit >/tmp/audit
if [ -s /tmp/audit ]; then cat /tmp/audit; exit 1; fi
apt-get check
test -x /usr/bin/plasmashell
test -x /usr/lib/qt6/bin/qml
GUEST
# NativeGuest rewrites absolute symlinks to include the physical prefix.
# Activate via a relative link, leaving that prefix stable.
device run-as "$app" ln -s "${work##*/}" "$target"
