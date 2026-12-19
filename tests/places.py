from pathlib import Path
import runpy
import tempfile
import xml.etree.ElementTree as ET
import unittest

update = runpy.run_path("app/src/main/assets/places.py")["update"]


class Places(unittest.TestCase):
    def test_preserve(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "places"
            path.write_text('<xbel><bookmark href="file:///sdcard/"><title>mine</title></bookmark></xbel>')
            items = {"file:///sdcard": ("Android", "phone"), "file:///sdcard/Download": ("下载", "folder")}
            update(path, items)
            previous = path.read_bytes()
            update(path, items)
            self.assertEqual(previous, path.read_bytes())
            self.assertEqual(len(ET.parse(path).findall("bookmark")), 2)
            update(path, {})
            self.assertEqual(len(ET.parse(path).findall("bookmark")), 1)
            self.assertEqual(ET.parse(path).findtext("bookmark/title"), "mine")

    def test_invalid(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "places"
            path.write_text("<broken")
            with self.assertRaises(ET.ParseError):
                update(path, {})
            self.assertEqual(path.read_text(), "<broken")


if __name__ == "__main__":
    unittest.main()
