// Executed once by plasmashell when there are no existing containments.
var spaces = desktopsForActivity(currentActivity());
for (var i = 0; i < spaces.length; ++i) {
    spaces[i].wallpaperPlugin = "org.kde.image";
    spaces[i].currentConfigGroup = ["Wallpaper", "org.kde.image", "General"];
    spaces[i].writeConfig("Image", "file:///home/celestia/.local/share/wallpapers/Estoile.jpg");
}
var panel = new Panel;
panel.location = "bottom";
panel.height = 50;
panel.floating = false;
panel.floatingApplets = false;
var menu = panel.addWidget("org.kde.plasma.kickoff");
menu.currentConfigGroup = ["General"];
menu.writeConfig("favorites", ["applications:org.kde.dolphin.desktop"]);
var tasks = panel.addWidget("org.kde.plasma.icontasks");
tasks.currentConfigGroup = ["General"];
tasks.writeConfig("launchers", ["applications:firefox-esr.desktop", "applications:org.kde.dolphin.desktop",
    "applications:com.mitchellh.ghostty.desktop", "applications:org.kde.kwrite.desktop"]);
var tray = panel.addWidget("org.kde.plasma.systemtray");
tray.currentConfigGroup = ["General"];
tray.writeConfig("scaleIconsToFit", false);
panel.addWidget("org.kde.plasma.digitalclock");
panel.addWidget("org.kde.plasma.showdesktop");
