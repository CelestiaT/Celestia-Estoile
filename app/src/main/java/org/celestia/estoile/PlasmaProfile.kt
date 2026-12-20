package org.celestia.estoile

import android.content.Context
import java.io.File

/** Require the separately provisioned 6.8 desktop. */
internal object PlasmaProfile {
    const val DEFAULT_WIDTH = 2100
    val widths = listOf(1280, 1600, 1920, DEFAULT_WIDTH, 2240, 2560, 2800)
    fun width(context: Context): Int =
        context.getSharedPreferences("plasma", Context.MODE_PRIVATE).getInt("width", DEFAULT_WIDTH)
            .takeIf { it in widths } ?: DEFAULT_WIDTH

    @Suppress("DEPRECATION")
    fun height(context: Context, width: Int): Int {
        val size = android.graphics.Point()
        context.getSystemService(android.view.WindowManager::class.java).defaultDisplay.getRealSize(size)
        val long = maxOf(size.x, size.y)
        val short = minOf(size.x, size.y)
        return ((width * short + long) / (2 * long)) * 2
    }

    fun vulkan(context: Context): Boolean =
        context.getSharedPreferences("plasma", Context.MODE_PRIVATE).getBoolean("vulkan68", true)

    fun browserExperiment(context: Context): Boolean =
        context.getSharedPreferences("plasma", Context.MODE_PRIVATE).getBoolean("browserExperiment", false)

    val scales = listOf(100, 125, 150, 175, 200, 250)

    fun scalePercent(context: Context): Int {
        val prefs = context.getSharedPreferences("plasma", Context.MODE_PRIVATE)
        val legacy = if (prefs.getBoolean("large68", false)) 125 else 100
        return prefs.getInt("scalePercent", legacy).takeIf { it in scales } ?: legacy
    }

    fun previewScale(context: Context): Int = scalePercent(context) * 120 / 100

    // KWin multiplies the integer xdg_toplevel size by the preferred scale.
    // Match its QSize rounding before allocating the fixed-size DMA-BUF target.
    fun modePixels(pixels: Int, scale120: Int): Int {
        val logical = (pixels * 120 + scale120 / 2) / scale120
        return (logical * scale120 + 60) / 120
    }

    fun managed(root: File) = File(root, "var/lib/dpkg/info/estoile-runtime.list").isFile

    // Managed Sid desktops pass their generation ID. Never silently
    // fall back to a different generation when a trial is incomplete.
    fun root(context: Context, candidate: String? = null): File {
        val path = if (candidate == null) "m3/plasma68" else {
            require(candidate.matches(Regex("desktop[.][a-zA-Z0-9]{8}")))
            if (File(context.filesDir,"systems/$candidate/.ready").isFile)
                "systems/$candidate" else "m4/$candidate"
        }
        val root = File(context.filesDir.canonicalFile, path)
        check(root == root.canonicalFile)
        check(File(root, ".ready").isFile && File(root, "usr/bin/plasmashell").canExecute()) {
            "Plasma 系统尚未准备好 ($path)"
        }
        if (candidate != null) check(managed(root)) { "候选系统缺少运行时包" }
        return root
    }

    private fun ByteArray.sha256() = java.security.MessageDigest.getInstance("SHA-256")
        .digest(this).joinToString("") { "%02x".format(it) }

