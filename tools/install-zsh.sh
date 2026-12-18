#!/usr/bin/env bash
# Use only Debian 13 packages in the standalone terminal and original desktop.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?ADB serial required}
app=org.celestia.estoile
device() { adb -s "$serial" shell -T run-as "$app" "$@"; }
case ${2:?Specify terminal or plasma63} in
    terminal) root=files/trixie; mode=stage-terminal ;;
    plasma63) root=files/m3/plasma-v1; mode=stage63 ;;
    *) exit 2 ;;
esac
device test -x "$root/usr/bin/apt-get"
device test ! -e "$root/run/estoile/bus" || { echo 'Exit Plasma first'; exit 1; }
tools/prepare-plasma.sh zsh
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
while read -r name hash _; do
    cp "build/plasma-debs/$name.deb" "$tmp/"
    echo "$hash  $name.deb" >>"$tmp/SHA256SUMS"
done <desktop/zsh.lock
cp desktop/estoile.zshrc "$tmp/zshrc"
device mkdir -p "$root/var/cache/estoile-zsh"
tar -C "$tmp" -cf - . | device sh -c "'cd $root/var/cache/estoile-zsh && tar -xf - && sha256sum -c SHA256SUMS'"
tools/plasma-guest.sh "$serial" "$mode" <<'GUEST'
cd /
mkdir -p /var/cache/estoile-zsh/empty
: >/var/cache/estoile-zsh/empty.list
apt-get -y -o Dir::Etc::SourceList=/var/cache/estoile-zsh/empty.list -o Dir::Etc::SourceParts=/var/cache/estoile-zsh/empty --no-remove --no-install-recommends install /var/cache/estoile-zsh/*.deb
apt-get check
test -x /usr/bin/zsh
if [ ! -e /home/celestia/.zshrc ]; then
    cp /var/cache/estoile-zsh/zshrc /home/celestia/.zshrc
fi
GUEST
