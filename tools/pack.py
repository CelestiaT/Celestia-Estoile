"""Copy just the test programs and their recursive ARM64 ELF dependencies."""
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import re
import subprocess
import sys

root = Path(sys.argv[1])
lib = Path('usr/lib/aarch64-linux-gnu')
pending = [Path('usr/bin') / name for name in ('true','bash','env','id','estoile-probe')]
pending.extend([lib / 'ld-linux-aarch64.so.1', Path('usr/lib/libddnatv-hook.so')])
seen = set()
with ZipFile(sys.argv[2], 'w', ZIP_DEFLATED) as bundle:
    bundle.write(root/'usr/lib/os-release', 'etc/os-release')
    while pending:
        name = pending.pop()
        if name in seen: continue
        seen.add(name)
        path = (root/name).resolve(strict=True)
        path.relative_to(root)
        info = subprocess.check_output(['aarch64-linux-gnu-readelf','-hd',path], text=True)
        if 'AArch64' not in info: raise ValueError(name)
        bundle.write(path,name)
        for soname in re.findall(r'\(NEEDED\).*?\[(.*?)\]', info):
            pending.append(lib/soname)
