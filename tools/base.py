"""Convert the pinned Debian image into regular files and a deferred symlink table."""
import io
from pathlib import Path, PurePosixPath
import posixpath
import ssl
import subprocess
import tarfile
from zipfile import ZipFile, ZIP_DEFLATED

subprocess.run(['sha256sum','-c','tools/base.sha256'],check=True)
layer = Path('tools/base.sha256').read_text().splitlines()[0].split()[1]
ca = subprocess.check_output(['ar','p','build/ca-certificates.deb','data.tar.xz'])
with tarfile.open(fileobj=io.BytesIO(ca)) as certs:
    roots = b''.join(certs.extractfile(m).read() for m in certs if '/ca-certificates/mozilla/' in m.name and m.name.endswith('.crt'))

ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT).load_verify_locations(cadata=roots.decode("ascii"))

overlay = {
    'etc/hosts': b'127.0.0.1 localhost estoile\n::1 localhost\n',
    'etc/ssl/certs/ca-certificates.crt': roots,
    'etc/apt/apt.conf.d/90estoile': b'''APT::Sandbox::User "root";
Acquire::Languages "none";
Acquire::Retries "1";
Acquire::https::Timeout "20";
DPkg::Use-Pty "0";
''',
    'etc/hostname': b'estoile\n',
}
out = Path('app/build/base')
out.mkdir(parents=True, exist_ok=True)
links = []
with tarfile.open(layer) as image, ZipFile(out/'debian.zip','w',ZIP_DEFLATED,compresslevel=3) as bundle:
    for entry in image:
        name = str(PurePosixPath(entry.name))
        if name in overlay or name == '.': continue
        if name.startswith('/') or '..' in name.split('/'): raise ValueError(name)
        if entry.issym():
            dest = entry.linkname
            if dest.startswith('/'):
                dest = posixpath.relpath(dest,'/'+posixpath.dirname(name))
            links.append(f'{name}\t{dest}\n')
        elif entry.isdir():
            bundle.writestr(name+'/',b'')
        elif entry.isfile() or entry.islnk():
            data = image.extractfile(entry).read()
            if name == 'etc/apt/sources.list.d/debian.sources':
                data = data.replace(b'http://deb.debian.org/', b'https://mirrors.tuna.tsinghua.edu.cn/')
            bundle.writestr(('x/' if entry.mode & 0o111 else 'f/')+name,data)
        else: raise ValueError(name)
    for name, data in overlay.items():
        bundle.writestr('f/'+name,data)
    bundle.writestr('links.tsv',''.join(links))
