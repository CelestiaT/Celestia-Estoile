#!/usr/bin/env bash
# Offline test fixture. Only for the disposable debug desktop, never an active root.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?serial}
export M4_CANDIDATE=${2:?debug desktop}
[[ $M4_CANDIDATE =~ ^desktop[.][a-zA-Z0-9]{8}$ ]]
app=org.celestia.estoile
work=files/m4/$M4_CANDIDATE
adb_cmd=(adb -s "$serial" shell -T)
"${adb_cmd[@]}" "run-as $app sh -c 'cd $work && test -f .ready && test -f var/lib/dpkg/info/estoile-runtime.list && test ! -e run/estoile/wayland-1'"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
tools/m4-apt-fixture.sh "$tmp"
cp "${3:?estoile-apt.deb}" "$tmp/tmp/estoile-apt.deb"
# Make the manifest separately so it never hashes itself.
(cd "$tmp"; find etc tmp srv -type f -print0 | xargs -0 sha256sum) >"$tmp/apt-sums"
if [[ ${4:-} != --verify-existing ]]; then
    "${adb_cmd[@]}" "run-as $app sh -c 'cd $work && test ! -e srv/sid && test ! -e etc/apt/sources.list.d/estoile-test.list'"
    tar -C "$tmp" -cf - srv etc tmp | "${adb_cmd[@]}" "run-as $app sh -c 'cd $work && tar -xf -'"
fi
"${adb_cmd[@]}" "run-as $app sh -c 'cd $work && sha256sum -c -'" <"$tmp/apt-sums"
tools/plasma-guest.sh "$serial" session-candidate <<'GUEST'
cd /
DDNATV_BECOME=root HOME=/root USER=root /usr/bin/dpkg -i /tmp/estoile-apt.deb
dpkg-query -W estoile-apt
GUEST
