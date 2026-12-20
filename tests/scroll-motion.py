"""Estimate vertical motion on a maximized page in a 960px scrcpy capture.

Run on a short, steady out-and-back scroll. Skip static toolbars, the taskbar and
the outer edges. Results include capture overhead, not a browser FPS counter.
Requires FFmpeg, ffprobe and NumPy. Does not retain any decoded screenshots.
"""
import subprocess
import sys
import numpy as np

def measure(path):
    timestamps = subprocess.check_output([
        "ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
        "frame=pts_time", "-of", "csv=p=0", path
    ])
    times = np.fromstring(timestamps.decode(), sep=" ")
    # Some Huawei encoders report YCoCg/log316. Only relative luma matters here.
    filters = "setparams=colorspace=bt709:color_trc=bt709:color_primaries=bt709,scale=480:316,format=gray"
    raw = subprocess.check_output(["ffmpeg", "-loglevel", "fatal", "-i", path,
        "-vf", filters, "-fps_mode", "passthrough", "-f", "rawvideo", "-"])
    frames = np.frombuffer(raw, np.uint8).reshape(-1, 316, 480)[:, 95:265, 50:430:6].astype(float)
    if len(frames) != len(times):
        raise ValueError("Frame count differs from timestamp count")
    changed = []
    for t, previous, current in zip(times[1:], frames, frames[1:]):
        errors = [np.abs(previous[40:-40] - current[i:i+90]).mean() for i in range(81)]
        if min(errors) < errors[40]:
            changed.append(t)
    if len(changed) < 2:
        raise ValueError("No sustained scrolling detected")
    median, p95 = np.percentile(np.diff(changed) * 1000, [50, 95])
    print(f"{path}: {len(changed)} changes in {changed[-1]-changed[0]:.2f}s, "
          f"median {median:.1f}ms, p95 {p95:.1f}ms")

if __name__ == "__main__":
    for filename in sys.argv[1:]:
        measure(filename)
