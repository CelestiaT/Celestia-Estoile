"""Linux host regression for socket inheritance and occupied init display."""
import os
from pathlib import Path
import secrets
import subprocess
import sys
import tempfile

with tempfile.TemporaryDirectory(dir="/tmp") as tmp:
    root = Path(tmp)
    run = root / "run/estoile"
    sockets = root / "tmp/.X11-unix"
    for path in (run, sockets):
        path.mkdir(parents=True)
    exe = root / "launcher"
    subprocess.run(["cc", "-Wall", "-Werror", "runtime/x11-launch.c", "-o", exe], check=True)
    n = 10000 + secrets.randbelow(50000)
    env = dict(os.environ, DDNATV_ROOT=tmp, DISPLAY=f":{n}", ESTOILE_XINIT=f":{n+1}",
               ESTOILE_HOOK="", XAUTHORITY="/run/estoile/Xauthority")
    marker = run / f"x11-{n}.ready"
    occupied = sockets / f"X{n+1}"
    occupied.write_text("existing")
    subprocess.run([exe, sys.executable, "-c",
                    'import os,sys; assert len(sys.argv)==1 and "DISPLAY" not in os.environ'],
                   env=env, check=True)
    assert not marker.exists() and not (sockets / f"X{n}").exists()
    assert occupied.read_text() == "existing"
    occupied.unlink()
    subprocess.run([exe, sys.executable, "-c", """
import socket,sys
args = sys.argv[1:]
assert args[0] == "--xwayland"
fds = [int(args[i+1]) for i, arg in enumerate(args) if arg in ("--xwayland-fd", "--xwayland-initfd")]
assert len(set(fds)) == 3
for fd in fds:
    assert socket.socket(fileno=fd).getsockopt(socket.SOL_SOCKET, socket.SO_ACCEPTCONN)
"""], env=env, check=True)
    assert marker.exists() and occupied.is_socket() and (sockets / f"X{n}").is_socket()
print("X11 listener handoff and Wayland fallback passed")
