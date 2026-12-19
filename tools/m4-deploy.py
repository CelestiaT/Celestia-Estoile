"""Stage a new debug-only M4 candidate, never change the active root or HOME."""
import argparse
import hashlib
import os
from pathlib import Path
import re
import secrets
import shlex
import stat
import subprocess
import tarfile

APP = "org.celestia.estoile"
OLD = "files/m3/plasma68"
SKIP = {"packages", "project", "tmp", "run", "dev", "proc", "sys", "root",
        "var/log", "var/cache/apt", "var/lib/apt/lists"}


def inventory(adb, output):
    with output.open("wb") as dest:
        adb(f"cd {OLD} && find usr -type f -print0 | xargs -0 sha256sum", stdout=dest)


def link_target(root, rel, target):
    # Absolute symlinks created by NativeGuest refer to the host prefix.
    # Convert those and normal absolute guest links, never dereference either.
    dest = Path(target)
    if dest.is_absolute():
        dest = dest.relative_to(root if dest.is_relative_to(root) else "/")
        if ".." in dest.parts:
            raise ValueError(f"Invalid absolute link: {rel}")
        return os.path.relpath(root / dest, (root / rel).parent)
    if not Path(os.path.normpath(root / rel.parent / dest)).is_relative_to(root):
        raise ValueError(f"Escaping relative link: {rel}")
    return target


def pack(work, seed):
    root = work / "root"
    if root.is_symlink() or not root.is_dir() or (root / ".ready").exists():
        raise ValueError("Expected an offline staging root")
    if (root / "home").exists():
        home = root / "home/celestia"
        if (root / "home").is_symlink() or home.is_symlink() or any(home.iterdir()):
            raise ValueError("Refusing to copy a populated user profile")
    cache = {}
    if seed:
        for line in seed.read_bytes().splitlines():
            digest, _, name = line.partition(b"  ")
            if name.startswith(b"usr/"):
                cache[os.fsdecode(name)] = digest.decode("ascii")
    matches = []
    checks = []
    links = []
    savings = 0
    required = 0
    with tarfile.open(work / "delta.tar.gz", "w:gz", format=tarfile.GNU_FORMAT,
                      compresslevel=1, dereference=True) as archive:
        for directory, dirs, files in os.walk(root):
            parent = Path(directory).relative_to(root)
            for name in sorted(dirs + files):
                rel = parent / name
                key = str(rel)
                path = root / rel
                if "\n" in key or "\r" in key or key.startswith("-"):
                    raise ValueError(f"Unsafe list entry: {rel}")
                if key in SKIP:
                    if name in dirs:
                        dirs.remove(name)
                    if key in {"packages", "project"}:
                        continue
                meta = path.lstat()
                info = tarfile.TarInfo(key)
                info.mode = stat.S_IMODE(meta.st_mode) & 0o777
                info.mtime = int(meta.st_mtime)
                if stat.S_ISDIR(meta.st_mode):
                    info.type = tarfile.DIRTYPE
                    archive.addfile(info)
                elif stat.S_ISLNK(meta.st_mode):
                    info.type = tarfile.SYMTYPE
                    info.linkname = link_target(root, rel, os.readlink(path))
                    links.append(info)
                elif stat.S_ISREG(meta.st_mode):
                    required += (meta.st_size + 4095) // 4096 * 4096
                    with path.open("rb") as src:
                        digest = hashlib.file_digest(src, "sha256").hexdigest()
                        checks.append(f"{digest}  {key}\n")
                        if cache.get(key) == digest and "\\" not in key:
                            matches.append(key + "\n")
                            savings += meta.st_size
                        else:
                            info.size = meta.st_size
                            src.seek(0)
                            archive.addfile(info, src)
                else:
                    raise ValueError(f"Unexpected special file: {rel}")
        for info in links:
            archive.addfile(info)
    (work / "files.sha256").write_text("".join(checks))
    (work / "reuse").write_text("".join(matches))
    (work / "required-bytes").write_text(str(required + 4096 * len(links)))
    print(f"{len(checks)} regular files, {len(links)} links, {len(matches)} reused "
          f"({savings / 2**20:.1f} MiB), delta {(work / 'delta.tar.gz').stat().st_size / 2**20:.1f} MiB", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("build", type=Path)
    parser.add_argument("--reuse", type=Path, help="sha256sum inventory of the old guest's usr tree")
    parser.add_argument("--pack-only", action="store_true")
    parser.add_argument("--new-slot", action="store_true", help="stage another independent copy")
    args = parser.parse_args()
    work = args.build.resolve(strict=True)
    if work.parent != Path("build/m4c").resolve() or not re.fullmatch(r"desktop[.][a-zA-Z0-9]{8}", work.name):
        raise ValueError("Not a desktop candidate")
    if not (work / "integrated").is_file():
        raise ValueError("Integration and audit must pass first")

    def adb(script, **kwargs):
        subprocess.run(["adb", "-s", args.serial, "shell", "-T",
                        f"run-as {APP} sh -c {shlex.quote(script)}"], check=True, **kwargs)

    if args.reuse and not args.reuse.exists():
        inventory(adb, args.reuse)
    pack(work, args.reuse)
    if args.pack_only:
        return
    slot = "desktop." + secrets.token_hex(4) if args.new_slot else work.name
    dest = "files/m4/" + slot
    output = subprocess.check_output(["adb", "-s", args.serial, "shell", "df", "-k", "/data"])
    free = int(output.splitlines()[-1].split()[3]) * 1024
    if free < int((work / "required-bytes").read_text()) + 2 * 1024**3:
        raise OSError("Insufficient space for the desktop and 2 GiB working reserve")
    print("Staging:", slot, flush=True)
    adb(f"mkdir -p files/m4 && mkdir {dest}")
    if (work / "reuse").stat().st_size:
        with (work / "reuse").open("rb") as src:
            # Copy into the empty staging tree. No hard links to the old system.
            adb(f"set -o pipefail; (cd {OLD} && tar --no-recursion -cf - -T -) | (cd {dest} && tar -xf -)", stdin=src)
    with (work / "delta.tar.gz").open("rb") as src:
        adb(f"cd {dest} && tar -xzf -", stdin=src)
    with (work / "files.sha256").open("rb") as src:
        adb(f"set -o pipefail; cd {dest} && sha256sum -c - | sed -n '/: OK$/!p'", stdin=src)
    adb(f"cd {dest} && test -x usr/bin/kwin_wayland && test -x usr/bin/plasmashell && "
        "test -x usr/local/bin/ghostty && test -x usr/bin/estoile-target && "
        "test -e usr/bin/btop.distrib && mkdir -p dev/shm run/estoile && touch .ready")
    print("Ready:", slot)


if __name__ == "__main__":
    main()
