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
    external fun input(kind: Int, x: Int, y: Int, code: Int, time: Int, endFrame: Boolean = true): Int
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
    }
    private val plasma by lazy { intent.getBooleanExtra("plasma", false) }
    private val quick by lazy { intent.getBooleanExtra("quick", false) }
    private val kwin by lazy { intent.getBooleanExtra("kwin", false) }
    private val zink by lazy { intent.getBooleanExtra("zink", false) }
    private val pool by lazy { intent.getBooleanExtra("pool", false) }
    private val dma by lazy { zink || pool || intent.getBooleanExtra("dma", false) }
    private lateinit var engine: SessionEngine
    private val W get() = engine.W
    private val H get() = engine.H
    private val area get() = engine.area
    internal var onFrame: ((Long, Long, Long, Int) -> Unit)?
        get() = engine.onFrame
        set(value) { engine.onFrame = value }

    private lateinit var controls: LinearLayout
    private var loading: View? = null

    private fun toggleControls() {
        controls.visibility = if (controls.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        syncCapture()
        desktopView.requestFocus()
    }

    internal fun revealDesktop() {
        val cover = loading ?: return
        loading = null
        cover.animate().alpha(0f).setDuration(320).withEndAction { cover.visibility = View.GONE }.start()
    }
    internal fun onDesktop(action: (KWinSession) -> Unit) {
        engine.enqueue { engine.penSession?.let(action) }
    }
    private val pen = PenInput { bytes -> engine.enqueue { engine.penSession?.writePen(bytes) } }
    private var fingers = 0 // Android pointer IDs are in 0..31
    private var buttons = 0
    private val traceMouse by lazy { File(cacheDir, "trace-mouse").exists() }
    internal val focused get() = resumed && hasWindowFocus()
    private var resumed = false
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
        val want = mouse && controls.visibility != View.VISIBLE && keyboard?.isShown != true &&
            resumed && hasWindowFocus() && !isInMultiWindowMode
        val decor = window.decorView
        if (want != decor.hasPointerCapture()) {
            if (want) decor.requestPointerCapture() else decor.releasePointerCapture()
        }
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        super.onPointerCaptureChanged(hasCapture)
        relativeX = 0f
        relativeY = 0f
        updateButtons(0)
    }

    private var lastX = 0
    private var lastY = 0
    internal lateinit var status: TextView
    private var keyboard: DesktopKeyboard? = null
    // The physical and on-screen keyboards share one Wayland seat.
    private val keyOwners = mutableMapOf<Int, Int>()
    private fun seatKey(code: Int, down: Boolean) {
        val count = keyOwners[code] ?: 0
        if (down) {
            keyOwners[code] = count + 1
            if (count == 0) send(7, 0, 0, code)
        } else if (count == 1) {
            keyOwners.remove(code)
            send(8, 0, 0, code)
        } else if (count > 1) keyOwners[code] = count - 1
    }
    private val hardware = HardwareKeyboard(::seatKey)

    internal lateinit var desktopView: SurfaceView
        private set

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        engine = if (plasma) DesktopSessionService.acquire(this) else SessionEngine(applicationContext, intent)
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
        val keyHeight = min(dp(312), resources.displayMetrics.heightPixels / 2)
        val toggle = Button(this).apply {
            tag = "fallbackKeyboard"
            text = "键盘"
            setOnClickListener {
                val keys = keyboard ?: return@setOnClickListener
                keys.reset()
                keys.visibility = if (keys.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                synchronized(engine.lock) {
                    updateArea(view.width, view.height)
                }
                text = if (keys.visibility == View.VISIBLE) "收起键盘" else "键盘"
                if (controls.isShown) toggleControls() else syncCapture()
            }
        }
        controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            if (!plasma) addView(Button(context).apply { text = "返回"; setOnClickListener { finish() } })
            if (!plasma) addView(status, LinearLayout.LayoutParams(0, -2, 1f))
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
                text = "输入设备"
                setOnClickListener {
                    onDesktop { desktop ->
                        val enabled = desktop.inputEnabled()
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            var remap = hardware.rightCtrlAsMeta
                            SettingsDialog(this@WaylandActivity)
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
                addView(action("返回", true) {
                    exitDialog = SettingsDialog(this@WaylandActivity)
                        .setTitle("结束桌面会话？")
                        .setMessage("所有 Linux 应用将关闭，未保存的修改可能丢失。若要保留会话，请取消并切换到 Android 主屏幕。")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("结束桌面") { _, _ -> finish() }.show().apply {
                            setOnDismissListener { exitDialog = null }
                        }
                }.apply { tag = "exitDesktop" })
                visibility = View.GONE
                setPadding(dp(10),dp(8),dp(10),dp(8))
                background = shape(0xfa241e2a, 28)
                isClickable = true
                for (i in 0 until childCount) {
                    val item = getChildAt(i)
                    if (item is Button) {
                        item.typeface = Typeface.DEFAULT_BOLD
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
            keyboard = DesktopKeyboard(this, ::seatKey).apply { visibility = View.GONE }
            display.addView(keyboard, FrameLayout.LayoutParams(-1, keyHeight, Gravity.BOTTOM))
            loading = FrameLayout(this).apply {
                addView(wallpaper())
                addView(View(context).apply {
                    background = android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                        intArrayOf(0xed140f19.toInt(), 0xa6140f19.toInt(), 0x00140f19))
                }, FrameLayout.LayoutParams(-1, dp(280), Gravity.BOTTOM))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(ProgressBar(context).apply {
                        contentDescription = "正在进入 Plasma"
                        indeterminateTintList = android.content.res.ColorStateList.valueOf(0xffffb3c1.toInt())
                    }, LinearLayout.LayoutParams(dp(44), dp(44)))
                    addView(caption("双击左上角打开工具条", 16).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, dp(16), 0, 0)
                    }, LinearLayout.LayoutParams(-2, -2))
                }, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                    bottomMargin = dp(56)
                })
                isClickable = true
            }
            display.addView(loading)
            controls.tag = "desktopControls"
            display.addView(controls, FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                setMargins(dp(16),dp(12),dp(16),0)
            })
        }
        setContentView(column)
        if (plasma) {
            hardware.rightCtrlAsMeta = getPreferences(MODE_PRIVATE).getBoolean("rightCtrlMeta", false)
        }
        view.requestFocus()
        engine.attach(this)
        if (!plasma) engine.start {}
    }

    internal fun failed(message: String) {
        status.text = "Wayland 启动失败 · $message"
        if (plasma) SettingsDialog(this).setTitle("桌面启动失败").setMessage(message)
            .setPositiveButton("返回") { _, _ -> finish() }.show()
        if (plasma) {
            loading?.visibility = View.GONE
            controls.visibility = View.VISIBLE
            syncCapture()
        }
    }

    private fun allowExit(): Boolean {
        val desktop = engine.penSession ?: return true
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

    internal var exitDialog: android.app.Dialog? = null
        private set
    private var dismissGesture = false

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val bounds = Rect()
            dismissGesture = plasma && controls.isShown && controls.getGlobalVisibleRect(bounds) &&
                !bounds.contains(event.rawX.toInt(), event.rawY.toInt())
            if (dismissGesture) toggleControls()
        }
        // Swallow the whole gesture, including stylus and mouse releases.
        if (dismissGesture) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
                dismissGesture = false
            return true
        }
        return super.dispatchTouchEvent(event)
    }

    @Deprecated("Android 12 back dispatch")
    override fun onBackPressed() {
        when {
            !plasma -> super.onBackPressed()
            keyboard?.isShown == true -> controls.findViewWithTag<View>("fallbackKeyboard").performClick()
            else -> toggleControls()
        }
    }

    override fun finish() {
        if (!::engine.isInitialized || allowExit()) {
            if (::engine.isInitialized) engine.stop()
            super.finish()
            if (plasma) overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (plasma != intent.getBooleanExtra("plasma", false) || quick != intent.getBooleanExtra("quick", false) || kwin != intent.getBooleanExtra("kwin", false) || pool != intent.getBooleanExtra("pool", false) || zink != intent.getBooleanExtra("zink", false) ||
            (!zink && !pool && dma != intent.getBooleanExtra("dma", false))) {
            if (!allowExit()) return
            engine.stop()
            setIntent(intent)
            recreate()
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        synchronized(engine.lock) {
            updateArea(width, height)
            engine.generation++
            engine.output = holder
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
            engine.area = Rect(0, 0, width, height)
            engine.refresh = true
            return
        }
        val x = (width - w) / 2
        val y = (available - h) / 2
        engine.area = Rect(x, y, x + w, y + h)
        engine.refresh = true
    }
    override fun surfaceDestroyed(holder: SurfaceHolder) {
        synchronized(engine.lock) { if (engine.output === holder) engine.output = null }
        Log.i(TAG, "surface destroyed")
    }
    override fun onDestroy() {
        engine.detach(this)
        if (!plasma) engine.stop()
        super.onDestroy()
    }

    internal fun send(kind: Int, x: Int, y: Int, code: Int = 0) {
        val time = SystemClock.uptimeMillis().toInt()
        engine.enqueue {
            engine.penSession?.input(kind, x, y, code, time) ?: WaylandBridge.input(kind, x, y, code, time)
        }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        engine.focus(this, hasWindowFocus())
        if (plasma) getSystemService(InputManager::class.java).registerInputDeviceListener(mouseListener, null)
        syncCapture()
        if (kwin) getSystemService(InputManager::class.java).registerInputDeviceListener(hardware, null)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && plasma) immersive()
        engine.focus(this, hasFocus && resumed)
        syncCapture()
        if (!hasFocus) {
            cancelFingers()
            keyboard?.reset()
            hardware.releaseAll()
            updateButtons(0)
        }
    }

    override fun onPause() {
        resumed = false
        cancelFingers()
        engine.focus(this, false)
        if (plasma) getSystemService(InputManager::class.java).unregisterInputDeviceListener(mouseListener)
        syncCapture()
        if (kwin) getSystemService(InputManager::class.java).unregisterInputDeviceListener(hardware)
        hardware.releaseAll()
        keyboard?.reset()
        pen.leave()
        updateButtons(0)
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
            send(0, cornerX, cornerY, cornerId)
            if (cornerLifted) send(2, cornerX, cornerY, cornerId) else fingers = 1 shl cornerId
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
        if (action == MotionEvent.ACTION_DOWN) {
            desktopView.removeCallbacks(cornerTimeout)
            cornerTimeout.run()
            return false
        }
        if (action == MotionEvent.ACTION_UP && inside) {
            cornerLifted = true
            return true
        }
        if (action == MotionEvent.ACTION_MOVE && inside) return true
        desktopView.removeCallbacks(cornerTimeout)
        cornerTimeout.run()
        return false
    }

    private fun cancelFingers() {
        cornerPending = false
        desktopView.removeCallbacks(cornerTimeout)
        if (fingers != 0) send(3, 0, 0)
        fingers = 0
    }

    // Snapshot one Android sample before the framework recycles it. Submit all
    // contacts in one engine task and end the wl_touch frame only once.
    private fun moveFingers(e: MotionEvent) {
        val points = IntArray(e.pointerCount * 3)
        var n = 0
        for (i in 0 until e.pointerCount) {
            val id = e.getPointerId(i)
            if (fingers and (1 shl id) == 0) continue
            points[n++] = id
            points[n++] = ((e.getX(i).toInt() - area.left) * W / area.width()).coerceIn(0, W-1)
            points[n++] = ((e.getY(i).toInt() - area.top) * H / area.height()).coerceIn(0, H-1)
        }
        if (n == 0) return
        val time = e.eventTime.toInt()
        engine.enqueue {
            val session = engine.penSession
            for (i in 0 until n step 3) {
                val last = i + 3 == n
                session?.input(1, points[i+1], points[i+2], points[i], time, last)
                    ?: WaylandBridge.input(1, points[i+1], points[i+2], points[i], time, last)
            }
        }
    }

    private fun handle(e: MotionEvent): Boolean {
        val action = e.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            cancelFingers()
            pen.leave()
            updateButtons(0)
            return true
        }
        if (area.isEmpty) return true
        if (kwin) {
            val index = if (action == MotionEvent.ACTION_MOVE)
                (0 until e.pointerCount).firstOrNull { e.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS }
            else e.actionIndex.takeIf { e.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS }
            if (index != null) {
                pen.handle(e, index, area, W, H)
                if (action != MotionEvent.ACTION_MOVE || fingers == 0) return true
            }
        }
        if (e.isFromSource(InputDevice.SOURCE_MOUSE) && wheel(e)) return true
        if (action == MotionEvent.ACTION_MOVE && fingers != 0) {
            moveFingers(e)
            return true
        }
        val i = e.actionIndex
        val px = e.getX(i).toInt()
        val py = e.getY(i).toInt()
        if (!area.contains(px, py) && fingers == 0 && !cornerPending && buttons == 0) {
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
            val bit = 1 shl id
            when (action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    if (!area.contains(px, py) || fingers and bit != 0) return true
                    fingers = fingers or bit
                    send(0, x, y, id)
                }
                MotionEvent.ACTION_MOVE -> moveFingers(e)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> if (fingers and bit != 0) {
                    fingers = fingers and bit.inv()
                    send(1, x, y, id)
                    send(2, x, y, id)
                }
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
                    (keyboard?.isShown != true && window.decorView.hasPointerCapture() &&
                        event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD &&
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

}
