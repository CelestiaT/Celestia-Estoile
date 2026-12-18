package org.celestia.estoile

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.Os
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Test-only Debian tree. Start each child separately so the Android worker owns its lifetime. */
internal class KWinSession(private val context: Context, private val quick: Boolean) : AutoCloseable {
    private val root = if (quick) QuickImage.prepare(context) else File(context.cacheDir, "kwroot")
    private val clientName = if (quick) "estoile-quick" else "estoile-target"
    private val logs = File(context.cacheDir, if (quick) "quick" else "kwin").apply { mkdirs() }
    private val run = File(root, "run/estoile")
    private val lib = File(root, "usr/lib/aarch64-linux-gnu")
    private val graphics by lazy { ZinkProbe.libraries(context) }
    private val shell by lazy { DebianRuntime.prepare(context, false, desktopRoot = root) }
    private val children = mutableListOf<Process>()
    // A stalled KWin reader must never block the outer Wayland dispatch loop.
    private val samples = java.util.concurrent.ArrayBlockingQueue<ByteArray>(1024)
    private var writer: Thread? = null
    @Volatile private var penError: Throwable? = null

    fun writePen(bytes: ByteArray) {
        check(samples.offer(bytes)) { "数位笔队列已满" }
    }

    private fun startWriter(process: Process) {
        writer = kotlin.concurrent.thread(name = "EstoilePen") {
            try {
                File(logs, "pen.bin").outputStream().use { trace ->
                    var count = 0
                    val out = process.outputStream
                    while (!Thread.currentThread().isInterrupted) {
                        val sample = samples.take()
                        if (count++ < 4096) trace.write(sample)
                        out.write(sample)
                        out.flush()
                    }
                }
            } catch (_: InterruptedException) {
                // Session closed.
            } catch (error: java.io.IOException) {
                penError = error
            }
        }
    }

    private var inner: Process? = null
    private var bus: Process? = null

    private fun prepare() {
        for (name in listOf(clientName, "kwin_wayland", "dbus-send", "dbus-daemon", "support"))
            File(logs, "$name.log").writeText("")
        shell // Install the separate base before unpacking KWin.
        val stamp = File(root, ".kwin-version")
        val apk = context.applicationInfo.sourceDir
        if (!quick && (!stamp.isFile || stamp.readText() != apk)) {
            QuickImage.unpack(root, context.assets.open("kwin.zip"))
            stamp.writeText(apk)
        }
        val module = File(lib, "libestoile-pen.so")
        context.assets.open("wayland/libestoile-pen.so").use { src -> module.outputStream().use { src.copyTo(it) } }
        if (!quick) {
            val client = File(root, "usr/bin/estoile-target")
            context.assets.open("wayland/target").use { src -> client.outputStream().use { src.copyTo(it) } }
            check(client.setExecutable(true, true))
        }
        val id = File(root, "etc/machine-id")
        if (!id.exists() || id.length() < 32) id.writeText(UUID.randomUUID().toString().replace("-", "") + "\n")
        run.mkdirs()
        Os.chmod(run.path, 448)
        listOf("bus","wayland-1").forEach { File(run,it).delete() }
    }

