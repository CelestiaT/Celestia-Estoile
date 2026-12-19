package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import java.io.File

/** Interactive package testing without changing the daily generation or HOME. */
class PackageSessionTest : Instrumentation() {
    private lateinit var slot: String

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        slot = requireNotNull(arguments?.getString("candidate"))
        start()
    }

    override fun onStart() {
        val ctx = targetContext
        require(slot != DesktopSlots.daily(ctx))
        val root = PlasmaProfile.root(ctx, slot)
        check(File(root, "pkgtest").isDirectory)
        val activity = startActivitySync(Intent(ctx, WaylandActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("candidate", slot).putExtra("kwin", true).putExtra("plasma", true)) as WaylandActivity
        runOnMainSync { activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        while (!activity.isDestroyed) SystemClock.sleep(500)
        val end = SystemClock.uptimeMillis() + 15000
        while (File(root, "run/estoile/wayland-1").exists() && SystemClock.uptimeMillis() < end)
            SystemClock.sleep(200)
        finish(Activity.RESULT_OK, Bundle())
    }
}
