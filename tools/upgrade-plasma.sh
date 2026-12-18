#!/usr/bin/env bash
# Add the M3c packages to an existing, inactive M3b desktop.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?ADB serial required}
app=org.celestia.estoile
root=files/m3/plasma-v1
device() { adb -s "$serial" shell -T run-as "$app" "$@"; }
device test ! -e "$root/run/estoile/bus" || { echo 'Exit Plasma first'; exit 1; }
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
device cat "$root/packages/SHA256SUMS" >"$tmp/base"
awk '{print $2"  "$1".deb"}' desktop/plasma.lock >"$tmp/wanted"
if grep -Fvx -f "$tmp/wanted" "$tmp/base"; then echo "Unexpected base packages"; exit 1; fi
mkdir "$tmp/apps"
grep -Fvx -f "$tmp/base" "$tmp/wanted" >"$tmp/apps/SHA256SUMS" || {
    echo 'No additional packages needed'; exit 0;
}
while read -r sha file; do
    cp "build/plasma-debs/$file" "$tmp/apps/"
done <"$tmp/apps/SHA256SUMS"
(cd "$tmp/apps" && sha256sum --quiet -c SHA256SUMS)
device mkdir -p "$root/apps"
tar -C "$tmp/apps" -cf - . | device sh -c "'cd $root/apps && tar -xf - && sha256sum -c SHA256SUMS > ../apps-checks'"
tools/plasma-guest.sh "$serial" stage <<'GUEST'
cd /
set --
while read -r sha file; do set -- "$@" "/apps/$file"; done </apps/SHA256SUMS
apt-get -y --no-install-recommends --no-remove install "$@"
dpkg --audit >/tmp/audit
if [ -s /tmp/audit ]; then cat /tmp/audit; exit 1; fi
apt-get check
for exe in systemsettings kwrite dolphin firefox-esr; do test -x "/usr/bin/$exe"; done
GUEST
