#!/usr/bin/env bash
# Disposable clone of an audited M4 desktop. Never run apt on the original.
set -euo pipefail
cd "$(dirname "$0")/.."
desktop=$(realpath "${1:?integrated desktop build}")
deb=$(realpath "${2:?estoile-apt.deb}")
[[ ${desktop%/*} == "$PWD/build/m4c" && -f $desktop/integrated ]]
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
tmp=$(mktemp -d "$PWD/build/m4c/transactions.XXXXXXXX")
echo "$tmp"
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
cp -a --reflink=auto "$desktop/root" "$root"
python3 - "$desktop/root" "$root" <<'PY'
import sys, runpy
from pathlib import Path
link = runpy.run_path("tools/m4-deploy.py")["link_target"]
source, root = map(Path, sys.argv[1:])
for path in root.rglob("*"):
    if path.is_symlink():
        original = str(path.readlink())
        relative = link(source, path.relative_to(root), original)
        if relative != original:
            path.unlink()
            path.symlink_to(relative)
PY
tools/m4-apt-fixture.sh "$root"
cp "$deb" "$root/tmp/estoile-apt.deb"
awk '$1=="bash" {print $2 "  build/m4/debs/bash.deb"}' desktop/m4-system.lock | sha256sum -c -
cp build/m4/debs/bash.deb "$root/tmp/bash.deb"
mkdir -p "$root/run/estoile"
source tools/m4-qemu.sh
if [[ ${3:-} == --sdk ]]; then
    sha256sum -c desktop/m4-addons.sha256
    while read -r name digest path version; do
        echo "$digest  build/m4/debs/$name.deb" | sha256sum --quiet -c -
        install -Dm644 "build/m4/debs/$name.deb" "$root/srv/sid/$path"
    done <build/m4/dev.lock
fi
project=$PWD
cd "$root"
guest dpkg -i /tmp/estoile-apt.deb
if [[ ${3:-} == --archive ]]; then
    source "$project/tests/m4-archive.sh"
    exit 0
fi
guest_env=(DDNATV_USER=app USER=celestia)
guest bash -se <<'GUEST'
export PATH=/usr/local/bin:$PATH
test "$(id -u)" != 0
sudo apt update </dev/null
sudo apt-get -y install hello kcalc </dev/null
hello
test -s /usr/share/applications/org.kde.kcalc.desktop
grep -Fx hello /var/lib/estoile/added
grep -Fx kcalc /var/lib/estoile/added
sudo apt-get -y reinstall hello kcalc </dev/null
sudo apt-get -y remove hello kcalc </dev/null
test ! -s /var/lib/estoile/added
test ! -e /usr/share/applications/org.kde.kcalc.desktop
test "$(id -u)" != 0
GUEST
mkdir -p srv/bad/dists/sid
sed 's/^Origin: Debian$/Origin: Invalid/' srv/sid/dists/sid/InRelease >srv/bad/dists/sid/InRelease
sed 's@/srv/sid@/srv/bad@' etc/apt/sources.list.d/estoile-test.list >tmp/bad.list
guest_env=()
if guest apt-get -o Dir::Etc::sourcelist=/tmp/bad.list -o Dir::Etc::sourceparts=- -o APT::Update::Error-Mode=any update >"$tmp/invalid.log" 2>&1; then exit 1; fi
grep -q 'Signature verification failed' "$tmp/invalid.log"
guest apt-cache policy hello | grep 'Candidate: 2.12.3-1'
guest_env=(DDNATV_USER=app USER=celestia)
if guest bash -c '/usr/local/bin/sudo apt-get -y reinstall /tmp/bash.deb' >"$tmp/blocked.log" 2>&1; then exit 1; fi
grep 'Protected desktop package: bash' "$tmp/blocked.log"
if [[ ${3:-} == --sdk ]]; then
    guest bash -ec '/usr/local/bin/sudo apt-get -y --no-remove install build-essential python3-venv python3-pip python3-dev pipx cargo rustc nodejs npm libnode-dev pkg-config libssl-dev'
    guest bash -se <"$project/tests/m4-dev.sh"
fi
