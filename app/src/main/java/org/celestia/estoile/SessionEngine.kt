package org.celestia.estoile

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.util.Log
import android.view.SurfaceHolder
import android.widget.Toast
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/** One compositor and guest per session. Activities only lend a Surface and input. */
internal class SessionEngine(context: Context, val intent: Intent) : ContextWrapper(context.applicationContext) {
    companion object {
        private const val TAG = "EstoileWayland"
        private val worker = Executors.newSingleThreadExecutor()
    }
    private val main = Handler(Looper.getMainLooper())
    private var owner: WaylandActivity? = null
    private var clipboard: DesktopClipboard? = null
    private var started = false
    @Volatile var stopped = false
        private set
    @Volatile private var confirmed = false
    private var failure: String? = null

    fun attach(activity: WaylandActivity) {
        owner = activity
        if (confirmed) {
            activity.status.text = "Plasma 6.8.4 · $W × $H"
            activity.revealDesktop()
        }
        failure?.let { activity.failed(it) }
    }

    fun focus(activity: WaylandActivity, active: Boolean) {
        if (activity === owner) clipboard?.focus(active)
    }

    fun detach(activity: WaylandActivity) {
        if (owner !== activity) return
        clipboard?.focus(false)
        owner = null
        onFrame = null
    }

    fun start(done: () -> Unit) {
        if (started) return
        started = true
        worker.execute {
            try {
                if (!stopped) WaylandBridge.exclusive { session() }
            } catch (error: Throwable) {
                Log.e(TAG, "session failed", error)
                main.post {
                    failure = error.message ?: "会话已结束"
                    owner?.failed(failure!!)
                }
            } finally {
                stopped = true
                main.post {
                    clipboard?.close()
                    clipboard = null
                    penSession = null
                    done()
                }
            }
        }
    }

    fun stop() { stopped = true }

    private fun ui(action: WaylandActivity.() -> Unit) {
        main.post { owner?.takeUnless { it.isDestroyed || it.isFinishing }?.let(action) }
    }

    private val plasma by lazy { intent.getBooleanExtra("plasma", false) }
    private val quick by lazy { intent.getBooleanExtra("quick", false) }
    private val kwin by lazy { intent.getBooleanExtra("kwin", false) }
    private val zink by lazy { intent.getBooleanExtra("zink", false) }
    private val pool by lazy { intent.getBooleanExtra("pool", false) }
    private val dma by lazy { zink || pool || intent.getBooleanExtra("dma", false) }
    private val scale120 by lazy { if (plasma) PlasmaProfile.previewScale(this) else 120 }
    private val nominalWidth by lazy { PlasmaProfile.width(this) }
    val W by lazy { if (plasma) PlasmaProfile.modePixels(nominalWidth, scale120) else if (dma || kwin) 1280 else 1200 }
    val H by lazy { if (plasma) PlasmaProfile.modePixels(PlasmaProfile.height(this, nominalWidth), scale120) else W * 5 / 8 }
    @Volatile internal var onFrame: ((Long, Long, Long, Int) -> Unit)? = null
    private val stream by lazy { plasma && !intent.getBooleanExtra("bitmapTest", false) }
    private val wakeLock = Any()
    private var wakeWriter: ParcelFileDescriptor? = null
    private val pulse = byteArrayOf(1)
    var generation = 0
    private val queue = ConcurrentLinkedQueue<() -> Unit>()
    @Volatile var penSession: KWinSession? = null
    val lock = Any()
    var output: SurfaceHolder? = null
    var area = Rect()
    var refresh = false
    fun enqueue(action: () -> Unit) {
        queue.add(action)
        if (stream) synchronized(wakeLock) {
            wakeWriter?.let {
                try {
                    Os.write(it.fileDescriptor, pulse, 0, 1)
                } catch (e: android.system.ErrnoException) {
                    // A full nonblocking pipe already has a pending wakeup.
                    if (e.errno != android.system.OsConstants.EAGAIN) throw e
                }
            }
        }
    }

