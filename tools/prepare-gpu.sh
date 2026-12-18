#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/gpu
fetch() {
    local dest=$1 digest=$2 url=$3
    if [[ ! -f $dest ]]; then
        curl -fsSL --retry 2 --max-time 600 "$url" -o "$dest.part"
        echo "$digest  $dest.part" | sha256sum -c -
        mv "$dest.part" "$dest"
    fi
    echo "$digest  $dest" | sha256sum -c -
}
while read -r pkg digest path; do
    fetch "build/gpu/$pkg.deb" "$digest" "https://mirrors.tuna.tsinghua.edu.cn/debian/$path"
done < graphics/debian.lock
fetch build/dd-turnip.zip 81db74cff1bf6568581cfd79203bec22f48856006aeac09e9e0a3eb3f9416fc1 \
    https://github.com/Droid-Deck/Drivers-CI/releases/download/DD-Turnip-v0.3.4/DD-Turnip-v0.3.4.zip
