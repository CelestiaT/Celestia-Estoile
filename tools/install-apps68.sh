#!/usr/bin/env bash
# Add packages to a stopped preview. The installed tree is a snapshot, not an APT transaction.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?ADB serial required}
app=org.celestia.estoile
root=files/m3/plasma68
device() { adb -s "$serial" shell -T run-as "$app" "$@"; }
check_idle() {
    device test -x "$root/usr/bin/plasmashell"
    device test ! -e "$root/run/estoile/bus" || { echo 'Exit Plasma first'; exit 1; }
}
check_idle
space=$(device df -k . | awk 'NR==2 {print $4}')
(( space >= 2*1024*1024 )) || { echo "Need 2 GiB for apps"; exit 1; }
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
awk '{print $2 "  build/k68/debs/" $1 ".deb"}' desktop/apps68.lock | sha256sum --quiet -c -
fetch() {
    if ! echo "$2  $1" | sha256sum --status -c - 2>/dev/null; then
        curl -fsSL --retry 2 --max-time 900 "$3" -o "$1.part"
        echo "$2  $1.part" | sha256sum -c -
        mv "$1.part" "$1"
    fi
}
fetch build/ghostty-arm64.deb ceaf126fb1714427e910dddb2a5bc4062128415092da7b0a50cd7610d04e8ec3 \
    https://github.com/mkasberg/ghostty-ubuntu/releases/download/1.4.0-0-ppa2/ghostty_1.4.0-0.ppa2_arm64_trixie.deb
fetch build/k68/yazi.zip 02807f08d6b589b65b7516a4e259d83f5995d7a23bb12b3a155141385b370b3a \
    https://github.com/sxyazi/yazi/releases/download/v26.9.1/yazi-aarch64-unknown-linux-gnu.zip
unpack() {
    ar p "$1" data.tar.xz | tar --no-same-owner --no-overwrite-dir -xJf - -C "$tmp"
}
while read -r name _; do unpack "build/k68/debs/$name.deb"; done <desktop/apps68.lock
unpack build/ghostty-arm64.deb
python3 tools/ghostty-5.4.py <"$tmp/usr/bin/ghostty"
tools/build-btop68.sh
install -Dm755 build/k68/btop-estoile "$tmp/usr/local/bin/btop"
install -Dm755 build/k68/btop-estoile "$tmp/usr/bin/btop"
install -Dm755 build/ghostty-5.4 "$tmp/usr/local/bin/ghostty"
mkdir -p "$tmp/usr/local/share/doc/yazi" "$tmp/usr/share/zsh/vendor-completions"
for cmd in ya yazi; do
    unzip -p build/k68/yazi.zip "*/$cmd" >"$tmp/usr/local/bin/$cmd"
    chmod 755 "$tmp/usr/local/bin/$cmd"
    unzip -p build/k68/yazi.zip "*/completions/_$cmd" >"$tmp/usr/share/zsh/vendor-completions/_$cmd"
done
unzip -p build/k68/yazi.zip '*/LICENSE' >"$tmp/usr/local/share/doc/yazi/LICENSE"
install -Dm644 desktop/estoile.zshrc "$tmp/usr/local/share/estoile/zshrc"
check_idle
tar --hard-dereference -C "$tmp" -cf - . | device sh -c "'cd $root && tar -xf -'"
tools/plasma-guest.sh "$serial" stage68 <<'GUEST'
cd /
/usr/sbin/ldconfig
glib-compile-schemas /usr/share/glib-2.0/schemas
update-mime-database /usr/share/mime
if [ ! -s /etc/ca-certificates.conf ]; then
    (cd /usr/share/ca-certificates && printf '%s\n' mozilla/*.crt) >/etc/ca-certificates.conf
fi
update-ca-certificates
test -s /etc/ssl/certs/ca-certificates.crt
for exe in nvim ffmpeg ffprobe mpv rg jq fdfind zsh git curl wget btop tree ncdu zoxide fzf fastfetch dolphin kwrite gwenview krita firefox-esr; do
    test -x "/usr/bin/$exe" || { echo "Missing $exe"; exit 1; }
done
test -x /usr/local/bin/btop
test -x /usr/local/bin/ghostty
test -x /usr/local/bin/yazi
if ! grep -qx /usr/bin/zsh /etc/shells; then echo /usr/bin/zsh >> /etc/shells; fi
if [ ! -e /home/celestia/.zshrc ]; then
    cp /usr/local/share/estoile/zshrc /home/celestia/.zshrc
fi
GUEST
device touch "$root/.apps68"
