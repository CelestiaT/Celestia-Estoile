#!/usr/bin/env bash
# Install the community trixie/arm64 build separately from Debian main.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?ADB serial required}
app=org.celestia.estoile
root=files/m3/plasma-v1
device() { adb -s "$serial" shell -T run-as "$app" "$@"; }
device test -x "$root/usr/bin/kwrite"
device test ! -e "$root/run/estoile/bus" || { echo 'Exit Plasma first'; exit 1; }
sha=ceaf126fb1714427e910dddb2a5bc4062128415092da7b0a50cd7610d04e8ec3
deb=build/ghostty-arm64.deb
mkdir -p build
if ! echo "$sha  $deb" | sha256sum --status -c - 2>/dev/null; then
    curl -fsSL --retry 2 --max-time 900 'https://github.com/mkasberg/ghostty-ubuntu/releases/download/1.4.0-0-ppa2/ghostty_1.4.0-0.ppa2_arm64_trixie.deb' -o "$deb.part"
    echo "$sha  $deb.part" | sha256sum -c -
    mv "$deb.part" "$deb"
fi
device sh -c "'cat > $root/ghostty.deb'" <"$deb"
echo "$sha  $root/ghostty.deb" | device sha256sum -c -
tools/plasma-guest.sh "$serial" stage <<'GUEST'
cd /
dpkg -i /ghostty.deb
apt-get check
test -x /usr/bin/ghostty
GUEST
# Keep the package's original /usr/bin binary intact.
ar p "$deb" data.tar.xz | tar xOJf - ./usr/bin/ghostty | python3 tools/ghostty-5.4.py
dest=$root/usr/local/bin/ghostty
device mkdir -p "$root/usr/local/bin"
device sh -c "'cat > $dest.new'" <build/ghostty-5.4
echo "$(sha256sum build/ghostty-5.4 | cut -d' ' -f1)  $dest.new" | device sha256sum -c -
device chmod 755 "$dest.new"
device mv "$dest.new" "$dest"
