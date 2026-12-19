"""Read-only audit of the staged Sid system. Never resolve guest paths via host /."""
import hashlib
from pathlib import Path
import sys

work = Path(sys.argv[1]).resolve(strict=True)
root = work / "root"
db = root / "var/lib/dpkg"
expected = {name: version for name, _, _, version in
            (row.split() for row in Path("desktop/m4-system.lock").read_text().splitlines())}
expected.update({"estoile-" + name: "0.17.0+m4.1" for name in ("plasma", "runtime", "tools")})
expected["ghostty"] = "1.4.0-0~ppa2"
installed = {}
for record in (db / "status").read_text().strip().split("\n\n"):
    fields = dict(line.split(": ", 1) for line in record.splitlines()
                  if not line.startswith(" ") and ": " in line)
    name = fields["Package"]
    if not fields["Status"].endswith(" ok installed") or fields.keys() & {"Triggers-Pending", "Triggers-Awaited"}:
        raise ValueError(f"Unfinished package {name}: {fields['Status']}")
    if name in ("estoile-runtime", "estoile-plasma") and fields.get("Protected") != "yes":
        raise ValueError(f"Missing protection on {name}")
    installed[name] = fields["Version"]
if installed != expected:
    raise ValueError(f"Package mismatch: {installed.items() ^ expected.items()}")
if any(db.glob("updates/[0-9]*")) or (db / "triggers/Unincorp").stat().st_size:
    raise ValueError("Pending dpkg updates or triggers")
if any((root / "home/celestia").iterdir()):
    raise ValueError("Refusing to distribute a populated home")
print(f"{len(installed)} packages configured, exact versions, no pending transactions")

# dpkg stores MD5 for local verification. The input archives use SHA-256.
changes = []
count = 0
for sums in sorted((db / "info").glob("*.md5sums")):
    for line in sums.read_text().splitlines():
        digest, path = line.split("  ", 1)
        if path == "usr/bin/btop" and sums.name == "btop.md5sums":
            path += ".distrib"
        f = root / path
        if not f.resolve().is_relative_to(root):
            raise ValueError(f"Path outside image: {path}")
        count += 1
        if f.is_file():
            with f.open("rb") as stream:
                if hashlib.file_digest(stream, "md5").hexdigest() == digest:
                    continue
        changes.append((sums.name, path))
print(f"{count} files checked, {len(changes)} deviations")
for item in changes:
    print(*item)
if not all(name.startswith("libc6:") and path in {
        "usr/lib/aarch64-linux-gnu/libc.so.6", "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"
        } for name, path in changes):
    raise ValueError("Unreviewed changes to package files")
