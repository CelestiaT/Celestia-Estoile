"""Host regression checks for the ARM64 Flatpak bridge. Run from repo root."""
import os
import runpy
import socket
import tempfile
from pathlib import Path

bridge = runpy.run_path("app/src/main/assets/flatpak/estoile-bwrap")
sock, peer = socket.socketpair()
with sock, peer:
    assert bridge["same_uid"](sock)

with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp)
    (root / ".ref").touch()
    fd = os.memfd_create("args")
    os.write(fd, b"--clearenv\0--setenv\0DISPLAY\0:8\0--ro-bind\0" +
             os.fsencode(root) + b"\0/usr\0--lock-file\0/usr/.ref\0")
    os.lseek(fd, 0, 0)
    spec = bridge["parse"](bridge["expand"](["--args", str(fd), "--", "env"]))
    assert spec.command == ["env"] and spec.env["DISPLAY"] == ":8"
    assert "PATH" not in spec.env and not bridge["remaps_nothing"](spec)
    assert bridge["host_path"](spec, "/usr/.ref") == str(root / ".ref")
    bridge["hold_locks"](spec)
    assert len(spec.lock_fds) == 1 and os.get_inheritable(spec.lock_fds[0])
    assert spec.lock_fds[0] not in bridge["inherited_fds"](spec)
    os.close(spec.lock_fds[0])
    same = bridge["parse"](["--bind", tmp, tmp, "true"])
    assert bridge["remaps_nothing"](same)

print("Flatpak argument FD, mount translation, UID and lock checks passed")
