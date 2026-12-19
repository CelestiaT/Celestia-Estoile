"""Run from a Plasma terminal to check real X11 authentication and KWin."""
import ctypes as c
import os
import subprocess
import sys

x = c.CDLL("libX11.so.6")
x.XOpenDisplay.restype = c.c_void_p
ptr = x.XOpenDisplay(None)
if sys.argv[1:] == ["no-cookie"]:
    if ptr:
        raise SystemExit("Unexpected X11 access without the session cookie")
    sys.exit(0)
if not ptr:
    raise SystemExit("Could not open DISPLAY with the session cookie")
display = c.c_void_p(ptr)
x.XDefaultRootWindow.restype = c.c_ulong
root = x.XDefaultRootWindow(display)
x.XInternAtom.restype = c.c_ulong
atom = x.XInternAtom(display, b"_NET_SUPPORTING_WM_CHECK", 1)
assert atom and root
typ, fmt, count, rest, data = c.c_ulong(), c.c_int(), c.c_ulong(), c.c_ulong(), c.c_void_p()
assert x.XGetWindowProperty(display, c.c_ulong(root), c.c_ulong(atom), 0, 1, 0, 0,
                            c.byref(typ), c.byref(fmt), c.byref(count), c.byref(rest),
                            c.byref(data)) == 0 and count.value == 1
x.XFree(data)
subprocess.run([sys.executable, __file__, "no-cookie"],
               env=dict(os.environ, XAUTHORITY="/dev/null"), timeout=5, check=True)
x.XCloseDisplay(display)
print("X11 cookie, window manager and unauthenticated rejection passed", os.environ["DISPLAY"])
