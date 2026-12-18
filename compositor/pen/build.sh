#!/usr/bin/env bash
set -euo pipefail
qt=$1/usr/include/aarch64-linux-gnu/qt6
cpp=$1/usr/aarch64-linux-gnu/include/c++/14
# The preloaded module resolves Qt, KWin and libstdc++ against kwin_wayland.
compiler_dir=$(dirname "$(find "$1/usr" -name cc1plus -print -quit)")
compile_pen() {
    guest-gcc -B"$compiler_dir/" \
    -std=c++20 -O2 -fPIC -shared -Wall -Wextra -nostdinc++ \
    -isystem "$cpp" -isystem "$cpp/aarch64-linux-gnu" -isystem "$qt" -isystem "$qt/QtCore" \
    compositor/pen/device.cpp "$@"
}
compile_pen compositor/pen/qpainter.cpp -o "$2/libestoile-pen.so"
compile_pen -DESTOILE_KWIN68 -isystem "$qt/QtDBus" compositor/pen/settings.cpp -o "$2/libestoile-pen68.so"
