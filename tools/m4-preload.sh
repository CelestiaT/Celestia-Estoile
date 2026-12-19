#!/usr/bin/env bash
# Seed APT's cache from the pinned ARM64 packages. Keep dependency marks intact.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?ADB serial}
export M4_CANDIDATE=${2:?desktop slot}
[[ $M4_CANDIDATE =~ ^desktop[.][a-zA-Z0-9]{8}$ ]]
case ${3:-fcitx} in
    fcitx) lock=desktop/m4-fcitx.lock ;;
    konsole) lock=desktop/m4-konsole.lock ;;
    flatpak) lock=desktop/m4-flatpak.lock ;;
    *) exit 2 ;;
esac
tools/prepare-kwin.sh "$lock"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
while read -r name hash path; do
    file=${path##*/}
    # APT includes the Debian epoch in cache filenames.
    if [[ $name == hunspell-en-us ]]; then file=${file/_/_1%3a}; fi
    if [[ $name == konsole* ]]; then file=${file/_/_4%3a}; fi
    cp "build/kwin/$name.deb" "$tmp/$file"
    echo "$hash  $file" >>"$tmp/SHA256SUMS"
done < "$lock"
tar -C "$tmp" -cf - . | adb -s "$serial" shell -T "run-as org.celestia.estoile sh -c 'cd files/m4/$M4_CANDIDATE &&
    test -f .ready && test ! -e run/estoile/wayland-1 &&
    cd var/cache/apt/archives && mkdir estoile-cache && cd estoile-cache &&
    tar xf - && sha256sum -c SHA256SUMS && mv *.deb .. && rm SHA256SUMS && cd .. && rmdir estoile-cache'"
if [[ $lock == desktop/m4-flatpak.lock ]]; then
    tools/plasma-guest.sh "$serial" session-candidate <<'GUEST'
unset DBUS_SESSION_BUS_ADDRESS
export DEBIAN_FRONTEND=noninteractive
sudo apt-get -y --no-install-recommends --no-remove install flatpak xdg-desktop-portal xdg-desktop-portal-gtk python3-gi </dev/null
sudo apt check
dpkg --audit
/usr/bin/flatpak --version
GUEST
    adb -s "$serial" shell -T "run-as org.celestia.estoile sh -c 'cd files/m4/$M4_CANDIDATE && mkdir -p usr/local/share/estoile && cat >usr/local/share/estoile/flathub.flatpakrepo'" <app/src/main/assets/flatpak/flathub.flatpakrepo
    tools/plasma-guest.sh "$serial" session-candidate <<'GUEST'
/usr/bin/flatpak remote-add --user --if-not-exists flathub /usr/local/share/estoile/flathub.flatpakrepo </dev/null
/usr/bin/flatpak remotes --user --columns=name | grep -Fx flathub
GUEST
    exit
fi
if [[ $lock == desktop/m4-konsole.lock ]]; then
    tools/plasma-guest.sh "$serial" session-candidate <<'GUEST'
unset DBUS_SESSION_BUS_ADDRESS
export DEBIAN_FRONTEND=noninteractive
sudo apt-get -y --no-install-recommends --no-remove install konsole </dev/null
sudo apt check
dpkg --audit
dpkg-query -W konsole konsole-kpart
GUEST
    exit
fi
tools/plasma-guest.sh "$serial" session-candidate <<'GUEST'
unset DBUS_SESSION_BUS_ADDRESS
export DEBIAN_FRONTEND=noninteractive
sudo apt-get -y --no-install-recommends --no-remove install fcitx5 fcitx5-pinyin fcitx5-frontend-qt6 fcitx5-frontend-gtk3 fcitx5-frontend-gtk4 fcitx5-config-qt </dev/null
sudo apt check
dpkg --audit
fcitx5 -v
GUEST
