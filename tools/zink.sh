#!/usr/bin/env bash
# Invoked by gpu.sh with the Debian cross toolchain and Vulkan dependency tree.
set -euo pipefail
tools/prepare-zink.sh
root=$1/zink
mkdir -p "$root"
while read -r pkg digest path; do
    ar p "build/gpu/$pkg.deb" data.tar.xz | tar -xJ -C "$root" --no-same-owner
done < graphics/zink.lock
lib=$root/usr/lib/aarch64-linux-gnu
guest-gcc -shared -fPIC -O2 -Wall -Werror graphics/egl-kgsl.c -o "$root/egl-kgsl.so"
guest-gcc -O2 -Wall -Wextra -Werror -Wno-unused-parameter -I"$root/usr/include" -I"$1/usr/include" -Icompositor/protocol \
    graphics/zink.c graphics/present.c compositor/protocol/{xdg-shell,linux-dmabuf-v1}-protocol.c \
    -L"$lib" -L"$1/usr/lib/aarch64-linux-gnu" -Wl,-rpath-link,"$lib:$1/usr/lib/aarch64-linux-gnu" \
    -lwayland-client -l:libwayland-egl.so.1 -lEGL -lOpenGL -o "$root/zink-probe"
python3 - "$root" <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import re, subprocess, sys
root = Path(sys.argv[1])
lib = root/'usr/lib/aarch64-linux-gnu'
out = Path('app/build/graphics')
out.mkdir(parents=True, exist_ok=True)
with ZipFile(out/'zink.zip','w',ZIP_DEFLATED,compresslevel=2) as pack:
    pack.write(root/'zink-probe', 'zink-probe')
    pack.write(root/"egl-kgsl.so","egl-kgsl.so")
    for file in sorted(lib.glob('*.so*')):
        if file.is_symlink():
            continue
        info = subprocess.check_output(['readelf','-d',file],text=True,env={'LC_ALL':'C','PATH':'/usr/bin:/bin'})
        soname = re.search(r'\(SONAME\).*?\[(.+?)\]',info)[1]
        pack.write(file,soname)
    pack.write(lib/'dri/zink_dri.so','zink_dri.so')
    pack.write(root/'usr/share/glvnd/egl_vendor.d/50_mesa.json','50_mesa.json')
    for file in sorted((root/'usr/share/doc').glob('*/copyright')):
        pack.write(file, 'licenses/'+file.parent.name+'/copyright')
PY
