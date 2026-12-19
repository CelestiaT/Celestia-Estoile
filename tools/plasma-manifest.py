"""Match APT simulation selections to the authenticated main/arm64 index."""
import lzma
import re
import sys
from pathlib import Path

preview = sys.argv[1:] == ["plasma68"]
m4 = sys.argv[1:] == ["m4"]
plan = Path("build/m4/apt.txt" if m4 else "build/k68/apt.txt" if preview else "build/plasma-apt.txt").read_text()
if re.search(r"^Remv ", plan, re.M):
    raise RuntimeError("Desktop would remove base packages")
wanted = {}
for line in plan.splitlines():
    if line.startswith("Inst "):
        name = line.split()[1].split(":")[0]
        wanted[name] = line.split("(", 1)[1].split()[0]
assert "plasma-desktop" in wanted and "plasma-workspace" in wanted
rows = []
download = installed = 0
indexes = ["k68/sid", "k68/experimental"] if preview or m4 else ["debian/arm64"]
for suite in indexes:
    with lzma.open(f"build/{suite}.xz", "rt") as index:
        for line in index:
            if not line.startswith("Package: "):
                continue
            name = line.split()[1]
            if name not in wanted:
                continue
            fields = {}
            for row in index:
                if not row.strip():
                    break
                key, _, value = row.partition(": ")
                fields[key] = value.strip()
            if fields["Version"] != wanted[name]:
                continue
            if m4 and suite.endswith("experimental") and name not in Path("desktop/m4-experimental.txt").read_text().split():
                raise RuntimeError("Unapproved experimental package " + name)
            wanted.pop(name)
            download += int(fields["Size"])
            installed += int(fields["Installed-Size"]) * 1024
            rows.append(" ".join([name, fields["SHA256"], fields["Filename"], fields["Version"]]))
if wanted:
    raise RuntimeError(f"Unresolved: {wanted}")
if preview:
    rows = [row.rsplit(" ", 1)[0] for row in rows]
Path("build/m4/system.lock" if m4 else "build/k68/plasma.lock" if preview else "build/plasma-packages.txt").write_text("\n".join(sorted(rows)) + "\n")
print(f"{len(rows)} packages: {download/2**20:.1f} MiB download, {installed/2**20:.1f} MiB installed (before triggers)")
if preview:
    base = set(Path("desktop/plasma68.lock").read_text().splitlines())
    if not base.issubset(rows):
        raise RuntimeError("Preview base changed. Review the full lock before extracting the app delta.")
    Path("build/k68/apps.lock").write_text("\n".join(sorted(set(rows) - base)) + "\n")
