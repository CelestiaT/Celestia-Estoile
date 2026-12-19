package org.celestia.estoile

import android.app.Activity
import android.graphics.*
import android.hardware.input.InputManager
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.Os
import android.util.Log
import android.view.*
import android.widget.*
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.math.min

internal object WaylandBridge {
    init {
        System.loadLibrary("ffi")
        System.loadLibrary("wayland-server")
        System.loadLibrary("estoilewayland")
    }
    // server.c owns one display per process. The debug instrumentation and
    // the activity use different threads but must never pump it concurrently.
    private val active = java.util.concurrent.atomic.AtomicBoolean()
    fun exclusive(block: () -> Unit) {
        check(active.compareAndSet(false, true)) { "已有 Wayland 会话在运行，请等待它退出" }
        try {
            block()
        } finally {
            active.set(false)
        }
    }

    external fun tryMaintenanceLock(fd: Int): Int
    external fun open(path: String, width: Int, height: Int, fd: Int, device: Long = 0, scale120: Int = 120): Int
    external fun step(bitmap: Bitmap?, time: Int, timeout: Int): Int
    external fun input(kind: Int, x: Int, y: Int, code: Int, time: Int): Int
    external fun registerSlot(slot: Int, fd: Int): Int
    external fun logicalWidth(): Int
    external fun watchInput(fd: Int): Int
    external fun updatedPixels(): Int
    external fun transferNs(): Long
    external fun swapChannels(): Int
    external fun auditFrames(enable: Boolean): Int
    external fun bufferType(): Int
    external fun release(): Int
    external fun close(): Int
}

class WaylandActivity : Activity(), SurfaceHolder.Callback {
    companion object {
        private const val TAG = "EstoileWayland"
        private val worker = Executors.newSingleThreadExecutor()
    }
    private val plasma by lazy { intent.getBooleanExtra("plasma", false) }
    private val quick by lazy { intent.getBooleanExtra("quick", false) }
    private val kwin by lazy { intent.getBooleanExtra("kwin", false) }
    private val zink by lazy { intent.getBooleanExtra("zink", false) }
    private val pool by lazy { intent.getBooleanExtra("pool", false) }
    private val dma by lazy { zink || pool || intent.getBooleanExtra("dma", false) }
    private val W by lazy { if (plasma) PlasmaProfile.width(this) else if (dma || kwin) 1280 else 1200 }
    private val H by lazy { if (plasma) PlasmaProfile.height(this, W) else W * 5 / 8 }
    private lateinit var controls: LinearLayout
    private var loading: View? = null

    private fun toggleControls() {
        controls.visibility = if (controls.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        syncCapture()
        desktopView.requestFocus()
    }

    private fun revealDesktop() {
        val cover = loading ?: return
        loading = null
        cover.animate().alpha(0f).setDuration(320).withEndAction { cover.visibility = View.GONE }.start()
    }
    @Volatile internal var onFrame: ((Long, Long, Long, Int) -> Unit)? = null
    private val stream by lazy { plasma && !intent.getBooleanExtra("bitmapTest", false) }
    private val wakeLock = Any()
    private var wakeWriter: ParcelFileDescriptor? = null
    private val pulse = byteArrayOf(1)
    private var generation = 0
    private val queue = ConcurrentLinkedQueue<() -> Unit>()
    @Volatile private var penSession: KWinSession? = null
    internal fun onDesktop(action: (KWinSession) -> Unit) {
        enqueue { penSession?.let(action) }
    }
    private val pen = PenInput { bytes -> enqueue { penSession?.writePen(bytes) } }
    private val lock = Any()
    private var output: SurfaceHolder? = null
    private var area = Rect()
    private var refresh = false
    private var finger = -1
    private var buttons = 0
    private val traceMouse by lazy { File(cacheDir, "trace-mouse").exists() }
    private var captureEnabled = true
    private var clipboard: DesktopClipboard? = null
    private var resumed = false
    private var captureToggle: Button? = null
    private var relativeX = 0f
    private var relativeY = 0f
    private val mouseListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = syncCapture()
        override fun onInputDeviceChanged(id: Int) = syncCapture()
        override fun onInputDeviceRemoved(id: Int) {
            updateButtons(0)
            syncCapture()
        }
    }