    // Debian arm64 Dolphin 4:26.08.3-1. A recycled row can retain the transient
    // pressed foreground without a selection background. Keep selection and
    // hover, but make KItemListWidget::setPressed(bool) always receive false.
    // Never modify dpkg's library or use the overlay with another build.
    fun dolphinOverlay(root: File): String? {
        val source = File(root, "usr/lib/aarch64-linux-gnu/libdolphinprivate.so.6")
        if (source.length() != 1977832L) return null
        return try {
            val bytes = source.readBytes()
            if (bytes.sha256() != "562f65b4bcf9789d5bf85c7bb89fbac5320e23ffde7a41ff07c7ffa2e50af2e2") return null
            val offset = 0xfe928
            // and w1, w1, #0xff -> mov w1, #0
            check(bytes.copyOfRange(offset, offset+4).contentEquals(byteArrayOf(0x21,0x1c,0,0x12)))
            byteArrayOf(1,0,0x80.toByte(),0x52).copyInto(bytes, offset)
            val dir = File(root, "run/estoile/dolphin").apply { mkdirs() }
            val tmp = File.createTempFile("lib", ".tmp", dir)
            try {
                tmp.writeBytes(bytes)
                check(tmp.renameTo(File(dir, source.name)))
            } finally {
                tmp.delete()
            }
            "/run/estoile/dolphin"
        } catch (e: Exception) {
            android.util.Log.w("Estoile", "Using stock Dolphin library", e)
            null
        }
    }

    fun home(root: File): File {
        val systems = root.parentFile!!
        return if (systems.name == "systems") File(systems.parentFile, "users/celestia")
            else File(root, "home/celestia")
    }

