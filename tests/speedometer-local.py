"""Serve the pinned WebKit Speedometer 3.1 archive on loopback only."""
import argparse
import functools
import hashlib
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import tarfile
import tempfile

# https://codeload.github.com/WebKit/Speedometer/tar.gz/refs/heads/release/3.1
# Git commit 1386415be8fef2f6b6bbdbe1828872471c5d802a
SHA256 = "dfbadedaa6977afaf43a51e29c753fd5a53ad2c6746a71b8e5e934f793785511"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--port", type=int, default=18371)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory() as tmp, args.archive.open("rb") as archive:
        if hashlib.file_digest(archive, "sha256").hexdigest() != SHA256:
            parser.error("Unexpected Speedometer archive. Check the release and checksum.")
        archive.seek(0)
        with tarfile.open(fileobj=archive, mode="r:gz") as src:
            src.extractall(tmp, filter="data")
        index, = Path(tmp).glob("*/index.html")
        handler = functools.partial(SimpleHTTPRequestHandler, directory=str(index.parent))
        with ThreadingHTTPServer(("127.0.0.1", args.port), handler) as server:
            print(f"http://127.0.0.1:{server.server_port}/?startAutomatically", flush=True)
            try:
                server.serve_forever()
            except KeyboardInterrupt:
                pass


if __name__ == "__main__":
    main()
