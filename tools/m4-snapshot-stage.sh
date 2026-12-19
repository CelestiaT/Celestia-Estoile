#!/usr/bin/env bash
# Provision a signed-snapshot client exclusively on the isolated debug desktop.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?serial}
export M4_CANDIDATE=${2:?candidate}
[[ $M4_CANDIDATE =~ ^desktop[.][a-zA-Z0-9]{8}$ ]]
deb=${3:?snapshot-enabled estoile-apt.deb}
ar p "$deb" data.tar | tar -xOf - ./usr/share/estoile/sid.sources | cmp - desktop/m4/apt/sid.sources
hash=$(sha256sum "$deb" | cut -d' ' -f1)
adb -s "$serial" shell -T "run-as org.celestia.estoile sh -c 'cd files/m4/$M4_CANDIDATE &&
    test -f .ready && test -f var/lib/dpkg/info/estoile-runtime.list &&
    test ! -e run/estoile/wayland-1 && cat >tmp/online.deb &&
    echo \"$hash  tmp/online.deb\" | sha256sum -c -'" <"$deb"
tools/plasma-guest.sh "$serial" session-candidate <<'GUEST'
cd /
exec 9>/run/estoile/apt.lock
flock -n 9
DDNATV_BECOME=root HOME=/root USER=root /usr/bin/dpkg -i /tmp/online.deb
apt-config dump | grep -F 'Dir::Etc::sourcelist "/usr/share/estoile/sid.sources"'
GUEST
