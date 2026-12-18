"""Adapt the pinned arm64 libxev watcher to DBY2-W00's Linux 5.4 pidfd API."""
import hashlib
import sys
from pathlib import Path

data = sys.stdin.buffer.read()
if hashlib.sha256(data).hexdigest() != "3facf7377eb5dccd9a0f199127f46b84db74a0cf584b2e775b007588689c9096":
    raise SystemExit("Unrecognized Ghostty ELF")
# pidfd_open(pid, PIDFD_NONBLOCK) -> pidfd_open(pid, 0). libxev polls
# the fd before waitid. Linux 5.4 does not accept the nonblocking flag.
before = bytes.fromhex("48368052 01008152 010000d4")
after = bytes.fromhex("48368052 01008052 010000d4")
if data.count(before) != 1:
    raise SystemExit("Expected one libxev pidfd_open call")
Path("build/ghostty-5.4").write_bytes(data.replace(before, after))
