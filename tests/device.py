"""Cold-start the installed diagnostic APK on a selected Android device."""
import argparse
import hashlib
import re
import subprocess
import time
import xml.etree.ElementTree as ET

APP = 'org.celestia.estoile'


def adb(*args):
    return subprocess.check_output(['adb', '-s', options.serial, *args],
                                   text=True, timeout=20)


def screen():
    xml = adb('exec-out', 'uiautomator', 'dump', '/dev/tty')
    end = '</hierarchy>'
    if end not in xml:
        raise RuntimeError('No UI hierarchy')
    tree = ET.fromstring(xml[:xml.index(end) + len(end)])
    return [node.attrib for node in tree.iter('node') if node.get('package') == APP]


def check_direct():
    def fetch(name):
        return subprocess.check_output(['adb', '-s', options.serial, 'exec-out', 'run-as', APP,
                                        'cat', 'cache/vulkan/' + name], timeout=15)

    hashes = fetch('direct.sha256')
    assert len(hashes) == 96
    for index in range(3):
        # The shader repeats every 256 pixels on each axis.
        tile = b''.join(bytes(channel for x in range(256)
                              for channel in (x ^ (index * 85), y, 255 * ((x//32 ^ y//32) & 1), 255))
                        * 5 for y in range(256))
        expected = (tile * 4)[:1280*800*4]
        if hashlib.sha256(expected).digest() != hashes[index*32:(index+1)*32]:
            raise RuntimeError(f'Direct frame {index} hash mismatch')
    if fetch('direct.rgba') != expected:
        raise RuntimeError('Direct preview pixels differ')
    log = fetch('direct.log').decode()
    if 'AHB sentinel matched' not in log or log.count('fence and readback acknowledged') != 3:
        raise RuntimeError(log[-500:])


def test():
    adb('shell', 'am', 'start', '-S', '-W', '-n', APP + '/.MainActivity')
    label = 'opengl' if options.zink else 'adreno 660' if options.gpu else 'debian 13'
    button = next((n for n in screen() if n['class'] == 'android.widget.Button'
                   and label in n['text'].lower() and n['enabled'] == 'true'), None)
    if not button or APP not in adb('shell', 'dumpsys window | grep mCurrentFocus'):
        raise RuntimeError('Probe button or focus missing')
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', button['bounds']))
    adb('shell', 'input', 'tap', str((x1 + x2)//2), str((y1 + y2)//2))
    deadline = time.monotonic() + (85 if options.gpu or options.zink else 30)
    while time.monotonic() < deadline:
        result = '\n'.join(n['text'] for n in screen())
        if '失败' in result:
            raise RuntimeError(result)
        if options.zink and 'Zink 验证通过' in result:
            for marker in ('Renderer: zink', 'Adreno (TM) 660', 'Turnip loaded · /dev/kgsl-3d0 open',
                           'OpenGL RGBA8 matched 3 x 65536'):
                if marker not in result:
                    raise RuntimeError(result)
            data = subprocess.check_output(['adb', '-s', options.serial, 'exec-out', 'run-as', APP,
                                            'cat', 'cache/zink/gl.rgba'], timeout=15)
            expected = bytes(channel for phase in (0, 85, 170)
                             for y in range(256) for x in range(256)
                             for channel in (x, y, x ^ y ^ phase, 255))
            if data != expected:
                raise RuntimeError('Independent Zink readback mismatch')
            return
        if options.gpu and 'GPU 离屏绘制通过' in result:
            for marker in ('Adreno (TM) 660', 'KGSL: /dev/kgsl-3d0',
                           '65536 / 65536 pixels matched', 'all rows matched', 'Android DMA-BUF matched · AHB',
                           'Turnip → AHB direct matched'):
                if marker not in result:
                    raise RuntimeError(result)
            data = subprocess.check_output(['adb', '-s', options.serial, 'exec-out', 'run-as', APP,
                                            'cat', 'cache/vulkan/frame.rgba'], timeout=10)
            expected = bytes(value for y in range(256) for x in range(256)
                             for value in (x, y, 255 * ((x//32 + y//32) % 2), 255))
            if data != expected:
                raise RuntimeError('Independent GPU readback mismatch')
            received = subprocess.check_output(['adb', '-s', options.serial, 'exec-out', 'run-as', APP,
                                                'cat', 'cache/vulkan/received.rgba'], timeout=10)
            if received != expected:
                raise RuntimeError('Cross-process DMA-BUF mismatch')
            check_direct()
            return
        if 'Debian 基础测试通过' in result:
            for marker in ('bash  debian 13', 'KGSL O_RDWR OK', 'pthread + shm + Unix socket OK'):
                if marker not in result:
                    raise RuntimeError(result)
            return
    raise TimeoutError('Probe did not finish')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('serial')
    parser.add_argument('--runs', type=int, default=1)
    group = parser.add_mutually_exclusive_group()
    group.add_argument('--zink', action='store_true', help='check desktop OpenGL and three RGBA frames')
    group.add_argument('--gpu', action='store_true', help='check Vulkan, DMA-BUF and raw pixels')
    options = parser.parse_args()
    for i in range(options.runs):
        test()
        checks = 'Turnip, DMA-BUF and three 1280x800 direct AHB frames' if options.gpu else 'Debian, IPC and KGSL open'
        if options.zink:
            checks = 'Zink, Turnip, KGSL and all 196608 OpenGL pixels'
        print(f'Cold start {i+1}: {checks} passed', flush=True)
