#!/usr/bin/env bash
# Run a maintenance/diagnostic script from stdin, scoped to the private Plasma tree.
set -euo pipefail
serial=${1:?ADB serial required}
app=org.celestia.estoile
base=$(adb -s "$serial" shell -nT pm path "$app" | head -1)
execfile=${base%/*}/lib/arm64/libddexec.so
execfile=${execfile#package:}
work=files/m3/plasma-v1.installing
case ${2:-session} in
    stage|stage68) user='HOME=/root USER=root DEBIAN_FRONTEND=noninteractive' ;;
    session|session68) user='DDNATV_USER=app HOME=/home/celestia USER=celestia LD_LIBRARY_PATH=/usr/lib/aarch64-linux-gnu/libproxy:/usr/lib/aarch64-linux-gnu/pulseaudio XDG_RUNTIME_DIR=/run/estoile WAYLAND_DISPLAY=wayland-1 DBUS_SESSION_BUS_ADDRESS=unix:path=/run/estoile/bus' ;;
    *) exit 2 ;;
esac
if [[ ${2:-} == *68 ]]; then work=files/m3/plasma68; fi
root=/data/user/0/$app/$work
lib=$root/usr/lib/aarch64-linux-gnu
ld=$lib/ld-linux-aarch64.so.1
adb -s "$serial" shell -T "run-as $app sh -c 'cd $work && exec env -i $user DDNATV_ROOT=$root DDNATV_EXEC=$execfile DDNATV_REAL_EXE=$root/usr/bin/bash DDNATV_BINDS=$root/dev/shm:/dev/shm LD_PRELOAD=$root/usr/lib/libddnatv-hook.so LANG=C.UTF-8 PATH=/usr/sbin:/usr/bin:/sbin:/bin $execfile $ld --library-path $lib:$root/usr/lib --argv0 bash $root/usr/bin/bash -se'"
