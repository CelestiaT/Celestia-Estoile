"""Audit a trusted host-built system before pinning it in a release APK."""
import argparse
import hashlib
from pathlib import Path
import posixpath
import re
import tarfile
import zipfile

SOURCE = Path("app/src/main/java/org/celestia/estoile/SystemStore.kt")


def audit(archive, pins):
    count = size = 0
    dirs = {""}
    seen = set()
    links = set()
    remaining = dict(pins)
    with tarfile.open(archive, "r|gz", bufsize=1024 * 1024) as stream:
        for member in stream:
            path = member.name
            if (not path or path.startswith("/") or posixpath.normpath(path) != path
                    or ".." in path.split("/") or path in seen or posixpath.dirname(path) not in dirs):
                raise ValueError(f"Invalid or duplicate path: {path}")
            if path.startswith(("home/celestia/", "root/", "tmp/", "run/", "var/log/")) or path in {
                    "etc/machine-id", ".ready", "var/lib/dbus/machine-id"} and not member.issym():
                raise ValueError(f"Image must not carry state: {path}")
            seen.add(path)
            if member.issym():
                target = posixpath.normpath(posixpath.join(posixpath.dirname(path),member.linkname))
                if target.startswith(("../", "/")) or target == "..":
                    raise ValueError(f"Link leaves image: {path}")
                links.add(path)
            elif links:
                raise ValueError(f"All links must follow all other entries: {path}")
            elif member.isdir():
                dirs.add(path)
            elif member.isfile():
                size += member.size
                count += 1
                if path in remaining:
                    with stream.extractfile(member) as data:
                        if hashlib.file_digest(data,"sha256").hexdigest() != remaining.pop(path):
                            raise ValueError(f"Unexpected boot file: {path}")
            else:
                raise ValueError(f"Special file: {path}")
    if remaining:
        raise ValueError(f"Missing boot files: {remaining}")
    return count, len(links), size


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive",type=Path)
    parser.add_argument("--apk", type=Path)
    args = parser.parse_args()
    src = SOURCE.read_text()
    size = int(re.search(r'const val BYTES = (\d+)L',src)[1])
    digest = re.search(r'const val DIGEST = "([0-9a-f]{64})"',src)[1]
    if args.apk:
        with zipfile.ZipFile(args.apk) as apk:
            if not any(digest.encode() in apk.read(n) for n in apk.namelist() if n.endswith(".dex")):
                raise ValueError("APK lacks image digest")
            if apk.read("assets/sid-boot.sha256") != Path("app/src/main/assets/sid-boot.sha256").read_bytes():
                raise ValueError("Boot manifest differs from the release tree")
            if {"assets/trixie.zip", "assets/debian.zip"} & set(apk.namelist()):
                raise ValueError("Found development system in release")
    with args.archive.open("rb") as f:
        if args.archive.stat().st_size != size or hashlib.file_digest(f,"sha256").hexdigest() != digest:
            raise ValueError("Image differs from signed APK source pins")
    pins = {path: sha for sha,path in (l.split("  ",1) for l in
            Path("app/src/main/assets/sid-boot.sha256").read_text().splitlines())}
    pins["usr/local/share/estoile/zshrc"] = hashlib.sha256(Path("desktop/estoile.zshrc").read_bytes()).hexdigest()
    print("Regular files, links, unpacked bytes:",audit(args.archive,pins))


if __name__ == "__main__":
    main()
