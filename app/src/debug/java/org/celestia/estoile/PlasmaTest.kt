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
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = Bundle()
        val dir = File(targetContext.cacheDir, "plasma").apply { mkdirs() }
        try {
            val bitmap = Bitmap.createBitmap(1280, 800, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
            KWinSession(targetContext, false, true).use { session ->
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
                        WaylandBridge.input(0, x, y, 0, SystemClock.uptimeMillis().toInt())
                        pump(80)
                        WaylandBridge.input(2, x, y, 0, SystemClock.uptimeMillis().toInt())
                        pump(2200)
                    }
                    pump(12500)
                    check(frames > 0)
                    val names = session.sessionNames()
                    for (service in listOf("org.kde.KWin", "org.kde.plasmashell", "org.kde.ActivityManager", "org.kde.kded6")) {
                        check("\"$service\"" in names) { "Missing $service" }
                    }
                    capture("desktop")
                    tap(40, 765)
                    capture("menu")
                    tap(120, 325)
                    capture("apps")
                    tap(338, 404)
                    pump(2000)
                    capture("sky")
                    tap(213, 655)
                    capture("day")
                    tap(1187, 55)
                    capture("returned")
                    val log = File(dir, "plasmashell.log").readText()
                    check("Estoile ready wayland" in log && "Estoile scene day" in log) { "Sky interaction failed" }
                    result.putInt("frames", frames)
                }
            }
            finish(Activity.RESULT_OK, result)
        } catch (error: Throwable) {
            result.putString("failure", error.stackTraceToString().take(1200))
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