    private fun syncCapture() {
        if (!plasma) return
        val mouse = InputDevice.getDeviceIds().any { id ->
            val d = InputDevice.getDevice(id)
            // Android changes the device source on capture and notifies the listener.
            d != null && d.isExternal && !d.isVirtual && (d.supportsSource(InputDevice.SOURCE_MOUSE) ||
                d.supportsSource(InputDevice.SOURCE_MOUSE_RELATIVE))
        }
        captureToggle?.visibility = if (mouse) View.VISIBLE else View.GONE
        val want = mouse && captureEnabled && controls.visibility != View.VISIBLE && resumed && hasWindowFocus() && !isInMultiWindowMode
        val decor = window.decorView
        if (want != decor.hasPointerCapture()) {
            if (want) decor.requestPointerCapture() else decor.releasePointerCapture()
        }
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        super.onPointerCaptureChanged(hasCapture)
        captureToggle?.text = if (captureEnabled) "释放鼠标" else "捕获鼠标"
        relativeX = 0f
        relativeY = 0f
        updateButtons(0)
    }

    private var lastX = 0
    private var lastY = 0
    @Volatile private var stopped = false
    private lateinit var status: TextView
    private var keyboard: DesktopKeyboard? = null
    private val hardware = HardwareKeyboard { code, down -> send(if (down) 7 else 8, 0, 0, code) }

