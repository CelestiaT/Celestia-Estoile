# Sourced only by m4-apt-host.sh in a disposable desktop clone.
(
    export PATH="$project/build/cross/usr/bin:$PATH"
    export LD_LIBRARY_PATH="$project/build/cross/usr/lib/x86_64-linux-gnu"
    guest-gcc -shared -fPIC "$project/tests/m4-clock.c" -o tmp/clock.so
)
# Change just transport to the local mirror of the same signed archive.
sed -i 's@https://snapshot.debian.org/archive/debian/20261218T140000Z/@file:/srv/sid@' usr/share/estoile/sid.sources
(cd usr/share/estoile; sha256sum sid.sources >sid.sources.sha256)
sed '/^Check-Valid-Until:/d' usr/share/estoile/sid.sources >tmp/control.sources
guest bash -se <<'GUEST'
export LD_PRELOAD="/tmp/clock.so:$LD_PRELOAD"
date -u
test "$(date -u +%Y)" = 2027
if apt-get -o Dir::State::lists=/var/lib/apt/lists/ -o Dir::Etc::sourcelist=/tmp/control.sources -o APT::Update::Error-Mode=any update >/tmp/control.log 2>&1; then exit 1; fi
grep -i 'expired' /tmp/control.log
GUEST
guest_env=(DDNATV_USER=app USER=celestia)
guest bash -se <<'GUEST'
export LD_PRELOAD="/tmp/clock.so:$LD_PRELOAD"
export PATH=/usr/local/bin:$PATH
sudo apt update </dev/null
sudo apt-get -y install hello </dev/null
hello
sudo apt -y reinstall hello </dev/null
sudo apt -y remove hello </dev/null
test ! -e /usr/bin/hello
test ! -s /var/lib/estoile/added
GUEST
guest_env=()
sed -i 's/^Origin: Debian$/Origin: Invalid/' srv/sid/dists/sid/InRelease
if guest bash -c 'export LD_PRELOAD="/tmp/clock.so:$LD_PRELOAD"; apt-get -o Dir::State::lists=/var/lib/apt/lists/ -o APT::Update::Error-Mode=any update' >"$tmp/invalid.log" 2>&1; then exit 1; fi
grep 'Signature verification failed' "$tmp/invalid.log"
echo "Historical archive regression passed"
