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
