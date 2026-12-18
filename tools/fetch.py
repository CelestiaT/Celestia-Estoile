"""Fetch authenticated Debian packages for the ARM64 smoke test on x86-64 Linux."""
import hashlib
import lzma
import os
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import subprocess as sp

cache = Path('build/debian')
cache.mkdir(parents=True, exist_ok=True)
base = 'https://deb.debian.org/debian/'
packages = {
    'amd64': 'gcc-14-aarch64-linux-gnu cpp-14-aarch64-linux-gnu binutils-aarch64-linux-gnu libisl23 libgcc-14-dev-arm64-cross libgcc-s1-arm64-cross libc6-dev-arm64-cross libc6-arm64-cross linux-libc-dev-arm64-cross libsframe1',
    'arm64': 'libc6 bash libtinfo6 coreutils libselinux1 libpcre2-8-0 libacl1 libattr1 base-files'
}

def download(path, name, digest=None):
    dest = cache / name
    if digest is None or not dest.exists() or hashlib.sha256(dest.read_bytes()).hexdigest() != digest:
        tmp = dest.with_suffix('.part')
        sp.run(['curl','--retry','2','--max-time','600','-fsSL', base+path,'-o',tmp],check=True)
        if digest and hashlib.sha256(tmp.read_bytes()).hexdigest() != digest:
            raise ValueError(name)
        tmp.replace(dest)
    return dest

release = download('dists/trixie/InRelease','InRelease')
sp.run(['gpgv','--keyring',os.environ.get('DEBIAN_KEYRING','/usr/share/keyrings/debian-archive-keyring.gpg'),release],check=True)
if '\nCodename: trixie\n' not in release.read_text():
    raise ValueError('unexpected suite')

def resolve(arch):
    path = f'main/binary-{arch}/Packages.xz'
    digest = next(line.split()[0] for line in release.read_text().splitlines()
                  if line.endswith(' '+path) and len(line.split()[0]) == 64)
    idx = download('dists/trixie/'+path,arch+'.xz',digest)
    needed = set(packages[arch].split())
    result = []
    with lzma.open(idx,'rt') as f:
        for line in f:
            if line.startswith('Package: ') and line.split()[1] in needed:
                name = line.split()[1]
                fields = {}
                for row in f:
                    if not row.strip(): break
                    key, _, value = row.partition(': ')
                    fields[key] = value.strip()
                needed.remove(name)
                result.append((fields['Filename'],arch+'-'+name+'.deb', fields['SHA256']))
                if not needed: break
    if needed: raise ValueError(needed)
    return result

with ThreadPoolExecutor(5) as pool:
    files = sum(pool.map(resolve, packages), [])
    for file in pool.map(lambda args: download(*args),files):
        print(file,flush=True)
(cache/'packages.sha256').write_text(''.join(f'{sha}  {name}\n' for _,name,sha in files))
