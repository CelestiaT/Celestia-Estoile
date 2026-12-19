#!/usr/bin/env bash
# Each phase starts a fresh Android process and a new Plasma session.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?serial}
candidate=${2:?candidate}
[[ $candidate =~ ^desktop[.][a-zA-Z0-9]{8}$ ]]
shift 2
app=org.celestia.estoile
mkdir -p build/m4d
if (( !$# )); then set -- install restart remove; fi
for phase; do
    case $phase in install|restart|remove) ;; *) exit 2 ;; esac
    log=build/m4d/apt-$phase.log
    adb -s "$serial" shell am instrument -w -e candidate "$candidate" -e apt "$phase" "$app/.PlasmaTest" | tee "$log"
    if ! grep -q "success $phase" "$log" || ! grep -q 'INSTRUMENTATION_CODE: -1' "$log"; then
        adb -s "$serial" shell run-as "$app" tail -n 15 cache/plasma68/apt-terminal.log "files/m4/$candidate/tmp/apt-errors"
        exit 1
    fi
    adb -s "$serial" exec-out run-as "$app" cat "cache/plasma68/apt-$phase.png" >"build/m4d/apt-$phase.png"
done
