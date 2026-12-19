package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File

/** Hold a real interactive apt removal at its confirmation prompt. */
class AptExitTest : Instrumentation() {
    private lateinit var candidate: String

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        candidate = requireNotNull(arguments?.getString("candidate"))
        start()
    }

    private fun confirm(view: View): TextView? {
        if (view is TextView && view.text == "结束桌面") return view
        if (view is ViewGroup) for (i in 0 until view.childCount) {
            confirm(view.getChildAt(i))?.let { return it }
        }
        return null
    }

    private fun await(label: String, ready: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 45000
        while (!ready()) {
            check(SystemClock.uptimeMillis() < end) { label }
            SystemClock.sleep(150)
        }
    }

    @Suppress("DEPRECATION")
    override fun onStart() {
        val result = Bundle()
        val root = PlasmaProfile.root(targetContext, candidate)
        check(File(root, "usr/bin/kcalc").isFile && File(root, "usr/bin/hello").isFile)
        val log = File(root, "tmp/apt-confirm").apply { writeText("") }
        val activity = startActivitySync(Intent(targetContext, WaylandActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("candidate", candidate).putExtra("kwin", true).putExtra("plasma", true)) as WaylandActivity
        fun exit() {
            activity.window.decorView.findViewWithTag<View>("exitDesktop").performClick()
            checkNotNull(confirm(checkNotNull(activity.exitDialog?.window?.decorView))).performClick()
        }
        val code = try {
            SystemClock.sleep(13500)
            activity.onDesktop { session ->
                session.launch("bash", "-c",
                    "exec /usr/local/bin/ghostty --gtk-single-instance=false -e /usr/bin/zsh -ic " +
                        "'set -o pipefail; sudo apt-get remove hello kcalc 2>&1 | tee /tmp/apt-confirm && " +
                        "echo completed >>/tmp/apt-confirm; sleep 4'", report = "apt-exit")
            }
            await("No confirmation prompt") { "[Y/n]" in log.readText() }
            runOnMainSync {
                exit()
                check(!activity.isFinishing)
                activity.onBackPressed()
            }
            SystemClock.sleep(500)
            check(!activity.isFinishing && !activity.isDestroyed)
            result.putString("exit", "blocked")
            activity.onDesktop { session ->
                for (key in listOf(21, 28)) for (kind in 7..8) {
                    session.input(kind, 0, 0, key, SystemClock.uptimeMillis().toInt())
                }
            }
            await("Did not finish removal") { "completed" in log.readText() }
            check(!File(root, "usr/bin/hello").exists() && !File(root, "usr/bin/kcalc").exists())
            runOnMainSync { exit() }
            await("Exit still blocked") { activity.isDestroyed && !File(root, "run/estoile/wayland-1").exists() }
            result.putString("after", "closed")
            Activity.RESULT_OK
        } catch (e: Throwable) {
            result.putString("failure", e.toString() + " " + log.readText().takeLast(240))
            Activity.RESULT_CANCELED
        }
        finish(code, result)
    }
}
