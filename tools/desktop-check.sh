#!/usr/bin/env bash
# Offline only. Resolve the next desktop on the same trixie-slim base as the APK.
set -euo pipefail
cd "$(dirname "$0")/.."
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
root=$tmp/debian
lib=$root/usr/lib/aarch64-linux-gnu
mkdir "$root"
python3 - "$root" <<'PY'
from zipfile import ZipFile
from pathlib import Path
import sys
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
release=build/debian/InRelease
gpgv --keyring "$root/usr/share/keyrings/debian-archive-keyring.pgp" "$release"
grep -qx 'Codename: trixie' "$release"
sha=$(awk 'length($1)==64 && $3=="main/binary-arm64/Packages.xz" {print $1}' "$release")
echo "$sha  build/debian/arm64.xz" | sha256sum -c -
lists=$root/var/lib/apt/lists
mkdir -p "$lists/partial" "$root/dev/shm"
prefix=$lists/mirrors.tuna.tsinghua.edu.cn_debian_dists_trixie
cp "$release" "${prefix}_InRelease"
xz -dc build/debian/arm64.xz > "${prefix}_main_binary-arm64_Packages"
cp app/build/runtime/assets/libddnatv-hook.so "$root/usr/lib/"
execfile=$PWD/app/build/runtime/jniLibs/arm64-v8a/libddexec.so
gcc -static -nostdlib -DQEMU_PATH="\"$qemu\"" -DLOADER_PATH="\"$execfile\"" tests/relay.S -o "$tmp/relay"
guest() {
    local name=$1
    shift
    env -i PATH=/usr/bin:/bin HOME=/root LANG=C TERM=dumb DDNATV_EXEC="$tmp/relay" DDNATV_ROOT="$root" \
        DDNATV_REAL_EXE="$root/usr/bin/$name" "$qemu" -E LD_PRELOAD="$root/usr/lib/libddnatv-hook.so" \
        "$lib/ld-linux-aarch64.so.1" --library-path "$lib:$root/usr/lib" --argv0 "$name" "$root/usr/bin/$name" "$@"
}
guest dpkg --audit > "$tmp/audit"
if [[ -s $tmp/audit ]]; then cat "$tmp/audit"; exit 1; fi
guest apt-get check
guest apt-get -s --no-install-recommends install plasma-workspace plasma-desktop kwin-wayland \
    qt6-wayland dbus-daemon fonts-wqy-microhei breeze-cursor-theme kwin-style-breeze systemsettings kscreen kwrite dolphin firefox-esr \
    libadwaita-1-0 libgtk-4-1 libonig5 libglib2.0-bin \
    > "$tmp/simulation"
grep '^Inst plasma-workspace ' "$tmp/simulation"
cp "$tmp/simulation" build/plasma-apt.txt
python3 tools/plasma-manifest.py
{
    awk '{print $1,$2,$3}' build/plasma-packages.txt
    grep '^qml-qt6 ' desktop/quick.lock
} >build/plasma.lock
diff -u desktop/plasma.lock build/plasma.lock
