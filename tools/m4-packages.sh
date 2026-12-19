#!/usr/bin/env bash
# Assemble project-owned packages using the pinned ARM64 dpkg-deb.
set -euo pipefail
cd "$(dirname "$0")/.."
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
tmp=$(mktemp -d "$PWD/build/m4c/packages.XXXXXXXX")
echo "$tmp/root/out"
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
mkdir "$root"
python3 tools/m4-copy-core.py "${1:?configured host core}" "$root"
source tools/m4-qemu.sh
mkdir "$root/out"
export LC_ALL=C
version=0.17.0+m4.1
locked() {
    awk -v p="$1" '$1==p {print $4; found=1} END {exit !found}' desktop/m4-system.lock
}
package() {
    pkg=$root/$1
    mkdir -p "$pkg/DEBIAN"
    cat >"$pkg/DEBIAN/control" <<CONTROL
Package: $1
Version: $version
Architecture: arm64
Maintainer: Celestia-Estoile <estoile@localhost>
Description: $2
CONTROL
}
# Exact versions make an incompatible partial upgrade unsatisfiable. Also
# protect the metapackage from automatic removal by the dependency solver.
protect() {
    local name dep=()
    while read -r name; do dep+=("$name (= $(locked "$name"))"); done <"$1"
    shift
    dep+=("$@")
    (IFS=,; printf 'Protected: yes\nDepends: %s\n' "${dep[*]}") >>"$pkg/DEBIAN/control"
}

package estoile-runtime "NativeGuest and Android session policy"
protect desktop/m4/protected
install -Dm755 app/build/runtime/assets/libddnatv-hook.so "$pkg/usr/lib/libddnatv-hook.so"
mkdir -p "$pkg/usr/sbin" "$pkg/etc/apt/apt.conf.d"
printf '#!/bin/sh\nexit 101\n' >"$pkg/usr/sbin/policy-rc.d"
chmod 755 "$pkg/usr/sbin/policy-rc.d"
unzip -p app/build/base/debian.zip f/etc/apt/apt.conf.d/90estoile >"$pkg/etc/apt/apt.conf.d/90estoile"
printf '127.0.0.1 localhost estoile\n::1 localhost\n' >"$pkg/etc/hosts"
printf 'estoile\n' >"$pkg/etc/hostname"
printf '%s\n' /etc/apt/apt.conf.d/90estoile /etc/hosts /etc/hostname >"$pkg/DEBIAN/conffiles"

package estoile-plasma "Adreno 660 nested Plasma integration"
protect desktop/m4/plasma "estoile-runtime (= $version)"
wayland=app/build/wayland/assets/wayland
for so in kgsl68.so libestoile-pen68.so; do
    install -Dm755 "$wayland/$so" "$pkg/usr/lib/aarch64-linux-gnu/$so"
done
install -Dm755 "$wayland/target" "$pkg/usr/bin/estoile-target"
echo '81db74cff1bf6568581cfd79203bec22f48856006aeac09e9e0a3eb3f9416fc1  build/dd-turnip.zip' | sha256sum -c -
unzip -p build/dd-turnip.zip linux/libvulkan_freedreno.so >"$pkg/usr/lib/turnip.so"
echo '{"file_format_version":"1.0.0","ICD":{"library_path":"/usr/lib/turnip.so","api_version":"1.3.0"}}' >"$pkg/usr/lib/turnip.json"
assets=app/src/main/assets/plasma
install -Dm644 "$assets/session.conf" "$pkg/etc/estoile-session.conf"
echo /etc/estoile-session.conf >"$pkg/DEBIAN/conffiles"
share=usr/local/share/estoile
install -Dm644 -t "$pkg/$share" desktop/Sky.qml "$assets"/{DesktopSky.qml,favorite.sh,layout.js}
install -Dm644 "$assets/sky.desktop" "$pkg/usr/local/share/applications/org.celestia.Sky.desktop"
wall=$pkg/usr/share/wallpapers/Next/contents/images
mkdir -p "$wall"
ln -s 5120x2880.png "$wall/1280x800.png"

