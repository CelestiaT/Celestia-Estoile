"""Check Android PixelCopy captures from FrameTest on a static desktop."""
import io
import subprocess
import sys

from PIL import Image, ImageChops, ImageStat

serial = sys.argv[1]
mode = sys.argv[2] if len(sys.argv) > 2 else "texture"
assert mode in {"texture", "bitmap"}


def capture(name):
    data = subprocess.check_output([
        "adb", "-s", serial, "exec-out", "run-as", "org.celestia.estoile",
        "cat", f"cache/plasma68/{mode}-{name}.png",
    ], timeout=15)
    image = Image.open(io.BytesIO(data)).convert("RGB")
    # Exclude the clock, which can change across captures.
    return image.crop((0, 0, image.width, image.height * 9 // 10))


before = capture("before")
assert max(ImageStat.Stat(before).stddev) > 10, "Blank or uninitialized surface"
for name in ("after", "restored"):
    current = capture(name)
    assert current.size == before.size
    diff = ImageChops.difference(before, current)
    changed = sum(diff.convert("L").histogram()[12:])
    print(f"{name} changed pixels: {changed}")
    assert changed < 50, f"Unexpected pixels in {diff.getbbox()}"
