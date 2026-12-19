"""Offline checks for the migration export and pinned candidate."""
import io
from pathlib import Path
import runpy
import tarfile
import tempfile
import unittest

verify = runpy.run_path("tools/m4-backup.py")["verify"]
deploy = runpy.run_path("tools/m4-deploy.py")


class Migration(unittest.TestCase):
    def test_home_readback(self):
        import hashlib
        compare = runpy.run_path("tools/m4-migrate.py")["compare"]
        stream = io.BytesIO()
        with tarfile.open(fileobj=stream, mode="w") as archive:
            entry = tarfile.TarInfo("./.config/test")
            entry.size = 4
            entry.mode = 0o600
            archive.addfile(entry, io.BytesIO(b"test"))
        sha = hashlib.sha256(b"test").hexdigest()
        compare(io.BytesIO(stream.getvalue()), {".config/test": (0o600, sha)})
        for expected in [{}, {".config/test": (0o644, sha)}, {".config/test": (0o600, "wrong")}]:
            with self.assertRaises(ValueError):
                compare(io.BytesIO(stream.getvalue()), expected)

    def test_delta(self):
        import hashlib
        with tempfile.TemporaryDirectory() as tmp:
            work = Path(tmp)
            root = work / "root"
            (root / "usr/bin").mkdir(parents=True)
            (root / "usr/bin/tool").write_bytes(b"tool")
            (root / "bin").symlink_to(root / "usr/bin")
            (root / "usr/bin/link").symlink_to("/usr/bin/tool")
            (root / "tmp").mkdir()
            (root / "tmp/session").touch()
            seed = work / "seed"
            seed.write_text(hashlib.sha256(b"tool").hexdigest() + "  usr/bin/tool\n")
            deploy["pack"](work, seed)
            self.assertEqual((work / "reuse").read_text(), "usr/bin/tool\n")
            self.assertEqual((work / "files.sha256").read_text(), seed.read_text())
            with tarfile.open(work / "delta.tar.gz") as archive:
                self.assertNotIn("tmp/session", archive.getnames())
                self.assertNotIn("usr/bin/tool", archive.getnames())
                self.assertEqual(archive.getmember("bin").linkname, "usr/bin")
                self.assertEqual(archive.getmember("usr/bin/link").linkname, "tool")
            with self.assertRaises(ValueError):
                deploy["link_target"](root, Path("bad"), "../escape")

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
