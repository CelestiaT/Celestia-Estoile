package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Recreate the actual host window while Konsole and its shell are running. */
class ResumeTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) { super.onCreate(arguments); start() }

    override fun onStart() {
        val ctx = targetContext
        val root = PlasmaProfile.root(ctx, DesktopSlots.daily(ctx))
        val socket = File(root, "run/estoile/wayland-1")
        val result = Bundle()
        var window = startActivitySync(Intent(ctx, WaylandActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("kwin", true).putExtra("plasma", true)) as WaylandActivity
        fun await(label: String, condition: () -> Boolean) {
            repeat(120) {
                if (condition()) return
                SystemClock.sleep(200)
            }
            error(label)
        }
        fun session(): KWinSession {
            lateinit var current: KWinSession
            val latch = CountDownLatch(1)
            window.onDesktop { current = it; latch.countDown() }
            check(latch.await(10,TimeUnit.SECONDS))
            return current
        }
        val marker = File.createTempFile("resume", ".txt", File(root, "tmp"))
        val code = try {
            await("No KWin") { socket.exists() }
            SystemClock.sleep(11500)
            val original = session()
            val started = CountDownLatch(1)
            lateinit var terminal: Process
            window.onDesktop {
                terminal = it.launch("konsole", "--separate", "-e", "/usr/bin/zsh", "-ic",
                    "fastfetch --pipe false > /tmp/${marker.name}; exec /usr/bin/zsh", report = "resume-konsole")
                started.countDown()
            }
            check(started.await(5,TimeUnit.SECONDS))
            val logo = ctx.assets.open("plasma/estoile-fastfetch.txt").bufferedReader().use { it.readLine().trim() }
            await("Konsole / fastfetch") { marker.readText().let { "Kernel" in it && logo in it } }
            check(terminal.isAlive)
            val monitor = addMonitor(WaylandActivity::class.java.name, null, false)
            val old = window
            runOnMainSync { old.recreate() }
            window = waitForMonitorWithTimeout(monitor,10000) as WaylandActivity
            await("replacement view") { window !== old && window.hasWindowFocus() && window.desktopView.holder.surface.isValid }
            check(session() === original && terminal.isAlive)
            check(original.shellRunning())
            result.putString("resume","same KWin session, Konsole + Zsh + fastfetch OK")
            Activity.RESULT_OK
        } catch (e: Throwable) {
            result.putString("failure",e.stackTraceToString().take(700))
            Activity.RESULT_CANCELED
        } finally {
            runOnMainSync { window.finish() }
            await("shutdown") { !socket.exists() && window.isDestroyed }
            marker.delete()
        }
        finish(code,result)
    }
}
