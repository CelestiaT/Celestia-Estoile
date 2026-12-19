#!/usr/bin/env bash
# A private virtual KWin and session bus. Never touch the user's clipboard.
set -euo pipefail
cd "$(dirname "$0")/.."
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
unset DISPLAY WAYLAND_DISPLAY WAYLAND_SOCKET XDG_CONFIG_HOME XDG_DATA_HOME XDG_CACHE_HOME
export HOME=$scratch XDG_RUNTIME_DIR=$scratch LIBGL_ALWAYS_SOFTWARE=1
ar p build/kwin/wayland-protocols.deb data.tar.xz | tar -xJO ./usr/share/wayland-protocols/staging/ext-data-control/ext-data-control-v1.xml > "$scratch/control.xml"
wayland-scanner client-header "$scratch/control.xml" "$scratch/control.h"
wayland-scanner private-code "$scratch/control.xml" "$scratch/control.c"
cc -Wall -Werror -I"$scratch" compositor/clipboard.c "$scratch/control.c" -pthread -lwayland-client -o "$scratch/bridge"
dbus-run-session -- python3 - <<'PY'
import os, subprocess as sp, time, select, struct
from pathlib import Path
from contextlib import ExitStack

with ExitStack() as cleanup:
    def spawn(*args, **kwargs):
        child = sp.Popen(args, **kwargs)
        cleanup.callback(child.wait, timeout=3)
        cleanup.callback(child.kill)
        return child
    root = Path(os.environ["HOME"])
    kwin = spawn("kwin_wayland", "--virtual", "--socket", "private")
    os.environ["WAYLAND_DISPLAY"] = "private"
    for _ in range(100):
        if (root/"private").is_socket(): break
        assert kwin.poll() is None
        time.sleep(.1)
    assert (root/"private").is_socket()
    command = [root/"bridge"]
    if "SID_ROOT" in os.environ:
        command = ["build/usr/bin/qemu-aarch64", "-L", os.environ["SID_ROOT"],
                   "app/build/wayland/assets/wayland/estoile-clipboard"]
    bridge = spawn(*command, stdin=sp.PIPE, stdout=sp.PIPE)
    def host(gen, data=b""):
        bridge.stdin.write(struct.pack(">II", gen, len(data)) + data)
        bridge.stdin.flush()
        time.sleep(.2)
        assert bridge.poll() is None, bridge.returncode
    def guest(data, mime="text/plain;charset=utf-8"):
        child = spawn("wl-copy", "--foreground", "--type", mime, stdin=sp.PIPE)
        child.stdin.write(data)
        child.stdin.close()
    sample = "长文本\n🖊".encode() * 10000
    host(1, sample)
    assert sp.check_output(["wl-paste", "-n", "-t", "text/plain"], timeout=5) == sample
    for gen, data, mime in [(0,b"paused","text/plain"), (2,b"x"*262145,"text/plain"),
                            (3,b"file","text/uri-list"), (4,b"secret","application/x-kde-passwordManagerHint")]:
        host(gen)
        guest(data,mime)
        assert not select.select([bridge.stdout],[],[],.4)[0]
    host(5)
    guest(sample+b"!")
    assert select.select([bridge.stdout],[],[],5)[0]
    assert bridge.stdout.read(8) == struct.pack(">II",5,len(sample)+1)
    assert bridge.stdout.read(len(sample)+1) == sample+b"!"
    bridge.stdin.close()
    assert bridge.wait(timeout=3) == 0
    print("virtual KWin clipboard OK")
PY
