"""Run both continuous DMA-BUF paths on the DBY2-W00 debug APK."""
import io
import re
import shlex
import statistics
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

from PIL import Image, ImageChops, ImageStat

APP = 'org.celestia.estoile'
ADB = ['adb', '-s', sys.argv[1]]
LAUNCH = ['am', 'start', '-W', '-a', 'android.intent.action.MAIN',
          '-c', 'android.intent.category.LAUNCHER', '-f', '0x10200000', '-n', APP + '/.MainActivity']


def shell(*args):
    return subprocess.check_output(ADB + ['shell', *map(str, args)], timeout=20, text=True)


def focus(activity='Wayland'):
    line = shell('dumpsys window | grep mCurrentFocus')
    if APP not in line or activity+'Activity' not in line:
        raise RuntimeError(line)


def start(label):
    focus('Main')
    xml = subprocess.check_output(ADB + ['exec-out', 'uiautomator', 'dump', '/dev/tty'],
                                  timeout=20, text=True).split('</hierarchy>')[0]
    nodes = ET.fromstring(xml+'</hierarchy>').iter('node')
    button = next(n for n in nodes if n.get('package') == APP and label in n.get('text').upper())
    l, t, r, b = map(int, re.findall(r'\d+', button.get('bounds')))
    focus('Main')
    shell('input', 'tap', (l+r)//2, (t+b)//2)
    time.sleep(1)
    focus()


def progress(pool, previous):
    for _ in range(50):
        log = shell('run-as', APP, 'cat', 'cache/present/client.log')
        rows = re.findall(r'callbacks (\d+) releases (\d+) (\d+) (\d+)', log)
        if rows and int(rows[-1][0]) > previous:
            assert 'plain file rejected' in log
            assert 'linux-dmabuf v3 ABGR8888 LINEAR 1280x800' in log
            assert log.count('AHB sentinel matched') == (3 if pool else 0)
            assert re.findall(r'slot (\d+) offset=0 stride=5120', log) == ['0', '1', '2']
            total, *counts = map(int, rows[-1])
            assert min(counts) > 0 and max(counts)-min(counts) <= 1
            assert total == sum(counts), rows[-1]
            return total
        time.sleep(.2)
    raise RuntimeError(log[-700:])


def zink_progress(previous):
    for _ in range(65):
        log = shell('run-as', APP, 'cat', 'cache/glwindow/client.log')
        swaps = re.findall(r'eglSwapBuffers (\d+)', log)
        if swaps and int(swaps[-1]) > previous:
            for marker in ('Renderer: zink', 'Adreno (TM) 660', 'Turnip loaded · /dev/kgsl-3d0 open',
                           'OpenGL RGBA8 matched 3 x 65536', 'Window 1280 x 800'):
                assert marker in log, log[-600:]
            return int(swaps[-1])
        time.sleep(.2)
    raise RuntimeError(log[-700:])


def snapshot():
    focus()
    png = subprocess.check_output(ADB + ['exec-out', 'screencap', '-p'], timeout=15)
    image = Image.open(io.BytesIO(png)).convert('RGB')
    assert image.size == (2800, 1840)
    result = image.crop((72, 180, 2728, 1840)).resize((256, 160))
    assert max(ImageStat.Stat(result).stddev) > (10 if zink else 20), 'missing wave pattern'
    return result


def bench():
    layers = shell('dumpsys SurfaceFlinger --list').splitlines()
    layer = shlex.quote(next(l for l in layers if l.startswith('SurfaceView') and APP in l
                             and 'WaylandActivity' in l and 'BLAST' in l))
    shell('dumpsys SurfaceFlinger --latency-clear', layer)
    time.sleep(.95)
    rows = shell('dumpsys SurfaceFlinger --latency', layer).splitlines()
    times = [int(r.split()[1]) for r in rows[1:] if len(r.split()) == 3]
    times = [t for t in times if 0 < t < 2**62]
    intervals = sorted((b-a)/1e6 for a, b in zip(times, times[1:]) if b > a)
    assert len(intervals) > 10, rows[:3]
    print(f'{1e9/int(rows[0]):.0f} Hz, {1000/statistics.mean(intervals):.1f} FPS, '
          f'p95 {intervals[int(.95*len(intervals))]:.2f} ms', flush=True)


shell('am', 'force-stop', APP)
shell(*LAUNCH)
zink = '--zink' in sys.argv
client_log = 'cache/glwindow/client.log' if zink else 'cache/present/client.log'
for pool in ((False, False) if zink else (False, True, True)):
    time.sleep(.7)
    start('EGL 窗口' if zink else '共享显存动画' if pool else 'DMA-BUF 动画')
    if zink:
        zink_progress(1)
    else:
        progress(pool, 0)
    first = snapshot()
    bench()
    second = snapshot()
    assert max(ImageStat.Stat(ImageChops.difference(first, second)).mean) > 3
    focus()
    shell('input', 'keyevent', 'HOME')
    time.sleep(.9)
    paused = shell('run-as', APP, 'tail', '-1', client_log)
    time.sleep(.6)
    assert paused == shell('run-as', APP, 'tail', '-1', client_log)
    shell(*LAUNCH)
    time.sleep(.7)
    focus()
    previous = int(paused.split()[1])
    total = zink_progress(previous) if zink else progress(pool, previous)
    snapshot()
    focus()
    shell('input', 'keyevent', 'BACK')
    time.sleep(.7)
    focus('Main')
    shell('run-as', APP, 'test', '!', '-e', 'files/trixie/run/estoile/wayland-0')
    label = 'Zink EGL swaps' if zink else 'AHB callbacks' if pool else 'linear copy callbacks'
    print(f'{total} {label}, animation, resume and teardown passed', flush=True)
