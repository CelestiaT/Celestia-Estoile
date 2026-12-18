#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p build/gpu
fetch_zink() {
    local file="build/gpu/$1.deb"
    if [[ ! -f $file ]]; then
        curl -fsSL --retry 2 --max-time 300 "https://mirrors.tuna.tsinghua.edu.cn/debian/$3" -o "$file.part" || return 1
        echo "$2  $file.part" | sha256sum -c - || return 1
        mv "$file.part" "$file" || return 1
    fi
    echo "$2  $file" | sha256sum -c -
}
export -f fetch_zink
xargs -P 5 -n 3 bash -c 'fetch_zink "$@"' _ < graphics/zink.lock
