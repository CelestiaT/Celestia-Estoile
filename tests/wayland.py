"""DBY2-W00 landscape probe. Requires Pillow, ADB and an unlocked device."""
import io
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from PIL import Image

app = 'org.celestia.estoile'
nested = '--kwin' in sys.argv
client = 'cache/kwin/estoile-target.log' if nested else 'cache/wayland/client.log'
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
    for _ in range(180 if nested and line.startswith('configured') else 25):
        data = shell('run-as', app, 'cat', client, '2>/dev/null || true')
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
    button = next(n for n in nodes if n.get('package') == app and ('kwin' if nested else 'wayland') in n.get('text').lower())
    l, t, r, b = map(int, re.findall(r'\d+', button.get('bounds')))
    focused('Main')
    shell('input', 'tap', (l+r)//2, (t+b)//2)
    time.sleep(1)
    focused()
    expect('configured 1280x800' if nested else 'configured 1200x750')
    if nested:
        for _ in range(50):
            info = shell('run-as', app, 'cat cache/kwin/support.log 2>/dev/null || true')
            if 'Compositing Type: QPainter' in info:
                break
            time.sleep(.1)
        assert 'KWin version: 6.' in info and 'Compositing Type: QPainter' in info, info[:300]
        assert 'org.freedesktop.DBus' in shell('run-as', app, 'cat cache/kwin/dbus-send.log')


shell('am', 'force-stop', app)
shell(*launch)
open_probe()
pattern(1400, 1010)
press('tap', 736, 512)
expect('touch 320 160' if nested else 'touch 300 150')
press('keyevent', 'KEYCODE_DPAD_RIGHT')
expect('key 345 160' if nested else 'key 325 150')
press('mouse', 'tap', 2064, 1508)
expect('pointer 960 640' if nested else 'pointer 900 600')
expect('button 272 1')
expect('button 272 0')
press('swipe', 736, 512, 1400, 1342, 350)
expect('drag 640 560' if nested else 'drag 600 525')
before = pattern(1400, 1342)
press('keyevent', 'HOME')
time.sleep(1)
shell(*launch)
time.sleep(.8)
assert before == pattern(1400, 1342), 'restored viewport changed'
press('tap', 2064, 512)
expect('touch 960 160' if nested else 'touch 900 150')
press('keyevent', 'KEYCODE_DPAD_LEFT')
expect('key 935 160' if nested else 'key 875 150')
press('mouse', 'tap', 736, 1508)
expect('pointer 320 640' if nested else 'pointer 300 600')
pattern(736, 1508)
press('keyevent', 'SPACE')
expect('key 640 400' if nested else 'key 600 375')
pattern(1400, 1010)
press('keyevent', 'BACK')
time.sleep(1.5 if nested else .7)
focused('Main')
runtime = 'cache/kwroot' if nested else 'files/trixie'
for sock in (['wayland-0', 'wayland-1', 'bus'] if nested else ['wayland-0']):
    assert shell('run-as', app, 'test', '!', '-e', f'{runtime}/run/estoile/{sock}', '&& echo clean').strip() == 'clean'
open_probe()
pattern(1400, 1010)
print('Nested KWin' if nested else 'Wayland', 'frame, touch, drag, keyboard, mouse, surface restore, teardown and reopen passed')

if nested:
    from pen import compare
    press('swipe', 700, 127, 700, 127, 750)
    expect('pen out')
    pattern(2064, 1010)
    compare(sys.argv[1], replay=True)
    press('stylus', 'swipe', 736, 512, 1400, 1342, 350)
    pattern(1400, 1342)
    compare(sys.argv[1], replay=True)
    press('keyevent', 'SPACE')
    pattern(1400, 1010)

if '--bench' in sys.argv:
    # Keep the swipe shorter than the 128-sample SurfaceFlinger history at 120 Hz.
    import shlex
    import statistics
    layer = next(line for line in shell('dumpsys SurfaceFlinger --list').splitlines()
                 if line.startswith('SurfaceView') and app in line
                 and 'WaylandActivity' in line and 'BLAST' in line)
    for run in range(3):
        shell('dumpsys SurfaceFlinger --latency-clear', shlex.quote(layer))
        press('swipe', 400, 400, 2350, 1450, 900)
        time.sleep(.25)
        rows = shell('dumpsys SurfaceFlinger --latency', shlex.quote(layer)).splitlines()
        times = [int(row.split()[1]) for row in rows[1:] if len(row.split()) == 3]
        times = [t for t in times if 0 < t < 2**62]
        intervals = [(b-a)/1e6 for a, b in zip(times, times[1:]) if b > a]
        if not intervals:
            raise RuntimeError('No presentation timestamps')
        p95 = sorted(intervals)[int(.95*len(intervals))]
        print(f'{len(times)} presented, {1000/statistics.mean(intervals):.1f} fps, '
              f'median {statistics.median(intervals):.2f} ms, p95 {p95:.2f} ms')
    press('keyevent', 'SPACE')