    internal lateinit var desktopView: SurfaceView
        private set

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (plasma) immersive()
        // Intercept before ViewGroup forwards captured events to a focused child.
        val column = object : LinearLayout(this) {
            override fun dispatchCapturedPointerEvent(event: MotionEvent): Boolean =
                capturedMouse(event) || super.dispatchCapturedPointerEvent(event)
        }.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xff101723.toInt())
        }
        status = TextView(this).apply { text = "正在启动 Debian Wayland…" }
        val view = SurfaceView(this).also { desktopView = it }
        val keyHeight = (254 * resources.displayMetrics.density).toInt()
        val toggle = Button(this).apply {
            tag = "fallbackKeyboard"
            text = "键盘"
            setOnClickListener {
                val keys = keyboard ?: return@setOnClickListener
                keys.reset()
                keys.visibility = if (keys.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                synchronized(lock) {
                    updateArea(view.width, view.height)
                }
                text = if (keys.visibility == View.VISIBLE) "收起键盘" else "键盘"
            }
        }
        controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(Button(context).apply { text = "返回"; setOnClickListener { finish() } })
            addView(status, LinearLayout.LayoutParams(0, -2, 1f))
            if (plasma) addView(Button(context).apply {
                text = "试笔"
                setOnClickListener {
                    onDesktop { desktop ->
                        val opened = desktop.togglePenTarget()
                        runOnUiThread { text = if (opened) "结束试笔" else "试笔" }
                    }
                }
            })
            if (plasma) addView(Button(context).apply {
                text = "捕获鼠标"
                captureToggle = this
                text = if (captureEnabled) "释放鼠标" else "捕获鼠标"
                setOnClickListener {
                    captureEnabled = !captureEnabled
                    text = if (captureEnabled) "释放鼠标" else "捕获鼠标"
                    syncCapture()
                }
            })
            if (plasma) addView(Button(context).apply {
                text = "输入设备"
                setOnClickListener {
                    onDesktop { desktop ->
                        val enabled = desktop.inputEnabled()
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            var remap = hardware.rightCtrlAsMeta
                            android.app.AlertDialog.Builder(this@WaylandActivity)
                                .setTitle("桌面输入设备")
                                .setMultiChoiceItems(arrayOf("触摸屏", "M-Pencil", "右 Ctrl 作为 Super"), enabled + hardware.rightCtrlAsMeta) { _, i, checked ->
                                    if (i == 2) remap = checked else enabled[i] = checked
                                }
                                .setNeutralButton("全部启用") { _, _ -> onDesktop { it.setInputEnabled(true, true) } }
                                .setPositiveButton("应用") { _, _ ->
                                    hardware.releaseAll()
                                    hardware.rightCtrlAsMeta = remap
                                    getPreferences(MODE_PRIVATE).edit().putBoolean("rightCtrlMeta", remap).apply()
                                    onDesktop { it.setInputEnabled(enabled[0], enabled[1]) }
                                }
                                .setNegativeButton("取消", null).show()
                        }
                    }
                }
            })
            if (plasma) {
                addView(toggle)
                addView(action("收起", true) { toggleControls() })
                visibility = View.GONE
                setPadding(dp(10),dp(8),dp(10),dp(8))
                background = shape(0xfa241e2a, 28)
                isClickable = true
                for (i in 0 until childCount) {
                    val item = getChildAt(i)
                    if (item is Button) {
                        item.surface(0xff413446)
                        item.setTextColor(0xfff8ebf5.toInt())
                        (item.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(6)
                    }
                }
                status.setPadding(dp(10),0,dp(10),0)
            }
        }
        if (!plasma) column.addView(controls)
        if (kwin && !quick && !plasma) status.setOnLongClickListener { pen.replay(area); true }
        view.isFocusableInTouchMode = true
        view.holder.addCallback(this)
        if (!dma) {
            view.setOnTouchListener { _, event -> handle(event) }
            view.setOnHoverListener { _, event -> handle(event) }
        }
        // Keep the Surface's hardware canvas at one size. Some API 31 devices
        // stretch a resized canvas a second time, breaking touch alignment.
        val display = FrameLayout(this)
        if (kwin) {
            // KWin draws the pointer into the desktop. Leave the Android
            // toolbar and keyboard overlay with their normal host cursors.
            view.pointerIcon = PointerIcon.getSystemIcon(this, PointerIcon.TYPE_NULL)
            view.setOnGenericMotionListener { _, event ->
                if (event.isFromSource(InputDevice.SOURCE_MOUSE) && when (event.actionMasked) {
                        MotionEvent.ACTION_SCROLL, MotionEvent.ACTION_BUTTON_PRESS,
                        MotionEvent.ACTION_BUTTON_RELEASE -> true
                        else -> false
                    }) handle(event) else false
            }
        }
        display.addView(view, FrameLayout.LayoutParams(-1, -1))
        column.addView(display, LinearLayout.LayoutParams(-1, 0, 1f))
        if (plasma) {
            keyboard = DesktopKeyboard(this) { code, down ->
                send(if (down) 7 else 8, 0, 0, code)
            }.apply { visibility = View.GONE }
            display.addView(keyboard, FrameLayout.LayoutParams(-1, keyHeight, Gravity.BOTTOM))
            loading = FrameLayout(this).apply {
                addView(wallpaper())
                addView(caption("正在进入 Plasma…    ·    双击左上角打开工具条", 16).apply {
                    gravity = Gravity.CENTER
                    background = shape(0xe5261e30, 30)
                    setPadding(dp(24),dp(14),dp(24),dp(14))
                }, FrameLayout.LayoutParams(-2,-2,Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM).apply {
                    bottomMargin = dp(56)
                })
                isClickable = true
            }
            display.addView(loading)
            controls.tag = "desktopControls"
            display.addView(controls, FrameLayout.LayoutParams(-1,-2,Gravity.TOP).apply {
                setMargins(dp(16),dp(12),dp(16),0)
            })
        }
        setContentView(column)
        if (plasma) {
            hardware.rightCtrlAsMeta = getPreferences(MODE_PRIVATE).getBoolean("rightCtrlMeta", false)
        }
        view.requestFocus()
        worker.execute {
            try {
                WaylandBridge.exclusive { session() }
            } catch (error: Throwable) {
                Log.e(TAG, "session failed", error)
                runOnUiThread {
                    status.text = "Wayland 启动失败 · ${error.message}"
                    if (plasma) {
                        loading?.visibility = View.GONE
                        controls.visibility = View.VISIBLE
                        syncCapture()
                    }
                }
            }
        }
    }

    private fun allowExit(): Boolean {
        val desktop = penSession ?: return true
        return try {
            if (desktop.reserveExit()) true else {
                Toast.makeText(this, "APT 正在维护软件，请完成后再退出", Toast.LENGTH_SHORT).show()
                false
            }
        } catch (error: Exception) {
            Log.e(TAG, "Cannot check APT lock", error)
            Toast.makeText(this, "无法检查 APT 锁，请稍后重试", Toast.LENGTH_SHORT).show()
            false
        }
    }

    @Deprecated("Android 12 back dispatch")
    override fun onBackPressed() {
        if (plasma) toggleControls() else super.onBackPressed()
    }

    override fun finish() {
        if (allowExit()) super.finish()
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (plasma != intent.getBooleanExtra("plasma", false) || quick != intent.getBooleanExtra("quick", false) || kwin != intent.getBooleanExtra("kwin", false) || pool != intent.getBooleanExtra("pool", false) || zink != intent.getBooleanExtra("zink", false) ||
            (!zink && !pool && dma != intent.getBooleanExtra("dma", false))) {
            if (!allowExit()) return
            setIntent(intent)
            recreate()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        synchronized(lock) {
            updateArea(width, height)
            generation++
            output = holder
            Log.i(TAG, "surface $area")
        }
    }
    private fun updateArea(width: Int, height: Int) {
        val reserved = keyboard?.takeIf { it.visibility == View.VISIBLE }?.layoutParams?.height ?: 0
        val available = (height - reserved).coerceAtLeast(1)
        val scale = min(width.toFloat() / W, available.toFloat() / H)
        val w = (W * scale).toInt()
        val h = (H * scale).toInt()
        if (plasma && reserved == 0 && width - w <= 3 && height - h <= 3) {
            area = Rect(0, 0, width, height)
            refresh = true
            return
        }
        val x = (width - w) / 2
        val y = (available - h) / 2
        area = Rect(x, y, x + w, y + h)
        refresh = true
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        synchronized(lock) { output = null }
        Log.i(TAG, "surface destroyed")
    }
    override fun onDestroy() {
        stopped = true
        clipboard?.close()
        super.onDestroy()
    }

    internal fun send(kind: Int, x: Int, y: Int, code: Int = 0) {
        val time = SystemClock.uptimeMillis().toInt()
        enqueue {
            penSession?.input(kind, x, y, code, time) ?: WaylandBridge.input(kind, x, y, code, time)
        }
    }

    private fun enqueue(action: () -> Unit) {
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

    override fun onResume() {
        super.onResume()
        resumed = true
        clipboard?.focus(hasWindowFocus())
        if (plasma) getSystemService(InputManager::class.java).registerInputDeviceListener(mouseListener, null)
        syncCapture()
        if (kwin) getSystemService(InputManager::class.java).registerInputDeviceListener(hardware, null)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && plasma) immersive()
        clipboard?.focus(hasFocus && resumed)
        syncCapture()
        if (!hasFocus) {
            hardware.releaseAll()
            updateButtons(0)
        }
    }

    override fun onPause() {
        resumed = false
        cornerPending = false
        desktopView.removeCallbacks(cornerTimeout)
        clipboard?.focus(false)
        if (plasma) getSystemService(InputManager::class.java).unregisterInputDeviceListener(mouseListener)
        syncCapture()
        if (kwin) getSystemService(InputManager::class.java).unregisterInputDeviceListener(hardware)
        hardware.releaseAll()
        keyboard?.reset()
        pen.leave()
        if (finger >= 0) send(3, 0, 0)
        updateButtons(0)
        finger = -1
        super.onPause()
    }

    // Android may send both DOWN/UP and BUTTON_PRESS/RELEASE for a single click.
    private fun updateButtons(state: Int) {
        val changed = buttons xor state
        for (index in 0..2) {
            val mask = 1 shl index
            if (changed and mask != 0) send(if (state and mask != 0) 5 else 6, lastX, lastY, 272 + index)
        }
        buttons = state
    }

    // SOURCE_MOUSE_RELATIVE uses Android's trackball source class. An unhandled
    // motion can turn into DPAD key events in the framework.
    override fun dispatchTrackballEvent(event: MotionEvent): Boolean =
        capturedMouse(event) || super.dispatchTrackballEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        capturedMouse(event) || super.dispatchGenericMotionEvent(event)

    private fun wheel(event: MotionEvent): Boolean {
        if (traceMouse && event.actionMasked != MotionEvent.ACTION_HOVER_MOVE && event.actionMasked != MotionEvent.ACTION_MOVE)
            Log.i(TAG, "mouse action=${event.actionMasked} source=${event.source} state=${event.buttonState} button=${event.actionButton} wheel=${event.getAxisValue(MotionEvent.AXIS_VSCROLL)}")
        if (event.actionMasked != MotionEvent.ACTION_SCROLL) return false
        // Scroll has no position in relative mode. Preserve the last real motion.
        val vertical = -event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        val horizontal = event.getAxisValue(MotionEvent.AXIS_HSCROLL)
        if (vertical != 0f) send(9, lastX, lastY, (vertical * 2560).toInt())
        if (horizontal != 0f) send(10, lastX, lastY, (horizontal * 2560).toInt())
        return true
    }

    private fun capturedMouse(event: MotionEvent): Boolean {
        if (!plasma || !event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE)) return false
        if (area.isEmpty || wheel(event)) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                // Batched samples are deltas, so each contributes to displacement.
                var dx = event.x
                var dy = event.y
                for (i in 0 until event.historySize) {
                    dx += event.getHistoricalX(i)
                    dy += event.getHistoricalY(i)
                }
                relativeX += dx * W / area.width()
                relativeY += dy * H / area.height()
                lastX = (lastX + relativeX.toInt()).coerceIn(0, W - 1)
                lastY = (lastY + relativeY.toInt()).coerceIn(0, H - 1)
                relativeX -= relativeX.toInt()
                relativeY -= relativeY.toInt()
                send(4, lastX, lastY)
            }
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE,
            MotionEvent.ACTION_CANCEL -> mouseButtons(event)
            // Android also sends DOWN/UP for the first/last button.
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP -> Unit
            else -> return false
        }
        return true
    }

    // Defer only the first finger press in the corner. A drag or long press
    // still reaches Plasma, while double tapping never clicks through a window.
    private var outsideTap = 0L
    private var cornerPending = false
    private var cornerLifted = false
    private var cornerX = 0
    private var cornerY = 0
    private var cornerId = -1
    private val cornerTimeout = Runnable {
        if (cornerPending && resumed) {
            send(0, cornerX, cornerY)
            if (cornerLifted) send(2, cornerX, cornerY) else finger = cornerId
        }
        cornerPending = false
    }

    private fun corner(e: MotionEvent, px: Int, py: Int, x: Int, y: Int): Boolean {
        val inside = px < dp(42) && py < dp(42)
        val action = e.actionMasked
        if (action == MotionEvent.ACTION_DOWN && inside) {
            desktopView.removeCallbacks(cornerTimeout)
            if (cornerPending && cornerLifted) {
                cornerPending = false
                toggleControls()
                return true
            }
            cornerPending = true
            cornerLifted = false
            cornerX = x
            cornerY = y
            cornerId = e.getPointerId(0)
            desktopView.postDelayed(cornerTimeout, ViewConfiguration.getDoubleTapTimeout().toLong())
            return true
        }
        if (!cornerPending) return false
        if (action == MotionEvent.ACTION_CANCEL) cornerPending = false
        if (action == MotionEvent.ACTION_UP && inside) {
            cornerLifted = true
            return true
        }
        if (action == MotionEvent.ACTION_MOVE && inside) return true
        desktopView.removeCallbacks(cornerTimeout)
        cornerTimeout.run()
        return false
    }

    private fun handle(e: MotionEvent): Boolean {
        if (area.isEmpty) return true
        val action = e.actionMasked
        if (kwin) {
            val index = if (action == MotionEvent.ACTION_MOVE)
                (0 until e.pointerCount).firstOrNull { e.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS }
            else e.actionIndex.takeIf { e.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS }
            if (index != null) {
                pen.handle(e, index, area, W, H)
                return true
            }
        }
        if (e.isFromSource(InputDevice.SOURCE_MOUSE) && wheel(e)) return true
        val i = if (action == MotionEvent.ACTION_MOVE && finger >= 0)
            e.findPointerIndex(finger) else e.actionIndex
        if (i < 0) return true
        val px = e.getX(i).toInt()
        val py = e.getY(i).toInt()
        if (!area.contains(px, py) && finger < 0 && buttons == 0) {
            // The fallback keyboard letterboxes the guest, not the host menu.
            if (plasma && e.getToolType(i) == MotionEvent.TOOL_TYPE_FINGER &&
                action == MotionEvent.ACTION_DOWN && px < dp(42) && py < dp(42)) {
                if (e.eventTime - outsideTap in 1..ViewConfiguration.getDoubleTapTimeout().toLong()) {
                    outsideTap = 0
                    toggleControls()
                } else outsideTap = e.eventTime
            }
            return true
        }
        val x = ((px-area.left)*W/area.width()).coerceIn(0, W-1)
        val y = ((py-area.top)*H/area.height()).coerceIn(0, H-1)
        if (e.getToolType(i) == MotionEvent.TOOL_TYPE_FINGER) {
            if (plasma && corner(e, px, py, x, y)) return true
            val id = e.getPointerId(i)
            when (action) {
                MotionEvent.ACTION_DOWN -> { finger = id; send(0, x, y) }
                MotionEvent.ACTION_MOVE -> if (finger == id) send(1, x, y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (finger == id) {
                    finger = -1
                    send(1, x, y)
                    send(2, x, y)
                }
                MotionEvent.ACTION_CANCEL -> { finger = -1; send(3, x, y) }
            }
        } else {
            lastX = x
            lastY = y
            when (action) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> send(4, x, y)
                else -> mouseButtons(e)
            }
        }
        return true
    }

    private fun mouseButtons(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> updateButtons(e.buttonState.takeIf { it != 0 } ?: MotionEvent.BUTTON_PRIMARY)
            MotionEvent.ACTION_BUTTON_PRESS -> updateButtons(e.buttonState or e.actionButton)
            MotionEvent.ACTION_BUTTON_RELEASE -> updateButtons(e.buttonState and e.actionButton.inv())
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> updateButtons(0)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (plasma && event.keyCode == KeyEvent.KEYCODE_MOVE_HOME && hardware.menuChord(event)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) toggleControls()
            return true
        }
        if (kwin) {
            if (traceMouse && event.keyCode in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_META_LEFT, KeyEvent.KEYCODE_META_RIGHT))
                Log.i(TAG, "control key=${event.keyCode} scan=${event.scanCode} source=${event.source} device=${event.deviceId} action=${event.action}")
            if (event.keyCode == KeyEvent.KEYCODE_BACK && (event.isFromSource(InputDevice.SOURCE_MOUSE) ||
                    event.isFromSource(InputDevice.SOURCE_MOUSE_RELATIVE) ||
                    (window.decorView.hasPointerCapture() && event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD &&
                        event.flags and KeyEvent.FLAG_VIRTUAL_HARD_KEY == 0))) {
                val middle = MotionEvent.BUTTON_TERTIARY
                updateButtons(if (event.action == KeyEvent.ACTION_DOWN) buttons or middle else buttons and middle.inv())
                return true
            }
            return hardware.dispatch(event) || super.dispatchKeyEvent(event)
        }
        if (dma) return super.dispatchKeyEvent(event)
        val code = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> 105
            KeyEvent.KEYCODE_DPAD_RIGHT -> 106
            KeyEvent.KEYCODE_DPAD_UP -> 103
            KeyEvent.KEYCODE_DPAD_DOWN -> 108
            KeyEvent.KEYCODE_SPACE -> 57
            else -> return super.dispatchKeyEvent(event)
        }
        send(if (event.action == KeyEvent.ACTION_DOWN) 7 else 8, 0, 0, code)
        return true
    }

    private var pendingSlot: String? = null
    private var firstDesktopFrame = 0L
    private fun confirmDesktop(desktop: KWinSession) {
        if (!desktop.shellRunning()) return
        val slot = pendingSlot
        if (slot == null) {
            if (plasma && loading != null) runOnUiThread { revealDesktop() }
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
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (child == null) android.widget.Toast.makeText(this, "剪贴板启动失败", android.widget.Toast.LENGTH_SHORT).show()
                else clipboard = DesktopClipboard(this, child).also { it.focus(resumed && hasWindowFocus()) }
            }
        }
        runOnUiThread {
            status.text = "Plasma 6.8.4 · $W × $H"
            revealDesktop()
        }
    }

    private fun session() {
        if (kwin) {
            runOnUiThread { status.text = if (plasma) "正在准备 Plasma 6.8.4 会话…" else "正在准备独立的 Debian 13 / KWin 6 会话…" }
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
            KWinSession(applicationContext, quick, plasma, W, candidate = candidate).use { desktop ->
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
                            runOnUiThread {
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
                    runOnUiThread { status.text = "Plasma 6.8.4 · Adreno 660 · $W × $H" }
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
                    runOnUiThread {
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
