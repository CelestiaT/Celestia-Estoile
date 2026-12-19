package org.celestia.estoile

import android.content.Context
import android.system.Os
import java.io.DataOutputStream
import java.io.File
import java.security.SecureRandom

/** Per-desktop Xauthority and the two displays used by KWin's lazy Xwayland. */
internal class X11Session(context: Context, private val root: File) : AutoCloseable {
    private val run = File(root, "run/estoile")
    private val random = SecureRandom()
    private val display: Int
    private val auth = File(run, "Xauthority")
    private val helper = File(run, "x11-launch")
    private val sockets = File(root, "tmp/.X11-unix")

    init {
        check(sockets.isDirectory || sockets.mkdirs())
        display = generateSequence { 1000 + random.nextInt(8000) }.take(64).first { n ->
            (n..n + 1).none { java.nio.file.Files.exists(File(sockets, "X$it").toPath(),
                java.nio.file.LinkOption.NOFOLLOW_LINKS) }
        }
        File(run, "x11-$display.ready").delete()
        for (name in listOf("x11-launch", "Xwayland")) {
            val stage = File.createTempFile("x11", ".tmp", run)
            try {
                context.assets.open(name).use { src -> stage.outputStream().use { src.copyTo(it) } }
                check(stage.setExecutable(true, true) && stage.renameTo(File(run, name)))
            } finally { stage.delete() }
        }
        val stage = File.createTempFile("auth", ".tmp", run)
        try {
            Os.chmod(stage.path, 384)
            val cookie = ByteArray(16).also(random::nextBytes)
            DataOutputStream(stage.outputStream()).use { out ->
                for (number in display..display + 1) {
                    out.writeShort(65535) // FamilyWild, scoped to the display number
                    out.writeShort(0)
                    out.writeUTF(number.toString())
                    out.writeUTF("MIT-MAGIC-COOKIE-1")
                    out.writeShort(cookie.size)
                    out.write(cookie)
                }
            }
            check(stage.renameTo(auth))
        } finally { stage.delete() }
    }

    fun configure(builder: ProcessBuilder, name: String) {
        val env = builder.environment()
        if (name != "kwin_wayland" && name != "dbus-daemon" && !File(run, "x11-$display.ready").isFile) return
        env["DISPLAY"] = ":$display"
        env["XAUTHORITY"] = "/run/estoile/Xauthority"
        if (name != "kwin_wayland") return
        env["ESTOILE_XINIT"] = ":${display + 1}"
        env["ESTOILE_HOOK"] = requireNotNull(env.remove("LD_PRELOAD"))
        env["PATH"] = "/run/estoile:" + env.getValue("PATH")
        val cmd = builder.command()
        val lib = File(root, "usr/lib/aarch64-linux-gnu")
        // The bootstrap runs with the patched guest loader, before path translation.
        cmd.addAll(0, cmd.take(3) + listOf("--library-path", lib.path, helper.path))
    }

    override fun close() {
        auth.delete()
        if (!File(run, "x11-$display.ready").delete()) return
        for (number in display..display + 1) File(sockets, "X$number").delete()
    }
}
