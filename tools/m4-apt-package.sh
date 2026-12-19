#!/usr/bin/env bash
# Build a separate candidate-only package on a disposable core.
set -euo pipefail
cd "$(dirname "$0")/.."
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
tmp=$(mktemp -d "$PWD/build/m4c/apt.XXXXXXXX")
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
mkdir "$root"
python3 tools/m4-copy-core.py "${1:?configured core}" "$root"
source tools/m4-qemu.sh
pkg=$root/estoile-apt
mkdir -p "$pkg"/{DEBIAN,usr/share/estoile,usr/lib/estoile}
cat >"$pkg/DEBIAN/control" <<'CONTROL'
Package: estoile-apt
Version: 0.18.0+m4.6
Architecture: arm64
Protected: yes
Depends: estoile-plasma (= 0.17.0+m4.1), util-linux, shared-mime-info
Maintainer: Celestia-Estoile <estoile@localhost>
Description: Desktop APT transaction checks and KDE refresh
CONTROL
install -Dm755 desktop/m4/apt/sudo "$pkg/usr/local/bin/sudo"
install -m755 desktop/m4/apt/estoile-replay "$pkg/usr/local/bin/"
install -m755 desktop/m4/apt/{guard,transaction} "$pkg/usr/lib/estoile"
ln -s ../../bin/update-mime-database "$pkg/usr/lib/estoile/refresh-mime"
install -Dm644 desktop/m4/apt/95estoile "$pkg/etc/apt/apt.conf.d/95estoile"
echo /etc/apt/apt.conf.d/95estoile >"$pkg/DEBIAN/conffiles"
if [[ ${3:-} == --snapshot ]]; then
    install -m644 desktop/m4/apt/sid.sources "$pkg/usr/share/estoile/"
    (cd "$pkg/usr/share/estoile" && sha256sum sid.sources >sid.sources.sha256)
    install -m644 desktop/m4/apt/snapshot "$pkg/usr/lib/estoile/"
    install -m644 desktop/m4/apt/96estoile-snapshot "$pkg/etc/apt/apt.conf.d/"
    awk '$2=="build/k68/sid.release" {print $1}' desktop/m4.sha256 >"$pkg/usr/share/estoile/sid.sha256"
    grep -Exq '[0-9a-f]{64}' "$pkg/usr/share/estoile/sid.sha256"
fi
{ cat desktop/m4/{protected,plasma}; printf '%s\n' estoile-{runtime,plasma,apt}; } | LC_ALL=C sort -u >"$pkg/usr/share/estoile/protected"
{ cat "${2:?integrated desktop build}/manual"; echo estoile-apt; } | LC_ALL=C sort -u >"$pkg/usr/share/estoile/base-manual"
(cd "$pkg"; find . -type f ! -path './DEBIAN/*' -printf '%P\0' | LC_ALL=C sort -z | xargs -0 md5sum >DEBIAN/md5sums)
cd "$root"
guest dpkg-deb --root-owner-group -Znone --build /estoile-apt /estoile-apt.deb
echo "$root/estoile-apt.deb"
