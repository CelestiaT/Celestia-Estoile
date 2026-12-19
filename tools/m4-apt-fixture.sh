#!/usr/bin/env bash
# Populate a new staging tree only. Preserve upstream signed metadata.
set -euo pipefail
cd "$(dirname "$0")/.."
tmp=$(realpath "${1:?fixture directory}")
[[ -d $tmp && ! -e $tmp/srv/sid && ! -e $tmp/etc/apt/sources.list.d/estoile-test.list ]]
awk '$2=="build/k68/sid.release" || $2=="build/k68/sid.xz"' desktop/m4.sha256 | sha256sum -c -
repo=$tmp/srv/sid
mkdir -p "$repo/dists/sid/main/binary-arm64" "$tmp/tmp" "$tmp/etc/apt/sources.list.d"
cp build/k68/sid.release "$repo/dists/sid/InRelease"
cp build/k68/sid.xz "$repo/dists/sid/main/binary-arm64/Packages.xz"
while read -r name hash file version; do
    mkdir -p "$repo/${file%/*}"
    dest=$repo/$file
    if [[ -f build/m4/debs/$name.deb ]]; then
        cp "build/m4/debs/$name.deb" "$dest"
    else
        curl -fsSL --retry 2 "https://deb.debian.org/debian/$file" -o "$dest"
    fi
    echo "$hash  $dest" | sha256sum -c -
done <desktop/m4/apt-test.lock
echo 'deb [check-valid-until=no signed-by=/usr/share/keyrings/debian-archive-keyring.gpg by-hash=no] file:/srv/sid sid main' >"$tmp/etc/apt/sources.list.d/estoile-test.list"
