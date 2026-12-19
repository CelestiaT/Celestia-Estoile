"""Offline, one-shot 6.8 HOME import. Requires a freshly verified m4-backup export."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import shlex
import subprocess
import tarfile

APP = "org.celestia.estoile"
SOURCE = "files/m3/plasma68/home/celestia"


def inventory(export):
    data = json.loads((export / "desktop68.json").read_text())
    with (export / "desktop68.tar").open("rb") as archive:
        if hashlib.file_digest(archive, "sha256").hexdigest() != data["sha256"]:
            raise ValueError("export changed")
    result = {}
    for name, entry in data["files"].items():
        if not name.startswith(SOURCE + "/"):
            continue
        rel = name[len(SOURCE) + 1:]
        if rel.split("/")[0] in (".cache", ".zcompdump"):
            continue
        if set(entry) - {"sha256", "mode", "mtime"}:
            raise ValueError("review HOME links before migrating")
        result[rel] = entry["mode"], entry.get("sha256")
    if ".zshrc" not in result or data["manual"]:
        raise ValueError("review custom packages or unexpected HOME")
    return result


def compare(stream, expected):
    actual = {}
    with tarfile.open(fileobj=stream, mode="r|") as archive:
        for item in archive:
            rel = str(Path(item.name))
            if rel == "." and item.isdir():
                continue
            if rel in actual or not (item.isdir() or item.isfile()):
                raise ValueError("unexpected staged entry")
            digest = None
            if item.isfile():
                digest = hashlib.file_digest(archive.extractfile(item), "sha256").hexdigest()
            actual[rel] = item.mode, digest
    stream.read()
    if actual != expected:
        raise ValueError(f"staged HOME mismatch ({len(actual)} vs {len(expected)} entries)")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("slot")
    parser.add_argument("export", type=Path)
    parser.add_argument("action", choices=["stage", "publish", "retire63"])
    args = parser.parse_args()
    if not re.fullmatch(r"desktop[.][a-zA-Z0-9]{8}", args.slot):
        parser.error("invalid slot")
    if not (args.export / "verified").is_file():
        parser.error("incomplete backup")
    expected = inventory(args.export)
    adb = ["adb", "-s", args.serial, "shell", "-nT"]
    root = "files/m4/" + args.slot
    base = f"/data/user/0/{APP}"
    def command(script):
        return adb + [f"run-as {APP} sh -ec " + shlex.quote(script)]

    def idle():
        uid = subprocess.check_output(command("id -u")).strip()
        rows = subprocess.check_output(adb + ["ps -A -o UID"]).splitlines()
        if uid in (r.strip() for r in rows):
            raise RuntimeError("close guest and app first")

    common = f"""
        test "$(realpath {SOURCE})" = {base}/{SOURCE}
        test "$(realpath {root}/home)" = {base}/{root}/home
        test ! -e files/m4/daily
        cd {root}
        test -f .ready
        test -f var/lib/dpkg/info/estoile-runtime.list
        test ! -e var/lib/estoile/pending
        test ! -e run/estoile/wayland-1
        test -d home/celestia
        test ! -L home/celestia
    """
    idle()
    if args.action == "retire63":
        with (args.export / "desktop63.tar").open("rb") as archive:
            legacy = json.loads((args.export / "desktop63.json").read_text())
            if hashlib.file_digest(archive, "sha256").hexdigest() != legacy["sha256"]:
                raise ValueError("legacy backup changed")
        subprocess.run(command(f"""
            test "$(cat files/m4/daily)" = {args.slot}
            test "$(head -1 files/sid-selection)" = {args.slot}
            test -z "$(sed -n 3p files/sid-selection)"
            test "$(readlink files/m3/plasma-v1)" = plasma-v1.installing
            test "$(realpath files/m3/plasma-v1)" = {base}/files/m3/plasma-v1.installing
            mkdir -m 700 files/retired63
            mv files/m3/plasma-v1 files/retired63/
            mv files/m3/plasma-v1.installing files/retired63/ || {{
                mv files/retired63/plasma-v1 files/m3/
                exit 1
            }}
            sync
        """), check=True)
        print("6.3 retained offline in files/retired63")
    elif args.action == "stage":
        subprocess.run(command(common + f"""
            test "$(head -1 ../sid-selection)" != {args.slot}
            test ! -e home/before-import
            mkdir -m 700 home/importing
            for f in {base}/{SOURCE}/* {base}/{SOURCE}/.[!.]* {base}/{SOURCE}/..?*; do
                case "$f" in */.cache|*/.zcompdump) continue;; esac
                if test -e "$f" || test -L "$f"; then cp -a "$f" home/importing/; fi
            done
        """), check=True)
        with subprocess.Popen(command(common + "cd home/importing; tar -cf - ."),
                              stdout=subprocess.PIPE) as proc:
            compare(proc.stdout, expected)
            if proc.wait():
                raise RuntimeError("incomplete readback")
        idle()
        subprocess.run(command(common + """
            test ! -e home/before-import
            mv .ready .import-in-progress
            mv home/celestia home/before-import
            mv home/importing home/celestia || { mv home/before-import home/celestia; exit 1; }
            touch .imported
            mv .import-in-progress .ready
            sync
        """), check=True)
        print("Verified HOME entries:", len(expected))
    else:
        subprocess.run(command(common + f"""
            test -f .imported
            test -d home/before-import
            cd ..
            test "$(head -1 ../sid-selection)" = {args.slot}
            test -z "$(sed -n 3p ../sid-selection)"
            temp=$(mktemp daily.XXXXXXXX)
            echo {args.slot} > "$temp"
            sync
            mv "$temp" daily
            sync
        """), check=True)
        print("Daily:", args.slot)


if __name__ == "__main__":
    main()
