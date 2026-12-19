package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import android.os.Bundle
import android.os.SystemClock
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.sin

/** Run with the tablet unlocked. Samples are taken after submission to the actual Surface. */
class FrameTest : Instrumentation() {
    private var bitmap = false
    private var panels = false
    private var launcher = false
    private var stress = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        bitmap = arguments?.getString("path") == "bitmap"
        panels = arguments?.getString("panels") == "yes"
        launcher = arguments?.getString("launcher") == "yes"
        stress = arguments?.getString("stress") == "yes"
        start()
    }

    override fun onStart() {
        val result = Bundle()
        val daily = DesktopSlots.daily(targetContext)
        val activity = if (launcher) {
            requireNotNull(daily)
            val main = startActivitySync(Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            SystemClock.sleep(1300)
            val monitor = addMonitor(WaylandActivity::class.java.name, null, false)
            runOnMainSync {
                val button = main.window.decorView.findViewWithTag<View>("dailyDesktop")
                check(button.isShown && button.performClick())
            }
            waitForMonitorWithTimeout(monitor, 8000) as WaylandActivity
        } else startActivitySync(Intent(targetContext, WaylandActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("kwin", true).putExtra("plasma", true)
            .putExtra("bitmapTest", bitmap)) as WaylandActivity
        val samples = ConcurrentLinkedQueue<LongArray>()
        val w = PlasmaProfile.width(targetContext)
        val h = PlasmaProfile.height(targetContext, w)
        val path = (if (bitmap) "bitmap" else "texture") + (if (stress) "-full" else "")
        val dir = File(targetContext.cacheDir, "plasma68")
        val view = activity.desktopView
        fun capture(tag: String) {
            val snap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            val done = CountDownLatch(1)
            var status = -1
            runOnMainSync {
                PixelCopy.request(view, snap, { status = it; done.countDown() }, Handler(Looper.getMainLooper()))
            }
            check(done.await(3, TimeUnit.SECONDS) && status == PixelCopy.SUCCESS) { "PixelCopy $status" }
            File(dir, "$path-$tag.png").outputStream().use { snap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            snap.recycle()
        }
        var scene: File? = null
        val code = try {
            SystemClock.sleep(12000)
            if (daily != null) {
                val state = DesktopSlots.read(targetContext)
                check(state.active == daily && state.booting.isEmpty())
                check(File(PlasmaProfile.root(targetContext, daily), "run/estoile/wayland-1").exists())
                result.putString("daily", daily)
            }
            if (panels) {
                fun key(code: Int) {
                    activity.send(7, 0, 0, code)
                    SystemClock.sleep(70)
                    activity.send(8, 0, 0, code)
                    SystemClock.sleep(1000)
                }
                repeat(2) { i ->
                    key(125)
                    capture("menu$i")
                    key(1)
                    activity.onDesktop { it.launch("gdbus", "call", "--session", "--dest", "org.kde.LogoutPrompt",
                        "--object-path", "/LogoutPrompt", "--method", "org.kde.LogoutPrompt.promptLogout", report = "prompt") }
                    try {
                        SystemClock.sleep(2000)
                        capture("logout$i")
                    } finally {
                        key(1)
                    }
                }
            }
            if (stress) {
                val temp = File.createTempFile("paint", ".qml", File(PlasmaProfile.root(targetContext, daily), "tmp"))
                scene = temp
                temp.writeText("""
                    import QtQuick
                    Window {
                        visible: true
                        visibility: Window.FullScreen
                        Rectangle {
                            anchors.fill: parent
                            SequentialAnimation on color {
                                loops: Animation.Infinite
                                ColorAnimation { from: "#345878"; to: "#90bcac"; duration: 1600 }
                                ColorAnimation { from: "#90bcac"; to: "#345878"; duration: 1600 }
                            }
                        }
                    }
                """.trimIndent())
                activity.onDesktop { it.launch("qml6", "/tmp/${temp.name}") }
                SystemClock.sleep(3000)
            } else {
                activity.send(4, w/10, h/10)
                SystemClock.sleep(500)
                capture("before")
            }
            activity.onFrame = { t, copy, draw, size -> samples.add(longArrayOf(t, copy, draw, size.toLong())) }
            val start = System.nanoTime()
            while (true) {
                val ms = (System.nanoTime() - start) / 1000000
                if (ms >= 6000) break
                activity.send(4, (w * (.5 + .32 * sin(ms * .005))).toInt(),
                    (h * (.5 + .25 * sin(ms * .008))).toInt())
                SystemClock.sleep(8)
            }
            activity.onFrame = null
            val rows = samples.toList()
            check(rows.size >= 20) { "Only ${rows.size} frames" }
            if (!stress) {
                activity.send(4, w/10, h/10)
                SystemClock.sleep(500)
                capture("after")
                runOnMainSync { view.visibility = View.INVISIBLE }
                SystemClock.sleep(600)
                runOnMainSync { view.visibility = View.VISIBLE }
                SystemClock.sleep(900)
                capture("restored")
            }
            File(targetContext.cacheDir,"plasma68/$path.csv").writeText(rows.joinToString("\n") { it.joinToString(",") })
            val gaps = rows.zipWithNext { a,b -> b[0] - a[0] }
            val meanPixels = rows.map { it[3] }.average().toInt()
            if (stress) check(meanPixels > w*h/2) { "Expected large repaints" }
            else if (!bitmap) check(meanPixels < w*h/4) { "Expected incremental uploads" }
            fun stats(name: String, values: List<Long>) {
                val sorted = values.sorted()
                result.putString(name, listOf(50,95,99).joinToString("/") { (sorted[it*sorted.size/100]/1000).toString() })
            }
            result.putInt("frames", rows.size)
            result.putInt("over33ms", gaps.count { it > 33333333 })
            result.putInt("meanPixels", meanPixels)
            stats("gapUs", gaps)
            stats("transferUs", rows.map { it[1] })
            stats("postUs", rows.map { it[2] })
            Activity.RESULT_OK
        } catch (e: Throwable) {
            result.putString("failure",e.toString())
            Activity.RESULT_CANCELED
        } finally {
            scene?.delete()
            activity.onFrame = null
            runOnMainSync { activity.finish() }
        }
        finish(code, result)
    }
}
