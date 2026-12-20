#!/usr/bin/env bash
# Trusted private preview only. Verify the outer archive digest before running.
set -euo pipefail
cd "$(dirname "$0")"
serial=${1:?Usage: bash install-preview.sh SERIAL [--stage-only]}
mode=${2:-fresh}
[[ $mode == fresh || $mode == --stage-only ]]
app=org.celestia.estoile
device() { adb -s "$serial" "$@"; }
inside() { device shell -T "run-as $app sh -c '$1'"; }
sha256sum --quiet -c SHA256SUMS
[[ $(device shell -nT getprop ro.build.fingerprint) == 'HUAWEI/DBY2-W00/HWDBY2:12/HUAWEIDBY2-W00/104.2.0.252C00:user/release-keys' ]] || {
    echo "Unsupported system fingerprint"; exit 1; }
free=$(device shell -nT df -k /data | awk 'END {print $4}')
need=$(cat required-bytes)
[[ $free =~ ^[0-9]+$ && $need =~ ^[0-9]+$ ]] && (( free * 1024 >= need + 3221225472 )) || {
    echo "Insufficient space or unknown capacity"; exit 1; }
if [[ $mode == fresh ]]; then
    installed=$(device shell -nT pm list packages "$app")
    [[ -z $installed ]] || { echo "Existing installation detected. No changes made."; exit 1; }
    device install Celestia-Estoile.apk
else
    apk=$(device shell -nT pm path "$app")
    [[ $apk == package:/*/base.apk ]]
    [[ $(device shell -nT sha256sum "${apk#package:}" | cut -d' ' -f1) == $(sha256sum Celestia-Estoile.apk | cut -d' ' -f1) ]]
fi
slot=desktop.$(od -An -N4 -tx1 /dev/urandom | tr -d ' ')
export M4_CANDIDATE=$slot
dest=files/m4/$slot
echo "Staging $slot"
inside "mkdir -p files/m4 && mkdir $dest"
inside "cd $dest && tar -xzf -" <desktop.tar.gz
echo "Verifying installed files"
inside "set -o pipefail; cd $dest && sha256sum -c - | sed -n \"/: OK\$/!p\"" <files.sha256
inside "cd $dest && test -x usr/local/bin/krita && test -x usr/bin/kwin_wayland && mkdir -p dev/shm run/estoile && touch .ready"
bash plasma-guest.sh "$serial" session-candidate <<'GUEST'
cd /
unset DBUS_SESSION_BUS_ADDRESS
dpkg --audit >/tmp/image-audit
test ! -s /tmp/image-audit
apt-get check
apt-cache policy krita | grep -F '1:6.0.5+dfsg-1'
apt-cache show hello >/dev/null
/usr/bin/flatpak remote-add --user --if-not-exists flathub /usr/local/share/estoile/flathub.flatpakrepo </dev/null
/usr/bin/flatpak remotes --user --columns=name | grep -Fx flathub
GUEST
echo "Testing Plasma and Krita. Keep the device unlocked."
result=$(device shell -nT am instrument -w -e mode six -e slot "$slot" "$app/.KritaPinchTest")
echo "$result"
grep -qx 'INSTRUMENTATION_CODE: -1' <<<"$result"
if [[ $mode == fresh ]]; then
    inside "cd files/m4 && test ! -e daily && echo $slot >$slot.new && mv $slot.new daily"
fi
echo "Verified $slot ($mode)"
