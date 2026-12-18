"""Compare the Android trace against the actual tablet-v2 events on wayland-1."""
import struct
import subprocess
import sys

def compare(serial, replay=False, preview=False, width=1280):
    directory = "cache/plasma68/" if preview else "cache/kwin/"
    def read(name):
        return subprocess.check_output(['adb', '-s', serial, 'exec-out', 'run-as',
                                        'org.celestia.estoile', 'cat', directory+name], timeout=10)

    raw = list(struct.iter_unpack('<qifffff', read('pen.bin')))
    log = read('estoile-target.log').decode().splitlines()
    assert 'tablet tool ready' in log and 'tablet ready' in log, log[-10:]
    events = [list(map(int, line.split()[1:])) for line in log if line.startswith('pen ') and line[4].isdigit()]
    # KWin emits a proximity frame before contact and a final axis event before tip-up.
    contacts = [s for s in raw if s[1] in (1, 2, 3)]
    frames = [f for f in events if f[1]]
    # Each log has a separate cap. Never report a complete pass on truncated data.
    truncated = len(raw) == 4096 or len(log) >= 4097
    assert contacts and frames
    if truncated and not replay:
        print(f'Truncated trace: {len(contacts)} source / {len(frames)} client samples. Checking common prefix only.')
    else:
        assert len(contacts) == len(frames), (len(contacts), len(frames))
    for src, dst in zip(contacts, frames):
        ms, phase, x, y, p, tx, ty = src
        t, _, u, v, pressure, a, b = dst
        assert ms & 0xffffffff == t, (src, dst)
        assert abs(x-u) <= 1 and abs(y-v) <= 1, (src, dst)
        assert abs(p*65535-pressure) <= 1, (src, dst)
        assert abs(tx-a) <= 1 and abs(ty-b) <= 1, (src, dst)
    if not truncated or replay:
        assert contacts[-1][1] == 3 and events[-1][1] == 0 and 'pen out' in log
    if replay:
        assert len(contacts) >= 9
        for i, (_, _, x, y, p, tx, ty) in enumerate(frames[:8]):
            assert (x, y, p) == (width*(4+i)//16, width*5//16, (i+1)*65535//8)
            # Screen coordinates follow the barrel: right, down, left, up.
            dx, dy = ((1, 0), (0, 1), (-1, 0), (0, -1))[i % 4]
            magnitude = 10 + 5*i
            assert (tx, ty) == (dx*magnitude, dy*magnitude), (i, tx, ty)
        assert frames[8][2:5] == [width*3//4, width*5//16, 0]
    frames = frames[:len(contacts)]
    print(f'tablet-v2: {len(frames)} matched, {len(set(f[4] for f in frames))} pressure values, '
          f'pressure max {max(f[4] for f in frames)}, '
          f'|tilt| max X/Y {max(abs(f[5]) for f in frames)}/{max(abs(f[6]) for f in frames)}')

if __name__ == '__main__':
    if "--plasma68" in sys.argv:
        for scale, width in [(100, 1920), (125, 1536)]:
            flags = ["-e", "scale", "yes"] if scale == 125 else []
            output = subprocess.check_output([
                "adb", "-s", sys.argv[1], "shell", "am", "instrument", "-w",
                "-e", "preview", "68", "-e", "pen", "yes", *flags,
                "org.celestia.estoile/.PlasmaTest"
            ], text=True, timeout=120)
            assert "INSTRUMENTATION_CODE: -1" in output and "frames=" in output, output
            print(f"Plasma 6.8 {scale}%")
            compare(sys.argv[1], replay=True, preview=True, width=width)
    else:
        compare(sys.argv[1])
