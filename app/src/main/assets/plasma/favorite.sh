#!/bin/sh
# Only seed a new desktop once. Respect later user removals.
set -eu
stamp="$HOME/.config/.estoile-favorites-v1"
if [ -e "$stamp" ]; then exit 0; fi
# D-Bus activation acquires the service name before the linking plugin is ready.
for attempt in 1 2 3 4 5 6 7 8; do
    if dbus-send --session --print-reply --reply-timeout=2000 --dest=org.kde.ActivityManager \
        /ActivityManager/Resources/Linking org.kde.ActivityManager.ResourcesLinking.LinkResourceToActivity \
        string:org.kde.plasma.favorites.applications string:org.celestia.Sky.desktop string::global; then
        touch "$stamp"
        exit 0
    fi
    sleep .25
done
exit 1
