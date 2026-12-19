package org.celestia.estoile

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File

/** ADB stops this debug process only when the disposable postinst signals readiness. */
class InterruptedInstallTest : Instrumentation() {
    private lateinit var slot: String
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        slot = requireNotNull(arguments?.getString("candidate"))
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            val root = PlasmaProfile.root(targetContext, slot)
            val record = DesktopSlots.read(targetContext)
            check(slot != DesktopSlots.daily(targetContext))
            check(record.active.isNotEmpty() && record.active != slot)
            check(!DesktopSlots.interrupted(targetContext, slot))
            check(!File(root, "run/estoile/wayland-1").exists())
            check(File(root, "tmp/interruption.deb").isFile)
            DesktopSlots.begin(targetContext, slot)
            val shell = DebianRuntime.prepare(targetContext, false, root)
            val cmd = shell.argv.dropLast(1) + listOf("-c", "exec sudo apt-get -y install /tmp/interruption.deb")
            val builder = ProcessBuilder(cmd).directory(File(shell.cwd))
                .redirectErrorStream(true).redirectOutput(File(root, "tmp/interruption.log"))
            builder.environment().apply {
                clear()
                for (entry in shell.env) put(entry.substringBefore('='), entry.substringAfter('='))
            }
            val child = builder.start()
            child.outputStream.close()
            error("Unexpected exit before forced stop: " + child.waitFor())
        } catch (e: Throwable) {
            result.putString("failure", e.message)
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
