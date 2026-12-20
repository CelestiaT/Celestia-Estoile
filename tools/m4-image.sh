#!/usr/bin/env bash
# Build only from an audited, integrated M4 host tree.
set -euo pipefail
cd "$(dirname "$0")/.."
core=${1:?configured core root}
src=$(realpath "${2:?integrated M4 build}")
[[ $src == "$PWD"/build/m4c/desktop.???????? && -f $src/integrated ]]
python3 tools/m4-audit.py "$src"
tmp=$(mktemp -d "$PWD/build/m4c/desktop.XXXXXXXX")
echo "$tmp"
root=$tmp/root
mkdir "$root"
tar -C "$src/root" --exclude=./packages --exclude=./project -cf - . | tar -C "$root" -xf -
python3 - "$src/root" "$root" <<'PY'
import os, sys
from pathlib import Path
old, root = map(Path, sys.argv[1:])
for path in root.rglob('*'):
    if path.is_symlink() and path.readlink().is_absolute():
        dest = path.readlink()
        dest = dest.relative_to(old if dest.is_relative_to(old) else '/')
        if '..' in dest.parts:
            raise ValueError(path)
        path.unlink()
        path.symlink_to(os.path.relpath(root / dest, path.parent))
PY
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
lib=$root/usr/lib/aarch64-linux-gnu
source tools/m4-qemu.sh
mkdir "$root/packages"
for group in fcitx konsole flatpak krita6; do
    lock=desktop/m4-$group.lock
    tools/prepare-kwin.sh "$lock"
    while read -r name hash path; do
        cp "build/kwin/$name.deb" "$root/packages/"
    done <"$lock"
done
apt_deb=$(tools/m4-apt-package.sh "$core" "$src" --snapshot | tail -1)
cp "$apt_deb" "$root/tmp/apt.deb"
install -Dm755 desktop/m4/krita "$root/usr/local/bin/krita"
install -Dm644 app/src/main/assets/flatpak/flathub.flatpakrepo "$root/usr/local/share/estoile/flathub.flatpakrepo"
cd "$root"
guest bash -se <<'GUEST'
cd /
apt-get -y --no-remove --no-install-recommends install /packages/*.deb </dev/null
dpkg -i /tmp/apt.deb
dpkg --audit >/tmp/audit
cat /tmp/audit
test ! -s /tmp/audit
apt-get check
test "$(PATH=/usr/local/bin:$PATH command -v krita)" = /usr/local/bin/krita
dpkg-query -W krita krita-data konsole fcitx5-pinyin flatpak
dpkg-query -W -f='${Package} ${Version}\n' >/tmp/versions
GUEST
guest update-mime-database /usr/share/mime
cd "$OLDPWD"
LC_ALL=C sort "$root/tmp/versions" >"$tmp/installed-project"
touch "$tmp/provisioned"
tools/m4-image-finish.sh "$tmp"
