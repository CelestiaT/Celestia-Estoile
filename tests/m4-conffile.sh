#!/usr/bin/env bash
# Test normal interactive dpkg conflict resolution on the disposable offline clone.
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(realpath "${1:?host transaction directory}")
[[ ${tmp%/*} == "$PWD/build/m4c" && ${tmp##*/} =~ ^transactions[.][a-zA-Z0-9]{8}$ ]]
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
source tools/m4-qemu.sh
cd "$root"
mkdir -p tmp/config-test/{DEBIAN,etc}
for v in 1 2; do
    cat >tmp/config-test/DEBIAN/control <<CONTROL
Package: estoile-conf-test
Version: $v
Architecture: arm64
Maintainer: Celestia <test@localhost>
Description: Disposable configuration conflict
CONTROL
    echo /etc/estoile-conf-test >tmp/config-test/DEBIAN/conffiles
    echo "default $v" >tmp/config-test/etc/estoile-conf-test
    guest dpkg-deb --root-owner-group -Znone --build /tmp/config-test "/tmp/config-$v.deb"
done
guest_env=(DDNATV_USER=app USER=celestia)
guest bash -se <<'GUEST'
export PATH=/usr/local/bin:$PATH
sudo apt-get -y install /tmp/config-1.deb </dev/null
echo custom >/etc/estoile-conf-test
printf 'N\n' | sudo apt-get -y install /tmp/config-2.deb
grep -Fx custom /etc/estoile-conf-test
grep -Fx 'default 2' /etc/estoile-conf-test.dpkg-dist
sudo apt-get -y purge estoile-conf-test </dev/null
test ! -s /var/lib/estoile/audit
echo "Conflict passed"
GUEST
