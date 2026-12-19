"""Offline checks for the migration export and pinned candidate."""
import io
from pathlib import Path
import runpy
import tarfile
import tempfile
import unittest

verify = runpy.run_path("tools/m4-backup.py")["verify"]


class Migration(unittest.TestCase):
    def test_restore(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "data.tar"
            with tarfile.open(path, "w") as tar:
                def add(name, contents):
                    member = tarfile.TarInfo(name)
                    member.size = len(contents)
                    tar.addfile(member, io.BytesIO(contents))

                add("root/home/.file", b"test")
                add("root/var/lib/dpkg/status", b"Package: sample\nVersion: 1\nStatus: install ok installed\n")
                link = tarfile.TarInfo("root/home/absolute")
                link.type = tarfile.SYMTYPE
                link.linkname = "/usr/bin"
                tar.addfile(link)
            result = verify(path, "root", "root/home")
            self.assertEqual(result["manual"], ["sample"])
            self.assertEqual(result["files"]["root/home/absolute"]["target"], "/usr/bin")
            with tarfile.open(path, "a") as tar:
                tar.addfile(tarfile.TarInfo("../outside"))
            with self.assertRaises(ValueError):
                verify(path, "root", "root/home")

    def test_candidate(self):
        rows = Path("desktop/m4-system.lock").read_text().splitlines()
        system = {name: version for name, sha, path, version in (r.split() for r in rows)}
        self.assertEqual(len(rows), len(system))
        for row in Path("desktop/m4-core.lock").read_text().splitlines():
            name, version = row.split()
            self.assertEqual(system[name], version)
        plasma = set(Path("desktop/m4-experimental.txt").read_text().split())
        self.assertTrue({"plasma-workspace", "kwin-wayland", "plasma-keyboard"} <= plasma)
        for name in plasma - {"plasma-version"}:
            self.assertIn("6.8.4", system[name])


if __name__ == "__main__":
    unittest.main()
