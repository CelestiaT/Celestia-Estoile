#!/usr/bin/env bash
set -eu
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export HOME="$tmp" PATH="$tmp:$PATH"
sed 's|^fp=/usr/local/bin/flatpak$|fp=flatpak|' app/src/main/assets/flatpak/preload-wps >"$tmp/seed"
cat >"$tmp/flatpak" <<'STUB'
#!/bin/bash
case $1 in
    remotes) echo flathub ;;
    info) test -f "$HOME/installed" && echo app/cn.wps.wps_365/aarch64/stable ;;
    install)
        echo install >>"$HOME/attempts"
        test "$*" = "install --user --no-related --noninteractive -y flathub app/cn.wps.wps_365/aarch64/stable" || exit 2
        test -f "$HOME/online" && touch "$HOME/installed" ;;
    *) exit 2 ;;
esac
STUB
cat >"$tmp/df" <<'STUB'
#!/bin/bash
echo "device 123 123 $AVAILABLE"
STUB
chmod +x "$tmp/flatpak" "$tmp/df"
marker="$tmp/.local/share/estoile/wps-preloaded"
if AVAILABLE=10 bash "$tmp/seed"; then exit 1; fi
test ! -e "$tmp/attempts" && test ! -e "$marker"
export AVAILABLE=10000000
if bash "$tmp/seed"; then exit 1; fi
test ! -e "$marker"
touch "$tmp/online"
bash "$tmp/seed"
test -f "$marker"
mv "$marker" "$tmp/old"
bash "$tmp/seed"
test -f "$marker"
mv "$tmp/installed" "$tmp/uninstalled"
bash "$tmp/seed"
test ! -e "$tmp/installed"
test "$(wc -l <"$tmp/attempts")" -eq 2
echo "WPS low space, retry, adoption and manual removal passed"
