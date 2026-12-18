#!/usr/bin/env bash
# Install the pinned local packages under the debug app UID. Never use the terminal root.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?ADB serial required}
app=org.celestia.estoile
device() { adb -s "$serial" shell -T "$@"; }
work=files/m3/plasma68
device run-as "$app" test ! -e "$work" || { echo "Preview already exists"; exit 1; }
test -s desktop/plasma68.lock
check_space=$(device run-as "$app" df -k . | awk 'NR==2 {print $4}')
(( check_space >= 5*1024*1024 )) || { echo "Need 5 GiB for staging"; exit 1; }
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
awk '{print $2 "  build/k68/debs/" $1 ".deb"}' desktop/plasma68.lock | sha256sum --quiet -c -
python3 - "$tmp" <<'PY'
import sys
from pathlib import Path
from zipfile import ZipFile
root=Path(sys.argv[1])
with ZipFile('app/build/base/debian.zip') as z:
    for name in z.namelist():
        if name == 'links.tsv': continue
        if name.endswith('/'):
            (root/name).mkdir(parents=True,exist_ok=True)
            continue
        path=root/name[2:]
        path.parent.mkdir(parents=True,exist_ok=True)
        path.write_bytes(z.read(name))
        if name.startswith('x/'): path.chmod(0o755)
    for line in z.read('links.tsv').decode().splitlines():
        path,target=line.split('\t')
        (root/path).symlink_to(target)
PY
while read -r name _; do
    ar p "build/k68/debs/$name.deb" data.tar.xz | tar --no-same-owner --no-overwrite-dir -xJf - -C "$tmp"
done <desktop/plasma68.lock
lib=$tmp/usr/lib/aarch64-linux-gnu
stdlib=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-2*.jar' -print -quit)
java -cp "app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes:$stdlib" tests/PatchTest.java "$lib/ld-linux-aarch64.so.1" "$lib/libc.so.6"
cp app/build/runtime/assets/libddnatv-hook.so "$tmp/usr/lib/"
mkdir -p "$tmp"/{dev/shm,run,home/celestia}
unzip -p build/dd-turnip.zip linux/libvulkan_freedreno.so > "$tmp/usr/lib/turnip.so"
echo '{"file_format_version":"1.0.0","ICD":{"library_path":"/usr/lib/turnip.so","api_version":"1.3.0"}}' > "$tmp/usr/lib/turnip.json"
ln -s 5120x2880.png "$tmp/usr/share/wallpapers/Next/contents/images/1280x800.png"
mkdir -p "$tmp/run/estoile"
chmod 700 "$tmp/run/estoile"

device run-as "$app" mkdir -p "$work"
tar --hard-dereference -C "$tmp" -cf - . | device "run-as $app sh -c 'cd $work && tar -xf -'"
tools/plasma-guest.sh "$serial" stage68 <<'GUEST'
cd /
/usr/sbin/ldconfig
glib-compile-schemas /usr/share/glib-2.0/schemas
dbus-uuidgen --ensure=/etc/machine-id
export LD_LIBRARY_PATH=/usr/lib/aarch64-linux-gnu/libproxy:/usr/lib/aarch64-linux-gnu/pulseaudio
QT_QPA_PLATFORM=offscreen kwin_wayland --version
QT_QPA_PLATFORM=offscreen plasmashell --version
QT_QPA_PLATFORM=offscreen plasma-keyboard --version
GUEST
tools/install-apps68.sh "$serial"
device run-as "$app" touch "$work/.ready"
