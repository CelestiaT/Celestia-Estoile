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

    private fun onUi(block: () -> Unit) {
        val task = java.util.concurrent.FutureTask { block() }
        runOnMainSync(task)
        task.get()
    }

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
            onUi { check(main.window.decorView.findViewWithTag<View>("dailyDesktop").performClick()) }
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
            onUi {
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
                check(!controls.isShown)
                val keyboard = decor.findViewWithTag<DesktopKeyboard>("desktopKeyboard")
                check(keyboard.isShown && keyboard.childCount == 6)
            }
            SystemClock.sleep(450)
            onUi { check(!decor.hasPointerCapture()) }
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            SystemClock.sleep(600)
            onUi {
                check(!decor.findViewWithTag<View>("desktopKeyboard").isShown)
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
            }
            waitForIdleSync()
            SystemClock.sleep(120)
            onUi {
                check(controls.width > 0)
                for (action in 0..1) {
                    val now = SystemClock.uptimeMillis()
                    val outside = MotionEvent.obtain(now, now, action, 900f, 700f, 0)
                    check(activity.dispatchTouchEvent(outside))
                    outside.recycle()
                }
                check(!controls.isShown)
                activity.onBackPressed()
                val exit = decor.findViewWithTag<View>("exitDesktop")
                check(exit.isShown && exit.performClick())
                check(activity.exitDialog?.isShowing == true)
                activity.exitDialog?.cancel()
                check(!activity.isFinishing)
                activity.onBackPressed()
                val codes = mutableListOf<Int>()
                val layout = DesktopKeyboard(ctx) { code, down -> codes.add(if (down) code else -code) }
                for (code in listOf(42, 2, 87, 88, -1, 105, 125, 18, 111, 58, 58))
                    check(layout.findViewWithTag<View>("evdev:$code").performClick())
                check(codes == listOf(42,-42,2,-2,87,-87,88,-88,105,-105,125,-125,18,-18,111,-111,58,-58,58,-58))
                codes.clear()
                fun exact(n: Int) = View.MeasureSpec.makeMeasureSpec(n, View.MeasureSpec.EXACTLY)
                layout.measure(exact(size.x), exact(size.y / 2))
                layout.layout(0, 0, size.x, size.y / 2)
                val start = SystemClock.uptimeMillis()
                fun touch(action: Int, vararg keys: Int) {
                    val ids = Array(keys.size) { i -> MotionEvent.PointerProperties().apply {
                        id = keys[i] and 31
                        toolType = MotionEvent.TOOL_TYPE_FINGER
                    } }
                    val points = Array(keys.size) { i ->
                        val v = layout.findViewWithTag<View>("evdev:${keys[i]}")
                        val box = android.graphics.Rect(0,0,v.width,v.height)
                        layout.offsetDescendantRectToMyCoords(v, box)
                        MotionEvent.PointerCoords().apply { x = box.exactCenterX(); y = box.exactCenterY() }
                    }
                    val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, keys.size,
                        ids, points, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                    try { check(layout.dispatchTouchEvent(event)) } finally { event.recycle() }
                }
                val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
                touch(MotionEvent.ACTION_DOWN, 42)
                check(codes == listOf(42))
                touch(MotionEvent.ACTION_POINTER_DOWN or second, 42, 2)
                touch(MotionEvent.ACTION_POINTER_UP or second, 42, 2)
                touch(MotionEvent.ACTION_UP, 42)
                touch(MotionEvent.ACTION_DOWN, -1)
                touch(MotionEvent.ACTION_POINTER_DOWN or second, -1, 105)
                touch(MotionEvent.ACTION_POINTER_UP, -1, 105)
                touch(MotionEvent.ACTION_UP, 105)
                touch(MotionEvent.ACTION_DOWN, 125)
                touch(MotionEvent.ACTION_UP, 125)
                touch(MotionEvent.ACTION_DOWN, 29)
                touch(MotionEvent.ACTION_POINTER_DOWN or second, 29, 18)
                touch(MotionEvent.ACTION_CANCEL, 29, 18)
                check(codes.take(10) == listOf(42,2,-2,-42,102,-102,125,-125,29,18)) { codes }
                check(codes.drop(10).sorted() == listOf(-29,-18)) { codes }
                codes.clear()
                touch(MotionEvent.ACTION_DOWN, 56)
                layout.reset()
                touch(MotionEvent.ACTION_UP, 56)
                check(codes == listOf(56,-56)) { codes }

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
            onUi { desktop?.finish(); main.finish() }
            val root = PlasmaProfile.root(ctx, DesktopSlots.daily(ctx))
            val until = SystemClock.uptimeMillis() + 15000
            while (File(root, "run/estoile/wayland-1").exists() && SystemClock.uptimeMillis() < until)
                SystemClock.sleep(200)
        }
        finish(code, result)
    }
}
