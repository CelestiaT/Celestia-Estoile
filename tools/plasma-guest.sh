#!/usr/bin/env bash
# Run a maintenance or diagnostic script in the selected private guest.
set -euo pipefail
serial=${1:?ADB serial required}
app=org.celestia.estoile
base=$(adb -s "$serial" shell -nT pm path "$app" | head -1)
execfile=${base%/*}/lib/arm64/libddexec.so
execfile=${execfile#package:}
work=files/m3/plasma68
case ${2:?mode required} in
    stage68|stage-m4|stage-terminal) user='HOME=/root USER=root DEBIAN_FRONTEND=noninteractive' ;;
    session68|session-m4|session-m4-pty|session-terminal|session-candidate) user='DDNATV_USER=app HOME=/home/celestia USER=celestia LD_LIBRARY_PATH=/usr/lib/aarch64-linux-gnu/libproxy:/usr/lib/aarch64-linux-gnu/pulseaudio XDG_RUNTIME_DIR=/run/estoile WAYLAND_DISPLAY=wayland-1 DBUS_SESSION_BUS_ADDRESS=unix:path=/run/estoile/bus' ;;
    *) exit 2 ;;
esac
if [[ $2 == *-m4 || $2 == session-m4-pty ]]; then
    [[ ${M4_TRIAL:-} =~ ^trial-[a-zA-Z0-9]+$ ]] || exit 2
    work=files/m4/$M4_TRIAL
fi
if [[ ${2:-} == *-terminal ]]; then work=files/trixie; fi
if [[ $2 == session-candidate ]]; then
    [[ ${M4_CANDIDATE:-} =~ ^desktop[.][a-zA-Z0-9]{8}$ ]] || exit 2
    work=files/m4/$M4_CANDIDATE
    adb -s "$serial" shell -nT run-as "$app" test -f "$work/.ready"
fi
if [[ ${2:-} == session* ]] && adb -s "$serial" shell -nT run-as "$app" test -x "$work/usr/bin/zsh"; then
    user+=" SHELL=/usr/bin/zsh"
fi
root=/data/user/0/$app/$work
binds=$root/dev/shm:/dev/shm
if [[ ${2:-} == *-terminal ]]; then
    binds+="|/data/user/0/$app/files/home/celestia:/home/celestia"
elif [[ ${2:-} == session* ]]; then
    binds+="|$root/home/celestia:/home/celestia"
fi
lib=$root/usr/lib/aarch64-linux-gnu
ld=$lib/ld-linux-aarch64.so.1
opts=(-T)
args=-se
if [[ $2 == session-m4-pty ]]; then
    opts=(-n -tt)
    args=/tmp/check-pty
fi
adb -s "$serial" shell "${opts[@]}" "run-as $app sh -c 'cd $work && exec env -i $user DDNATV_ROOT=$root DDNATV_EXEC=$execfile DDNATV_REAL_EXE=$root/usr/bin/bash DDNATV_BINDS=\"$binds\" LD_PRELOAD=$root/usr/lib/libddnatv-hook.so LANG=C.UTF-8 PATH=/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin $execfile $ld --library-path $lib:$root/usr/lib --argv0 bash $root/usr/bin/bash $args'"
