"""Quantify binary differences, without pretending to solve source Build-Depends."""
import lzma
from pathlib import Path

def index(name):
    with lzma.open("build/" + name + ".xz", "rt") as stream:
        entry = {}
        for line in stream:
            if line == "\n":
                yield entry
                entry = {}
            elif line.startswith(("Package:", "Source:", "Version:", "SHA256:", "Depends:")):
                key, value = line.strip().split(": ", 1)
                entry[key] = value

def source(p):
    return p.get("Source", p["Package"]).split()[0]

locked = {name: sha for name, sha, *_ in (line.split() for line in Path("build/m4/system.lock").read_text().splitlines())}
stable = {p["Package"]: p["Version"] for p in index("debian/arm64")}
records = []
for suite in ("sid", "experimental"):
    for p in index("k68/" + suite):
        name = p["Package"]
        if locked.get(name) != p["SHA256"]:
            continue
        locked.pop(name)
        records.append((name, source(p), suite, p["Version"], stable.get(name, "-")))
if locked:
    raise RuntimeError(locked)
Path("build/m4/comparison.tsv").write_text("".join("\t".join(row)+"\n" for row in sorted(records)))
for label, subset in [
    ("experimental", [r for r in records if r[2] == "experimental"]),
    ("absent from trixie", [r for r in records if r[-1] == "-"]),
    ("different version", [r for r in records if r[-1] not in ("-", r[-2])]),
    ("Qt6/KF6/Plasma version mismatch or missing", [r for r in records if
        (r[2] == "experimental" or r[1].startswith(("qt6-", "kf6-"))) and r[-1] != r[-2]])]:
    print(label, len(subset), "binaries", len({r[1] for r in subset}), "sources")
