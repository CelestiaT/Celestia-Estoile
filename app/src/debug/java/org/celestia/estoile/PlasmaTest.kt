package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import java.io.File

/** Exercise the real Wayland bridge without depending on an Android display.
 * Only the app's own KWin framebuffer is captured. */
class PlasmaTest : Instrumentation() {
    private var apps = false
    private var scaleTest = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        apps = arguments?.getString("apps") == "yes"
        scaleTest = arguments?.getString("scale") == "yes"
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            WaylandBridge.exclusive { exercise(result) }
            finish(Activity.RESULT_OK, result)
        } catch (error: Throwable) {
            result.putString("failure", error.stackTraceToString().take(1200))
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    private fun exercise(result: Bundle) {
        val dir = File(targetContext.cacheDir, "plasma").apply { mkdirs() }
        val w = PlasmaProfile.DEFAULT_WIDTH
        val h = w * 5 / 8
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
        KWinSession(targetContext, false, true, w).use { session ->
            session.run { kwin, _ ->
                var frames = 0
                fun pump(ms: Long) {
                    val end = SystemClock.uptimeMillis() + ms
                    while (SystemClock.uptimeMillis() < end) {
                        check(kwin.isAlive)
                        session.tick()
                        val frame = WaylandBridge.step(bitmap, SystemClock.uptimeMillis().toInt(), 12)
                        check(frame >= 0)
                        if (frame == 1 && frames++ == 0) session.requestSupportInfo()
                    }
                }
                fun capture(name: String) {
                    File(dir, "$name.png").outputStream().use {
                        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                fun tap(x: Int, y: Int) {
                    session.input(0, x, y, 0, SystemClock.uptimeMillis().toInt())
                    pump(80)
                    session.input(2, x, y, 0, SystemClock.uptimeMillis().toInt())
                    pump(2200)
                }
                pump(12500)
                check(frames > 0)
                val names = session.sessionNames()
                for (service in listOf("org.kde.KWin", "org.kde.plasmashell", "org.kde.ActivityManager", "org.kde.kded6")) {
                    check("\"$service\"" in names) { "Missing $service" }
                }
                if (scaleTest) {
                    fun apply(value: Float) {
                        val change = session.launch("kscreen-doctor", "output.WL-0.scale.$value")
                        pump(3000)
                        check(!change.isAlive && change.exitValue() == 0)
                        check(kotlin.math.abs(session.scale - value) < 0.001f) {
                            "Expected $value, read ${session.scale}"
                        }
                    }
                    val original = session.scale
                    try {
                        apply(if (original == 1.25f) 1.1f else 1.25f)
                        capture("scaled")
                        // Cross a clean wallpaper with the software cursor, then park it
                        // outside the comparison area. Old positions must be repainted.
                        for (i in 0..30) {
                            session.input(4, 450 + i * 32, 370 + i * 10, 0, SystemClock.uptimeMillis().toInt())
                            pump(60)
                        }
                        session.input(4, 1700, 940, 0, SystemClock.uptimeMillis().toInt())
                        pump(600)
                        capture("cursor")

                        tap(40, h - 35)
                        capture("scaled-menu")
                        tap(40, h - 35)
                        val settings = session.launch("systemsettings")
                        pump(3800)
                        check(settings.isAlive)
                        capture("list-top")
                        fun touch(kind: Int, y: Int) {
                            session.input(kind, 610, y, 0, SystemClock.uptimeMillis().toInt())
                            pump(35)
                        }
                        touch(0, 790)
                        for (i in 1..25) touch(1, 790 - i * 14)
                        touch(2, 440)
                        pump(1700)
                        capture("list-end")
                        settings.destroy()
                        pump(900)
                    } finally {
                        apply(original)
                    }
                    result.putFloat("restored", session.scale)
                }
                val scale = session.scale
                fun px(logical: Int) = (logical * scale).toInt()
                capture("desktop")
                tap(40, h - 35)
                capture("menu")
                tap(px(120), h - px(475))
                capture("apps")
                tap(40, h - 35)
                tap(px(106), h - 35)
                pump(2000)
                capture("sky")
                tap(px(213), px(655))
                capture("day")
                tap(w - px(93), px(55))
                capture("returned")
                val log = File(dir, "plasmashell.log").readText()
                check("Estoile ready wayland" in log && "Estoile scene day" in log) { "Sky interaction failed" }
                if (apps) {
                    val sample = File.createTempFile("estoile-check-", ".py",
                        File(PlasmaProfile.root(targetContext), "tmp"))
                    sample.writeText("print('星光')\n")
                    try {
                        session.launch("kioclient", "exec", "/tmp/${sample.name}")
                        pump(4500)
                        capture("editor")
                        for (name in listOf("dolphin", "systemsettings", "firefox-esr")) {
                            if (name == "firefox-esr") {
                                session.launch(name, "--no-remote", "--private-window", "https://example.org/")
                            } else session.launch(name)
                            pump(if (name == "firefox-esr") 14500 else 4500)
                            capture(name)
                        }
                        fun type(vararg keys: Int) {
                            for (code in keys) for (kind in 7..8) {
                                session.input(kind, 0, 0, code, SystemClock.uptimeMillis().toInt())
                                pump(70)
                            }
                        }
                        tap(40, h - 35)
                        type(34, 35, 24, 31, 20, 20, 21) // ghostty
                        pump(1200)
                        type(28)
                        pump(4500)
                        type(25, 17, 32, 28) // pwd, Enter
                        pump(1000)
                        capture("ghostty")
                        val running = session.sessionNames()
                        check("com.mitchellh.ghostty" in running) { "Ghostty did not stay open" }
                        result.putString("services", running.lineSequence()
                            .filter { "kwrite" in it || "dolphin" in it || "systemsettings" in it }
                            .joinToString())
                    } finally {
                        sample.delete()
                    }
                }
                result.putInt("frames", frames)
            }
        }
    }
}
