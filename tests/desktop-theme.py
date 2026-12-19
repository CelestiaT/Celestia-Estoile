"""Existing M3 panel migration must not reset unrelated widgets or user settings."""
import runpy
from pathlib import Path

theme = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'app/src/main/assets/desktop-theme.py'))
old = """[Containments][1][Wallpaper][org.kde.image][General]
Image=file:///usr/share/wallpapers/Next/contents/images/1280x800.png

[Containments][2]
plugin=org.kde.panel
location=4

[Containments][2][Applets][3][Configuration][General]
launchers=applications:org.celestia.Sky.desktop,applications:custom.desktop

[Containments][2][Applets][10]
plugin=org.kde.plasma.digitalclock

[Containments][2][General]
AppletOrder=3;10;7
"""
new = theme["migrate"](old)
assert theme["IMAGE"] in new
assert "AppletOrder=3;11;10;7" in new
assert "launchers=applications:custom.desktop" in new
assert "Sky.desktop" not in new
assert new.count("plugin=org.kde.plasma.systemtray") == 1
assert theme["migrate"](new) == new
custom = new.replace(theme["IMAGE"], "file:///custom.jpg")
assert theme["migrate"](custom) == custom
print("Plasma migration OK")

panel = old.replace("[Containments][2][Applets][3][Configuration][General]",
                    "[Containments][2][Applets][3]\nplugin=org.kde.plasma.icontasks\n\n"
                    "[Containments][2][Applets][3][Configuration][General]")
updated = theme["migrate"](panel)
assert "launchers=applications:firefox-esr.desktop,applications:org.kde.dolphin.desktop,applications:com.mitchellh.ghostty.desktop,applications:org.kde.kwrite.desktop" in updated
assert "[Containments][2][Applets][11][General]\nscaleIconsToFit=false" in updated
assert updated == theme["migrate"](updated)

# The shipped fastfetch does not infer modules when a config only specifies logo.
from tempfile import TemporaryDirectory
from unittest.mock import patch
import json

with TemporaryDirectory() as tmp:
    config = Path(tmp)
    folder = config / "fastfetch"
    folder.mkdir()
    logo = folder / "estoile-fastfetch.txt"
    logo.write_text("$$")
    target = folder / "config.jsonc"
    old = {"logo": {"type": "file-raw", "source": str(logo)}}
    target.write_text(json.dumps(old, separators=(",", ":")))
    with patch("subprocess.check_output", return_value=b'{"modules":["title","os","cpu"]}') as gen:
        theme["fastfetch"](config)
        data = json.loads(target.read_text())
        assert data == dict(old, modules=["title","os","cpu"])
        assert gen.call_count == 1
        custom = '// keep user comments\n{"modules":["disk"]}\n'
        target.write_text(custom)
        theme["fastfetch"](config)
        assert target.read_text() == custom and gen.call_count == 1
print("fastfetch defaults and user config OK")
