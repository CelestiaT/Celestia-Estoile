"""Assemble a private, minimal KWin test overlay. No maintainer scripts or dpkg writes."""
import re
import subprocess as sp
import tempfile
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED

out = Path("app/build/desktop")
out.mkdir(parents=True, exist_ok=True)
libdir = 'usr/lib/aarch64-linux-gnu'
known = set()
for name in ['graphics/vulkan.zip','graphics/zink.zip','base/debian.zip']:
    with ZipFile(out.parent / name) as source:
        known.update(Path(p).name for p in source.namelist())
        if name.startswith('base'):
            known.update(Path(p.split('\t')[0]).name for p in source.read('links.tsv').decode().splitlines())

def extract(root):
    for line in Path('desktop/kwin.lock').read_text().splitlines():
        pkg = line.split()[0]
        with sp.Popen(['ar','p',f'build/kwin/{pkg}.deb','data.tar.xz'],stdout=sp.PIPE) as ar:
            sp.run(['tar','-xJ','--no-same-owner','-C',root],stdin=ar.stdout,check=True)
            if ar.wait():
                raise RuntimeError(pkg)

def bundle(root):
    pending = ['usr/bin/'+p for p in ('dbus-daemon','dbus-send','kwin_wayland')]
    files = set()
    while pending:
        rel = pending.pop()
        if rel in files: continue
        files.add(rel)
        obj = root/rel
        if not obj.is_file() or not obj.resolve().is_relative_to(root):
            raise RuntimeError(rel)
        info = sp.check_output(['readelf','-d',obj],text=True,env={'LC_ALL':'C','PATH':'/usr/bin:/bin'})
        for dep in re.findall(r'\(NEEDED\).*?\[(.+?)\]',info):
            if dep not in known:
                pending.append(libdir+('/libproxy/' if dep == 'libpxbackend-1.0.so' else '/')+dep)
    print(f'{len(files)} runtime ELF files')
    for pattern in ['usr/share/X11/xkb/**/*','usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',
                    'usr/share/doc/*/copyright']:
        files.update(str(p.relative_to(root)) for p in root.glob(pattern)
                     if p.is_file() and p.resolve().is_relative_to(root))
    with ZipFile(out/'kwin.zip','w',ZIP_DEFLATED,compresslevel=2) as pack:
        for rel in sorted(files):
            pack.write(root/rel,rel)
        pack.write('desktop/session.conf','etc/estoile-session.conf')
        pack.write('desktop/fonts.conf','etc/fonts/fonts.conf')

if __name__ == '__main__':
    with tempfile.TemporaryDirectory() as tmp:
        extract(tmp)
        bundle(Path(tmp))