    private var pendingSlot: String? = null
    private var firstDesktopFrame = 0L
    private fun confirmDesktop(desktop: KWinSession) {
        if (confirmed || !desktop.shellRunning()) return
        val slot = pendingSlot
        if (slot == null) {
            confirmed = true
            if (plasma) ui { revealDesktop() }
            return
        }
        val now = SystemClock.uptimeMillis()
        if (firstDesktopFrame == 0L) firstDesktopFrame = now
        if (now - firstDesktopFrame < 2500) return
        val services = desktop.sessionNames()
        check(listOf("org.kde.KWin", "org.kde.plasmashell", "org.kde.kded6", "org.kde.ActivityManager")
            .all { "\"$it\"" in services }) { "Sid 桌面服务未就绪" }
        DesktopSlots.confirm(applicationContext, slot)
        pendingSlot = null
        if (slot == DesktopSlots.daily(applicationContext) && DesktopClipboard.enabled(this)) {
            val child = runCatching { desktop.clipboard() }.getOrNull()
            main.post {
                if (!stopped && child != null) {
                    clipboard = DesktopClipboard(applicationContext, child) { owner?.focused == true }
                    clipboard?.focus(owner?.focused == true)
                } else if (!stopped) Toast.makeText(this, "剪贴板启动失败", Toast.LENGTH_SHORT).show()
            }
        }
        confirmed = true
        ui {
            status.text = "Plasma 6.8.4 · $W × $H"
            revealDesktop()
        }
    }

    private fun session() {
        if (kwin) {
            ui { status.text = if (plasma) "正在准备 Plasma 6.8.4 会话…" else "正在准备独立的 Debian 13 / KWin 6 会话…" }
            val debug = plasma && DesktopSlots.enabled(this)
            pendingSlot = when {
                !plasma -> null
                debug && intent.getBooleanExtra(DesktopSlots.LEGACY, false) -> null
                debug && intent.hasExtra(DesktopSlots.EXTRA) -> intent.getStringExtra(DesktopSlots.EXTRA)
                debug && intent.hasExtra("candidate") -> null
                else -> DesktopSlots.daily(applicationContext)
            }
            pendingSlot?.let { DesktopSlots.begin(applicationContext, it) }
            val candidate = pendingSlot ?: if (debug) intent.getStringExtra("candidate") else null
            KWinSession(applicationContext, quick, plasma, W, scale120, height = H, candidate = candidate).use { desktop ->
                penSession = desktop
                desktop.run { process, log ->
                    render(process, log, desktop)
                }
            }
            return
        }
        val shell = DebianRuntime.prepare(applicationContext, false)
        val root = File(filesDir, "trixie")
        val runtime = File(root, "run/estoile").apply { mkdirs() }
        Os.chmod(runtime.path, 448) // 0700
        val dir = File(cacheDir, if (zink) "glwindow" else if (dma) "present" else "wayland").apply { mkdirs() }
        val libs = if (zink) ZinkProbe.libraries(applicationContext) else dir
        if (dma && !zink) {
            GpuProbe.extract(this, dir)
            File(dir, "turnip.json").writeText(
                """{"file_format_version":"1.0.0","ICD":{"library_path":"$dir/turnip.so","api_version":"1.4.0"}}""")
        } else if (!dma) for (name in listOf("target", "libwayland-client.so.0", "libffi.so.8")) {
            assets.open("wayland/$name").use { source ->
                File(dir, name).outputStream().use { source.copyTo(it) }
            }
        }
        val program = File(libs, if (zink) "zink-probe" else if (dma) "gpu-probe" else "target")
        check(program.setExecutable(true))
        val lib = File(root, "usr/lib/aarch64-linux-gnu")
        val ld = File(lib, "ld-linux-aarch64.so.1")
        val exec = File(applicationInfo.nativeLibraryDir, "libddexec.so")
        val log = File(dir, "client.log")
        val builder = ProcessBuilder(exec.path, ld.path, ld.path, "--library-path",
            "$libs:$lib:$root/usr/lib", "--argv0", program.name, program.path)
        if (dma) builder.command().add(if (pool) "--pool" else "--wayland")
        builder.directory(dir).redirectErrorStream(true).redirectOutput(log)
        builder.environment().apply {
            clear()
            for (entry in shell.env) put(entry.substringBefore('='), entry.substringAfter('='))
            put("DDNATV_REAL_EXE", program.path)
            if (zink) {
                ZinkProbe.configure(this, libs)
                put("LD_PRELOAD", getValue("LD_PRELOAD") + ":$libs/egl-kgsl.so")
            } else if (dma) put("VK_DRIVER_FILES", "$dir/turnip.json")
            put("PWD", dir.path)
            put("XDG_RUNTIME_DIR", "/run/estoile")
            put("WAYLAND_DISPLAY", "wayland-0")
        }
        ParcelFileDescriptor.open(File("/dev/null"), ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            val bridge = WaylandBridge
            try {
                check(bridge.open("$runtime/wayland-0", W, H, fd.fd) == 0) { "wayland-0" }
                val name = "estoile-${java.util.UUID.randomUUID()}"
                val buffers = mutableListOf<android.hardware.HardwareBuffer>()
                val socket = if (pool) android.net.LocalServerSocket(name) else null
                try {
                    if (pool) builder.environment()["ESTOILE_FRAME_SOCKET"] = name
                    val client = builder.start()
                    try {
                        if (socket != null) {
                            DmaFrame.sendPool(socket, buffers)
                            renderPool(client, log, buffers)
                        } else render(client, log)
                    } finally {
                        client.destroyForcibly().waitFor()
                    }
                } finally {
                    socket?.close()
                    buffers.forEach { it.close() }
                }
            } finally {
                bridge.close()
            }
        }
    }

