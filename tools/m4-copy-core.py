"""Copy a configured bootstrap root for a device trial without host prefixes."""
import os
from pathlib import Path
import shutil
import sys

source, target = (Path(arg).resolve(strict=True) for arg in sys.argv[1:])
if source.parent.parent != Path("build/m4c").resolve() or source.name != "root" or any(target.iterdir()):
    raise ValueError("expected a host build and an empty destination")
db = source / "var/lib/dpkg"
if any(db.glob("updates/[0-9]*")):
    raise ValueError("dpkg updates pending")
expected = dict(line.split() for line in Path("desktop/m4-core.lock").read_text().splitlines())
installed = {}
for entry in (db / "status").read_text().strip().split("\n\n"):
    fields = dict(line.split(": ", 1) for line in entry.splitlines()
                  if not line.startswith(" ") and ": " in line)
    if fields.get("Status") != "install ok installed":
        raise ValueError("unconfigured package")
    installed[fields["Package"]] = fields["Version"]
if installed != expected:
    raise ValueError("unexpected bootstrap package set")


def omit(path, names):
    return {"packages"} if Path(path) == source else set()


shutil.copytree(source, target, symlinks=True, dirs_exist_ok=True, ignore=omit)
count = 0
for path in target.rglob("*"):
    if not path.is_symlink():
        continue
    dest = path.readlink()
    if dest.is_absolute():
        if dest.is_relative_to(source):
            dest = dest.relative_to(source)
        elif dest in (Path("/etc/ssl/certs"), Path("/etc/ssl/private")):
            dest = dest.relative_to("/")
        else:
            raise ValueError(f"unexpected absolute link {path}")
        # Use relative links so that a move to the Android prefix is self-contained.
        if ".." in dest.parts:
            raise ValueError("unsafe link")
        path.unlink()
        path.symlink_to(os.path.relpath(target / dest, path.parent))
        count += 1
for path in target.rglob("*"):
    if not path.is_symlink():
        continue
    if not path.resolve().is_relative_to(target):
        raise ValueError(f"link outside candidate {path}")
print(f"{len(installed)} configured packages, {count} absolute links relocated")
