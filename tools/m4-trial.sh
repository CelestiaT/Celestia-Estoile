#!/usr/bin/env bash
# Disposable NativeGuest probe. No live desktop, terminal or shared HOME.
set -euo pipefail
cd "$(dirname "$0")/.."
serial=${1:?ADB serial required}
app=org.celestia.estoile
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export M4_TRIAL=trial-${tmp##*.}
work=files/m4/$M4_TRIAL
echo "$work"
case ${2:-trixie} in
    trixie) python3 tools/unpack-base.py "$tmp" ;;
    configured) python3 tools/m4-copy-core.py "${3:?host core directory required}" "$tmp" ;;
    sid)
        # ABI probe only. No forged dpkg records for the extracted runtime.
        sha256sum -c desktop/m4.sha256
        mkdir -p "$tmp"/{var/lib/dpkg/{info,updates,triggers},var/lib/apt/lists/partial,var/cache/apt/archives/partial,etc/apt/sources.list.d}
        touch "$tmp"/var/lib/dpkg/status
        mkdir -p "$tmp/etc/apt/apt.conf.d"
        unzip -p app/build/base/debian.zip f/etc/apt/apt.conf.d/90estoile >"$tmp/etc/apt/apt.conf.d/90estoile"
        while read -r name version; do
            deb=build/m4/debs/$name.deb
            awk -v n="$name" -v v="$version" -v f="$deb" '$1==n && $4==v {print $2 "  " f}' build/m4/system.lock | sha256sum --quiet -c -
            ar p "$deb" data.tar.xz | tar --no-same-owner --no-overwrite-dir -xJf - -C "$tmp"
        done <desktop/m4-core.lock
        cp "$tmp/usr/share/base-passwd/passwd.master" "$tmp/etc/passwd"
        cp "$tmp/usr/share/base-passwd/group.master" "$tmp/etc/group"
        ;;
    *) exit 2 ;;
esac
lib=$tmp/usr/lib/aarch64-linux-gnu
stdlib=$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/org.jetbrains.kotlin/kotlin-stdlib" -name 'kotlin-stdlib-2*.jar' -print -quit)
reference=$lib
if [[ ${2:-} == configured ]]; then
    # NativeGuest already patches the two binaries when dpkg replaces them.
    # Compare against an independent patch of the locked Debian originals.
    reference=$tmp/tmp/reference
    mkdir "$reference"
    awk '$1=="libc6" {print $2 "  build/m4/debs/libc6.deb"}' desktop/m4-system.lock | sha256sum -c -
    ar p build/m4/debs/libc6.deb data.tar.xz | tar -xJf - -C "$reference" --strip-components=4 \
        ./usr/lib/aarch64-linux-gnu/{ld-linux-aarch64.so.1,libc.so.6}
fi
java -cp "app/build/intermediates/built_in_kotlinc/debug/compileDebugKotlin/classes:$stdlib" tests/PatchTest.java "$reference/ld-linux-aarch64.so.1" "$reference/libc.so.6"
if [[ ${2:-} == configured ]]; then
    for file in ld-linux-aarch64.so.1 libc.so.6; do cmp "$reference/$file" "$lib/$file"; done
fi
cp app/build/runtime/assets/libddnatv-hook.so "$tmp/usr/lib/"
mkdir -p "$tmp"/{dev/shm,run,home/celestia}
mkdir -p "$tmp/usr/local/bin" "$tmp/tmp"
awk '$1=="tree" {print $2 "  build/k68/debs/tree.deb"}' desktop/apps68.lock | sha256sum -c -
cp build/k68/debs/tree.deb "$tmp/tmp/"
cat >"$tmp/usr/local/bin/sudo" <<'GUEST'
#!/bin/bash
set -eu
[[ ${DDNATV_USER:-} == app ]] || exit 1
case ${1:-} in apt-get|apt|dpkg|id) ;; *) exit 2 ;; esac
export HOME=/root USER=root LOGNAME=root DDNATV_BECOME=root
command=$1
shift
exec "/usr/bin/$command" "$@"
GUEST
chmod 755 "$tmp/usr/local/bin/sudo"
device() { adb -s "$serial" shell -T "$@"; }
device run-as "$app" mkdir -p files/m4
device run-as "$app" mkdir "$work"
tar --exclude=./tmp/reference --hard-dereference -C "$tmp" -czf - . | device "run-as $app sh -c 'cd $work && tar -xzf -'"
tools/plasma-guest.sh "$serial" session-m4 <<'GUEST'
cd /tmp
set -ex
umask 022
uid=$(id -u)
test "$uid" != 0
test "$(sudo id -u)" = 0
test "$(id -u)" = "$uid"
apt-get --version
dpkg --version
sudo apt-get check
if test ! -s /var/lib/dpkg/status; then
    mkdir -p probe/DEBIAN probe/usr/bin
    printf '%s\n' 'Package: estoile-probe' 'Version: 1' 'Architecture: arm64' 'Maintainer: Estoile <test@example.invalid>' 'Description: Interrupted configuration test' >probe/DEBIAN/control
    printf '%s\n' '#!/bin/sh' 'test "$(id -u)" = 0 && test -e /tmp/resume' >probe/DEBIAN/postinst
    printf '%s\n' '#!/bin/sh' 'echo recovered' >probe/usr/bin/estoile-probe
    chmod 755 probe/DEBIAN probe/DEBIAN/postinst probe/usr/bin/estoile-probe
    dpkg-deb --build --root-owner-group probe
    if sudo apt-get install -y ./probe.deb; then exit 1; fi
    dpkg-query -W -f='${Status}' estoile-probe | grep half-configured
    touch resume
    sudo dpkg --configure -a
    test "$(estoile-probe)" = recovered
    sudo apt-get purge -y estoile-probe
    test ! -e /usr/bin/estoile-probe
else
    sudo apt-get install -y ./tree.deb
    tree --version
    sudo dpkg -S /usr/bin/tree
    sudo apt-get purge -y tree
    test ! -e /usr/bin/tree
fi
sudo dpkg --audit > audit
test ! -s audit
sudo apt-get check
test "$(id -u)" = "$uid"
cat >/tmp/check-pty <<'PTY'
set -e
test -t 0 && test -t 1 || exit 1
tty
uid=$(id -u)
test "$uid" != 0
test "$(sudo id -u)" = 0
sudo apt-get check
test "$(id -u)" = "$uid"
echo "PTY OK"
PTY
GUEST
tools/plasma-guest.sh "$serial" session-m4-pty
