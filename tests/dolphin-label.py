"""Check a light Breeze details row on a device screenshot (requires Pillow).

Supply the file name rectangle only, excluding the file icon and adjacent
columns. The default rectangle is qtvirtualkeyboard in the DBY2-W00 report.
"""
import argparse
from PIL import Image

parser = argparse.ArgumentParser()
parser.add_argument("screenshot")
parser.add_argument("--box", type=int, nargs=4, default=(1560, 1194, 1760, 1226))
args = parser.parse_args()
with Image.open(args.screenshot) as screen:
    x, y, right, bottom = args.box
    assert 0 <= x < right <= screen.width and 0 <= y < bottom <= screen.height
    pixels = screen.crop(args.box).convert("L").histogram()
ink = sum(pixels[:145])
print(f"{ink} dark text pixels")
if ink < 30:
    raise SystemExit("Missing or low-contrast name on a light background")
