"""Cold-start the installed diagnostic APK on a selected Android device."""
import argparse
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


def test():
    adb('shell', 'am', 'start', '-S', '-W', '-n', APP + '/.MainActivity')
    label = 'adreno 660' if options.gpu else 'debian 13'
    button = next((n for n in screen() if n['class'] == 'android.widget.Button'
                   and label in n['text'].lower() and n['enabled'] == 'true'), None)
    if not button or APP not in adb('shell', 'dumpsys window | grep mCurrentFocus'):
        raise RuntimeError('Probe button or focus missing')
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', button['bounds']))
    adb('shell', 'input', 'tap', str((x1 + x2)//2), str((y1 + y2)//2))
    deadline = time.monotonic() + (85 if options.gpu else 30)
    while time.monotonic() < deadline:
        result = '\n'.join(n['text'] for n in screen())
        if '失败' in result:
            raise RuntimeError(result)
        if options.gpu and 'GPU 离屏绘制通过' in result:
            for marker in ('Adreno (TM) 660', 'KGSL: /dev/kgsl-3d0',
                           '65536 / 65536 pixels matched', 'all rows matched', 'Android DMA-BUF matched · AHB'):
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
    parser.add_argument('--gpu', action='store_true', help='check Vulkan, DMA-BUF and raw pixels')
    options = parser.parse_args()
    for i in range(options.runs):
        test()
        checks = 'Turnip, cross-process DMA-BUF and all 65536 pixels' if options.gpu else 'Debian, IPC and KGSL open'
        print(f'Cold start {i+1}: {checks} passed', flush=True)
