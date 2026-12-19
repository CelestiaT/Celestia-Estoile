package org.celestia.estoile

import android.content.Context
import java.io.File

/** Provision only the isolated, dpkg-configured desktop tree. */
internal object PlasmaProfile {
    const val DEFAULT_WIDTH = 1920
    val widths = listOf(1280, 1600, DEFAULT_WIDTH, 2240, 2560)
    fun width(context: Context): Int =
        context.getSharedPreferences("plasma", Context.MODE_PRIVATE).getInt("width", DEFAULT_WIDTH)
            .takeIf { it in widths } ?: DEFAULT_WIDTH

    fun vulkan(context: Context): Boolean =
        context.getSharedPreferences("plasma", Context.MODE_PRIVATE).getBoolean("vulkan68", true)

    fun previewScale(context: Context): Int =
        if (context.getSharedPreferences("plasma", Context.MODE_PRIVATE).getBoolean("large68", false)) 150 else 120

    fun root(context: Context, preview: Boolean = false): File {
        val root = File(context.filesDir, if (preview) "m3/plasma68" else "m3/plasma-v1").canonicalFile
        check(root.parentFile == File(context.filesDir, "m3").canonicalFile)
        check(File(root, "usr/bin/plasmashell").canExecute()) {
            "请先运行 tools/install-plasma.sh 安装 Plasma 桌面"
        }
        return root
    }

    fun prepare(context: Context, root: File) {
        GuestNameService.ensureStarted(root)
        val home = File(root, "home/celestia")
        fun asset(source: String, dest: File) {
            dest.parentFile!!.mkdirs()
            val temp = File(dest.parentFile, ".${dest.name}.new")
            context.assets.open("plasma/$source").use { input ->
                temp.outputStream().use { input.copyTo(it) }
            }
            check(temp.renameTo(dest))
        }
        // Keep activation for desktop services. Startup and the activity manager
        // belong to this session, with no systemd user manager or splash process.
        val services = File(root, "run/estoile/services").apply { mkdirs() }
        val excluded = setOf("org.kde.KSplash.service", "org.freedesktop.systemd1.service",
            "org.kde.ActivityManager.service", "org.kde.kded6.service")
        val sources = File(root, "usr/share/dbus-1/services").listFiles().orEmpty()
            .filter { it.isFile && it.extension == "service" && it.name !in excluded }
        services.listFiles()?.filter { it.name.endsWith(".service") && it.name !in sources.map(File::getName) }
            ?.forEach { it.delete() }
        for (service in sources) service.copyTo(File(services, service.name), overwrite = true)
        asset("session.conf", File(root, "etc/estoile-session.conf"))
        asset("favorite.sh", File(root, "usr/local/share/estoile/favorite.sh"))
        asset("Sky.qml", File(root, "usr/local/share/estoile/Sky.qml"))
        asset("DesktopSky.qml", File(root, "usr/local/share/estoile/DesktopSky.qml"))
        asset("sky.desktop", File(root, "usr/local/share/applications/org.celestia.Sky.desktop"))
        // KService and D-Bus must select the same Linux 5.4-compatible build.
        if (File(root, "usr/local/bin/ghostty").canExecute()) {
            val launcher = "applications/com.mitchellh.ghostty.desktop"
            File(root, "usr/local/share/$launcher").writeText(
                File(root, "usr/share/$launcher").readText()
                    .replace("Exec=ghostty", "Exec=/usr/local/bin/ghostty")
                    .replace("DBusActivatable=true", "DBusActivatable=false"))
            val service = File(services, "com.mitchellh.ghostty.service")
            if (service.isFile) service.writeText(service.readText()
                .replace("Exec=ghostty", "Exec=/usr/local/bin/ghostty"))
        }
        val config = File(home, ".config").apply { mkdirs() }
        fun initial(name: String, text: String) {
            val file = File(config, name)
            if (!file.exists()) file.writeText(text)
        }
        initial("kdeglobals", "[KDE]\nLookAndFeelPackage=org.kde.breeze.desktop\n[Icons]\nTheme=breeze\n")
        initial("kscreenlockerrc", "[Daemon]\nAutolock=false\nLockOnResume=false\n")
        if (File(root, "usr/bin/kwrite").isFile) {
            val types = listOf("text/plain", "text/markdown", "text/x-python", "text/x-csrc",
                "text/x-chdr", "text/x-c++src", "text/x-c++hdr", "text/x-java", "text/x-kotlin",
                "text/x-rust", "text/x-go", "text/css", "text/javascript", "application/javascript",
                "application/json", "application/xml", "application/x-shellscript", "application/yaml",
                "application/toml", "text/x-cmake", "text/x-makefile", "text/x-qml")
            initial("mimeapps.list", "[Default Applications]\n" +
                types.joinToString("") { "$it=org.kde.kwrite.desktop;\n" } +
                "inode/directory=org.kde.dolphin.desktop;\n" +
                "x-scheme-handler/https=firefox-esr.desktop;\nx-scheme-handler/http=firefox-esr.desktop;\n" +
                "text/html=firefox-esr.desktop;\n" +
                if (File(root, "usr/bin/gwenview").canExecute()) {
                    listOf("png", "jpeg", "webp", "gif", "bmp", "tiff", "svg+xml").joinToString("") {
                        "image/$it=org.kde.gwenview.desktop;\n"
                    } + "application/x-krita=org.kde.krita.desktop;\n"
                } else "")
        }
        // Krita 5.3.5 aborts when probing an unavailable Qt 5 GL context.
        // This setting is local to the paint canvas, leaving KWin on Zink.
        if (File(root, "usr/bin/krita").canExecute()) {
            initial("kritadisplayrc", "[General]\nOpenGLRenderer=none\n")
            initial("kritarc", "useOpenGL=false\n")
        }
        initial("kcminputrc", "[Mouse]\ncursorTheme=breeze_cursors\n")
        // A per-user copy keeps the distro's layout and dpkg checksums intact.
        if (!File(config, "plasma-org.kde.plasma.desktop-appletsrc").exists()) {
            val theme = "plasma/look-and-feel/org.kde.breeze.desktop"
            val local = File(home, ".local/share/$theme")
            File(root, "usr/share/$theme").copyRecursively(local, overwrite = true)
            asset("layout.js", File(local, "contents/layouts/org.kde.plasma.desktop-layout.js"))
        }
    }
}
