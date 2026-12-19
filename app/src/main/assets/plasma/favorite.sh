#!/bin/sh
# ActivityManager can own the bus name before the linking plugin is ready.
set -eu
link_apps() {
    method=$1
    shift
    stamp="$HOME/.config/.estoile-favorites-$1"
    shift
    if [ -e "$stamp" ]; then return; fi
    for app in "$@"; do
        for attempt in 1 2 3 4 5 6 7 8; do
            if dbus-send --session --print-reply --reply-timeout=2000 --dest=org.kde.ActivityManager \
                /ActivityManager/Resources/Linking "org.kde.ActivityManager.ResourcesLinking.$method" \
                string:org.kde.plasma.favorites.applications "string:$app.desktop" string::global; then
                break
            fi
            if [ "$attempt" = 8 ]; then return 1; fi
            sleep .25
        done
    done
    touch "$stamp"
}
seed() { link_apps LinkResourceToActivity "$@"; }
if [ -f "$HOME/.config/.estoile-favorites-v1" ]; then
    link_apps UnlinkResourceFromActivity sky-uri-v1 applications:org.celestia.Sky
fi
if [ -x /usr/bin/systemsettings ]; then
    # Earlier M3c builds added Firefox twice (preferred browser and explicit link).
    if [ -f "$HOME/.config/.estoile-favorites-v2" ]; then
        link_apps UnlinkResourceFromActivity browser-v1 firefox-esr
    fi
    seed v3 systemsettings org.kde.dolphin org.kde.kwrite
fi
if [ -x /usr/bin/ghostty ]; then
    seed terminal-v1 com.mitchellh.ghostty
fi
if [ -x /usr/bin/krita ] && [ -x /usr/bin/gwenview ]; then
    seed graphics-v1 org.kde.gwenview org.kde.krita
fi
