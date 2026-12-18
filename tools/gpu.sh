#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
tools/prepare-gpu.sh
tools/prepare-kwin.sh desktop/pen.lock
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
while read -r pkg digest path; do
    ar p "build/gpu/$pkg.deb" data.tar.xz | tar -xJ -C "$tmp" --no-same-owner
done < graphics/debian.lock
while read -r package _; do
    ar p "build/kwin/$package.deb" data.tar.xz | tar -xJ -C "$tmp" --no-same-owner
done < desktop/pen.lock
glslc -mfmt=c graphics/fullscreen.vert -o "$tmp/vertex.inc"
glslc -mfmt=c graphics/tiles.frag -o "$tmp/fragment.inc"
export PATH=$PWD/build/cross/usr/bin:$PATH LD_LIBRARY_PATH=$PWD/build/cross/usr/lib/x86_64-linux-gnu
bash tools/wayland.sh "$tmp"
bash tools/zink.sh "$tmp"
guest-gcc -O2 -Wall -Wextra -Werror -Wno-unused-parameter -I"$tmp/usr/include" -I"$tmp" -Icompositor/protocol graphics/probe.c graphics/present.c \
    compositor/protocol/{xdg-shell,linux-dmabuf-v1}-protocol.c \
    -L"$tmp/usr/lib/aarch64-linux-gnu" -Wl,-rpath-link,"$tmp/usr/lib/aarch64-linux-gnu" -lwayland-client -lvulkan -o "$tmp/gpu-probe"
python3 - "$tmp" <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import re, sys
root = Path(sys.argv[1])
lib = root/'usr/lib/aarch64-linux-gnu'
out = Path('app/build/graphics')
out.mkdir(parents=True, exist_ok=True)
with ZipFile(out/'vulkan.zip','w',ZIP_DEFLATED,compresslevel=3) as pack:
    pack.write(root/'gpu-probe', 'gpu-probe')
    for file in sorted(lib.iterdir()):
        if re.fullmatch(r'lib.+\.so\.\d+',file.name) and file.name != 'libexpatw.so.1':
            pack.write(file,file.name)
    pack.write(lib/'libvulkan_freedreno.so', 'debian.so')
    for file in sorted((root/'usr/share/doc').glob('*/copyright')):
        pack.write(file, 'licenses/'+file.parent.name+'/copyright')
    with ZipFile('build/dd-turnip.zip') as driver:
        pack.writestr('turnip.so',driver.read('linux/libvulkan_freedreno.so'))
        for name in driver.namelist():
            if name.startswith('LICENSES/') or name in ('NOTICE','linux/meta.json'):
                pack.writestr('licenses/dd-turnip/'+name,driver.read(name))
PY
