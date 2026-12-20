"""Host regressions for the archive accepted by tools/pack-local.sh."""
import hashlib
import io
from pathlib import Path
import runpy
import tarfile
import tempfile
import unittest

audit = runpy.run_path(str(Path(__file__).resolve().parents[1] / "tools/check-local-image.py"))["audit"]


class ImageTest(unittest.TestCase):
    def check_archive(self, entries, pins=None):
        with tempfile.TemporaryDirectory() as tmp:
            archive = Path(tmp) / "sample.estoile"
            with tarfile.open(archive, "w:gz") as tar:
                for name, kind in entries:
                    info = tarfile.TarInfo(name)
                    if kind == "dir":
                        info.type = tarfile.DIRTYPE
                    elif kind == "fifo":
                        info.type = tarfile.FIFOTYPE
                    elif isinstance(kind, str):
                        info.type = tarfile.SYMTYPE
                        info.linkname = kind
                    else:
                        info.size = len(kind)
                        tar.addfile(info, io.BytesIO(kind))
                        continue
                    tar.addfile(info)
            return audit(archive, pins or {})

    def test_verified_boot_and_relative_link(self):
        pins = {"usr/boot": hashlib.sha256(b"ok").hexdigest()}
        entries = [("usr", "dir"), ("usr/boot", b"ok"), ("loader", "usr/boot")]
        self.assertEqual(self.check_archive(entries, pins), (1, 1, 2))
        for broken in [entries[:1], [("usr", "dir"), ("usr/boot", b"bad")]]:
            with self.assertRaises(ValueError):
                self.check_archive(broken, pins)

    def test_reject_paths_links_and_special_files(self):
        for entries in [
            [("/abs", b"")], [("../outside", b"")], [("x", b""), ("x", b"")],
            [("x", "fifo")], [("x", "/etc")], [("x", "../outside")],
            [("x", "dir"), ("x/y", "../../outside")],
            [("x", "x"), ("later", b"")], [("x", "y"), ("x/z", b"")],
            [("orphan/name", b"")],
        ]:
            with self.subTest(entries=entries), self.assertRaises(ValueError):
                self.check_archive(entries)

    def test_reject_machine_and_user_state(self):
        for entries in [
            [("etc", "dir"), ("etc/machine-id", b"local")],
            [("home", "dir"), ("home/celestia", "dir"), ("home/celestia/.ssh", "dir")],
            [(".ready", b"")], [("tmp", "dir"), ("tmp/cache", b"")],
        ]:
            with self.subTest(entries=entries), self.assertRaises(ValueError):
                self.check_archive(entries)


if __name__ == "__main__":
    unittest.main()
