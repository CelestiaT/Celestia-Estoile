#!/usr/bin/env bash
# Install the local .debs only after the Sid desktop transaction succeeded.
set -euo pipefail
cd "$(dirname "$0")/.."
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
tmp=$(realpath "${1:?desktop build directory required}")
packages=$(realpath "${2:?output directory of m4-packages.sh required}")
[[ ${tmp%/*} == "$PWD/build/m4c" && ${tmp##*/} =~ ^desktop[.][a-zA-Z0-9]{8}$ ]]
test -f "$tmp/configured"
test ! -e "$tmp/integrated"
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
(cd "$packages"; sha256sum -c SHA256SUMS)
mkdir -p "$root/project"
cp "$packages"/{estoile-runtime,estoile-plasma,estoile-tools,ghostty-arm64}.deb "$root/project/"
source tools/m4-qemu.sh
cd "$root"
# Remove only the pristine netbase default from this private build before
# estoile-runtime takes ownership. Never let dpkg read the validation script.
for path in etc/hosts.dpkg-old etc/hosts; do
    if [[ -f $path ]] && echo "9adb29b748caaeec3f9086e01443e5520e7d9c00ea6a5bacd73249c4c504628a  $path" | sha256sum --status -c -; then
        mv "$path" "$tmp/netbase-hosts"
    fi
done
guest bash -se <<'GUEST'
cd /
apt-get -y --no-install-recommends --no-remove install /project/*.deb </dev/null
GUEST
# NativeGuest stubs this nested exec during package installation.
guest update-mime-database /usr/share/mime
guest bash -se <<'GUEST'
cd /
dpkg --audit >/tmp/audit
if test -s /tmp/audit; then cat /tmp/audit; exit 1; fi
apt-get check
dpkg-query -W -f='${Package} ${Version}\n' >/tmp/versions
dpkg-query -S /usr/lib/libddnatv-hook.so /usr/lib/turnip.so /usr/bin/btop /usr/local/bin/ghostty /usr/local/bin/yazi /usr/bin/kwin_wayland
test "$(dpkg-divert --listpackage /usr/bin/btop)" = estoile-tools
test -x /usr/bin/btop.distrib
test -s /etc/ssl/certs/ca-certificates.crt
test -s /usr/share/glib-2.0/schemas/gschemas.compiled
test -s /usr/share/mime/mime.cache
test -x /usr/bin/zsh
test -x /usr/bin/plasmashell
test -x /usr/bin/plasma-keyboard
test -x /usr/bin/kwin_wayland
test -x /usr/lib/qt6/bin/qml
apt-mark showmanual >/tmp/manual
GUEST
if guest apt-get -s remove libkwin6 >"$tmp/remove-kwin.log" 2>&1; then
    echo "APT allowed removal of the protected compositor" >&2
    exit 1
fi
grep -q 'estoile-plasma.*Depends.*libkwin6' "$tmp/remove-kwin.log"
cd "$OLDPWD"
LC_ALL=C sort "$root/tmp/versions" >"$tmp/installed-project"
LC_ALL=C sort "$root/tmp/manual" >"$tmp/manual"
tools/m4-check-libc.sh "$root"
python3 tools/m4-audit.py "$tmp"
touch "$tmp/integrated"
