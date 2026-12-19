#!/bin/sh
# Run interactively from Ghostty in a disposable PackageSessionTest slot.
set -eu
test -d /pkgtest || { echo 'Requires a package test slot' >&2; exit 1; }
app=com.github.tchx84.Flatseal
test "$(command -v flatpak)" = /usr/local/bin/flatpak
flatpak remotes --user --columns=name | grep -Fx flathub
if flatpak info --user "$app" >/dev/null 2>&1; then
    echo "Refusing to replace an existing installation" >&2
    exit 1
fi
flatpak install --user --no-related -y flathub "$app"
flatpak info --user --show-ref "$app" | grep -Fx "app/$app/aarch64/stable"
flatpak update --user --no-related -y "$app"
data="$HOME/.local/share/flatpak/exports/share"
grep '^Exec=/usr/local/bin/flatpak ' "$data/applications/$app.desktop"
grep '^Exec=/usr/local/bin/flatpak ' "$data/dbus-1/services/$app.service"
flatpak run --user --command=sh "$app" -ec '
    test -S "$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY"
    test -S /run/flatpak/bus
    test -r /.flatpak-info
    gdbus call --session --dest org.freedesktop.DBus --object-path /org/freedesktop/DBus --method org.freedesktop.DBus.ListNames
'
echo 'Confirm the Flatseal window renders, then close it and test the Plasma menu.'
flatpak run "$app"
echo "After testing, run flatpak uninstall --user $app"
