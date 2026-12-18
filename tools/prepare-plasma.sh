#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/plasma-debs
fetch_plasma() {
    local dest="build/plasma-debs/$1.deb" src mirror
    for src in "$dest" "build/kwin/$1.deb" "build/gpu/$1.deb"; do
        if [[ -f $src ]] && echo "$2  $src" | sha256sum --status -c -; then
            if [[ $dest != "$src" ]]; then cp "$src" "$dest" || return 1; fi
            return 0
        fi
    done
    for mirror in mirrors.tuna.tsinghua.edu.cn deb.debian.org; do
        if curl -fsSL --retry 2 --max-time 180 "https://$mirror/debian/$3" -o "$dest.part" &&
            echo "$2  $dest.part" | sha256sum --status -c -; then
            mv "$dest.part" "$dest"
            return
        fi
    done
    echo "Unavailable or invalid: $1" >&2
    return 1
}
export -f fetch_plasma
xargs -P 10 -n 3 bash -c 'fetch_plasma "$@"' _ <desktop/plasma.lock