    private fun renderPool(client: Process, log: File, buffers: List<android.hardware.HardwareBuffer>) {
        var screen: PoolDisplay? = null
        var ready = false
        val deadline = SystemClock.uptimeMillis() + 10000
        try {
            while (!stopped) {
                check(client.isAlive) { log.readText().takeLast(160) }
                check(ready || SystemClock.uptimeMillis() < deadline) { "AHB 首帧超时" }
                if (synchronized(lock) { output == null }) {
                    screen?.close()
                    screen = null
                    Thread.sleep(40)
                    continue
                }
                val frame = WaylandBridge.step(null, SystemClock.uptimeMillis().toInt(), 16)
                if (frame == 0) continue
                check(frame in 2..4) { "AHB slot $frame" }
                synchronized(lock) {
                    val holder = output
                    if (holder != null) {
                        if (refresh || screen == null) {
                            screen?.close()
                            screen = PoolDisplay()
                            screen!!.attach(holder.surface, buffers)
                            refresh = false
                        }
                        screen!!.draw(frame-2, area)
                        if (!ready) {
                            ready = true
                            ui {
                                status.text = "Turnip   /   linux-dmabuf v3   ·   1280 × 800   ·   AHB × 3   ·   EGLImage"
                            }
                        }
                    }
                }
                WaylandBridge.release()
            }
        } finally {
            screen?.close()
        }
    }

