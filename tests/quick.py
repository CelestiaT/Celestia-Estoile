"""DBY2-W00 M3a test. Uses the private extension installed by tools/install-quick.sh."""
import io
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path
from PIL import Image

app = 'org.celestia.estoile'
adb = ['adb', '-s', sys.argv[1]]
launch = ['am', 'start', '-W', '-a', 'android.intent.action.MAIN',
          '-c', 'android.intent.category.LAUNCHER', '-f', '0x10200000', '-n', app + '/.MainActivity']


def shell(*args):
    return subprocess.check_output(adb + ['shell', *map(str, args)], timeout=20, text=True)


def focused(activity='Wayland'):
    focus = shell('dumpsys window | grep mCurrentFocus')
    assert app in focus and activity+'Activity' in focus, focus


def press(*args):
    focused()
    shell('input', *args)


def wait_log(marker):
    for _ in range(100):
        log = shell('run-as', app, 'cat cache/quick/estoile-quick.log 2>/dev/null || true')
        if marker in log:
            return log
        time.sleep(.2)
    raise AssertionError((marker, log[-500:]))


def capture(scene):
    time.sleep(.6)
    focused()
    png = subprocess.check_output(adb + ['exec-out', 'screencap', '-p'], timeout=15)
    image = Image.open(io.BytesIO(png)).convert('RGB')
    assert image.size == (2800, 1840)
    viewport = image.crop((72, 180, 2728, 1840))
    r, g, b = viewport.getpixel((1400, 240))
    assert (g < 90 if scene == 'night' else g > 110) and b > g, (scene, r, g, b)
    assert min(image.getpixel((320, 1540))) > 210
    viewport.resize((1280, 800), Image.Resampling.LANCZOS).save(f'build/quick-{scene}.png')
    return viewport.tobytes()


def start():
    time.sleep(.8)
    focused('Main')
    xml = subprocess.check_output(adb + ['exec-out', 'uiautomator', 'dump', '/dev/tty'],
                                  timeout=20, text=True).split('</hierarchy>')[0]
    buttons = ET.fromstring(xml + '</hierarchy>').iter('node')
    btn = next(n for n in buttons if n.get('package') == app and '天光' in n.get('text'))
    l, t, r, b = map(int, re.findall(r'\d+', btn.get('bounds')))
    focused('Main')
    shell('input', 'tap', (l+r)//2, (t+b)//2)
    time.sleep(1)
    wait_log('Estoile ready wayland 1280 800')
    wait_log('weather-clear.svg')
    frame = capture('night')
    assert 'Compositing Type: QPainter' in shell('run-as', app, 'cat cache/quick/support.log')
    return frame


shell('am', 'force-stop', app)
shell(*launch)
night = start()
press('tap', 514, 1540)
wait_log('Estoile scene day')
wait_log('weather-clear-night.svg')
day = capture('day')
press('keyevent', 'HOME')
time.sleep(1)
shell(*launch)
time.sleep(.8)
assert day == capture('day'), 'Scene changed on restore'
press('mouse', 'tap', 514, 1540)
wait_log('Estoile scene night')
assert night == capture('night')
press('keyevent', 'BACK')
time.sleep(1.6)
focused('Main')
digest = Path('app/build/quick-manifest/quick.sha256').read_text().split()[0]
root = 'files/m3/v1-' + digest[:16]
shell('run-as', app, 'test', '-x', root + '/usr/bin/estoile-quick')
for sock in ('wayland-0', 'wayland-1', 'bus'):
    shell('run-as', app, 'test', '!', '-e', root + '/run/estoile/' + sock)
assert night == start()
print('Qt Quick: Wayland, QML Controls, Breeze SVG, touch, restore, mouse, teardown and reopen passed')
