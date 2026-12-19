"""Exercise the real publication script with synthetic APT downloads in a private tree."""
import datetime as dt
import hashlib
import runpy
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch


class Snapshot(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.base = Path(work.name)
        self.active = self.base / "sid-20261218"
        source = Path("desktop/m4/apt/sid.sources").read_bytes()
        self.assertIn(b"Check-Valid-Until: no\n", source)
        (self.base / "sid.sources").write_bytes(source)
        (self.base / "sid.sources.sha256").write_text(hashlib.sha256(source).hexdigest() + "  sid.sources\n")
        digest = hashlib.sha256(b"packages\n").hexdigest()
        self.release = ("Date: Thu, 01 Jan 1970 00:00:00 UTC\n"
                        "Valid-Until: Fri, 02 Jan 1970 00:00:00 UTC\n"
                        f"SHA256:\n {digest} 9 main/binary-arm64/Packages\n")
        self.pin(self.release)
        self.script = (Path("desktop/m4/apt/snapshot").read_text()
                       .replace("/var/lib/estoile", str(self.base))
                       .replace("/usr/share/estoile", str(self.base))
                       .replace('"/usr/bin/$tool"', 'fake_apt'))
        self.prelude = """
set -eu
op=$1
fake_apt() {
    printf '%s' "$release" > "$stage/archive_dists_sid_InRelease"
    if [[ $mode != incomplete ]]; then
        echo packages > "$stage/archive_dists_sid_main_binary-arm64_Packages"
    fi
    if [[ $mode == offline ]]; then return 100; fi
}
release=$2 mode=$3
shift 3
"""

    def pin(self, data):
        (self.base / "sid.sha256").write_text(hashlib.sha256(data.encode()).hexdigest())

    def invoke(self, op="update", release=None, mode="ok"):
        result = subprocess.run(["bash", "-c", self.prelude + self.script,
                                 "snapshot", op, release or self.release, mode],
                                capture_output=True, text=True)
        self.assertFalse(list(self.base.glob("index.*")))
        return result.returncode

    def test_publish(self):
        self.assertNotEqual(self.invoke("install"), 0)
        self.assertEqual(self.invoke(), 0)
        inode = self.active.stat().st_ino
        self.assertEqual(self.invoke(), 0)
        self.assertEqual(self.invoke("install"), 0)
        self.assertEqual(self.invoke(mode="offline"), 100)
        self.assertNotEqual(self.invoke(mode="incomplete"), 0)
        self.assertNotEqual(self.invoke(release="other\n" + self.release), 0)
        self.assertEqual(self.active.stat().st_ino, inode)
        self.assertEqual(self.invoke("reinstall"), 0)

    def test_archive(self):
        self.assertEqual(self.invoke(), 0)
        index, = self.active.glob("*_Packages")
        index.write_bytes(b"changed")
        for op in ("update", "install", "reinstall"):
            self.assertNotEqual(self.invoke(op), 0)
        self.assertEqual(self.invoke("remove"), 0)

    def test_new_baseline_requires_fresh_metadata(self):
        check = runpy.run_path("tools/m4-snapshot-check.py")["check"]
        candidate = "Origin: Debian\nSuite: unstable\n" + self.release
        (self.base / "sid.release").write_text(candidate)
        now = dt.datetime(2027, 1, 1, tzinfo=dt.timezone.utc)
        with patch("subprocess.run"), self.assertRaisesRegex(ValueError, "expired"):
            check(self.base, "sid", self.base / "keys", now, lambda *_: None)

    def test_unreviewed_source(self):
        (self.base / "sid.sources").write_text("Trusted: yes\n")
        self.assertNotEqual(self.invoke(), 0)
        self.assertFalse(self.active.exists())

    def test_future(self):
        future = self.release.replace("1970", "2099")
        self.pin(future)
        self.assertNotEqual(self.invoke(release=future), 0)
        self.assertFalse(self.active.exists())


if __name__ == "__main__":
    unittest.main()
