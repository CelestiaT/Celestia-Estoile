#!/usr/bin/env bash
# Only run on a disposable host transaction clone, never the original desktop.
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(realpath "${1:?host transaction directory}")
[[ ${tmp%/*} == "$PWD/build/m4c" && ${tmp##*/} =~ ^transactions[.][a-zA-Z0-9]{8}$ ]]
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
source tools/m4-qemu.sh
cd "$root"
mkdir -p tmp/fixture/DEBIAN
cat >tmp/fixture/DEBIAN/control <<'CONTROL'
Package: estoile-recovery-test
Version: 1
Architecture: arm64
Maintainer: Celestia <test@localhost>
Description: Disposable interrupted configuration fixture
CONTROL
cat >tmp/fixture/DEBIAN/postinst <<'POST'
#!/bin/sh
test -f /tmp/allow-configuration || exit 42
POST
chmod 755 tmp/fixture/DEBIAN/postinst
guest dpkg-deb --root-owner-group -Znone --build /tmp/fixture /tmp/fixture.deb
guest_env=(DDNATV_USER=app USER=celestia)
guest bash -se <"$OLDPWD/tests/m4-recovery-guest.sh"
