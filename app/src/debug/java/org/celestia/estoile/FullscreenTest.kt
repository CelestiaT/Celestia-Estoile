package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Point
import android.os.Bundle
import android.os.SystemClock
import android.view.*
import java.io.File

class FullscreenTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    @Suppress("DEPRECATION")
    override fun onStart() {
        val ctx = targetContext
        val main = startActivitySync(Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        val result = Bundle()
        var desktop: WaylandActivity? = null
        val code = try {
            SystemClock.sleep(1400)
            val monitor = addMonitor(WaylandActivity::class.java.name, null, false)
            runOnMainSync { check(main.window.decorView.findViewWithTag<View>("dailyDesktop").performClick()) }
            val activity = waitForMonitorWithTimeout(monitor, 8000) as WaylandActivity
            desktop = activity
            SystemClock.sleep(15500)
            val decor = activity.window.decorView
            val controls = decor.findViewWithTag<View>("desktopControls")
            val keys = decor.findViewWithTag<View>("fallbackKeyboard")
            val size = Point()
            activity.windowManager.defaultDisplay.getRealSize(size)
            fun checkSurface() {
                val view = activity.desktopView
                check(view.width == size.x && view.height == size.y)
                if (android.os.Build.VERSION.SDK_INT >= 30)
                    check(!decor.rootWindowInsets.isVisible(WindowInsets.Type.systemBars()))
            }
            runOnMainSync {
                checkSurface()
                check(!controls.isShown)
                for (kind in 0..1) {
                    val now = SystemClock.uptimeMillis()
                    val event = KeyEvent(now,now,kind,KeyEvent.KEYCODE_MOVE_HOME,0,
                        KeyEvent.META_CTRL_ON or KeyEvent.META_ALT_ON,0,0,0,InputDevice.SOURCE_KEYBOARD)
                    activity.dispatchKeyEvent(event)
                }
                check(controls.isShown)
                check(keys.performClick())
                activity.onBackPressed()
            }
            SystemClock.sleep(600)
            runOnMainSync {
                checkSurface()
                check(!controls.isShown)
                repeat(2) {
                    val now = SystemClock.uptimeMillis() + it * 80
                    for (action in 0..1) {
                        val point = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
                        val coords = MotionEvent.PointerCoords().apply { x=50f; y=50f }
                        val finger = MotionEvent.obtain(now,now+action,action,1,arrayOf(point),arrayOf(coords),
                            0,0,1f,1f,0,0,InputDevice.SOURCE_TOUCHSCREEN,0)
                        activity.dispatchTouchEvent(finger)
                        finger.recycle()
                    }
                }
                check(controls.isShown)
                check(keys.performClick())
                activity.onBackPressed()
                check(!controls.isShown)
            }
            val root = PlasmaProfile.root(ctx, DesktopSlots.daily(ctx))
            val config = File(root, "home/celestia/.config/plasma-org.kde.plasma.desktop-appletsrc").readText()
            check("plugin=org.kde.plasma.systemtray" in config && "org.celestia.Sky.desktop" !in config)
            result.putString("checked", "$size, launcher, controls, keyboard, tray")
            Activity.RESULT_OK
        } catch (t: Throwable) {
            result.putString("failure", t.stackTraceToString().take(700))
            Activity.RESULT_CANCELED
        } finally {
            runOnMainSync { desktop?.finish(); main.finish() }
            val root = PlasmaProfile.root(ctx, DesktopSlots.daily(ctx))
            val until = SystemClock.uptimeMillis() + 15000
            while (File(root, "run/estoile/wayland-1").exists() && SystemClock.uptimeMillis() < until)
                SystemClock.sleep(200)
        }
        finish(code, result)
    }
}
