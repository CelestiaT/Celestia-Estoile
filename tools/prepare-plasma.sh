#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
case ${1:-plasma68} in
    plasma68) export cache=build/k68/debs; lock=desktop/plasma68.lock ;;
    zsh) export cache=build/plasma-debs; lock=desktop/zsh.lock ;;
    m4)
        export cache=build/m4/debs
        sha256sum -c desktop/m4.sha256
        lock=build/m4/download.lock
        cut -d' ' -f1-3 build/m4/system.lock >"$lock" ;;
    *) exit 2 ;;
esac
mkdir -p "$cache"
fetch_plasma() {
    local dest="$cache/$1.deb" src mirror
    for src in "$dest" "build/k68/debs/$1.deb" "build/plasma-debs/$1.deb" "build/kwin/$1.deb" "build/gpu/$1.deb"; do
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
xargs -P 10 -n 3 bash -c 'fetch_plasma "$@"' _ <"$lock"
if [[ ${1:-plasma68} == plasma68 ]]; then
    xargs -P 10 -n 3 bash -c 'fetch_plasma "$@"' _ <desktop/apps68.lock
fi
