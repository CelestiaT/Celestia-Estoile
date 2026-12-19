#!/usr/bin/env bash
# Start with a running desktop and Dolphin open. Never start a second guest.
set -euo pipefail
serial=${1:?ADB serial}
app=org.celestia.estoile
device() { adb -s "$serial" shell -T "$@"; }
user=$(device am get-current-user)
[[ $user =~ ^[0-9]+$ ]]
uid=$(device "ps -A | awk '\$1 ~ /^u${user}_a/ && \$NF==\"$app\" {print \$1}'")
[[ $uid =~ ^u${user}_a[0-9]+$ ]]
processes() {
    device "ps -A | awk '\$1==\"$uid\" && (\$NF==\"$app\" || \$NF==\"kwin_wayland\" || \$NF==\"plasmashell\" || \$NF==\"dolphin\") {print \$NF,\$2}'" | sort
}
focused() { device dumpsys window | grep 'mCurrentFocus=' | grep -F "$app/.WaylandActivity" >/dev/null || device dumpsys window | grep 'mCurrentFocus=' | grep -F "$app/$app.WaylandActivity" >/dev/null; }
focused
before=$(processes)
for name in "$app" kwin_wayland plasmashell dolphin; do
    [[ $(grep -c "^$name " <<<"$before") == 1 ]]
done
echo "$before"
for flags in 0x10200000 0x10600000 0x10600000; do
    device input keyevent KEYCODE_HOME
    sleep 3
    device "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -f $flags -n $app/.MainActivity"
    sleep 2
    focused
    [[ $(processes) == "$before" ]]
    stack=$(device dumpsys activity activities | grep 'Hist #' | grep -F " u$user " | grep -F "$app/")
    [[ $(grep -c WaylandActivity <<<"$stack") == 1 ]]
    [[ $(grep -c MainActivity <<<"$stack") == 1 ]]
    echo "$flags: same processes, single desktop"
done