package estoile-tools "Android-compatible Ghostty, btop, Yazi and Zsh defaults"
printf 'Depends: ghostty (= 1.4.0-0~ppa2), btop (= %s), zsh, estoile-runtime (= %s)\n' "$(locked btop)" "$version" >>"$pkg/DEBIAN/control"
echo 'ceaf126fb1714427e910dddb2a5bc4062128415092da7b0a50cd7610d04e8ec3  build/ghostty-arm64.deb' | sha256sum -c -
cp build/ghostty-arm64.deb "$root/out/"
ar p build/ghostty-arm64.deb data.tar.xz | tar -xJO ./usr/bin/ghostty | python3 tools/ghostty-5.4.py
install -Dm755 build/ghostty-5.4 "$pkg/usr/local/bin/ghostty"
launcher=usr/share/applications/com.mitchellh.ghostty.desktop
mkdir -p "$pkg/usr/local/share/applications"
ar p build/ghostty-arm64.deb data.tar.xz | tar -xJO "./$launcher" | \
    sed 's|^Exec=ghostty|Exec=/usr/local/bin/ghostty|;s/^DBusActivatable=true/DBusActivatable=false/' >"$pkg/usr/local/${launcher#usr/}"
tools/build-btop68.sh
install -Dm755 build/k68/btop-estoile "$pkg/usr/bin/btop"
ln -s ../../bin/btop "$pkg/usr/local/bin/btop"
cat >"$pkg/DEBIAN/preinst" <<'SH'
#!/bin/sh
set -e
dpkg-divert --package estoile-tools --rename --divert /usr/bin/btop.distrib --add /usr/bin/btop
SH
cat >"$pkg/DEBIAN/postrm" <<'SH'
#!/bin/sh
set -e
case "$1" in
    remove|abort-install)
        dpkg-divert --package estoile-tools --rename --divert /usr/bin/btop.distrib --remove /usr/bin/btop ;;
esac
SH
chmod 755 "$pkg/DEBIAN/postrm"
cat >"$pkg/DEBIAN/postrm" <<'SH'
#!/bin/sh
set -e
case "$1" in
    remove|abort-install|disappear)
        dpkg-divert --package estoile-tools --rename --divert /usr/bin/btop.distrib --remove /usr/bin/btop ;;
esac
SH
chmod 755 "$pkg/DEBIAN/"{preinst,postrm}
echo '02807f08d6b589b65b7516a4e259d83f5995d7a23bb12b3a155141385b370b3a  build/k68/yazi.zip' | sha256sum -c -
mkdir -p "$pkg/usr/share/zsh/vendor-completions" "$pkg/usr/share/doc/estoile-tools"
for cmd in ya yazi; do
    unzip -p build/k68/yazi.zip "*/$cmd" >"$pkg/usr/local/bin/$cmd"
    chmod 755 "$pkg/usr/local/bin/$cmd"
    unzip -p build/k68/yazi.zip "*/completions/_$cmd" >"$pkg/usr/share/zsh/vendor-completions/_$cmd"
done
unzip -p build/k68/yazi.zip '*/LICENSE' >"$pkg/usr/share/doc/estoile-tools/yazi.LICENSE"
install -Dm644 desktop/estoile.zshrc "$pkg/$share/zshrc"
for pkg in "$root"/estoile-*; do
    (cd "$pkg"; find . -type f ! -path './DEBIAN/*' -printf '%P\0' | sort -z | xargs -0 md5sum >DEBIAN/md5sums)
done
cd "$root"
guest bash -se <<'GUEST'
cd /
export SOURCE_DATE_EPOCH=1797552000
for package in estoile-*; do
    dpkg-deb --root-owner-group -Znone --build "$package" "/out/$package.deb"
done
GUEST
(cd out; sha256sum *.deb >SHA256SUMS)
