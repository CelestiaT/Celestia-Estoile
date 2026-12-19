package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import java.io.File

class PinyinTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val result = Bundle()
        val ctx = targetContext
        val root = PlasmaProfile.root(ctx, DesktopSlots.daily(ctx))
        val file = File.createTempFile("pinyin", ".qml", File(root, "tmp"))
        val log = File(ctx.cacheDir, "plasma68/pinyin-test.log")
        val activity = startActivitySync(Intent(ctx, WaylandActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("kwin", true).putExtra("plasma", true)) as WaylandActivity
        fun await(label: String, test: () -> Boolean) {
            repeat(150) {
                if (test()) return
                SystemClock.sleep(200)
            }
            error("Timeout waiting for $label")
        }
        fun key(code: Int, ctrl: Boolean = false) {
            if (ctrl) activity.send(7, 0, 0, 29)
            activity.send(7, 0, 0, code)
            activity.send(8, 0, 0, code)
            if (ctrl) activity.send(8, 0, 0, 29)
            SystemClock.sleep(160)
        }
        val code = try {
            file.writeText("""
                import QtQuick
                Window {
                    visible: true
                    visibility: Window.FullScreen
                    TextInput {
                        anchors.fill: parent
                        focus: true
                        font.pixelSize: 36
                        onTextChanged: if (text === "你好a") console.log("commit-ok")
                        onPreeditTextChanged: if (preeditText.length > 0) console.log("preedit-ok")
                        Component.onCompleted: console.log("ready")
                    }
                }
            """.trimIndent())
            log.writeText("")
            await("KWin") { File(root, "run/estoile/wayland-1").exists() }
            SystemClock.sleep(12000)
            activity.onDesktop { it.launch("qml6", "/tmp/${file.name}", report = "pinyin-test") }
            await("Qt") { log.readText().contains("ready") }
            SystemClock.sleep(1600)
            key(57, true)
            for (k in listOf(49, 23, 35, 30, 24)) key(k) // nihao
            SystemClock.sleep(900)
            key(57)
            key(57, true)
            key(30)
            await("Chinese then Latin") { log.readText().contains("commit-ok") }
            result.putString("Qt", "Ctrl+Space, nihao, Space, Ctrl+Space, a OK")
            Activity.RESULT_OK
        } catch (e: Exception) {
            result.putString("failure", e.message)
            Activity.RESULT_CANCELED
        } finally {
            runOnMainSync { activity.finish() }
            await("shutdown") { activity.isDestroyed && !File(root, "run/estoile/wayland-1").exists() }
            file.delete()
        }
        finish(code, result)
    }
}
