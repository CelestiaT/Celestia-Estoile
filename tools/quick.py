"""M3a Qt Quick extension for the APK's Debian + KWin diagnostic root."""
import hashlib
import re
import subprocess as sp
import tempfile
from pathlib import Path
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

build = Path("app/build")
lib = "usr/lib/aarch64-linux-gnu"
qt = lib + "/qt6"
lock = Path("desktop/quick.lock")
images = build / "images"
manifest = build / "quick-manifest"


def assemble(root):
    available = set()
    for name in ("desktop/kwin.zip", "graphics/zink.zip", "graphics/vulkan.zip", "base/debian.zip"):
        with ZipFile(build / name) as base:
            available.update(Path(p).name for p in base.namelist())
            if name.startswith("base"):
                available.update(Path(line.split("\t")[0]).name
                                 for line in base.read("links.tsv").decode().splitlines())
    entries = {"usr/bin/estoile-quick": root / "usr/lib/qt6/bin/qml",
               "usr/share/estoile/Sky.qml": Path("desktop/Sky.qml"),
               "usr/share/estoile/packages.lock": lock}
    # Tie the persistent root to its base image and KWin package selection too.
    for source in ("desktop/kwin.lock", "tools/base.sha256"):
        entries["usr/share/estoile/" + Path(source).name] = Path(source)
    for pattern in ("usr/share/icons/breeze/applets/48/weather-clear.svg",
                    "usr/share/icons/breeze/applets/48/weather-clear-night.svg",
                    qt + "/plugins/imageformats/libqsvg.so",
                    "usr/share/fonts/truetype/wqy/*.ttc", "usr/share/doc/*/copyright",
                    qt + "/plugins/platforms/libqwayland-generic.so",
                    qt + "/plugins/wayland-shell-integration/libxdg-shell.so",
                    qt + "/qml/**/*"):
        for path in root.glob(pattern):
            if not path.is_file() or not path.resolve().is_relative_to(root):
                continue
            if "designer" in path.parts or path.suffix == ".qmltypes":
                continue
            if {"Imagine", "Material", "Fusion", "Universal"}.intersection(path.parts):
                continue
            entries[str(path.relative_to(root))] = path
    pending = [p for n, p in entries.items() if n.endswith(".so") or n.startswith("usr/bin/")]
    while pending:
        path = pending.pop()
        with path.open("rb") as f:
            header = f.read(20)
        if header[:6] != b"\x7fELF\x02\x01" or header[18:20] != b"\xb7\x00":
            raise ValueError(path)
        dynamic = sp.check_output(["readelf", "-d", path], text=True, env={"LC_ALL": "C", "PATH": "/usr/bin"})
        for dep in re.findall(r"\(NEEDED\).*?\[(.+?)\]", dynamic):
            if dep in available:
                continue
            obj = root / lib / dep
            if not obj.is_file() or not obj.resolve().is_relative_to(root):
                raise ValueError(f"{path.name} needs {dep}")
            available.add(dep)
            entries[lib + "/" + dep] = obj
            pending.append(obj)
    images.mkdir(parents=True, exist_ok=True)
    manifest.mkdir(parents=True, exist_ok=True)
    image = images / "quick.zip"
    with ZipFile(image.with_suffix(".part"), "w") as out:
        for name, src in sorted(entries.items()):
            out.writestr(ZipInfo(name), src.read_bytes(), compress_type=ZIP_DEFLATED)
    image.with_suffix(".part").replace(image)
    digest = hashlib.sha256(image.read_bytes()).hexdigest()
    size = sum(p.stat().st_size for p in entries.values())
    (manifest / "quick.sha256").write_text(f"{digest} {size}\n")
    print(f"Qt Quick: {len(entries)} files, {image.stat().st_size} compressed, {size} installed, {digest}")


if __name__ == "__main__":
    sp.run(["tools/prepare-kwin.sh", lock], check=True)
    with tempfile.TemporaryDirectory() as tmp:
        for line in lock.read_text().splitlines():
            package = line.split()[0]
            with sp.Popen(["ar", "p", f"build/kwin/{package}.deb", "data.tar.xz"], stdout=sp.PIPE) as ar:
                sp.run(["tar", "-xJ", "--no-same-owner", "-C", tmp], stdin=ar.stdout, check=True)
                if ar.wait():
                    raise RuntimeError(package)
        assemble(Path(tmp))
