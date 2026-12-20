"""Reject missing audio hosts and mixed glibc/Bionic PulseAudio modules in an APK."""
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

HOST = 'lib/arm64-v8a/'
SYSTEM = {'libaaudio.so', 'libm.so', 'libc.so', 'libdl.so'}
required = {
    'libpulseaudio.so', 'libpulse.so', 'libpulsecommon-13.0.so', 'libpulsecore-13.0.so',
    'libestoile-pactl.so', 'libmodule-native-protocol-unix.so', 'libprotocol-native.so',
    'libmodule-directaudio-native-sink.so', 'libmodule-aaudio-sink.so',
    'libmodule-suspend-on-idle.so', 'libltdl.so', 'libsndfile.so'
}
with zipfile.ZipFile(sys.argv[1]) as apk, tempfile.TemporaryDirectory() as tmp:
    for name in sorted(required):
        data = apk.read(HOST + name)
        path = Path(tmp) / name
        path.write_bytes(data)
        if data[:6] != b'\x7fELF\x02\x01' or data[18:20] != b'\xb7\x00':
            raise ValueError(f'{name} is not ARM64')
        headers = subprocess.check_output(['readelf', '-dW', path], text=True)
        deps = {line.split('[')[1].split(']')[0] for line in headers.splitlines() if '(NEEDED)' in line}
        if deps - SYSTEM - required:
            raise ValueError(f'{name} has unexpected dependencies: {deps - SYSTEM - required}')
        if name.startswith('libmodule-') and 'libpulsecore-13.0.so' not in deps:
            raise ValueError(f'{name} is not a PA13 module')
        if name.endswith('-sink.so') and 'libaaudio.so' not in deps:
            raise ValueError(f'{name} has no AAudio output')
print('ARM64 PulseAudio host, native transport, idle suspension and both AAudio sinks verified')
