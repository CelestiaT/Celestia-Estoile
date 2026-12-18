#!/usr/bin/env bash
# Called from gpu.sh with its extracted Debian packages and cross toolchain.
set -euo pipefail
out=app/build/wayland
jni=$out/jniLibs/arm64-v8a
assets=$out/assets/wayland
lib=$1/usr/lib/aarch64-linux-gnu
mkdir -p "$jni" "$assets"
common=(-std=gnu11 -O2 -Wall -Wextra -Werror -Wno-unused-parameter -Icompositor/protocol compositor/protocol/xdg-shell-protocol.c)
jdk=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
guest-gcc "${common[@]}" -ffreestanding -fPIC -shared -ffixed-x18 -fno-stack-protector -fno-builtin -nostdlib \
    -Wl,-z,defs,--allow-shlib-undefined,-z,noexecstack,-z,max-page-size=16384,-soname,libestoilewayland.so \
    -Icompositor/android -I"$jdk/include" -I"$jdk/include/linux" compositor/server.c \
    -Lapp/src/main/jniLibs/arm64-v8a -lwayland-server -o "$jni/libestoilewayland.so"
guest-gcc "${common[@]}" -I"$1/usr/include" compositor/client.c -L"$lib" -Wl,-rpath-link,"$lib" -lwayland-client -o "$assets/target"
cp -L "$lib/libwayland-client.so.0" "$lib/libffi.so.8" "$assets/"
cp compositor/NOTICE-* "$assets/"
