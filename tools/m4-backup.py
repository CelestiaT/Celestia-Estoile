"""Offline migration export. Close all guest sessions before running."""
import hashlib
import json
import os
import re
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile

ROOTS = {"desktop68": "files/m3/plasma68", "desktop63": "files/m3/plasma-v1.installing",
         "terminal": "files/trixie"}


def digest(path):
    with path.open("rb") as src:
        return hashlib.file_digest(src, "sha256").hexdigest()


def packages(path):
    for paragraph in path.read_text().split("\n\n"):
        fields = dict(line.split(": ", 1) for line in paragraph.splitlines()
                      if line and not line.startswith(" ") and ": " in line)
        if "Package" in fields:
            yield fields


def verify(archive, root, home):
    # Create links only after all writes. Absolute guest links must never be
    # traversed on the host. Never apply guest ownership or setuid bits.
    records = {}
    links = []
    with tempfile.TemporaryDirectory(dir=archive.parent) as temp, tarfile.open(archive) as tar:
        for member in tar:
            path = Path(member.name)
            if path.is_absolute() or ".." in path.parts or str(path) in records:
                raise ValueError("unsafe or duplicate archive entry")
            out = temp / path
            out.parent.mkdir(parents=True, exist_ok=True)
            entry = dict(mode=member.mode, mtime=member.mtime)
            if member.isdir():
                out.mkdir(exist_ok=True)
            elif member.isfile():
                with tar.extractfile(member) as src, out.open("xb") as dst:
                    shutil.copyfileobj(src, dst)
                with tar.extractfile(member) as src:
                    entry["sha256"] = hashlib.file_digest(src, "sha256").hexdigest()
                if digest(out) != entry["sha256"]:
                    raise ValueError("restore mismatch")
                out.chmod(member.mode & 0o777)
            elif member.issym() or member.islnk():
                entry["target"] = member.linkname
                links.append(member)
            else:
                raise ValueError("special file in archive")
            records[str(path)] = entry
        if not (Path(temp) / home).is_dir():
            raise ValueError("missing home")
        state = Path(temp) / root / "var/lib"
        installed = {p["Package"]: p["Version"] for p in packages(state / "dpkg/status")
                     if p.get("Status", "").endswith(" ok installed")}
        auto = state / "apt/extended_states"
        automatic = {p["Package"] for p in packages(auto) if p.get("Auto-Installed") == "1"} if auto.exists() else set()
        for item in links:
            out = Path(temp) / item.name
            if item.islnk():
                if "sha256" not in records.get(item.linkname, {}):
                    raise ValueError("unknown hard link source")
                os.link(Path(temp) / item.linkname, out)
            else:
                out.symlink_to(item.linkname)
                if os.readlink(out) != item.linkname:
                    raise ValueError("link mismatch")
        manual = installed.keys() - automatic
        if root.startswith("files/m4/"):
            # NativeGuest's extended_states may be empty. Use the guarded APT ledger.
            ledger = state / "estoile/added"
            if "sha256" not in records.get(str(ledger.relative_to(temp)), {}):
                raise ValueError("missing added package ledger")
            manual = set(ledger.read_text().splitlines()) & installed.keys()
    return dict(files=records, installed=installed, manual=sorted(manual))


def daily_root(slot):
    if not re.fullmatch(r"desktop[.][a-zA-Z0-9]{8}", slot):
        raise ValueError("invalid daily generation")
    return {"daily": "files/m4/" + slot}


def recheck(dest):
    if not (dest / "verified").is_file():
        raise ValueError("export incomplete")
    marker = dest / "daily-slot"
    roots = daily_root(marker.read_text().strip()) if marker.exists() else ROOTS
    for label, root in roots.items():
        archive = dest / (label + ".tar")
        expected = json.loads((dest / (label + ".json")).read_text())
        if digest(archive) != expected.pop("sha256"):
            raise ValueError("archive hash mismatch")
        home = "files/home/celestia" if label == "terminal" else root + "/home/celestia"
        if verify(archive, root, home) != expected:
            raise ValueError("inventory mismatch")
        print(label, "restore OK")


def main(serial, daily=False):
    os.umask(0o077)
    adb = ["adb", "-s", serial, "shell", "-nT", "run-as", "org.celestia.estoile"]
    roots = ROOTS
    if daily:
        slot = subprocess.check_output(adb + ["cat", "files/m4/daily"]).decode().strip()
        roots = daily_root(slot)
        uid = subprocess.check_output(adb + ["id", "-u"]).strip()
        if uid in subprocess.check_output(adb[:5] + ["ps -A -o UID"]).split():
            raise ValueError("close app before daily export")
    elif subprocess.check_output(adb + ["readlink", "files/m3/plasma-v1"]).strip() != b"plasma-v1.installing":
        raise ValueError("unexpected legacy root")
    dest = Path(tempfile.mkdtemp(prefix="export-", dir="build/m4"))
    print(dest, flush=True)
    if daily:
        (dest / "daily-slot").write_text(slot)
    for label, root in roots.items():
        home = "files/home/celestia" if label == "terminal" else root + "/home/celestia"
        paths = [home] + [root + "/" + sub for sub in ("root", "opt", "etc", "usr/local", "var/lib/dpkg", "var/lib/apt")]
        exclude = ["--exclude", root + "/var/lib/apt/lists"]
        if daily:
            # Keep user changes and package records. Rebuild the base from its lock.
            paths = [home, root + "/etc", root + "/var/lib/dpkg/status", root + "/var/lib/apt/extended_states",
                     root + "/var/lib/estoile"]
            exclude += ["--exclude", home + "/.cache", "--exclude", root + "/var/lib/estoile/sid-20261218"]
        for path in paths:
            if subprocess.check_output(adb + ["realpath", path]).decode().strip() != "/data/user/0/org.celestia.estoile/" + path:
                raise ValueError("unexpected path " + path)
        archive = dest / (label + ".tar")
        with archive.open("xb") as out:
            subprocess.run(adb + ["tar", *exclude, "-cf", "-", *paths],
                           stdout=out, check=True)
        data = verify(archive, root, home)
        data["sha256"] = digest(archive)
        (dest / (label + ".json")).write_text(json.dumps(data, sort_keys=True))
        print(label, len(data["files"]), "entries,", len(data["installed"]), "packages,",
              len(data["manual"]), "manual", flush=True)
    (dest / "verified").touch()


if __name__ == "__main__":
    Path("build/m4").mkdir(parents=True, exist_ok=True)
    if sys.argv[1] == "--verify":
        recheck(Path(sys.argv[2]))
    elif sys.argv[1] == "--daily":
        main(sys.argv[2], daily=True)
    else:
        main(sys.argv[1])
