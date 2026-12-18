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
    button = next((n for n in screen() if n['class'] == 'android.widget.Button'
                   and 'debian 13' in n['text'].lower() and n['enabled'] == 'true'), None)
    if not button or APP not in adb('shell', 'dumpsys window | grep mCurrentFocus'):
        raise RuntimeError('Probe button or focus missing')
    x1, y1, x2, y2 = map(int, re.findall(r'\d+', button['bounds']))
    adb('shell', 'input', 'tap', str((x1 + x2)//2), str((y1 + y2)//2))
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        result = '\n'.join(n['text'] for n in screen())
        if '失败' in result:
            raise RuntimeError(result)
        if 'Debian 基础测试通过' in result:
            for marker in ('bash  debian 13', 'KGSL O_RDWR OK', 'pthread + shm + Unix socket OK'):
                if marker not in result:
                    raise RuntimeError(result)
            return
    raise TimeoutError('Debian probe did not finish')


if __name__ == '__main__':
    parser = argparse.ArgumentParser()
    parser.add_argument('serial')
    parser.add_argument('--runs', type=int, default=1)
    options = parser.parse_args()
    for i in range(options.runs):
        test()
        print(f'Cold start {i+1}: Debian, IPC and KGSL open passed', flush=True)
