#!/usr/bin/env bash
# Run inside Ghostty. Quit Firefox when the score is visible to remove the test profile.
set -eu
d=$(mktemp -d)
trap 'rm -rf -- "$d"' EXIT
cat > "$d/user.js" <<'PREF'
user_pref("browser.aboutwelcome.enabled", false);
user_pref("browser.startup.homepage_override.mstone","ignore");
user_pref("browser.startup.page",0);
user_pref("browser.startup.homepage_override.buildID","none");
user_pref("datareporting.policy.firstRunURL","");
PREF
case "${1:-stock}" in
    stock) ;;
    combo|timer)
        if [[ $1 == combo ]]; then
            export MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink LIBGL_KOPPER_DRI2=true
        fi
        echo 'user_pref("widget.wayland.vsync.enabled",false);' >> "$d/user.js" ;;
    *) echo "Usage: bash $0 [stock|timer|combo]" >&2; exit 2 ;;
esac
/usr/lib/firefox-esr/firefox-esr -no-remote -profile "$d" --width 2100 --height 1330 https://browserbench.org/Speedometer3.1/ >"$d/log" 2>&1
