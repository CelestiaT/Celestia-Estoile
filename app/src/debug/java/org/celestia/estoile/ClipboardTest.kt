package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.os.PersistableBundle
import android.os.SystemClock
import java.io.File

class ClipboardTest : Instrumentation() {
    private var mode = ""
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        mode = arguments?.getString("mode") ?: ""
        start()
    }

    override fun onStart() {
        val result = Bundle()
        val prefs = DesktopClipboard.prefs(targetContext)
        val previous = DesktopClipboard.enabled(targetContext)
        val code = try {
            val sensitive = ClipData.newPlainText("test", "private")
            sensitive.description.extras = PersistableBundle().apply {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
            check(DesktopClipboard.plain(sensitive) == null)
            check(DesktopClipboard.plain(ClipData.newPlainText("", "中".repeat(90000))) == null)
            check(DesktopClipboard.plain(ClipData.newRawUri("", android.net.Uri.EMPTY)) == null)
            result.putString("filters", "OK")
            if (mode in listOf("enable", "temporary")) {
                check(prefs.edit().putBoolean("text", true).commit())
                exercise(result, sensitive)
            }
            Activity.RESULT_OK
        } catch (e: Throwable) {
            result.putString("failure", e.stackTraceToString().take(900))
            Activity.RESULT_CANCELED
        }
        if (mode != "enable" || code != Activity.RESULT_OK)
            prefs.edit().putBoolean("text", previous).commit()
        finish(code, result)
    }

    private fun exercise(result: Bundle, sensitive: ClipData) {
        val ctx = targetContext
        val root = PlasmaProfile.root(ctx, DesktopSlots.daily(ctx))
        val file = File.createTempFile("clipboard", ".qml", File(root, "tmp"))
        val log = File(ctx.cacheDir, "plasma68/clipboard-test.log")
        val activity = startActivitySync(Intent(ctx, WaylandActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("kwin", true).putExtra("plasma", true)) as WaylandActivity
        val manager = activity.getSystemService(ClipboardManager::class.java)
        fun waitFor(label: String, test: () -> Boolean) {
            repeat(150) {
                if (test()) return
                SystemClock.sleep(200)
            }
            error("Timeout waiting for $label")
        }
        fun chord(key: Int) {
            for ((kind, code) in listOf(7 to 29, 7 to key, 8 to key, 8 to 29)) {
                activity.send(kind, 0, 0, code)
                SystemClock.sleep(60)
            }
            SystemClock.sleep(300)
        }
        try {
            waitFor("desktop") { activity.hasWindowFocus() && File(root, "run/estoile/wayland-1").exists() }
            val sample = "安卓 → Linux 🖊\n" + "汉字".repeat(16000)
            runOnMainSync { manager.setPrimaryClip(ClipData.newPlainText("test", sample)) }
            SystemClock.sleep(13000)
            file.writeText("""
                import QtQuick
                Window {
                    visible: true
                    visibility: Window.FullScreen
                    TextEdit {
                        anchors.fill: parent
                        focus: true
                        property string expected: "安卓 → Linux 🖊\n" + "汉字".repeat(16000)
                        onTextChanged: {
                            if (text === expected) {
                                console.log("paste-ok")
                                Qt.callLater(function() { text = "返回 " + expected })
                            }
                            if (text === "恢复") console.log("resume-ok")
                        }
                        Component.onCompleted: console.log("client-ready")
                    }
                }
            """.trimIndent())
            log.writeText("")
            activity.onDesktop { it.launch("qml6", "/tmp/${file.name}", report = "clipboard-test") }
            waitFor("Qt client") { log.readText().contains("client-ready") }
            SystemClock.sleep(1500)
            runOnMainSync { manager.setPrimaryClip(sensitive) }
            SystemClock.sleep(600)
            chord(47)
            waitFor("Ctrl+V") { log.readText().contains("paste-ok") }
            result.putString("paste", "96KB + sensitive skip OK")
            chord(30)
            chord(46)
            waitFor("Ctrl+C") {
                var match = false
                runOnMainSync { match = DesktopClipboard.plain(manager.primaryClip) == "返回 " + sample }
                match
            }
            result.putString("copy", "Qt to Android OK")
            val launcher = startActivitySync(Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
            try {
                waitFor("launcher focus") { launcher.hasWindowFocus() && !activity.hasWindowFocus() }
                runOnMainSync { manager.setPrimaryClip(ClipData.newPlainText("test", "恢复")) }
                SystemClock.sleep(600)
            } finally {
                runOnMainSync { launcher.finish() }
            }
            waitFor("desktop focus") { activity.hasWindowFocus() }
            SystemClock.sleep(1200)
            chord(30)
            chord(47)
            waitFor("focus refresh") { log.readText().contains("resume-ok") }
            result.putString("launcherResume", "OK")
        } finally {
            runOnMainSync { activity.finish() }
            waitFor("shutdown") { activity.isDestroyed && !File(root, "run/estoile/wayland-1").exists() }
            file.delete()
        }
    }
}
