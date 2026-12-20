#!/bin/bash
# From Ghostty in a disposable package test slot after installing WPS.
set -eu
test -d /pkgtest || { echo 'Requires a package test slot' >&2; exit 1; }
app=cn.wps.wps_365
flatpak info --user --show-ref "$app" | grep -Fx "app/$app/aarch64/stable"
flatpak run --user --command=sh "$app" -ec '
    test -n "$DISPLAY"
    test -s "$XAUTHORITY"
    echo "$DISPLAY $XAUTHORITY"
    test -x /app/bin/wps_runner
'
# Optional native probe, staged only in the disposable test slot.
if test -x /pkgtest/wps-ifaces; then
    flatpak run --user --filesystem=/pkgtest:ro --command=sh "$app" -ec '
        /pkgtest/wps-ifaces || echo "Original enumeration failed"
        export LD_PRELOAD="$LD_PRELOAD:/pkgtest/estoile-wps-net.so"
        /pkgtest/wps-ifaces
    '
fi
# A closed output pipe used to abort the Android VM in LocalSocket.read.
flatpak run --user --command=sh "$app" -c 'seq 100000' | head -1
flatpak run --user --command=sh "$app" -ec 'echo "Spawner still available"'
# The vendor shell script unconditionally exits 0. Check the actual window.
flatpak run --user "$app"
echo 'Check for a responsive editor window. Wrapper exit status is insufficient.'
