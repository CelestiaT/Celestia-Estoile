package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.KeyEvent.*
import android.view.MotionEvent
import android.view.PointerIcon
import java.io.File

/** Exercise the Activity input path, not the direct compositor injection used by PlasmaTest. */
class PeripheralTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val result = Bundle()
        val activity = startActivitySync(Intent(targetContext, WaylandActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("kwin", true).putExtra("plasma", true).putExtra("preview68", true)) as WaylandActivity
        val file = File.createTempFile("peripheral", ".qml", File(PlasmaProfile.root(targetContext, true), "tmp"))
        val log = File(targetContext.cacheDir, "plasma68/peripheral.log")
        val code = try {
            val keyboard = InputDevice.getDeviceIds().asSequence().mapNotNull { InputDevice.getDevice(it) }
                .firstOrNull { it.isExternal && it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC }
            result.putString("keyboard", keyboard?.name ?: "synthetic")
            file.writeText("""
                import QtQuick
                Window {
                    visible: true
                    visibility: Window.FullScreen
                    TextInput {
                        anchors.fill: parent
                        focus: true
                        font.pixelSize: 40
                        onAccepted: if (text === "Ab9-") console.log("keys-ok")
                    }
                    MouseArea {
                        anchors.fill: parent
                        acceptedButtons: Qt.MiddleButton
                        onClicked: console.log("middle-ok")
                        onWheel: (wheel) => { if (wheel.angleDelta.y > 0 && Math.abs(wheel.y - height/2) < 10) console.log("wheel-ok") }
                    }
                    Component.onCompleted: console.log("ready")
                }
            """.trimIndent())
            SystemClock.sleep(13000)
            val mouseAttached = InputDevice.getDeviceIds().asSequence().mapNotNull { InputDevice.getDevice(it) }
                .any { it.isExternal && !it.isVirtual && (it.supportsSource(InputDevice.SOURCE_MOUSE) ||
                    it.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE)) }
            if (mouseAttached && !activity.isInMultiWindowMode) {
                repeat(6) {
                    runOnMainSync { check(activity.window.decorView.hasPointerCapture()) { "Mouse capture lost" } }
                    SystemClock.sleep(120)
                }
                result.putString("capture", "stable")
            }
            log.writeText("")
            activity.onDesktop { it.launch("qml6", "/tmp/${file.name}", report = "peripheral") }
            fun awaitLog(marker: String) {
                repeat(80) {
                    if (log.readText().contains(marker)) return
                    SystemClock.sleep(100)
                }
                error("Missing $marker, ${log.readText().takeLast(300)}")
            }
            awaitLog("ready")
            SystemClock.sleep(1200)
            val view = activity.desktopView
            val width = PlasmaProfile.width(targetContext)
            runOnMainSync { activity.send(4, width/2, width*5/16) }
            SystemClock.sleep(300)
            runOnMainSync {
                check(view.pointerIcon == PointerIcon.getSystemIcon(activity, PointerIcon.TYPE_NULL))
                val coords = MotionEvent.PointerCoords().apply {
                    x = view.width / 2f
                    y = view.height / 4f // intentionally stale wheel coordinates
                    setAxisValue(MotionEvent.AXIS_VSCROLL, 1f)
                }
                val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
                val now = SystemClock.uptimeMillis()
                val wheel = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(props),
                    arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
                try { check(view.dispatchGenericMotionEvent(wheel)) } finally { wheel.recycle() }
            }
            awaitLog("wheel-ok")
            runOnMainSync {
                for (action in listOf(ACTION_DOWN, ACTION_UP)) {
                    val now = SystemClock.uptimeMillis()
                    check(activity.dispatchKeyEvent(KeyEvent(now, now, action, KEYCODE_BACK, 0, 0,
                        1234, 274, 0, InputDevice.SOURCE_MOUSE)))
                }
                check(!activity.isFinishing)
            }
            awaitLog("middle-ok")
            fun key(k: Int, scan: Int, action: Int) {
                val now = SystemClock.uptimeMillis()
                val event = KeyEvent(now, now, action, k, 0, 0, keyboard?.id ?: 1234, scan, 0, InputDevice.SOURCE_KEYBOARD)
                var handled = false
                runOnMainSync { handled = activity.dispatchKeyEvent(event) }
                check(handled) { "Unhandled key $k" }
                SystemClock.sleep(40)
            }
            fun tap(k: Int, scan: Int) { key(k, scan, ACTION_DOWN); key(k, scan, ACTION_UP) }
            tap(KEYCODE_X, 45)
            key(KEYCODE_CTRL_LEFT, 29, ACTION_DOWN)
            tap(KEYCODE_A, 30)
            key(KEYCODE_CTRL_LEFT, 29, ACTION_UP)
            key(KEYCODE_SHIFT_LEFT, 42, ACTION_DOWN)
            tap(KEYCODE_A, 30)
            key(KEYCODE_SHIFT_LEFT, 42, ACTION_UP)
            tap(KEYCODE_B, 0)
            tap(KEYCODE_9, 10)
            tap(KEYCODE_MINUS, 12)
            tap(KEYCODE_X, 45)
            tap(KEYCODE_DEL, 14)
            tap(KEYCODE_ENTER, 28)
            awaitLog("keys-ok")
            tap(KEYCODE_META_LEFT, 125)
            SystemClock.sleep(1800)
            val snap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
            val done = java.util.concurrent.CountDownLatch(1)
            var status = -1
            android.view.PixelCopy.request(view, snap, { status = it; done.countDown() }, android.os.Handler(android.os.Looper.getMainLooper()))
            check(done.await(3, java.util.concurrent.TimeUnit.SECONDS) && status == android.view.PixelCopy.SUCCESS)
            File(log.parentFile, "peripheral.png").outputStream().use { snap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            snap.recycle()
            Activity.RESULT_OK
        } catch (e: Throwable) {
            result.putString("failure", e.toString())
            Activity.RESULT_CANCELED
        } finally {
            file.delete()
            runOnMainSync { activity.finish() }
        }
        finish(code, result)
    }
}
