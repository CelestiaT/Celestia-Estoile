package org.celestia.estoile

import android.content.Context
import android.system.Os
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit

/** Adapted from DroidDeck effe93d04 PulseAudioComponent. One owner per desktop session. */
internal class DesktopAudio(context: Context, runtime: File, logs: File) : AutoCloseable {
    private val libs = File(context.applicationInfo.nativeLibraryDir)
    private val work = File(context.filesDir, "audio")
    private val modules = File(work, "modules")
    private val socket = File(runtime, "pulse/native")
    private val log = File(logs, "audio.log")
    private val probe = File(work, "sinks")
    private val tag = "EstoileAudio"
    @Volatile private var closed = false
    private val worker = Thread({ supervise() }, "estoile-audio")

    fun start() {
        check(modules.mkdirs() || modules.isDirectory)
        val dir = socket.parentFile!!
        check(dir.mkdirs() || dir.isDirectory)
        check(dir.canonicalFile == dir)
        Os.chmod(dir.path, 448)
        for (name in listOf("native-protocol-unix", "directaudio-native-sink", "aaudio-sink", "suspend-on-idle")) {
            val module = File(modules, "module-$name.so")
            val source = File(libs, "lib" + module.name)
            check(source.isFile) { "Missing $name" }
            module.delete()
            Os.symlink(source.path, module.path)
        }
        log.writeText("")
        worker.start()
    }

    private fun process(exe: String, vararg args: String): ProcessBuilder {
        val builder = ProcessBuilder(File(libs, exe).path, *args).directory(work)
        builder.environment().apply {
            clear()
            put("LD_LIBRARY_PATH", "/system/lib64:$libs")
            put("HOME", work.path)
            put("TMPDIR", work.path)
            put("PULSE_RUNTIME_PATH", work.path)
            put("PULSE_SERVER", "unix:$socket")
        }
        return builder.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log))
    }

    private fun stop(child: Process) {
        if (!child.isAlive) return
        child.destroy()
        if (!child.waitFor(500, TimeUnit.MILLISECONDS)) child.destroyForcibly().waitFor()
    }

    private fun checkSink(name: String): Boolean {
        val ctl = process("libestoile-pactl.so", "list", "short", "sinks").redirectOutput(probe).start()
        try {
            return ctl.waitFor(2, TimeUnit.SECONDS) && ctl.exitValue() == 0 &&
                probe.readLines().any { it.split('\t').getOrNull(1) == name }
        } finally {
            stop(ctl)
        }
    }

    private fun supervise() {
        var failures = 0
        while (!closed && failures < 5) {
            val direct = failures < 2
            val mode = if (failures == 0) 1 else 0
            val name = if (direct) "DirectAudio" else "AAudioSink"
            val sink = if (direct) "module-directaudio-native-sink sink_name=$name performance_mode=$mode adaptive=1 decay=0 limiter=1 watchdog=1 volume=1.0"
                else "module-aaudio-sink sink_name=$name performance_mode=0 sink_properties=module-suspend-on-idle.timeout=-1"
            try {
                socket.delete()
                File(work, "default.pa").writeText("""
                    load-module module-native-protocol-unix auth-anonymous=1 auth-cookie-enabled=0 socket="$socket"
                    load-module $sink
                    set-default-sink $name
                    .nofail
                    load-module module-suspend-on-idle timeout=5
                """.trimIndent() + "\n")
                if (closed) break
                val daemon = process("libpulseaudio.so", "--system=false", "--disable-shm=true",
                    "--fail=true", "-n", "--file=default.pa", "--daemonize=false", "--use-pid-file=false",
                    "--exit-idle-time=-1", "--log-level=info", "--dl-search-path=$modules").start()
                try {
                    for (i in 1..60) {
                        if (closed || !daemon.isAlive) break
                        if (socket.exists() && i % 3 == 0 && checkSink(name)) {
                            Log.i(tag, "Ready $name mode=$mode")
                            val start = android.os.SystemClock.elapsedRealtime()
                            while (!closed && !daemon.waitFor(250, TimeUnit.MILLISECONDS)) { /* session owns this host */ }
                            if (android.os.SystemClock.elapsedRealtime() - start > 30000) failures = 0
                            break
                        }
                        if (i >= 15 && i % 3 == 0 && socket.exists()) break
                        Thread.sleep(100)
                    }
                } finally {
                    stop(daemon)
                }
                if (!closed) Log.w(tag, "Host stopped: " + log.readLines().takeLast(4).joinToString())
            } catch (e: Exception) {
                Log.e(tag, "Cannot start $name", e)
            } finally {
                socket.delete()
            }
            if (!closed) {
                failures++
                repeat(failures * 3) { if (!closed) Thread.sleep(100) }
            }
        }
    }

    override fun close() {
        closed = true
        worker.join()
    }
}
