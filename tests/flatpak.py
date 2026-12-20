"""Host regression checks for the ARM64 Flatpak bridge. Run from repo root."""
import os
import runpy
import socket
import tempfile
from pathlib import Path
from unittest.mock import patch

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

# Capture the actual bwrap request before it reaches the Android socket.


class Captured(Exception):
    pass


with tempfile.TemporaryDirectory() as tmp:
    checkout = Path(tmp)
    (checkout / "bin").mkdir()
    (checkout / "bin/wps_runner").touch()
    (checkout / "bin/wps").symlink_to("/app/bin/wps_runner")
    launch = bridge["run_by_app"]
    doc = "/home/celestia/Documents/one two.docx"
    for app in ("cn.wps.wps_365", "org.example.Other"):
        spec = bridge["parse"](["--clearenv", "--setenv", "FLATPAK_ID", app,
                                "--ro-bind", tmp, "/app", "--bind", "/long/temp", "/tmp",
                                "--bind", "/x11", "/tmp/.X11-unix", "--", "wps", doc])
        with patch.dict(os.environ, DDNATV_ROOT="/nonexistent"), \
             patch.dict(launch.__globals__, offer_fds=lambda _: None), \
             patch("os.makedirs"), patch("socket.socket"), \
             patch.dict(launch.__globals__, same_uid=lambda _: True), \
             patch("json.dumps", side_effect=Captured) as capture:
            try:
                launch(spec)
            except Captured:
                pass
        request = capture.call_args.args[0]
        mounts = {op["dest"]: op["src"] for op in request["ops"]}
        assert mounts["/tmp/.X11-unix"] == "/x11"
        if app == "cn.wps.wps_365":
            assert request["argv"][-2:] == ["/app/bin/wps", doc]
            assert request["env"]["TMPDIR"] == "/tmp"
            assert mounts["/run/estoile-wps-net.so"] == "/usr/local/lib/estoile-wps-net.so"
            host = "/data/user/0/org.celestia.estoile/files/m4/desktop.75ecdd79"
            socket_name = "/kprometheus.12345.12345.1234567890"
            assert len(host + mounts["/tmp"] + socket_name) < 108
        else:
            assert request["argv"] == ["wps", doc]
            assert mounts["/tmp"] == "/long/temp" and "/run/estoile-wps-net.so" not in mounts
print("WPS short socket path, X11 mount and scoped preloads passed")
