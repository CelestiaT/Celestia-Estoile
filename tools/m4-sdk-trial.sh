#!/usr/bin/env bash
# Only run on a disposable configured M4 core from m4-trial.sh.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?ADB serial}
export M4_TRIAL=${2:?trial directory name}
[[ $M4_TRIAL =~ ^trial-[a-zA-Z0-9]+$ ]] || exit 2
app=org.celestia.estoile
work=files/m4/$M4_TRIAL
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export LC_ALL=C
sha256sum -c desktop/m4-addons.sha256
sha256sum -c desktop/m4-sdk.sha256
cp build/m4/sdk.versions "$tmp/selected"
sort desktop/m4-core.lock >"$tmp/core"
comm -23 "$tmp/core" "$tmp/selected" >"$tmp/missing"
test ! -s "$tmp/missing"
comm -13 "$tmp/core" "$tmp/selected" >"$tmp/add"
for package in python3-venv cargo nodejs npm build-essential; do
    grep -q "^$package " "$tmp/add"
done
mkdir "$tmp/sdk"
while read -r name version; do
    deb=build/m4/debs/$name.deb
    awk -v n="$name" -v v="$version" -v f="$deb" '$1==n && $4==v {print $2 "  " f}' \
        desktop/m4-system.lock build/m4/dev.lock | sha256sum --quiet -c -
    cp "$deb" "$tmp/sdk/"
done <"$tmp/add"
tar -C "$tmp" -cf - sdk | adb -s "$serial" shell -T "run-as $app sh -c 'cd $work/tmp && tar -xf -'"
tools/plasma-guest.sh "$serial" session-m4 <<'GUEST'
set -e
cd /tmp/sdk
sudo apt-get --no-remove -y --no-install-recommends install ./*.deb
sudo dpkg --audit > /tmp/sdk-audit
test ! -s /tmp/sdk-audit
sudo apt-get check
GUEST
tools/plasma-guest.sh "$serial" session-m4 <<'GUEST' | sort >"$tmp/actual"
dpkg-query -W -f='${Package} ${Version}\n'
GUEST
diff -u "$tmp/selected" "$tmp/actual"
tools/plasma-guest.sh "$serial" session-m4 <tests/m4-dev.sh