    fun prepare(context: Context, root: File) {
        GuestNameService.ensureStarted(root)
        val home = home(root)
        val packaged = managed(root)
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
        if (!packaged) asset("session.conf", File(root, "etc/estoile-session.conf"))
        asset("favorite.sh", File(root, "run/estoile/favorite.sh"))
        fun resource(id: Int, target: File) {
            if (target.exists()) return
            target.parentFile!!.mkdirs()
            val tmp = File.createTempFile("art", ".tmp", target.parentFile)
            try {
                context.resources.openRawResource(id).use { src -> tmp.outputStream().use { src.copyTo(it) } }
                check(tmp.renameTo(target))
            } finally { tmp.delete() }
        }
        resource(R.drawable.interstellar, File(home, ".local/share/wallpapers/Estoile.jpg"))
        resource(R.drawable.user_orbit, File(home, ".face.icon"))
        // Mask the launcher owned by older protected estoile-plasma packages.
        val sky = "applications/org.celestia.Sky.desktop"
        if (File(root, "usr/local/share/$sky").exists()) {
            val mask = File(home, ".local/share/$sky")
            mask.parentFile!!.mkdirs()
            if (!mask.exists()) mask.writeText("[Desktop Entry]\nType=Application\nName=Sky\nHidden=true\n")
        }
        val logo = File(home, ".config/fastfetch/estoile-fastfetch.txt")
        // Upgrade only the original monochrome artwork. Leave custom logos alone.
        val oldLogo = logo.isFile && logo.length() <= 4096 &&
            logo.readBytes().sha256() ==
                "4e388c8560189db35e3d3fc16e2f8429279e041180997f79061b7631dbd13d16"
        if (!logo.exists() || oldLogo) asset("estoile-fastfetch.txt", logo)
        // Debian's browser/defaults/syspref points at /etc/firefox-esr.
        // Supply a default only. Never touch individual profiles or lock a preference.
        val firefoxDefaults = File(root, "etc/firefox-esr/estoile-firefox.js")
        if (packaged && firefoxDefaults.parentFile!!.isDirectory && !firefoxDefaults.exists()) {
            runCatching { asset(firefoxDefaults.name, firefoxDefaults) }
                .onFailure { android.util.Log.w("Estoile", "Using stock Firefox frame", it) }
        }
        // Separate menu entry. Keep URL handlers and the pinned Wayland launcher intact.
        val browser = File(home, ".local/share/applications/estoile-firefox-x11.desktop")
        if (packaged && !browser.exists() && File(root, "usr/lib/firefox-esr/firefox-esr").canExecute()) {
            runCatching { asset(browser.name, browser) }
                .onFailure { android.util.Log.w("Estoile", "Skipping alternate Firefox launcher", it) }
        }
        // KService and D-Bus must select the same Linux 5.4-compatible build.
        if (File(root, "usr/local/bin/ghostty").canExecute()) {
            val folder = File(home, ".config/ghostty")
            val theme = File(folder, "themes/Arcoiris-pp")
            val settings = File(folder, "config.ghostty")
            if (!theme.exists()) asset("ghostty/Arcoiris-pp", theme)
            // Ghostty 1.4 template and both shipped 0.23.3 files (trailing newline).
            if (!File(folder, "config").exists() && (!settings.exists() ||
                    (settings.isFile && settings.length() <= 4096 && settings.readBytes().sha256() in setOf(
                        "8d606872fc0e58fd77cf3f67db4c35c27044f19e43b762ef05f36a78fa011cf1",
                        "236915ef49fe93f6c3521b02878ccc3a20bdce88ede4f27ef332ca0cfd9a51ed",
                        "17b44829dc182a5d590be0459f78d94b26d6bcbff4c508101cc3f33758af4081")))) {
                asset("ghostty/config.ghostty", settings)
            }
            val launcher = "applications/com.mitchellh.ghostty.desktop"
            if (!packaged) File(root, "usr/local/share/$launcher").writeText(
                File(root, "usr/share/$launcher").readText()
                    .replace("Exec=ghostty", "Exec=/usr/local/bin/ghostty")
                    .replace("DBusActivatable=true", "DBusActivatable=false"))
            val service = File(services, "com.mitchellh.ghostty.service")
            if (service.isFile) service.writeText(service.readText()
                .replace("Exec=ghostty", "Exec=/usr/local/bin/ghostty"))
        }
        if (packaged && !File(home, ".zshrc").exists()) {
            File(root, "usr/local/share/estoile/zshrc").copyTo(File(home, ".zshrc"))
        }
        val config = File(home, ".config").apply { mkdirs() }
        fun initial(name: String, text: String) {
            val file = File(config, name)
            if (!file.exists()) file.writeText(text)
        }
        initial("kdeglobals", "[KDE]\nLookAndFeelPackage=org.kde.breeze.desktop\n[Icons]\nTheme=breeze\n")
        // KDE falls back to Konsole when neither preference has been set.
        val globals = File(config, "kdeglobals")
        if (packaged && File(root, "usr/local/bin/ghostty").canExecute() &&
            !File(config, ".estoile-terminal-v39").exists()) {
            val old = globals.readText()
            if (!Regex("(?m)^Terminal(Application|Service)=").containsMatchIn(old)) {
                val prefs = "TerminalApplication=/usr/local/bin/ghostty\nTerminalService=com.mitchellh.ghostty.desktop\n"
                val section = "[General]\n"
                val next = if (section in old) old.replaceFirst(section, section + prefs)
                    else old.trimEnd() + "\n\n" + section + prefs
                val temp = File.createTempFile("kdeglobals", ".tmp", config)
                temp.writeText(next)
                check(temp.renameTo(globals))
            }
            File(config, ".estoile-terminal-v39").createNewFile()
        }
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
        if (File(root, "usr/bin/krita").canExecute() && !File(root, "usr/local/bin/krita").canExecute()) {
            initial("kritadisplayrc", "[General]\nOpenGLRenderer=none\n")
            initial("kritarc", "useOpenGL=false\n")
        }
        initial("kcminputrc", "[Mouse]\ncursorTheme=breeze_cursors\n")
        // A per-user copy keeps the distro's layout and dpkg checksums intact.
        if (!File(config, "plasma-org.kde.plasma.desktop-appletsrc").exists()) {
            val theme = "plasma/look-and-feel/org.kde.breeze.desktop"
            val local = File(home, ".local/share/$theme")
            File(root, "usr/share/$theme").copyRecursively(local, overwrite = true)
            val layout = File(local, "contents/layouts/org.kde.plasma.desktop-layout.js")
            asset("layout.js", layout)
        }
    }
}
