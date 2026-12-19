"""Exercise the real publication script with synthetic APT downloads in a private tree."""
import hashlib
from pathlib import Path
import subprocess
import tempfile
import unittest


class Snapshot(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.base = Path(work.name)
        self.active = self.base / "sid-20261218"
        self.release = "Valid-Until: Thu, 01 Jan 2099 00:00:00 UTC\n"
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

    def test_expiry(self):
        expired = "Valid-Until: Thu, 01 Jan 1970 00:00:00 UTC\n"
        self.pin(expired)
        self.assertNotEqual(self.invoke(release=expired), 0)
        self.assertFalse(self.active.exists())
        self.assertEqual(self.invoke("remove"), 0)


if __name__ == "__main__":
    unittest.main()
