"""One-time migration of the original Estoile panel, before plasmashell starts."""
import json
import re
import subprocess
from pathlib import Path
from tempfile import NamedTemporaryFile

SKY = "applications:org.celestia.Sky.desktop"
IMAGE = "file:///home/celestia/.local/share/wallpapers/Estoile.jpg"


def migrate(text):
    groups = re.split(r"(?m)^(\[.+\])$", text)
    sections = dict(zip(groups[1::2], groups[2::2]))
    highest = max([0] + [int(n) for key in sections for n in re.findall(r"\[(\d+)\]", key)])
    for name, body in list(sections.items()):
        if name.endswith("[Wallpaper][org.kde.image][General]"):
            sections[name] = re.sub(r"(?m)^Image=file:///usr/share/wallpapers/Next/contents/images/1280x800\.png$",
                                    "Image=" + IMAGE, body)
        if "[Applets]" in name and SKY in body:
            def clean(match):
                apps = [v for v in match[2].split(",") if v != SKY]
                return match[1] + "=" + (",".join(apps) or "applications:org.kde.dolphin.desktop")
            sections[name] = re.sub(r"(?m)^(favorites|launchers)=(.*)$", clean, body)
        if "plugin=org.kde.panel" not in body.splitlines() or "location=4" not in body.splitlines():
            continue
        prefix = name + "[Applets]"
        plugins = {k: v for k, v in sections.items() if k.startswith(prefix)}
        if any("plugin=org.kde.plasma.systemtray" in v.splitlines() for v in plugins.values()):
            continue
        general = name + "[General]"
        order = re.search(r"(?m)^AppletOrder=([0-9;]+)$", sections.get(general, ""))
        if not order:
            continue
        ids = order[1].split(";")
        clock = next((i for i in ids if "plugin=org.kde.plasma.digitalclock" in
                      plugins.get(prefix + "[" + i + "]", "").splitlines()), None)
        if clock:
            highest += 1
            ids.insert(ids.index(clock), str(highest))
            sections[general] = sections[general].replace(order[0], "AppletOrder=" + ";".join(ids))
            sections[prefix + f"[{highest}]"] = "\nplugin=org.kde.plasma.systemtray\n\n"
    def put(section, key, value):
        body = sections.get(section, "\n")
        pattern = rf"(?m)^{key}=.*$"
        line = f"{key}={value}"
        if re.search(pattern, body):
            sections[section] = re.sub(pattern, line, body)
        else:
            sections[section] = body.rstrip("\n") + "\n" + line + "\n\n"

    for name, body in list(sections.items()):
        if "[Applets]" not in name:
            continue
        panel = sections.get(name.split("[Applets]")[0], "").splitlines()
        if "plugin=org.kde.panel" not in panel or "location=4" not in panel:
            continue
        if "plugin=org.kde.plasma.icontasks" in body.splitlines():
            put(name + "[Configuration][General]", "launchers", ",".join(
                "applications:" + app + ".desktop" for app in
                ["firefox-esr", "org.kde.dolphin", "com.mitchellh.ghostty", "org.kde.kwrite"]))
        if "plugin=org.kde.plasma.systemtray" in body.splitlines():
            # Plasma 6.8 stores the nested containment directly under the applet.
            put(name + "[General]", "scaleIconsToFit", "false")
    return groups[0] + "".join(k + v for k, v in sections.items())


def fastfetch(config):
    folder = config / "fastfetch"
    target = folder / "config.jsonc"
    if (folder / "config.json").exists() or not (folder / "estoile-fastfetch.txt").is_file():
        return
    logo = {"type": "file-raw", "source": str(folder / "estoile-fastfetch.txt")}
    if target.exists():
        # Only replace our previous logo-only file. Keep user JSONC untouched.
        if target.read_text().strip() != json.dumps({"logo": logo}, separators=(",", ":")):
            return
    defaults = json.loads(subprocess.check_output(["/usr/bin/fastfetch", "--gen-config", "-"]))
    if not defaults.get("modules"):
        raise ValueError("missing fastfetch modules")
    defaults["logo"] = logo
    with NamedTemporaryFile(mode="w", dir=folder, delete=False) as out:
        json.dump(defaults, out, indent=2)
    Path(out.name).replace(target)


if __name__ == "__main__":
    config = Path.home() / ".config"
    panel = config / "plasma-org.kde.plasma.desktop-appletsrc"
    marker = config / ".estoile-panel-v39"
    if panel.is_file() and not marker.exists():
        old = panel.read_text()
        new = migrate(old)
        if old != new:
            backup = panel.with_suffix(".before-estoile-v39")
            if not backup.exists():
                backup.write_text(old)
            with NamedTemporaryFile(mode="w", dir=config, delete=False) as out:
                out.write(new)
            Path(out.name).replace(panel)
    fastfetch(config)
    marker.touch(exist_ok=True)
