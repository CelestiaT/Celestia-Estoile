"""Run on the DBY2-W00 debug APK with Plasma 6.8.

This restarts the app. All taps and captures are internal to the test session.
"""
import io
import re
import subprocess
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat

app = 'org.celestia.estoile'
adb = ['adb', '-s', sys.argv[1]]


def read(name):
    return subprocess.check_output(adb + ['exec-out', 'run-as', app, 'cat', 'cache/plasma68/' + name],
                                   timeout=15)


def capture(name):
    data = read(name + '.png')
    image = Image.open(io.BytesIO(data)).convert('RGB')
    assert image.size == (1920, 1200)
    Path('build').mkdir(exist_ok=True)
    Path('build/plasma-' + name + '.png').write_bytes(data)
    return image


def difference(a, b, box):
    return sum(ImageStat.Stat(ImageChops.difference(a, b).crop(box)).mean) / 3


options = []
if "--apps" in sys.argv:
    options = ["-e", "apps", "yes"]
elif "--scale" in sys.argv:
    options = ["-e", "scale", "yes"]
else:
    options = ["-e", "graphics", "vulkan"]
if "--candidate" in sys.argv:
    candidate = sys.argv[sys.argv.index("--candidate") + 1]
    if not re.fullmatch(r"desktop[.][a-zA-Z0-9]{8}", candidate):
        raise ValueError("Invalid M4 candidate")
    options.extend(["-e", "candidate", candidate])
result = subprocess.check_output(adb + ["shell", "am", "instrument", "-w", *options, app + "/.PlasmaTest"],
                                 text=True, timeout=180)
assert "INSTRUMENTATION_CODE: -1" in result and "frames=" in result, result
print(result)
if "vulkan" in options:
    assert "lateFrames=0" in result
    desktop = capture("vulkan-base")
    for i in range(2):
        assert difference(desktop, capture(f"vulkan-menu{i}"), (14, 640, 640, 1100)) > 10
        assert difference(desktop, capture(f"vulkan-logout{i}"), (750, 450, 1170, 750)) > 10
elif "scale" in options:
    assert "backgroundChanges=0" in result
elif "apps" in options:
    # A successful KIO dispatch alone doesn't prove a window was displayed.
    # Save each capture for review and reject completely unchanged screens.
    previous = capture("menu")
    for name in ("kwrite", "dolphin", "gwenview", "ghostty", "shell", "firefox", "krita"):
        current = capture(name)
        assert ImageChops.difference(previous, current).getbbox(), name
        previous = current
