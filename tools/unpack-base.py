import sys
from pathlib import Path
from zipfile import ZipFile
root=Path(sys.argv[1])
with ZipFile('app/build/base/debian.zip') as z:
    for name in z.namelist():
        if name == 'links.tsv': continue
        if name.endswith('/'):
            (root/name).mkdir(parents=True,exist_ok=True)
            continue
        path=root/name[2:]
        path.parent.mkdir(parents=True,exist_ok=True)
        path.write_bytes(z.read(name))
        if name.startswith('x/'): path.chmod(0o755)
    for line in z.read('links.tsv').decode().splitlines():
        path,target=line.split('\t')
        (root/path).symlink_to(target)
