"""DBY2-W00 landscape probe. Requires Pillow, ADB and an unlocked device."""
import io
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from PIL import Image

app = 'org.celestia.estoile'
adb = ['adb', '-s', sys.argv[1]]
launch = ['am', 'start', '-W', '-a', 'android.intent.action.MAIN',
          '-c', 'android.intent.category.LAUNCHER', '-f', '0x10200000', '-n', app + '/.MainActivity']


def shell(*args):
    return subprocess.check_output(adb + ['shell', *map(str, args)], timeout=15, text=True)


def focused(name='Wayland'):
    focus = shell('dumpsys window | grep mCurrentFocus')
    assert app in focus and name+'Activity' in focus, focus


def press(*args):
    focused()
    shell('input', *args)


def expect(line):
    for _ in range(25):
        data = shell('run-as', app, 'cat', 'cache/wayland/client.log')
        if line in data.splitlines():
            return
        time.sleep(.08)
    raise AssertionError((line, data[-400:]))


def pattern(x, y):
    time.sleep(.3)
    focused()
    png = subprocess.check_output(adb + ['exec-out', 'screencap', '-p'], timeout=10)
    image = Image.open(io.BytesIO(png)).convert('RGB')
    assert image.size == (2800, 1840)
    # The white center and the turquoise ring around it must both be visible.
    assert min(image.getpixel((x, y))) > 235, image.getpixel((x, y))
    r, g, b = image.getpixel((x+20, y))
    assert r < 155 and g > 200 and b > 175, (r, g, b)
    return image.crop((72, 180, 2728, 1840)).tobytes()


def open_probe():
    time.sleep(.6)
    focused('Main')
    xml = subprocess.check_output(adb + ['exec-out', 'uiautomator', 'dump', '/dev/tty'], text=True, timeout=20).split('</hierarchy>')[0]
    nodes = ET.fromstring(xml + '</hierarchy>').iter('node')
    button = next(n for n in nodes if n.get('package') == app and 'wayland' in n.get('text').lower())
    l, t, r, b = map(int, re.findall(r'\d+', button.get('bounds')))
    focused('Main')
    shell('input', 'tap', (l+r)//2, (t+b)//2)
    time.sleep(1)
    focused()
    expect('configured 1200x750')


shell('am', 'force-stop', app)
shell(*launch)
open_probe()
pattern(1400, 1010)
press('tap', 736, 512)
expect('touch 300 150')
press('keyevent', 'KEYCODE_DPAD_RIGHT')
expect('key 325 150')
press('mouse', 'tap', 2064, 1508)
expect('pointer 900 600')
expect('button 272 1')
expect('button 272 0')
press('swipe', 736, 512, 1400, 1342, 350)
expect('drag 600 525')
before = pattern(1400, 1342)
press('keyevent', 'HOME')
time.sleep(1)
shell(*launch)
time.sleep(.8)
assert before == pattern(1400, 1342), 'restored viewport changed'
press('tap', 2064, 512)
expect('touch 900 150')
press('keyevent', 'KEYCODE_DPAD_LEFT')
expect('key 875 150')
press('mouse', 'tap', 736, 1508)
expect('pointer 300 600')
pattern(736, 1508)
press('keyevent', 'SPACE')
expect('key 600 375')
pattern(1400, 1010)
press('keyevent', 'BACK')
time.sleep(.7)
focused('Main')
assert shell('run-as', app, 'sh', '-c', '"test ! -e files/trixie/run/estoile/wayland-0 && echo clean"').strip() == 'clean'
open_probe()
pattern(1400, 1010)
print('Wayland frame, touch, drag, keyboard, mouse, surface restore, teardown and reopen passed')
