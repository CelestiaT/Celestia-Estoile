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
# Link-only import libraries for the public Android arm64 APIs. Never packaged.
stubs=$1
imports() {
    local libname=$1
    shift
    for symbol in "$@"; do
        printf '.global %s\n.type %s, %%function\n%s: ret\n' "$symbol" "$symbol" "$symbol"
    done | guest-gcc -shared -nostdlib -Wl,-soname,"$libname.so" -x assembler - -o "$stubs/$libname.so"
}
guest-gcc -shared -fPIC -O2 -Wall -Werror compositor/kgsl68.c -o "$assets/kgsl68.so"
protocols=()
for path in staging/fractional-scale/fractional-scale-v1 stable/presentation-time/presentation-time stable/viewporter/viewporter staging/single-pixel-buffer/single-pixel-buffer-v1 unstable/pointer-constraints/pointer-constraints-unstable-v1; do
    xml=$1/usr/share/wayland-protocols/$path.xml
    base=$1/${path##*/}
    wayland-scanner server-header "$xml" "$base.h"
    wayland-scanner private-code "$xml" "$base.c"
    protocols+=("$base.c")
done
imports libc flock __errno fcntl mmap munmap ioctl strcmp memset memcpy malloc calloc free close lseek fstat read clock_gettime usleep memcmp
imports libGLESv3 glPixelStorei glTexSubImage2D
imports libjnigraphics AndroidBitmap_lockPixels AndroidBitmap_unlockPixels
guest-gcc "${common[@]}" -O3 -ffreestanding -fPIC -shared -ffixed-x18 -fno-stack-protector -fno-builtin -nostdlib \
    -Wl,-z,defs,--allow-shlib-undefined,-z,noexecstack,-z,max-page-size=16384,-soname,libestoilewayland.so \
    -Icompositor/android -I"$1" "${protocols[@]}" -I"$jdk/include" -I"$jdk/include/linux" compositor/server.c compositor/dmabuf.c compositor/protocol/linux-dmabuf-v1-protocol.c "$stubs/libc.so" \
    -Lapp/src/main/jniLibs/arm64-v8a -lwayland-server "$stubs/libjnigraphics.so" "$stubs/libGLESv3.so" -o "$jni/libestoilewayland.so"
xml=$1/usr/share/wayland-protocols/stable/tablet/tablet-v2.xml
wayland-scanner client-header "$xml" "$1/usr/include/tablet-client.h"
wayland-scanner private-code "$xml" "$1/tablet.c"
xml=$1/usr/share/wayland-protocols/staging/ext-data-control/ext-data-control-v1.xml
wayland-scanner client-header "$xml" "$1/control.h"
wayland-scanner private-code "$xml" "$1/control.c"
guest-gcc "${common[@]}" -pthread -I"$1" -I"$1/usr/include" compositor/clipboard.c "$1/control.c" \
    -L"$lib" -Wl,-rpath-link,"$lib" -lwayland-client -o "$assets/estoile-clipboard"
bash compositor/pen/build.sh "$1" "$assets"
guest-gcc "${common[@]}" -I"$1/usr/include" compositor/client.c "$1/tablet.c" -L"$lib" -Wl,-rpath-link,"$lib" -lwayland-client -lm -o "$assets/target"
cp -L "$lib/libwayland-client.so.0" "$lib/libffi.so.8" "$assets/"
cp compositor/NOTICE-* "$assets/"

imports libEGL eglGetProcAddress eglGetCurrentDisplay
imports libandroid AHardwareBuffer_getNativeHandle AHardwareBuffer_fromHardwareBuffer AHardwareBuffer_describe AHardwareBuffer_lock AHardwareBuffer_unlock
imports libvulkan vkCreateInstance vkDestroyInstance vkEnumeratePhysicalDevices vkEnumerateDeviceExtensionProperties
guest-gcc -std=gnu11 -O2 -Wall -Wextra -Werror -Wno-unused-parameter \
    -ffreestanding -fPIC -shared -ffixed-x18 -fno-stack-protector -fno-builtin -nostdlib \
    -Wl,-z,defs,-z,noexecstack,-z,max-page-size=16384,-soname,libestoiledma.so \
    -I"$jdk/include" -I"$jdk/include/linux" -I"$1/usr/include" graphics/receiver.c "$stubs/libc.so" "$stubs/libvulkan.so" "$stubs/libandroid.so" "$stubs/libEGL.so" -o "$jni/libestoiledma.so"
