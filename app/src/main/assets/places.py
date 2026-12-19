"""Reconcile Android locations before starting Plasma, preserving personal entries."""
import os
from pathlib import Path
import sys
import tempfile
import xml.etree.ElementTree as ET

ICON = "http://www.freedesktop.org/standards/desktop-bookmarks"
KDE = "http://www.kde.org"
ET.register_namespace("bookmark", ICON)
ET.register_namespace("mime", "http://www.freedesktop.org/standards/shared-mime-info")
ET.register_namespace("kdepriv", "http://www.kde.org/kdepriv")
PLACES = [
    ("", "Android · 内部存储", "phone"),
    ("Download", "Android · 下载", "folder-download"),
    ("DCIM/Camera", "Android · 相机", "camera-photo"),
    ("Pictures", "Android · 图片", "folder-pictures"),
]


def update(path, desired):
    if path.is_symlink():
        return
    if path.exists():
        raw = path.read_bytes()
        parser = ET.XMLParser(target=ET.TreeBuilder(insert_comments=True, insert_pis=True))
        root = ET.fromstring(raw, parser)
        if root.tag != "xbel":
            return
    elif desired:
        root = ET.Element("xbel", version="1.0")
        raw = None
    else:
        return
    before = ET.tostring(root)
    seen = set()
    owned = []
    for item in root.findall("bookmark"):
        uri = item.get("href", "").rstrip("/")
        if item.find(f"info/metadata[@owner='{KDE}']/EstoileStorage") is None:
            seen.add(uri)
        else:
            owned.append((item, uri))
    for item, uri in owned:
        if uri in seen or uri not in desired:
            root.remove(item)
        else:
            seen.add(uri)
    for uri, (title, icon) in desired.items():
        if uri in seen:
            continue
        item = ET.SubElement(root, "bookmark", href=uri)
        ET.SubElement(item, "title").text = title
        info = ET.SubElement(item, "info")
        meta = ET.SubElement(info, "metadata", owner="http://freedesktop.org")
        ET.SubElement(meta, f"{{{ICON}}}icon", name=icon)
        meta = ET.SubElement(info, "metadata", owner=KDE)
        ET.SubElement(meta, "ID").text = "estoile-" + uri.split("/")[-1]
        ET.SubElement(meta, "EstoileStorage").text = "true"
    if ET.tostring(root) == before:
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as out:
        tmp = Path(out.name)
        try:
            ET.ElementTree(root).write(out, encoding="utf-8", xml_declaration=True)
            out.flush()
            os.fsync(out.fileno())
            if (path.read_bytes() if path.exists() else None) == raw:
                os.replace(tmp, path)
        finally:
            tmp.unlink(missing_ok=True)


if __name__ == "__main__":
    desired = {}
    if sys.argv[1] == "on":
        for name, title, icon in PLACES:
            folder = Path("/sdcard") / name
            if folder.is_dir() and os.access(folder, os.R_OK):
                desired[folder.as_uri()] = title, icon
    update(Path.home() / ".local/share/user-places.xbel", desired)
