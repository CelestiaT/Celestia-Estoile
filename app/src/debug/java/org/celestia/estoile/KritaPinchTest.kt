package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import java.io.File

/** Exercise the Activity -> compositor -> KWin -> Krita path on a disposable image. */
class KritaPinchTest : Instrumentation() {
    private var six = false
    private var large = false
    private var slot: String? = null
    override fun onCreate(arguments: Bundle?) {
        slot = arguments?.getString("slot")
        val mode = arguments?.getString("mode")
        six = mode == "six"
        large = six || mode == "large"
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val ctx = targetContext
        val result = Bundle()
        val root = PlasmaProfile.root(ctx, slot ?: DesktopSlots.daily(ctx))
        val bundled = File(root, "usr/local/bin/krita").canExecute()
        if (bundled) six = true
        val file = File.createTempFile("pinch-", ".png", File(root, "tmp"))
        val activity = startActivitySync(Intent(ctx, WaylandActivity::class.java)
            .apply { slot?.let { putExtra(DesktopSlots.EXTRA, it) } }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("kwin", true).putExtra("plasma", true)) as WaylandActivity
        fun bounds(): android.graphics.Rect {
            val raw = uiAutomation.takeScreenshot()
            val shot = raw.copy(Bitmap.Config.ARGB_8888, false)
            raw.recycle()
            val box = android.graphics.Rect()
            for (y in 0 until shot.height step 4) {
                var start = -1
                for (x in 0 until shot.width step 4) {
                    val c = shot.getPixel(x,y)
                    if (Color.red(c) < 70 && Color.green(c) > 210 && Color.blue(c) in 90..175) {
                        if (start < 0) start = x
                        if (x - start > 120) box.union(start,y,x+4,y+4)
                    } else start = -1
                }
            }
            shot.recycle()
            return box
        }
        val status = try {
            val image = Bitmap.createBitmap(if (large) 3508 else 640, if (large) 2480 else 640, Bitmap.Config.ARGB_8888)
            image.eraseColor(Color.rgb(20,245,133))
            file.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            image.recycle()
            SystemClock.sleep(13000)
            activity.onDesktop {
                if (six) it.launch("gio", "launch",
                    if (bundled) "/usr/local/share/applications/org.kde.krita.desktop"
                    else "/home/celestia/.local/share/applications/org.celestia.Krita6.desktop",
                    "/tmp/${file.name}", report = "pinch6")
                else it.launch("krita", "/tmp/${file.name}", report = "pinch")
            }
            val deadline = SystemClock.uptimeMillis() + if (six) 120000 else 60000
            while (bounds().width() < 260) {
                check(SystemClock.uptimeMillis() < deadline) { "Krita canvas missing" }
                SystemClock.sleep(1200)
            }
            SystemClock.sleep(2000)
            val before = bounds()
            val cx = before.exactCenterX()
            val cy = before.exactCenterY()
            fun pinch(from: Float, to: Float) {
                var angle = 0f
                val start = SystemClock.uptimeMillis()
                fun send(action: Int, radius: Float, vararg ids: Int) {
                    val props = Array(ids.size) { i -> MotionEvent.PointerProperties().apply {
                        id = ids[i]; toolType = MotionEvent.TOOL_TYPE_FINGER
                    } }
                    val points = Array(ids.size) { i -> MotionEvent.PointerCoords().apply {
                        val offset = if (ids[i] == 7) -radius else radius
                        x = cx + offset * kotlin.math.cos(angle)
                        y = cy + offset * kotlin.math.sin(angle)
                        pressure = 1f
                        size = .08f
                    } }
                    val event = MotionEvent.obtain(start,SystemClock.uptimeMillis(),action,ids.size,
                        props,points,0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
                    runOnMainSync { activity.dispatchTouchEvent(event) }
                    event.recycle()
                    SystemClock.sleep(20)
                }
                send(MotionEvent.ACTION_DOWN, from, 7)
                send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),from,7,3)
                for (step in 1..24) {
                    // Add rotation during the gesture but finish level for bounds comparison.
                    if (large) angle = .35f * kotlin.math.sin(Math.PI * step / 24).toFloat()
                    send(MotionEvent.ACTION_MOVE, from + (to - from) * step / 24, 7, 3)
                }
                send(MotionEvent.ACTION_POINTER_UP,to,7,3)
                send(MotionEvent.ACTION_UP,to,3)
                SystemClock.sleep(if (large) 300 else 1100)
            }
            if (six) {
                val info = File(root, "home/celestia/.local/share/estoile-krita6/krita-sysinfo.log")
                    .readText().substringAfterLast("OpenGL Info")
                check(info.contains("Use OpenGL: true") && info.contains("Turnip Adreno (TM) 660")) {
                    "Krita 6 did not report the Adreno 660 OpenGL canvas"
                }
            }
            val radius = before.width() * .28f
            pinch(radius, radius * .5f)
            val smaller = bounds()
            pinch(radius * .5f, radius)
            val larger = bounds()
            result.putString("canvas", "$before -> $smaller -> $larger")
            check(smaller.width() in 128..(before.width() * 8 / 10) &&
                larger.width() > smaller.width() * 1.3) { "Pinch did not resize canvas" }
            Activity.RESULT_OK
        } catch (e: Exception) {
            result.putString("failure", e.toString())
            Activity.RESULT_CANCELED
        } finally {
            runOnMainSync { activity.finish() }
            val end = SystemClock.uptimeMillis() + 15000
            while (File(root, "run/estoile/wayland-1").exists() && SystemClock.uptimeMillis() < end)
                SystemClock.sleep(200)
            file.delete()
        }
        finish(status,result)
    }
}