    private fun launch(name: String, vararg args: String, report: String = name): Process {
        val exe = File(root,"usr/bin/$name")
        val ld = File(lib,"ld-linux-aarch64.so.1")
        val exec = File(context.applicationInfo.nativeLibraryDir, "libddexec.so")
        val pb = ProcessBuilder(exec.path, ld.path, ld.path, "--library-path",
            "$graphics:$lib:$lib/libproxy:$root/usr/lib", "--argv0", "/usr/bin/$name", exe.path, *args)
        pb.directory(File(shell.cwd)).redirectErrorStream(true).redirectOutput(File(logs,"$report.log"))
        pb.environment().apply {
            clear()
            for (entry in shell.env) put(entry.substringBefore('='), entry.substringAfter('='))
            if (name == "kwin_wayland") put("LD_PRELOAD", getValue("LD_PRELOAD") + ":$lib/libestoile-pen.so")
            put("DDNATV_REAL_EXE", exe.path)
            put("DBUS_SESSION_BUS_ADDRESS","unix:path=/run/estoile/bus")
            put("XDG_RUNTIME_DIR","/run/estoile")
            put("XDG_SESSION_TYPE","wayland")
            put("XDG_CURRENT_DESKTOP","KDE")
            put("KDE_SESSION_VERSION","6")
            put("KDE_APPLICATIONS_AS_SCOPE","0")
            put("QT_FORCE_STDERR_LOGGING","1")
            put("KWIN_COMPOSE","Q")
            put("KWIN_USE_OVERLAYS","0")
            put("KWIN_FORCE_SW_CURSOR","1")
            put("QT_QUICK_BACKEND","software")
            put("WAYLAND_DISPLAY", if (name == clientName) "wayland-1" else "wayland-0")
            if (name == "estoile-quick") {
                val qt = "/usr/lib/aarch64-linux-gnu/qt6"
                put("QT_QPA_PLATFORM", "wayland")
                put("QT_WAYLAND_DISABLE_HW_INTEGRATION", "1")
                put("QT_PLUGIN_PATH", "$qt/plugins")
                put("QML_IMPORT_PATH", "$qt/qml")
                put("QT_QUICK_CONTROLS_STYLE", "Basic")
                put("QT_WAYLAND_DISABLE_WINDOWDECORATION", "1")
            }
            if (name == "estoile-target") put("ESTOILE_NESTED","1")
        }
        return pb.start().also {
            children.add(it)
            if (name == "kwin_wayland") startWriter(it) else it.outputStream.close()
        }
    }

    fun run(render: (Process, File) -> Unit) {
        prepare()
        bus = launch("dbus-daemon","--nofork","--config-file=/etc/estoile-session.conf")
        for (i in 0..150) {
            if (File(run,"bus").exists() || bus?.isAlive != true) break
            Thread.sleep(20)
        }
        check(bus?.isAlive == true && File(run,"bus").exists()) {
            "D-Bus · " + File(logs,"dbus-daemon.log").readText().takeLast(180)
        }
        val probe = launch("dbus-send","--session","--print-reply","--dest=org.freedesktop.DBus",
            "/org/freedesktop/DBus","org.freedesktop.DBus.ListNames")
        check(probe.waitFor(5, TimeUnit.SECONDS) && probe.exitValue() == 0) {
            "D-Bus · " + File(logs,"dbus-send.log").readText().takeLast(180)
        }
        ParcelFileDescriptor.open(File("/dev/null"), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            val bridge = WaylandBridge
            try {
                check(bridge.open("$run/wayland-0",1280,800,fd.fd) == 0)
                val kwin = launch("kwin_wayland","--wayland-display","wayland-0","--socket","wayland-1",
                    "--width","1280","--height","800","--no-lockscreen","--no-global-shortcuts")
                render(kwin, File(logs,"kwin_wayland.log"))
            } finally {
                close()
                bridge.close()
            }
        }
    }

    fun requestSupportInfo() {
        launch("dbus-send", "--session", "--print-reply", "--reply-timeout=5000",
            "--dest=org.kde.KWin", "/KWin", "org.kde.KWin.supportInformation", report = "support")
    }

    fun tick() {
        penError?.let { throw it }
        check(bus?.isAlive == true) { "D-Bus 已退出" }
        if (inner == null && File(run,"wayland-1").exists()) {
            inner = if (quick) launch(clientName, "/usr/share/estoile/Sky.qml") else launch(clientName)
        }
        check(inner?.isAlive != false) { "内层客户端退出 · " + File(logs,"$clientName.log").readText().takeLast(120) }
    }

    override fun close() {
        writer?.interrupt()
        for (child in children.asReversed()) {
            if (!child.isAlive) continue
            child.destroy()
            if (!child.waitFor(500, TimeUnit.MILLISECONDS)) child.destroyForcibly().waitFor()
        }
        writer?.join(500)
        writer = null
        children.clear()
        listOf("bus","wayland-1").forEach { File(run,it).delete() }
    }
}
