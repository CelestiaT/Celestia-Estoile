package org.celestia.estoile

import android.app.Activity
import android.graphics.*
import android.os.Build
import android.os.Bundle
import android.system.Os
import android.system.OsConstants
import android.view.MotionEvent
import android.view.View
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val dp = resources.displayMetrics.density
        val pad = (18 * dp).toInt()
        val row = LinearLayout(this).apply {
            setBackgroundColor(0xff101723.toInt())
            setPadding(pad,pad,pad,pad)
        }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun label(text: String, size: Float) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(0xffd9e7fa.toInt())
            setPadding(0,0,pad,pad / 2)
            panel.addView(this)
        }
        label("Celestia-Estoile", 23f)
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.BOARD
        val page = Os.sysconf(OsConstants._SC_PAGESIZE)
        val kgsl = File("/dev/kgsl-3d0").canRead()
        val vk = packageManager.systemAvailableFeatures.firstOrNull {
            it.name == android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_VERSION
        }?.version?.let { "${it ushr 22}.${(it ushr 12) and 1023}" } ?: "未知"
        label("${Build.MODEL}  ·  $soc  ·  API ${Build.VERSION.SDK_INT}\n页大小 $page B   KGSL 可读 $kgsl   Vulkan $vk",14f)
        val pen = label("M-Pencil   在右侧试写或悬停", 14f)
        val legacy = File(filesDir, "m3/plasma68/.ready").isFile
        fun launchDesktop(slot: String?) {
            val context = this
            val launch = android.content.Intent(context, WaylandActivity::class.java)
                .putExtra("kwin", true).putExtra("plasma", true)
            if (slot != null) launch.putExtra(DesktopSlots.EXTRA, slot)
            else launch.putExtra(DesktopSlots.LEGACY, true)
            if (slot != null && DesktopSlots.interrupted(context, slot)) {
                android.app.AlertDialog.Builder(context)
                    .setTitle("上次软件维护未完成")
                    .setMessage("可先返回并选择另一份 Sid 桌面。要恢复此副本，请在 Ghostty 中运行 sudo apt recover 查看计划。确认只需继续配置后，再运行 sudo apt recover apply。")
                    .setPositiveButton("启动并检查") { _, _ -> startActivity(launch) }
                    .setNegativeButton("返回", null).show()
            } else if (slot != null && DesktopSlots.read(context).booting == slot) {
                android.app.AlertDialog.Builder(context)
                    .setTitle("上次启动未完成")
                    .setMessage("可重试，或返回后在维护与开发测试中选择其他副本。")
                    .setPositiveButton("重试") { _, _ -> startActivity(launch) }
                    .setNegativeButton("返回", null).show()
            } else startActivity(launch)
        }
        val daily = runCatching { DesktopSlots.daily(this) }
        if (daily.isFailure) label("日用系统记录损坏，请使用维护入口", 14f)
        else if (legacy || daily.getOrNull() != null) {
            val slot = daily.getOrNull()
            panel.addView(Button(this).apply {
                tag = "dailyDesktop"
                text = if (slot == null) "Plasma 6.8.4 · 旧版桌面" else "启动桌面 · Debian Sid · Plasma 6.8.4"
                setOnClickListener { launchDesktop(slot) }
            })
            panel.addView(android.widget.CheckBox(this).apply {
                text = "6.8 下次启动使用 Vulkan 绘制 Qt Quick 界面"
                isChecked = PlasmaProfile.vulkan(context)
                setOnCheckedChangeListener { _, checked ->
                    context.getSharedPreferences("plasma", MODE_PRIVATE).edit()
                        .putBoolean("vulkan68", checked).apply()
                }
            })
            panel.addView(android.widget.CheckBox(this).apply {
                text = "6.8 下次启动使用 125% 缩放"
                isChecked = PlasmaProfile.previewScale(context) == 150
                setOnCheckedChangeListener { _, checked ->
                    context.getSharedPreferences("plasma", MODE_PRIVATE).edit()
                        .putBoolean("large68", checked).apply()
                }
            })
        }
        panel.addView(Button(this).apply {
            fun title() {
                val w = PlasmaProfile.width(context)
                text = "桌面分辨率   $w × ${w * 5 / 8}"
            }
            title()
            setOnClickListener {
                val widths = PlasmaProfile.widths
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle("下次启动桌面时使用")
                    .setSingleChoiceItems(widths.map { "$it × ${it * 5 / 8}" }.toTypedArray(),
                        widths.indexOf(PlasmaProfile.width(context))) { dialog, index ->
                        context.getSharedPreferences("plasma", MODE_PRIVATE).edit()
                            .putInt("width", widths[index]).apply()
                        title()
                        dialog.dismiss()
                    }.show()
            }
        })
        val log = label("",14f)
        if (daily.getOrNull() != null) panel.addView(Button(this).apply {
            text = "文件共享"
            setOnClickListener { Sharing.show(this@MainActivity) }
        })
        if (daily.getOrNull() != null) panel.addView(Button(this).apply {
            fun updateLabel() {
                text = "双向文字剪贴板 · " + if (DesktopClipboard.enabled(context)) "已开启" else "已关闭"
            }
            updateLabel()
            setOnClickListener {
                val enable = !DesktopClipboard.enabled(context)
                android.app.AlertDialog.Builder(this@MainActivity)
                    .setTitle(if (enable) "开启双向文字剪贴板？" else "关闭双向文字剪贴板？")
                    .setMessage("下次启动日常桌面生效。桌面在前台时，Android 和 Linux 应用可互相读取复制的文字，进入桌面时会导入 Android 当前文字。剪贴板历史可能保留副本，请勿复制密码等敏感信息。关闭不会清除历史。")
                    .setPositiveButton(if (enable) "开启" else "关闭") { _, _ ->
                        DesktopClipboard.prefs(context).edit().putBoolean("text", enable).apply()
                        updateLabel()
                    }.setNegativeButton("取消", null).show()
            }
        })
        val maintenance = Button(this).apply { text = "维护与开发测试" }
        panel.addView(maintenance)
        val first = panel.childCount
        val run = Button(this).apply { text = "验证 Debian 13 启动" }
        panel.addView(run)
        fun terminal(title: String, admin: Boolean) {
            panel.addView(Button(this).apply {
                text = title
                setOnClickListener {
                    startActivity(android.content.Intent(this@MainActivity, TerminalActivity::class.java)
                        .putExtra("admin", admin))
                }
            })
        }
        terminal("打开 Debian 终端", false)
        terminal("APT 维护终端 · 模拟 root", true)
        val gpu = Button(this).apply { text = "验证 Adreno 660 离屏绘制" }
        val zink = Button(this).apply { text = "Zink · OpenGL" }
        panel.addView(LinearLayout(this).apply {
            addView(gpu, LinearLayout.LayoutParams(0, -2, 1.45f))
            addView(zink, LinearLayout.LayoutParams(0, -2, 1f))
        })
        panel.addView(Button(this).apply {
            text = "启动 Wayland 测试"
            setOnClickListener {
                startActivity(android.content.Intent(this@MainActivity, WaylandActivity::class.java)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        })
        panel.addView(Button(this).apply {
            text = "Turnip · DMA-BUF 动画"
            setOnClickListener {
                startActivity(android.content.Intent(this@MainActivity, WaylandActivity::class.java)
                    .putExtra("dma", true).addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        })
        panel.addView(Button(this).apply {
            text = "Turnip · 共享显存动画"
            setOnClickListener {
                startActivity(android.content.Intent(this@MainActivity, WaylandActivity::class.java)
                    .putExtra("pool", true).addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        })
        panel.addView(Button(this).apply {
            text = "Zink · EGL 窗口"
            setOnClickListener {
                startActivity(android.content.Intent(this@MainActivity, WaylandActivity::class.java)
                    .putExtra("zink", true).addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        })
        panel.addView(Button(this).apply {
            text = "KWin 6 · 嵌套桌面测试"
            setOnClickListener {
                startActivity(android.content.Intent(this@MainActivity, WaylandActivity::class.java)
                    .putExtra("kwin", true).addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        })
        panel.addView(Button(this).apply {
            text = "Qt Quick · 天光"
            setOnClickListener {
                startActivity(android.content.Intent(this@MainActivity, WaylandActivity::class.java)
                    .putExtra("kwin", true).putExtra("quick", true)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        })
        if (DesktopSlots.enabled(this) && File(filesDir, "m4").isDirectory) {
            if (legacy) panel.addView(Button(this).apply {
                text = "旧版 Plasma 6.8 · 单次启动（独立资料）"
                setOnClickListener { launchDesktop(null) }
            })
            panel.addView(Button(this).apply {
                text = "Sid 副本 · 单次启动"
                setOnClickListener {
                    val choices = runCatching { DesktopSlots.choices(context) }.getOrElse {
                        Toast.makeText(context, it.message, Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    android.app.AlertDialog.Builder(context)
                        .setTitle("Sid 独立目录 · 各自保留文件和设置")
                        .setItems(choices.map { it.first }.toTypedArray()) { _, index ->
                            val slot = choices[index].second
                            launchDesktop(slot)
                        }.setNegativeButton("取消", null).show()
                }
            })
        }
        val end = panel.childCount
        fun diagnostics(show: Boolean) {
            for (i in first until end) panel.getChildAt(i).visibility = if (show) View.VISIBLE else View.GONE
            maintenance.text = if (show) "收起维护与开发测试" else "维护与开发测试"
        }
        diagnostics(false)
        maintenance.setOnClickListener { diagnostics(panel.getChildAt(first).visibility != View.VISIBLE) }
        val preview = ImageView(this).apply {
            visibility = View.GONE
            adjustViewBounds = true
            maxHeight = (200 * dp).toInt()
        }
        panel.addView(preview)
        fun graphics(useZink: Boolean) {
            zink.isEnabled = false
            gpu.isEnabled = false
            run.isEnabled = false
            preview.visibility = View.GONE
            log.text = ""
            Thread {
                try {
                    val report: (String) -> Unit = { line -> runOnUiThread { log.append("$line\n") } }
                    val frame = if (useZink) ZinkProbe.run(applicationContext, report)
                        else GpuProbe.run(applicationContext, report)
                    runOnUiThread {
                        preview.setImageBitmap(frame)
                        preview.visibility = View.VISIBLE
                        log.append(if (useZink) "Zink 验证通过" else "GPU 离屏绘制通过")
                    }
                } catch (e: Exception) {
                    runOnUiThread { log.append("失败 · ${e.message}") }
                } finally {
                    runOnUiThread { zink.isEnabled = true; gpu.isEnabled = true; run.isEnabled = true }
                }
            }.start()
        }
        gpu.setOnClickListener { graphics(false) }
        zink.setOnClickListener { graphics(true) }
        run.setOnClickListener {
            zink.isEnabled = false
            run.isEnabled = false
            gpu.isEnabled = false
            preview.visibility = View.GONE
            log.text = ""
            Thread {
                fun report(line: String) = runOnUiThread { log.append("$line\n") }
                try {
                    DebianProbe.run(applicationContext, ::report)
                } catch (e: Exception) {
                    report("失败 · ${e.message}")
                } finally {
                    runOnUiThread { zink.isEnabled = true; run.isEnabled = true; gpu.isEnabled = true }
                }
            }.start()
        }
        row.addView(ScrollView(this).apply { addView(panel) }, LinearLayout.LayoutParams(0,-1,0.45f))
        row.addView(Ink { pen.text = it }, LinearLayout.LayoutParams(0,-1,0.55f))
        setContentView(row)
    }

    private inner class Ink(val report: (String) -> Unit) : View(this@MainActivity) {
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xff83dfcf.toInt()
            strokeCap = Paint.Cap.ROUND
        }
        private var ink: Bitmap? = null
        private var id = -1
        private var x = 0f
        private var y = 0f

        init {
            setBackgroundColor(0xff1e2c40.toInt())
            contentDescription = "手写笔采样区，双指轻触清空"
        }

        override fun onSizeChanged(w: Int,h: Int,oldW: Int,oldH: Int) {
            id = -1
            ink = if (w > 0 && h > 0) Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888) else null
        }

        override fun onDraw(canvas: Canvas) {
            ink?.let { canvas.drawBitmap(it,0f,0f,null) }
        }

        override fun onHoverEvent(event: MotionEvent) = sample(event, true)
        override fun onTouchEvent(event: MotionEvent) = sample(event, false)

        private fun sample(e: MotionEvent, hover: Boolean): Boolean {
            val action = e.actionMasked
            if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_HOVER_EXIT) {
                id = -1
                return true
            }
            val i = (0 until e.pointerCount).firstOrNull {
                e.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS || e.getToolType(it) == MotionEvent.TOOL_TYPE_ERASER
            }
            if (i == null) {
                if (id == -1 && e.pointerCount == 2 && action == MotionEvent.ACTION_POINTER_DOWN &&
                    (0..1).all { e.getToolType(it) == MotionEvent.TOOL_TYPE_FINGER }) {
                    ink?.eraseColor(Color.TRANSPARENT)
                    invalidate()
                }
                return true
            }
            val tilt = Math.toDegrees(e.getAxisValue(MotionEvent.AXIS_TILT,i).toDouble())
            val (tx, ty) = landscapeTilt(tilt.toFloat(), e.getOrientation(i))
            val raw = e.getPressure(i)
            report("压感 %.4f   倾角 %.1f°   历史 %d\n横屏 X %.1f°   Y %.1f°".format(
                raw,tilt,e.historySize,tx,ty))
            if (hover) return true
            val canvas = Canvas(ink ?: return true)
            val pointer = e.getPointerId(i)
            for (h in 0..e.historySize) {
                val current = h == e.historySize
                val px = if (current) e.getX(i) else e.getHistoricalX(i,h)
                val py = if (current) e.getY(i) else e.getHistoricalY(i,h)
                val p = if (current) raw else e.getHistoricalPressure(i,h)
                brush.strokeWidth = (1f + 8f * p.coerceIn(0f,1f)) * resources.displayMetrics.density
                if (id == pointer) canvas.drawLine(x,y,px,py,brush) else canvas.drawPoint(px,py,brush)
                x = px
                y = py
                id = pointer
            }
            if (action == MotionEvent.ACTION_UP || (action == MotionEvent.ACTION_POINTER_UP && e.actionIndex == i)) id = -1
            invalidate()
            return true
        }
    }
}