    private fun streamDesktop(client: Process, log: File, desktop: KWinSession, screen: PoolDisplay) {
        val pipe = ParcelFileDescriptor.createPipe()
        val tid = android.os.Process.myTid()
        val priority = android.os.Process.getThreadPriority(tid)
        try {
            // The executor is reused by the other desktop modes.
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY) }
            Os.fcntlInt(pipe[1].fileDescriptor, android.system.OsConstants.F_SETFL, android.system.OsConstants.O_NONBLOCK)
            check(WaylandBridge.watchInput(pipe[0].fd) == 0)
            synchronized(wakeLock) { wakeWriter = pipe[1] }
            var bound = -1
            var ready = false
            val deadline = SystemClock.uptimeMillis() + 10000
            while (!stopped) {
                check(client.isAlive) { "exit ${client.exitValue()} · ${log.readText().takeLast(150)}" }
                desktop.tick()
                while (true) (queue.poll() ?: break).invoke()
                val now = SystemClock.uptimeMillis()
                val frame = WaylandBridge.step(null, now.toInt(), 16)
                check(frame >= 0) { "Wayland dispatch" }
                if (!ready) {
                    check(now < deadline) { "首帧超时" }
                    if (frame == 0) continue
                    ready = true
                    desktop.requestSupportInfo()
                    ui { status.text = "Plasma 6.8.4 · Adreno 660 · $W × $H" }
                }
                synchronized(lock) {
                    val holder = output
                    if (holder == null) {
                        if (bound >= 0) screen.setWindow(null)
                        bound = -1
                    } else if (frame == 1 || refresh) {
                        if (bound != generation) {
                            screen.setWindow(holder.surface)
                            bound = generation
                        }
                        val start = System.nanoTime()
                        screen.draw(0, area, holder.surfaceFrame.height() - area.bottom)
                        refresh = false
                        reportFrame(start)
                    }
                }
                if (bound >= 0 && ready) confirmDesktop(desktop)
            }
        } finally {
            runCatching { android.os.Process.setThreadPriority(priority) }
            synchronized(wakeLock) { wakeWriter = null }
            WaylandBridge.watchInput(-1)
            pipe.forEach { it.close() }
        }
    }

    private fun reportFrame(start: Long) {
        val listener = onFrame ?: return
        val end = System.nanoTime()
        listener(end, WaylandBridge.transferNs(), end - start, WaylandBridge.updatedPixels())
    }

    private fun render(client: Process, log: File, desktop: KWinSession? = null) {
        if (stream && desktop != null) {
            PoolDisplay(W, H).use { screen ->
                val attached = runCatching { screen.attach(null, emptyList()) }
                if (attached.isSuccess) return streamDesktop(client, log, desktop, screen)
                Log.w(TAG, "EGL initialization failed, using bitmap", attached.exceptionOrNull())
            }
        }
        var activeUntil = 0L
        val bitmap = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
        check(bitmap.rowBytes == W * 4)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        var frames = 0
        var dispatchNs = 0L
        var canvasNs = 0L
        var ready = false
        val deadline = SystemClock.uptimeMillis() + 10000
        while (!stopped) {
            // Stop dispatching frame callbacks while Android has no output.
            if (dma && ready && synchronized(lock) { output == null }) {
                Thread.sleep(40)
                continue
            }
            check(client.isAlive) { "exit ${client.exitValue()} · ${log.readLines().takeLast(2).joinToString(" ").takeLast(150)}" }
            desktop?.tick()
            while (true) (queue.poll() ?: break).invoke()
            val now = SystemClock.uptimeMillis()
            val start = System.nanoTime()
            val frame = WaylandBridge.step(bitmap, now.toInt(), if (now < activeUntil) 2 else 16)
            check(frame >= 0) { "Wayland dispatch" }
            if (frame == 1) {
                if (zink && !ready) {
                    check(WaylandBridge.bufferType() == 2) { "Zink 未通过 DMA-BUF 提交" }
                    check((bitmap.getPixel(W/2,H/2) and 0xffffff) != 0) { "Zink 首帧为黑色" }
                }
                dispatchNs += System.nanoTime() - start
                activeUntil = now + 200
                if (!ready) {
                    ready = true
                    desktop?.requestSupportInfo()
                    Log.i(TAG, "first frame dma=$dma")
                    ui {
                        status.text = if (plasma) "Plasma 6.8.4 · Adreno 660 · $W × $H"
                            else if (quick) "Debian 13   ·   KWin 6   ·   Qt Quick   ·   1280 × 800"
                            else if (kwin) "KWin 6   ·   wayland-0 → wayland-1   ·   1280 × 800   ·   QPainter   ·   长按此处回放笔迹"
                            else if (zink) "Zink   /   OpenGL   ·   EGL Wayland   ·   1280 × 800   ·   DMA-BUF 复制"
                            else if (dma) "Turnip   /   linux-dmabuf v3   ·   1280 × 800   ·   三缓冲   ·   CPU 复制"
                            else "Debian 13   /   wayland-0   ·   1200 × 750   ·   触摸拖动或移动鼠标   ·   方向键微调   ·   空格居中"
                    }
                }
            }
            check(ready || SystemClock.uptimeMillis() < deadline) { "首帧超时" }
            synchronized(lock) {
                val holder = output
                if (ready && holder != null && (frame == 1 || refresh)) {
                    val drawStart = System.nanoTime()
                    val canvas = holder.lockHardwareCanvas()
                    try {
                        canvas.drawColor(0xff080e19.toInt())
                        canvas.drawBitmap(bitmap, null, area, paint)
                        refresh = false
                    } finally {
                        holder.unlockCanvasAndPost(canvas)
                    }
                    reportFrame(drawStart)
                    if (desktop != null) confirmDesktop(desktop)
                    canvasNs += System.nanoTime() - drawStart
                    if (++frames == 100) {
                        Log.i(TAG, "100 frames: dispatch+copy ${dispatchNs/100000} us, canvas ${canvasNs/100000} us avg")
                        frames = 0
                        dispatchNs = 0
                        canvasNs = 0
                    }
                }
            }
        }
    }
}
