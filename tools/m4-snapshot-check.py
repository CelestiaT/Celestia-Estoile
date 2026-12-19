"""Review pinned or future Debian snapshots without changing any installed source."""
import argparse
import datetime as dt
from email.utils import parsedate_to_datetime
import hashlib
import os
from pathlib import Path
import re
import subprocess
import tempfile


def check(directory, suite, keyring, now, fetch=None):
    release = directory / (suite + ".release")
    index = directory / (suite + ".xz")
    path = "main/binary-arm64/Packages.xz"
    if fetch:
        fetch(suite, "InRelease", release)
    subprocess.run(["gpgv", "--keyring", str(keyring.resolve()), str(release)], check=True)
    data = release.read_text()
    def field(name):
        value, = re.findall("^" + name + ": (.+)$", data, re.M)
        return value
    if field("Origin") != "Debian" or field("Suite") != ("unstable" if suite == "sid" else suite):
        raise ValueError("unexpected distribution")
    until = parsedate_to_datetime(field("Valid-Until"))
    # Existing archives must match the reviewed pins below. New baselines
    # still require fresh upstream metadata before review.
    if parsedate_to_datetime(field("Date")) > now or (fetch and now >= until):
        raise ValueError("expired or future release")
    sha, = re.findall(r"^ ([a-f0-9]{64})\s+\d+ " + re.escape(path) + "$", data, re.M)
    if fetch:
        fetch(suite, path, index)
    if hashlib.sha256(index.read_bytes()).hexdigest() != sha:
        raise ValueError("wrong package index")
    print(suite, "upstream Valid-Until", until, "expired" if now >= until else "current")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fetch", metavar="YYYYMMDDTHHMMSSZ")
    args = parser.parse_args()
    now = dt.datetime.now(dt.timezone.utc)
    keyring = Path(os.getenv("DEBIAN_KEYRING", "/usr/share/keyrings/debian-archive-keyring.gpg"))
    directory = Path("build/k68")
    if args.fetch:
        dt.datetime.strptime(args.fetch, "%Y%m%dT%H%M%SZ")
        directory = Path(tempfile.mkdtemp(dir="build", prefix="snapshot-" + args.fetch + "-"))
        print(directory, flush=True)
    def download(suite, name, output):
        url = f"https://snapshot.debian.org/archive/debian/{args.fetch}/dists/{suite}/{name}"
        subprocess.run(["curl", "--proto", "=https", "-fsSL", "--retry", "2", "-o", str(output), url], check=True)
    for suite in ("sid", "experimental"):
        check(directory, suite, keyring, now, download if args.fetch else None)
    files = sorted(directory / (n + ext) for n in ("sid", "experimental") for ext in (".release", ".xz"))
    pins = Path("desktop/m4.sha256").read_text().splitlines()
    for file in files:
        row = hashlib.sha256(file.read_bytes()).hexdigest() + "  build/k68/" + file.name
        if not args.fetch and row not in pins:
            raise ValueError("not the current pinned baseline")
        print(row)


if __name__ == "__main__":
    main()
