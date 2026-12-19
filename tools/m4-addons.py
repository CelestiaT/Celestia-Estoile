"""Match optional APT solutions against the frozen ARM64 desktop and Sid index."""
import lzma
from pathlib import Path

out = Path("build/m4")
base = {name: version for name, _, _, version in
        (row.split() for row in Path("desktop/m4-system.lock").read_text().splitlines())}
groups = {}
for group in ("dev", "wine", "flatpak"):
    selected = {}
    for line in (out / f"{group}.txt").read_text().splitlines():
        if line.startswith("Remv "):
            raise ValueError(f"{group} removes packages")
        if line.startswith("Inst "):
            name = line.split()[1].split(":")[0]
            selected[name] = line.split("(", 1)[1].split()[0]
    if not base.items() <= selected.items():
        raise ValueError(f"{group} changed the frozen system")
    groups[group] = selected.items() - base.items()

wanted = set.union(*groups.values())
packages = {}
with lzma.open("build/k68/sid.xz", "rt") as index:
    fields = {}
    for line in index:
        if line == "\n":
            key = fields["Package"], fields["Version"]
            if key in wanted:
                packages[key] = fields
            fields = {}
        elif line.startswith(("Package: ", "Version: ", "SHA256: ", "Filename: ", "Size: ", "Installed-Size: ")):
            name, value = line.strip().split(": ", 1)
            fields[name] = value

if wanted - packages.keys():
    raise ValueError(f"Missing Sid packages: {wanted - packages.keys()}")
for group, keys in groups.items():
    rows = [packages[key] for key in sorted(keys)]
    download = sum(int(p["Size"]) for p in rows)
    size = sum(int(p["Installed-Size"]) for p in rows)
    print(f"{group}: {len(keys)} additional packages, {download/2**20:.1f} MiB download, {size/1024:.1f} MiB installed")
    (out / f"{group}.lock").write_text("".join(
        "{Package} {SHA256} {Filename} {Version}\n".format(**p) for p in rows))
