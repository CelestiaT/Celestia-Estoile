#!/usr/bin/env bash
# Repeat a small manual manifest on a disposable offline candidate.
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(realpath "${1:?host transaction directory}")
[[ ${tmp%/*} == "$PWD/build/m4c" && ${tmp##*/} =~ ^transactions[.][a-zA-Z0-9]{8}$ ]]
root=$tmp/root
lib=$root/usr/lib/aarch64-linux-gnu
qemu=$(command -v "${QEMU_AARCH64:-qemu-aarch64}")
source tools/m4-qemu.sh
cd "$root"
guest_env=(DDNATV_USER=app USER=celestia)
guest bash -se <<'GUEST'
export PATH=/usr/local/bin:$PATH
printf '%s\n' hello kcalc >/tmp/requested
estoile-replay /tmp/requested </dev/null
test ! -e /usr/bin/hello
printf 'y\n' | estoile-replay /tmp/requested apply
cmp /tmp/requested /var/lib/estoile/added
hello
test -s /usr/share/applications/org.kde.kcalc.desktop
for name in bash '--allow-remove-essential' 'hello-' 'hello/unstable'; do
    echo "$name" >/tmp/rejected
    if estoile-replay /tmp/rejected apply; then exit 1; fi
done
sudo apt-get -y remove hello kcalc </dev/null
test ! -s /var/lib/estoile/added
echo 'Replay passed'
GUEST
