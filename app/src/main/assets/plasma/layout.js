// Executed once by plasmashell when there are no existing containments.
var spaces = desktopsForActivity(currentActivity());
for (var i = 0; i < spaces.length; ++i) {
    spaces[i].wallpaperPlugin = "org.kde.image";
    spaces[i].currentConfigGroup = ["Wallpaper", "org.kde.image", "General"];
    spaces[i].writeConfig("Image", "file:///usr/share/wallpapers/Next/contents/images/1280x800.png");
}
var panel = new Panel;
panel.location = "bottom";
panel.height = 60;
var menu = panel.addWidget("org.kde.plasma.kickoff");
menu.currentConfigGroup = ["General"];
menu.writeConfig("favorites", ["applications:org.celestia.Sky.desktop"]);
var tasks = panel.addWidget("org.kde.plasma.icontasks");
tasks.currentConfigGroup = ["General"];
tasks.writeConfig("launchers", ["applications:org.celestia.Sky.desktop"]);
panel.addWidget("org.kde.plasma.digitalclock");
panel.addWidget("org.kde.plasma.showdesktop");
