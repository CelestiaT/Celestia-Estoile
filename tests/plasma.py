"""Run on the DBY2-W00 debug APK with a provisioned, default M3c layout.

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
    assert image.size == (1920, 1200)
    Path('build').mkdir(exist_ok=True)
    Path('build/plasma-' + name + '.png').write_bytes(data)
    return image


def difference(a, b, box):
    return sum(ImageStat.Stat(ImageChops.difference(a, b).crop(box)).mean) / 3


extended = '--apps' in sys.argv[2:]
options = ['-e', 'apps', 'yes'] if extended else []
scale_test = '--scale' in sys.argv[2:]
if scale_test:
    options.extend(['-e', 'scale', 'yes'])
result = subprocess.check_output(adb + ['shell', 'am', 'instrument', '-w', *options, app + '/.PlasmaTest'],
                                 text=True, timeout=160)
assert 'INSTRUMENTATION_CODE: -1' in result and 'frames=' in result, result
desktop, menu, apps, sky, day, returned = map(capture, ('desktop', 'menu', 'apps', 'sky', 'day', 'returned'))
assert 'Compositing Type: QPainter' in read('support.log').decode()
assert difference(desktop, menu, (14, 640, 640, 1100)) > 30, 'Kickoff did not open'
assert difference(menu, apps, (260, 685, 630, 845)) > 2, 'Applications view did not change'
assert difference(sky, day, (0, 0, 1920, 1120)) > 40, 'Sky did not switch scenes'
assert difference(returned, desktop, (0, 0, 1920, 1120)) < 4, 'Desktop did not return'
if scale_test:
    scaled, opened = capture('scaled'), capture('scaled-menu')
    assert 'restored=' in result
    cursor = capture('cursor')
    # Exclude the pointer's initial position in the center and its final position.
    trail = ImageChops.difference(scaled, cursor).convert('L').crop((240, 200, 880, 760))
    assert sum(trail.histogram()[25:]) < 50, 'Stale cursor pixels on scaled wallpaper'
    assert ImageChops.difference(scaled, cursor).convert('L').crop((1660, 900, 1750, 1000)).getbbox(), 'Missing pointer'
    assert difference(scaled, opened, (14, 640, 640, 1100)) > 30, 'Menu did not open after scaling'
    top, end = capture("list-top"), capture("list-end")
    assert difference(top, end, (390, 250, 694, 920)) > 5, "Settings list did not scroll"
    print('Live scaling and restoration passed')
if extended:
    for service in ('org.kde.kwrite', 'org.kde.dolphin', 'org.kde.systemsettings'):
        assert service in result, result
    last = returned
    for name in ('editor', 'dolphin', 'systemsettings', 'firefox-esr', 'ghostty'):
        window = capture(name)
        assert difference(last, window, (450, 200, 1470, 960)) > 2, name + ' did not change the desktop'
        last = window
    print('KWrite association, Dolphin, System Settings and application captures passed')
for socket in ('wayland-0', 'wayland-1', 'bus'):
    subprocess.run(adb + ['shell', 'run-as', app, 'test', '!', '-e',
                          'files/m3/plasma-v1/run/estoile/' + socket], check=True)
print('Plasma 6, KWin, D-Bus, Kickoff, Qt Quick, return to desktop and socket cleanup passed')
