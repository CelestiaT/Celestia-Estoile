#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
apk=app/build/outputs/apk/debug/app-debug.apk
sdk=${ANDROID_HOME:?Set ANDROID_HOME}/build-tools/36.0.0
"$sdk/apksigner" verify "$apk"
"$sdk/aapt2" dump badging "$apk" | grep -E 'package:|launchable-activity:|native-code:'
python3 - "$apk" <<'PY'
import io, ssl, sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as apk:
    assert apk.read("assets/places.py") == open("app/src/main/assets/places.py", "rb").read()
    assert apk.read("assets/Xwayland") == open("app/src/main/assets/Xwayland", "rb").read()
    assert "assets/flatpak/preload-wps" not in apk.namelist()
    for name in ("estoile-bwrap", "estoile-documents", "documents.service", "flatpak", "flathub.flatpakrepo"):
        assert apk.read("assets/flatpak/" + name) == open("app/src/main/assets/flatpak/" + name, "rb").read()
    assert apk.read("assets/sid-boot.sha256") == open("app/src/main/assets/sid-boot.sha256", "rb").read()
    assert 'lib/arm64-v8a/libddexec.so' in apk.namelist()
    for name in ("estoile-fastfetch.txt", "session.conf", "layout.js", "favorite.sh"):
        data = apk.read("assets/plasma/" + name)
        assert data, name
        if name == "estoile-fastfetch.txt":
            assert data == open("Estoile-Design/distro_icon/" + name, "rb").read()
    for path in ("assets/estoile-wps-net.so", "assets/x11-launch", "assets/estoile-flatpak.so", "lib/arm64-v8a/libffi.so", "lib/arm64-v8a/libwayland-server.so",
                 "lib/arm64-v8a/libestoiledma.so", "lib/arm64-v8a/libestoilewayland.so", "assets/wayland/kgsl68.so", "assets/wayland/libestoile-pen68.so", "assets/wayland/target", "assets/wayland/estoile-clipboard", "assets/wayland/libestoile-pen.so",
                 "assets/wayland/libwayland-client.so.0", "assets/wayland/libffi.so.8"):
        elf = apk.read(path)
        assert elf[:6] == b"\x7fELF\x02\x01" and int.from_bytes(elf[18:20], "little") == 183, path
    root = zipfile.ZipFile(io.BytesIO(apk.read('assets/trixie.zip')))
    assert {'usr/bin/bash', 'usr/lib/libddnatv-hook.so'} <= set(root.namelist())
    assert 'lib/arm64-v8a/libtermux.so' in apk.namelist()
    assert apk.read('assets/libddnatv-hook.so') == root.read('usr/lib/libddnatv-hook.so')
    base = zipfile.ZipFile(io.BytesIO(apk.read('assets/debian.zip')))
    assert {'x/usr/bin/bash', 'x/usr/bin/dpkg', 'x/usr/bin/apt-get', 'links.tsv'} <= set(base.namelist())
    assert base.read('f/var/lib/dpkg/status').count(b'Status: install ok installed') >= 78
    assert b'bin\tusr/bin\n' in base.read('links.tsv')
    assert b'APT::Sandbox::User "root"' in base.read('f/etc/apt/apt.conf.d/90estoile')
    sources = base.read('f/etc/apt/sources.list.d/debian.sources')
    assert sources.count(b'URIs: https://') == 2 and sources.count(b'Signed-By:') == 2
    ca = base.read('f/etc/ssl/certs/ca-certificates.crt').decode('ascii')
    trust = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    trust.load_verify_locations(cadata=ca)
    assert trust.cert_store_stats()['x509'] == ca.count('BEGIN CERTIFICATE') > 100
    print('Debian base, PTY, APT sources and TLS bundle passed')
    gpu = zipfile.ZipFile(io.BytesIO(apk.read('assets/vulkan.zip')))
    for name in ('gpu-probe', 'libvulkan.so.1', 'debian.so', 'turnip.so'):
        elf = gpu.read(name)
        assert elf[:6] == b'\x7fELF\x02\x01' and int.from_bytes(elf[18:20], 'little') == 183, name
    assert 'licenses/dd-turnip/NOTICE' in gpu.namelist()
    gl = zipfile.ZipFile(io.BytesIO(apk.read('assets/zink.zip')))
    for name in ('zink-probe', 'egl-kgsl.so', 'libEGL.so.1', 'libEGL_mesa.so.0', 'libOpenGL.so.0',
                 'libGLdispatch.so.0', 'zink_dri.so', 'libLLVM.so.19.1', 'libwayland-egl.so.1'):
        with gl.open(name) as f:
            elf = f.read(20)
        assert elf[:6] == b'\x7fELF\x02\x01' and int.from_bytes(elf[18:20], 'little') == 183, name
    assert 'licenses/mesa-libgallium/copyright' in gl.namelist()
    import hashlib
    from pathlib import Path
    image = Path("app/build/images/quick.zip")
    digest, size = apk.read("assets/quick.sha256").decode().split()
    assert hashlib.sha256(image.read_bytes()).hexdigest() == digest
    assert "assets/quick.zip" not in apk.namelist()
    with zipfile.ZipFile(image) as quick:
        assert sum(f.file_size for f in quick.infolist()) == int(size)
        assert {"usr/bin/estoile-quick", "usr/share/estoile/Sky.qml", "usr/share/estoile/packages.lock"} <= set(quick.namelist())
        for name in quick.namelist():
            assert name.startswith("usr/") and ".." not in name.split("/")
            if name.endswith(".so") or name.startswith("usr/bin/"):
                assert quick.read(name)[18:20] == b"\xb7\x00"
    print("Qt Quick extension passed")
    desktop = zipfile.ZipFile(io.BytesIO(apk.read('assets/kwin.zip')))
    assert {'etc/estoile-session.conf', 'etc/fonts/fonts.conf', 'usr/share/X11/xkb/rules/evdev'} <= set(desktop.namelist())
    for path in ('usr/bin/dbus-daemon', 'usr/bin/dbus-send', 'usr/bin/kwin_wayland',
                 'usr/lib/aarch64-linux-gnu/libkwin.so.6'):
        with desktop.open(path) as f:
            elf = f.read(20)
        assert elf[:6] == b"\x7fELF\x02\x01" and int.from_bytes(elf[18:20], "little") == 183, path
    print('KWin and session D-Bus assets passed')
    for path in quick.namelist() + desktop.namelist() + gl.namelist() + apk.namelist() + root.namelist() + base.namelist() + gpu.namelist():
        assert not any(s in path.lower() for s in ('proot', 'steam', 'proton', 'wine', 'qemu')), path
PY
python3 tests/flatpak.py
bash tests/wps-net.sh
python3 tests/x11-launch.py
bash tests/smoke.sh
