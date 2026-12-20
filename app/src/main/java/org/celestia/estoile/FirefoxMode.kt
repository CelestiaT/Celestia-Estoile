package org.celestia.estoile

import java.io.File

/** Stage a session-local desktop entry. Never export Zink to Plasma or other apps. */
internal object FirefoxMode {
    const val DATA = "/run/estoile/firefox"
    private const val EXEC = "Exec=/usr/lib/firefox-esr/firefox-esr "
    private const val ENV = "Exec=/usr/bin/env MESA_LOADER_DRIVER_OVERRIDE=zink GALLIUM_DRIVER=zink LIBGL_KOPPER_DRI2=true "
    private const val SETTINGS = "// Celestia-Estoile Firefox experiment\npref(\"widget.wayland.vsync.enabled\", false);\n"

    fun prepare(root: File, enabled: Boolean): Boolean {
        val pref = File(root, "etc/firefox-esr/estoile-vsync.js")
        val source = File(root, "usr/share/applications/firefox-esr.desktop")
        val entry = File(root, "$DATA/applications/firefox-esr.desktop")
        if (pref.exists() && (pref.length() != SETTINGS.length.toLong() || pref.readText() != SETTINGS)) {
            return false // Preserve local changes.
        }
        if (!enabled || !source.isFile || !pref.parentFile!!.isDirectory) {
            if (pref.exists()) check(pref.delete())
            return false
        }
        val original = source.readText()
        check(original.lineSequence().any { it.startsWith(EXEC) })
        entry.parentFile!!.mkdirs()
        entry.writeText(original.replace("\n$EXEC", "\n$ENV" + EXEC.removePrefix("Exec=")))
        if (!pref.exists()) {
            val tmp = File.createTempFile("vsync", ".tmp", pref.parentFile)
            try {
                tmp.writeText(SETTINGS)
                check(tmp.renameTo(pref))
            } finally { tmp.delete() }
        }
        return true
    }
}
