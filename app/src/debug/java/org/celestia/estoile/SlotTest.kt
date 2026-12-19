package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import java.io.File

/** Exercise the same Activity and health commit used by the Sid chooser. */
class SlotTest : Instrumentation() {
    private lateinit var a: String
    private lateinit var b: String

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        a = requireNotNull(arguments?.getString("a"))
        b = requireNotNull(arguments?.getString("b"))
        start()
    }

    private fun await(label: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 40000
        while (!condition()) {
            check(SystemClock.uptimeMillis() < end) { label }
            SystemClock.sleep(250)
        }
    }

    private fun boot(id: String) {
        val root = PlasmaProfile.root(targetContext, id)
        val activity = startActivitySync(Intent(targetContext, WaylandActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("kwin", true).putExtra("plasma", true)
            .putExtra(DesktopSlots.EXTRA, id)) as WaylandActivity
        try {
            runOnMainSync { activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
            await("Failed health check $id") {
                val s = DesktopSlots.read(targetContext)
                s.active == id && s.booting.isEmpty() && File(root, "run/estoile/wayland-1").exists()
            }
        } finally {
            runOnMainSync { activity.finish() }
            await("Failed shutdown $id") { activity.isDestroyed && !File(root, "run/estoile/wayland-1").exists() }
        }
    }

    override fun onStart() {
        val result = Bundle()
        val code = try {
            require(a != b)
            val homeA = File(PlasmaProfile.root(targetContext, a), "home/celestia")
            val homeB = File(PlasmaProfile.root(targetContext, b), "home/celestia")
            boot(a)
            // Simulate process loss between durable intent and first healthy frame.
            DesktopSlots.begin(targetContext, b)
            check(DesktopSlots.read(targetContext).recommended == a)
            boot(b)
            check(DesktopSlots.read(targetContext).previous == a)
            val doc = File.createTempFile("slot-test-", ".txt", homeB)
            try {
                doc.writeText("created in $b")
                boot(a)
                check(DesktopSlots.read(targetContext).previous == b)
                check(doc.readText() == "created in $b" && !File(homeA, doc.name).exists())
            } finally {
                doc.delete()
            }
            result.putString("slots", "$a -> $b -> $a, document retained")
            Activity.RESULT_OK
        } catch (error: Throwable) {
            result.putString("failure", error.stackTraceToString().take(1000))
            Activity.RESULT_CANCELED
        }
        finish(code, result)
    }
}
