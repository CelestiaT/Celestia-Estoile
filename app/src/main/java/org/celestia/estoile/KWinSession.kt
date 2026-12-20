package org.celestia.estoile

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.Os
import android.os.SystemClock
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Supervise the nested compositor and its clients on the Wayland worker. */
internal class KWinSession(
    private val context: Context,
    private val quick: Boolean,
    private val plasma: Boolean,
    private val width: Int,
    private val previewScale: Int = if (plasma) PlasmaProfile.previewScale(context) else 120,
    private val tracePen: Boolean = !plasma,
    isolatedInput: Boolean = false,
    private val gpuClients: Boolean = plasma && PlasmaProfile.vulkan(context),
    private val graphicsTest: String? = null,
    candidate: String? = null,
    private val height: Int = if (plasma) PlasmaProfile.height(context, width) else width * 5 / 8
) : AutoCloseable {
    private val root = when {
        plasma -> PlasmaProfile.root(context, candidate)
        quick -> QuickImage.prepare(context)
        else -> File(context.cacheDir, "kwroot")
    }
    private var audio: DesktopAudio? = null
    private var flatpak: FlatpakSpawner? = null
    private var x11: X11Session? = null
    private val fcitx = plasma && PlasmaProfile.managed(root) && File(root, "usr/bin/fcitx5").canExecute()
    private val clientName = when {
        plasma -> "plasmashell"
        quick -> "estoile-quick"
        else -> "estoile-target"
    }
    private val logs = File(context.cacheDir, when {
        plasma -> "plasma68"
        quick -> "quick"
        else -> "kwin"
    }).apply { mkdirs() }
    private val run = File(root, "run/estoile")
    private val dolphinOverlay by lazy { if (plasma) PlasmaProfile.dolphinOverlay(root) else null }
    private val lib = File(root, "usr/lib/aarch64-linux-gnu")
    private val graphics by lazy { ZinkProbe.libraries(context) }
    private val shell by lazy { DebianRuntime.prepare(context, false, desktopRoot = root) }
    private val children = mutableListOf<Process>()
    // A stalled KWin reader must never block the outer Wayland dispatch loop.
    private val samples = java.util.concurrent.ArrayBlockingQueue<ByteArray>(1024)
    private var writer: Thread? = null
    @Volatile private var penError: Throwable? = null

    var scale = 1f
        private set

    private fun updateScale() {
        if (plasma) scale = width.toFloat() / WaylandBridge.logicalWidth()
    }

    private val inputFile = File(File(PlasmaProfile.home(root), ".config"), if (isolatedInput) "estoile-input-test.json" else "estoile-input.json")
    private var suppressTouch = false
    private var contacts = 0

    fun inputEnabled(): BooleanArray {
        val settings = runCatching { org.json.JSONObject(inputFile.readText()) }.getOrNull()
        return listOf("estoile_touch", "estoile_mpencil").map { id ->
            settings?.optJSONObject(id)?.optBoolean("enabled", true) ?: true
        }.toBooleanArray()
    }

    // Private pipe phase 5 is a control message, independent of guest input focus.
    fun setInputEnabled(touch: Boolean, pen: Boolean) {
        val message = ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
        message.putInt(8, 5).putFloat(12, if (touch) 1f else 0f).putFloat(16, if (pen) 1f else 0f)
        check(samples.offer(message.array()))
    }

    fun input(kind: Int, x: Int, y: Int, code: Int, time: Int, endFrame: Boolean = true) {
        // Latch the device setting until every contact has ended or been canceled.
        if (plasma && kind in 0..3) {
            val bit = 1 shl code
            when (kind) {
                0 -> {
                    if (contacts == 0) suppressTouch = !inputEnabled()[0]
                    contacts = contacts or bit
                }
                2 -> contacts = contacts and bit.inv()
                3 -> contacts = 0
            }
            if (suppressTouch) return
        }
        WaylandBridge.input(kind, (x / scale).toInt(), (y / scale).toInt(), code, time, endFrame)
    }

    fun writePen(bytes: ByteArray) {
        if (scale != 1f) {
            val sample = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            // Sample.x/y follow the int64 timestamp and int32 phase.
            sample.putFloat(12, sample.getFloat(12) / scale)
            sample.putFloat(16, sample.getFloat(16) / scale)
        }
        check(samples.offer(bytes)) { "数位笔队列已满" }
    }

    private fun startWriter(process: Process) {
        writer = kotlin.concurrent.thread(name = "EstoilePen") {
            try {
                (if (tracePen) File(logs, "pen.bin").outputStream() else null).use { trace ->
                    var count = 0
                    val out = process.outputStream
                    while (!Thread.currentThread().isInterrupted) {
                        val sample = samples.take()
                        if (count++ < 4096) trace?.write(sample)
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

    private var firefoxMode = false
    private var support: Process? = null
    private var activities: Process? = null
    private var favorites: Process? = null
    private var index: Process? = null
    private var inner: Process? = null
    private var bus: Process? = null

    private fun prepare() {
        for (name in listOf(clientName, "kwin_wayland", "dbus-send", "dbus-daemon", "support"))
            File(logs, "$name.log").writeText("")
        shell // Install the separate base before unpacking KWin.
        if (plasma) PlasmaProfile.prepare(context, root)
        val stamp = File(root, ".kwin-version")
        val apk = context.applicationInfo.sourceDir
        if (!quick && !plasma && (!stamp.isFile || stamp.readText() != apk)) {
            QuickImage.unpack(root, context.assets.open("kwin.zip"))
            stamp.writeText(apk)
        }
        if (!plasma || !PlasmaProfile.managed(root)) {
            val modules = if (plasma) listOf("kgsl68.so", "libestoile-pen68.so") else listOf("libestoile-pen.so")
            for (name in modules) {
                context.assets.open("wayland/$name").use { src -> File(lib, name).outputStream().use { src.copyTo(it) } }
            }
            if (!quick) {
                val client = File(root, "usr/bin/estoile-target")
                context.assets.open("wayland/target").use { src -> client.outputStream().use { src.copyTo(it) } }
                check(client.setExecutable(true, true))
            }
        }
        val id = File(root, "etc/machine-id")
        if (!id.exists() || id.length() < 32) id.writeText(UUID.randomUUID().toString().replace("-", "") + "\n")
        run.mkdirs()
        Os.chmod(run.path, 448)
        if (plasma && PlasmaProfile.managed(root)) {
            firefoxMode = runCatching {
                FirefoxMode.prepare(root, PlasmaProfile.browserExperiment(context))
            }.onFailure { android.util.Log.w("Estoile", "Skipping Firefox experiment", it) }.getOrDefault(false)
        }
        listOf("bus","wayland-1").forEach { File(run,it).delete() }
    }

    private var penTarget: Process? = null

    fun togglePenTarget(): Boolean {
        check(plasma)
        val current = penTarget
        if (current?.isAlive == true) {
            current.destroy()
            penTarget = null
            return false
        }
        penTarget = launch("estoile-target")
        return true
    }

    internal fun clipboard(): Process {
        val file = File(run, "estoile-clipboard")
        val temp = File.createTempFile("clipboard", ".tmp", run)
        try {
            context.assets.open("wayland/estoile-clipboard").use { src ->
                temp.outputStream().use { src.copyTo(it) }
            }
            check(temp.setExecutable(true) && temp.renameTo(file))
        } finally {
            temp.delete()
        }
        return launch(file.name)
    }

    internal fun launch(name: String, vararg args: String, report: String = name): Process {
        val guestPath = when (name) {
            "estoile-clipboard" -> "/run/estoile/$name"
            "kactivitymanagerd" -> "/usr/lib/aarch64-linux-gnu/libexec/$name"
            "firefox-esr" -> "/usr/lib/firefox-esr/firefox-esr"
            else -> "/usr/bin/$name"
        }
        val exe = File(root, guestPath.removePrefix("/"))
        val ld = File(lib,"ld-linux-aarch64.so.1")
        val exec = File(context.applicationInfo.nativeLibraryDir, "libddexec.so")
        val overlay = dolphinOverlay
        val libraries = (overlay?.let { "$root$it:" } ?: "") +
            if (plasma) "$lib:$lib/libproxy:$lib/pulseaudio:$root/usr/lib" else "$graphics:$lib:$lib/libproxy:$root/usr/lib"
        // glibc --preload is local to this exec. Plasma Keyboard and other
        // children must never inherit KWin's private ABI or udev overrides.
        val preload = if (plasma && name == "kwin_wayland")
            arrayOf("--preload", "$lib/kgsl68.so:$lib/libestoile-pen68.so") else emptyArray()
        val pb = ProcessBuilder(exec.path, ld.path, ld.path, *preload, "--library-path",
            libraries, "--argv0", guestPath, exe.path, *args)
        pb.directory(File(shell.cwd))
        if (name == "estoile-clipboard") pb.redirectError(File("/dev/null"))
        else pb.redirectErrorStream(true).redirectOutput(File(logs,"$report.log"))
        pb.environment().apply {
            clear()
            for (entry in shell.env) put(entry.substringBefore('='), entry.substringAfter('='))
            if (plasma && name == "kwin_wayland") {
                put("ESTOILE_INPUT_FILE", "/home/celestia/.config/${inputFile.name}")
                put("ESTOILE_LOGICAL_WIDTH", ((width * 120 + previewScale / 2) / previewScale).toString())
                put("ESTOILE_LOGICAL_HEIGHT", ((height * 120 + previewScale / 2) / previewScale).toString())
                val metrics = context.resources.displayMetrics
                put("ESTOILE_MM_W", (metrics.widthPixels * 25.4 / metrics.xdpi).toString())
                put("ESTOILE_MM_H", (metrics.heightPixels * 25.4 / metrics.ydpi).toString())
                put("KWIN_RENDER_NODES", "/dev/kgsl-3d0")
                put("GALLIUM_THREAD", "0")
            } else if (name == "kwin_wayland") put("LD_PRELOAD", getValue("LD_PRELOAD") + ":$lib/libestoile-pen.so")
            // Ordinary GL clients (including Ghostty) must keep Mesa's own
            // selection. Forcing Zink there can produce transparent windows.
            if (plasma && (name == "kwin_wayland" || graphicsTest == "opengl")) {
                put("MESA_LOADER_DRIVER_OVERRIDE", "zink")
                put("GALLIUM_DRIVER", "zink")
                put("LIBGL_KOPPER_DRI2", "true")
            }
            if (plasma && (name == "kwin_wayland" || gpuClients)) {
                put("VK_DRIVER_FILES", "/usr/lib/turnip.json")
                put("VK_ICD_FILENAMES", "/usr/lib/turnip.json")
            }
            // KWin creates Plasma Keyboard from its own startup environment.
            // Keep the known-good keyboard backend independent of Qt app policy.
            // KWin's compositor itself still uses OpenGL (O2).
            val acceleratedQt = plasma && gpuClients && name != "kwin_wayland"
            if (acceleratedQt && graphicsTest != "opengl") put("QSG_RHI_BACKEND", "vulkan")
            if (graphicsTest != null) put("QSG_INFO", "1")
            put("DDNATV_REAL_EXE", exe.path)
            put("DBUS_SESSION_BUS_ADDRESS","unix:path=/run/estoile/bus")
            put("XDG_RUNTIME_DIR","/run/estoile")
            put("XDG_SESSION_TYPE","wayland")
            put("XDG_CURRENT_DESKTOP","KDE")
            put("KDE_SESSION_VERSION","6")
            // KWin owns the input-method socket for Plasma Keyboard. Desktop
            // clients and D-Bus activated apps use Fcitx through toolkit modules.
            if (fcitx && name != "kwin_wayland" && name != "fcitx5") {
                put("QT_IM_MODULE", "fcitx")
                put("GTK_IM_MODULE", "fcitx")
                put("XMODIFIERS", "@im=fcitx")
            }
            put("KDE_APPLICATIONS_AS_SCOPE","0")
            put("QT_FORCE_STDERR_LOGGING","1")
            put("KWIN_COMPOSE", if (plasma) "O2" else "Q")
            put("KWIN_USE_OVERLAYS","0")
            put("KWIN_FORCE_SW_CURSOR","1")
            if (!acceleratedQt) put("QT_QUICK_BACKEND","software")
            // The bus must also give activated services the inner display.
            put("WAYLAND_DISPLAY", if (name == "kwin_wayland") "wayland-0" else "wayland-1")
            if (plasma) {
                if (audio != null) put("PULSE_SERVER", "unix:/run/estoile/pulse/native")
                put("KDE_DEBUG", "1")
                put("MOZ_ENABLE_WAYLAND", "1")
                put("LD_LIBRARY_PATH", (overlay?.let { "$it:" } ?: "") +
                    "/usr/lib/aarch64-linux-gnu/libproxy:/usr/lib/aarch64-linux-gnu/pulseaudio")
                put("XDG_DATA_DIRS", buildList {
                    if (firefoxMode) add(FirefoxMode.DATA)
                    if (flatpak != null) add("/home/celestia/.local/share/flatpak/exports/share")
                    add("/usr/local/share")
                    add("/usr/share")
                }.joinToString(":"))
                put("XDG_MENU_PREFIX", "plasma-")
                put("XDG_CONFIG_DIRS", "/etc/xdg")
                put("XDG_SESSION_DESKTOP", "KDE")
                put("DESKTOP_SESSION", "plasma")
                put("XCURSOR_THEME", "breeze_cursors")
                if (!acceleratedQt) put("QT_WAYLAND_DISABLE_HW_INTEGRATION", "1")
                put("KDE_FORK_SLAVES", "1")
                if (name != "kwin_wayland") {
                    put("QT_QPA_PLATFORM", "wayland")
                    put("QT_PLUGIN_PATH", "/usr/lib/aarch64-linux-gnu/qt6/plugins")
                    put("QML_IMPORT_PATH", "/usr/lib/aarch64-linux-gnu/qt6/qml")
                }
            }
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
        x11?.configure(pb, name)
        return pb.start().also {
            children.add(it)
            if (name == "kwin_wayland") startWriter(it) else if (name != "estoile-clipboard") it.outputStream.close()
        }
    }

    private fun prepareFlatpak() {
        if (!plasma || !PlasmaProfile.managed(root) || !File(root, "usr/bin/flatpak").canExecute()) return
        val wrapper = File(root, "usr/local/bin/flatpak")
        check(!wrapper.exists() || wrapper.bufferedReader().useLines { lines ->
            lines.take(3).any { it == "# Managed by Celestia-Estoile" || it == "# Keep the compatibility library local to the Flatpak command." }
        }) { "Existing local Flatpak wrapper left intact" }
        fun stage(source: String, path: String, executable: Boolean) {
            val dest = File(root, path)
            dest.parentFile!!.mkdirs()
            val temp = File.createTempFile("flatpak", ".tmp", dest.parentFile)
            try {
                context.assets.open(source).use { input -> temp.outputStream().use { input.copyTo(it) } }
                if (executable) check(temp.setExecutable(true, true))
                check(temp.renameTo(dest))
            } finally { temp.delete() }
        }
        stage("estoile-flatpak.so", "usr/local/lib/estoile-flatpak.so", false)
        stage("estoile-wps-net.so", "usr/local/lib/estoile-wps-net.so", false)
        stage("flatpak/estoile-bwrap", "usr/local/bin/estoile-bwrap", true)
        if (File(root, "usr/lib/python3/dist-packages/gi").isDirectory) {
            stage("flatpak/estoile-documents", "usr/local/bin/estoile-documents", true)
            stage("flatpak/documents.service", "run/estoile/services/org.freedesktop.portal.Documents.service", false)
        }
        val info = File(run, "proxy-info")
        if (info.exists()) DebianRuntime.discard(info)
        check(info.mkdir())
        Os.chmod(info.path, 448)
        stage("flatpak/flatpak", "usr/local/bin/flatpak", true)
        val binds = shell.env.first { it.startsWith("DDNATV_BINDS=") }.substringAfter('=')
        flatpak = FlatpakSpawner(context, root, binds)
    }

    fun run(render: (Process, File) -> Unit) {
        prepare()
        if (plasma && PlasmaProfile.managed(root) && File(root, "usr/bin/Xwayland").canExecute()) {
            x11 = runCatching { X11Session(context, root) }
                .onFailure { android.util.Log.w("Estoile", "X11 unavailable", it) }.getOrNull()
        }
        if (plasma && PlasmaProfile.managed(root)) {
            runCatching { DesktopAudio(context, run, logs).also { it.start() } }
                .onSuccess { audio = it }
                .onFailure { android.util.Log.e("EstoileAudio", "Audio unavailable", it) }
        }
        runCatching { prepareFlatpak() }.onFailure { android.util.Log.e("Estoile", "Flatpak unavailable", it) }
        if (plasma && PlasmaProfile.managed(root) && root.name == DesktopSlots.daily(context)) {
            runCatching {
                val script = context.assets.open("places.py").bufferedReader().use { it.readText() }
                val enabled = shell.env.any { it.startsWith("DDNATV_BINDS=") && ":/sdcard|" in it }
                val proc = launch("python3", "-I", "-c", script, if (enabled) "on" else "off", report = "places")
                if (!proc.waitFor(5, TimeUnit.SECONDS)) proc.destroyForcibly()
            }.onFailure { android.util.Log.w("Estoile", "Dolphin places unavailable", it) }
        }
        if (plasma && !File(PlasmaProfile.home(root), ".config/.estoile-panel-v39").exists()) {
            val script = context.assets.open("desktop-theme.py").bufferedReader().use { it.readText() }
            val update = launch("python3", "-I", "-c", script, report = "desktop-theme")
            if (!update.waitFor(5, TimeUnit.SECONDS)) update.destroyForcibly().waitFor()
            if (update.exitValue() != 0) android.util.Log.w("Estoile", "Desktop theme migration failed")
        }
        // NativeGuest skips MIME postinst triggers. Build the cache directly
        // in this private tree so KService can resolve desktop entries.
        if (plasma && !File(root, "usr/share/mime/mime.cache").isFile) {
            val mime = launch("update-mime-database", "/usr/share/mime")
            check(mime.waitFor(30, TimeUnit.SECONDS) && mime.exitValue() == 0 &&
                File(root, "usr/share/mime/mime.cache").isFile) { "MIME 索引失败" }
        }
        val busConfig = if (flatpak != null) {
            // Keep the dpkg-owned session.conf intact. Create the service
            // directory before dbus-daemon installs its inotify watch.
            val services = "/home/celestia/.local/share/flatpak/exports/share/dbus-1/services"
            File(PlasmaProfile.home(root), services.removePrefix("/home/celestia/")).mkdirs()
            val template = File(root, "etc/estoile-session.conf").readText()
            File(run, "flatpak-session.conf").writeText(template.replace(
                "</busconfig>", "  <servicedir>$services</servicedir>\n</busconfig>"))
            "/run/estoile/flatpak-session.conf"
        } else "/etc/estoile-session.conf"
        bus = launch("dbus-daemon","--nofork","--config-file=$busConfig")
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
        val table = if (plasma) File(run, "formats").apply {
            val data = ByteBuffer.allocate(64).order(ByteOrder.LITTLE_ENDIAN)
            for (format in listOf("XR24","AR24","XB24","AB24"))
                data.put(format.toByteArray()).putInt(0).putLong(0)
            writeBytes(data.array())
        } else File("/dev/null")
        ParcelFileDescriptor.open(table, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            val bridge = WaylandBridge
            try {
                check(bridge.open("$run/wayland-0",width,height,fd.fd, if (plasma) Os.stat("/dev/kgsl-3d0").st_rdev else 0, previewScale) == 0)
                val kwin = launch("kwin_wayland","--wayland-display","wayland-0","--socket","wayland-1",
                    "--width",width.toString(),"--height",height.toString(),"--no-lockscreen",
                    *(if (plasma) emptyArray() else arrayOf("--no-global-shortcuts")),
                    *(if (plasma) arrayOf("--inputmethod", "/usr/bin/plasma-keyboard") else emptyArray()))
                render(kwin, File(logs,"kwin_wayland.log"))
            } finally {
                close()
                bridge.close()
            }
        }
    }

    fun requestSupportInfo() {
        support = launch("dbus-send", "--session", "--print-reply", "--reply-timeout=5000",
            "--dest=org.kde.KWin", "/KWin", "org.kde.KWin.supportInformation", report = "support")
    }

    internal fun shellRunning() = inner?.isAlive == true

    internal fun sessionNames(): String {
        val probe = launch("dbus-send", "--session", "--print-reply", "--dest=org.freedesktop.DBus",
            "/org/freedesktop/DBus", "org.freedesktop.DBus.ListNames", report = "names")
        check(probe.waitFor(3, TimeUnit.SECONDS) && probe.exitValue() == 0)
        return File(logs, "names.log").readText()
    }

    private fun startFcitx() {
        runCatching {
            val profile = File(PlasmaProfile.home(root), ".config/fcitx5/profile")
            if (!profile.exists() && File(root, "usr/share/fcitx5/inputmethod/pinyin.conf").isFile) {
                profile.parentFile!!.mkdirs()
                val temp = File.createTempFile("initial", ".tmp", profile.parentFile)
                try {
                    context.assets.open("fcitx5-profile").use { src ->
                        temp.outputStream().use { src.copyTo(it) }
                    }
                    if (!profile.exists()) check(temp.renameTo(profile))
                } finally {
                    temp.delete()
                }
            }
            launch("fcitx5", "-D", "--disable", "waylandim")
        }.onFailure { android.util.Log.w("Estoile", "Fcitx5 unavailable", it) }
    }

    fun tick() {
        updateScale()
        penError?.let { throw it }
        check(bus?.isAlive == true) { "D-Bus 已退出" }
        if (inner == null && File(run,"wayland-1").exists()) {
            if (plasma) {
                val probe = support ?: return
                if (probe.isAlive) return
                check(probe.exitValue() == 0) { "KWin D-Bus 未就绪" }
                val builder = index
                if (builder == null) {
                    index = launch("kbuildsycoca6")
                    return
                }
                if (builder.isAlive) return
                check(builder.exitValue() == 0) { "KDE 菜单索引失败" }
                if (activities == null) {
                    if (fcitx) startFcitx()
                    activities = launch("kactivitymanagerd")
                    launch("kded6")
                }
                if (favorites == null) {
                    favorites = launch("bash", "/run/estoile/favorite.sh", report = "favorite")
                    return
                }
                if (favorites?.isAlive == true) return
                // A missing favorite should not prevent using All Applications.
                inner = launch(clientName, "--no-respawn")
            } else {
                inner = if (quick) launch(clientName, "/usr/share/estoile/Sky.qml") else launch(clientName)
            }
        }
        check(inner?.isAlive != false) { "内层客户端退出 · " + File(logs,"$clientName.log").readText().takeLast(120) }
    }

    // Retain the lock from the UI's decision through worker teardown. A second
    // maintenance command cannot slip in between finish() and onDestroy().
    private var exitLock: ParcelFileDescriptor? = null
    private var ended = false

    @Synchronized
    fun reserveExit(): Boolean {
        if (ended || exitLock != null || !plasma || !PlasmaProfile.managed(root)) return true
        if (!run.isDirectory) return true
        val fd = ParcelFileDescriptor.open(File(run, "apt.lock"),
            ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE)
        try {
            val error = WaylandBridge.tryMaintenanceLock(fd.fd)
            if (error == android.system.OsConstants.EAGAIN) return false
            check(error == 0) { "flock failed ($error)" }
            exitLock = fd
            return true
        } finally {
            if (exitLock !== fd) fd.close()
        }
    }

    override fun close() {
        try {
            stopChildren()
        } finally {
            synchronized(this) {
                ended = true
                exitLock?.close()
                exitLock = null
            }
        }
    }

    private fun stopChildren() {
        audio?.close()
        audio = null
        flatpak?.close()
        flatpak = null
        writer?.interrupt()
        for (child in children.asReversed()) {
            if (!child.isAlive) continue
            child.destroy()
            if (!child.waitFor(500, TimeUnit.MILLISECONDS)) child.destroyForcibly().waitFor()
        }
        writer?.join(500)
        writer = null
        children.clear()
        x11?.close()
        x11 = null
        listOf("bus","wayland-1").forEach { File(run,it).delete() }
    }
}
