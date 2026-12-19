#!/usr/bin/env bash
# Only use with an idle app and a disposable, non-active snapshot slot.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?serial}
candidate=${2:?test slot}
[[ $candidate =~ ^desktop[.][a-zA-Z0-9]{8}$ ]]
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
tmp=$(mktemp -d "$PWD/build/m4c/interrupt.XXXXXXXX")
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
mkdir "$root"
python3 tools/m4-copy-core.py "${3:?host bootstrap core}" "$root"
source tools/m4-qemu.sh
mkdir -p "$root/fixture/DEBIAN"
cat >"$root/fixture/DEBIAN/control" <<'CONTROL'
Package: estoile-interrupt-test
Version: 1
Architecture: arm64
Maintainer: Celestia <test@localhost>
Description: Wait for the test harness before configuring
CONTROL
cat >"$root/fixture/DEBIAN/postinst" <<'POST'
#!/bin/sh
set -eu
if test ! -e /tmp/interrupt-started; then
    touch /tmp/interrupt-started
    sleep 90
    exit 42
fi
POST
chmod 755 "$root/fixture/DEBIAN/postinst"
(cd "$root"; guest dpkg-deb --root-owner-group -Znone --build /fixture /interruption.deb)
app=org.celestia.estoile
work=files/m4/$candidate
device() { adb -s "$serial" shell -T "$@"; }
device "! pidof $app"
hash=$(sha256sum "$root/interruption.deb" | cut -d' ' -f1)
device "run-as $app sh -c 'cd $work && test ! -e .imported && test -f .ready && test ! -e run/estoile/wayland-1 &&
    test ! -e tmp/interrupt-started && test ! -e var/lib/dpkg/info/estoile-interrupt-test.list &&
    cat >tmp/interruption.deb && echo \"$hash  tmp/interruption.deb\" | sha256sum -c -'" <"$root/interruption.deb"
device am instrument -w -e candidate "$candidate" "$app/.InterruptedInstallTest" >"$tmp/instrument.log" 2>&1 &
runner=$!
for attempt in {1..30}; do
    if ! kill -0 "$runner" 2>/dev/null; then cat "$tmp/instrument.log"; exit 1; fi
    if device "run-as $app sh -c 'cd $work && test -f tmp/interrupt-started && grep -q ^estoile-interrupt-test var/lib/estoile/pending'"; then
        device am force-stop "$app"
        wait "$runner" || true
        echo "Stopped during postinst: $candidate"
        exit 0
    fi
    sleep 1
done
exit 1
