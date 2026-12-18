"""Run on the DBY2-W00 debug APK with a provisioned, default M3b layout.

This restarts the app. All taps and captures are internal to the test session.
"""
import io
import subprocess
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageStat

app = 'org.celestia.estoile'
adb = ['adb', '-s', sys.argv[1]]


def read(name):
    return subprocess.check_output(adb + ['exec-out', 'run-as', app, 'cat', 'cache/plasma/' + name],
                                   timeout=15)


def capture(name):
    data = read(name + '.png')
    image = Image.open(io.BytesIO(data)).convert('RGB')
    assert image.size == (1280, 800)
    Path('build').mkdir(exist_ok=True)
    Path('build/plasma-' + name + '.png').write_bytes(data)
    return image


def difference(a, b, box):
    return sum(ImageStat.Stat(ImageChops.difference(a, b).crop(box)).mean) / 3


result = subprocess.check_output(adb + ['shell', 'am', 'instrument', '-w', app + '/.PlasmaTest'],
                                 text=True, timeout=90)
assert 'INSTRUMENTATION_CODE: -1' in result and 'frames=' in result, result
desktop, menu, apps, sky, day, returned = map(capture, ('desktop', 'menu', 'apps', 'sky', 'day', 'returned'))
assert 'Compositing Type: QPainter' in read('support.log').decode()
assert difference(desktop, menu, (14, 240, 640, 700)) > 30, 'Kickoff did not open'
assert difference(menu, apps, (260, 285, 630, 445)) > 2, 'Applications view did not change'
assert difference(sky, day, (0, 0, 1280, 720)) > 40, 'Sky did not switch scenes'
assert difference(returned, desktop, (0, 0, 1280, 720)) < 4, 'Desktop did not return'
for socket in ('wayland-0', 'wayland-1', 'bus'):
    subprocess.run(adb + ['shell', 'run-as', app, 'test', '!', '-e',
                          'files/m3/plasma-v1/run/estoile/' + socket], check=True)
print('Plasma 6, KWin, D-Bus, Kickoff, Qt Quick, return to desktop and socket cleanup passed')
