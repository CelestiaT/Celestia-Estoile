package org.celestia.estoile

import android.app.Activity
import android.graphics.*
import android.os.Build
import android.os.Bundle
import android.system.Os
import android.system.OsConstants
import android.view.MotionEvent
import android.view.View
import android.view.Gravity
import android.widget.*
import java.io.File

class MainActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (!InstallService.busy) HomeArchive.recover(this)
        if (intent.action == android.content.Intent.ACTION_MAIN && DesktopSessionService.resume(this)) {
            if (!isTaskRoot) finish()
            else showLobbyOnReturn = true
            return
        }
        if (!DesktopSlots.enabled(this) && (SystemStore.current(this) == null || InstallService.busy)) {
            startActivity(android.content.Intent(this, InstallActivity::class.java))
            finish()
            return
        }
        buildLobby(state)
    }

    private var showLobbyOnReturn = false

    override fun onRestart() {
        super.onRestart()
        if (showLobbyOnReturn) {
            showLobbyOnReturn = false
            buildLobby(Bundle())
        }
    }

    private fun buildLobby(state: Bundle?) {
        immersive()
        val dp = resources.displayMetrics.density
        val pad = dp(24)
        val row = LinearLayout(this).apply {
            setBackgroundColor(0xff16121b.toInt())
            setPadding(pad,pad,pad,pad)
        }
        val nav = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        row.addView(nav, LinearLayout.LayoutParams(dp(232), -1))
        val pages = FrameLayout(this).apply { background = shape(0xff241e2a, 28) }
        row.addView(pages, LinearLayout.LayoutParams(0,-1,1f))
        val titles = listOf("桌面显示", "文件与剪贴板", "输入与手写笔", "系统维护")
        val groups = titles.map { title ->
            val items = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(32),pad,dp(32),pad)
                addView(caption(title, 28).apply { setPadding(0,0,0,pad) })
            }
            pages.addView(ScrollView(this).apply { addView(items) })
            items
        }
        var panel = groups[0]
        fun label(text: String, size: Float) = caption(text, size.toInt(), 0xffd9c6d3).apply {
            setPadding(dp(4),dp(8),dp(4),dp(12))
            panel.addView(this)
        }
        label("更改将在下次进入 Plasma 时生效。", 15f)
        val soc = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else Build.BOARD
        val page = Os.sysconf(OsConstants._SC_PAGESIZE)
        val kgsl = File("/dev/kgsl-3d0").canRead()
        val vk = packageManager.systemAvailableFeatures.firstOrNull {
            it.name == android.content.pm.PackageManager.FEATURE_VULKAN_HARDWARE_VERSION
        }?.version?.let { "${it ushr 22}.${(it ushr 12) and 1023}" } ?: "未知"
        label("${Build.MODEL}  ·  $soc  ·  API ${Build.VERSION.SDK_INT}\n页大小 $page B   KGSL 可读 $kgsl   Vulkan $vk",14f)
        panel = groups[2]
        val pen = label("使用 M-Pencil 在下方试写或悬停，双指轻触清空。", 16f)
        panel.addView(Ink { pen.text = it }, LinearLayout.LayoutParams(-1, dp(360)))
        label("触摸屏、笔和键盘映射可在桌面中双击左上角，打开「输入设备」调整。", 15f)
        panel = groups[0]
        val legacy = File(filesDir, "m3/plasma68/.ready").isFile
        fun launchDesktop(slot: String?) {
            if (InstallService.busy || DesktopSessionService.resume(this)) return
            val context = this
            val launch = android.content.Intent(context, WaylandActivity::class.java)
                .putExtra("kwin", true).putExtra("plasma", true)
            fun enter() {
                startActivity(launch)
                overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
            }
            if (slot != null) launch.putExtra(DesktopSlots.EXTRA, slot)
            else launch.putExtra(DesktopSlots.LEGACY, true)
            if (slot != null && DesktopSlots.interrupted(context, slot)) {
                SettingsDialog(context)
                    .setTitle("上次软件维护未完成")
                    .setMessage("可先返回并选择另一份 Sid 桌面。要恢复此副本，请在 Ghostty 中运行 sudo apt recover 查看计划。确认只需继续配置后，再运行 sudo apt recover apply。")
                    .setPositiveButton("启动并检查") { _, _ -> enter() }
                    .setNegativeButton("返回", null).show()
            } else if (slot != null && DesktopSlots.read(context).booting == slot) {
                SettingsDialog(context)
                    .setTitle("上次启动未完成")
                    .setMessage("可重试，或返回后在系统维护中恢复旧系统。")
                    .setPositiveButton("重试") { _, _ -> enter() }
                    .setNegativeButton("返回", null).show()
            } else enter()
        }
        val daily = runCatching { DesktopSlots.daily(this) }
        if (daily.isFailure) label("日用系统记录损坏，请使用维护入口", 14f)
        else if (legacy || daily.getOrNull() != null) {
            panel.addView(android.widget.CheckBox(this).apply {
                text = "使用 Vulkan 绘制 Qt Quick 界面"
                isChecked = PlasmaProfile.vulkan(context)
                setOnCheckedChangeListener { _, checked ->
                    context.getSharedPreferences("plasma", MODE_PRIVATE).edit()
                        .putBoolean("vulkan68", checked).apply()
                }
            })
            panel.addView(android.widget.CheckBox(this).apply {
                text = "Firefox 实验模式 · Zink 与独立刷新调度"
                isChecked = PlasmaProfile.browserExperiment(context)
                setOnCheckedChangeListener { _, checked ->
                    context.getSharedPreferences("plasma", MODE_PRIVATE).edit()
                        .putBoolean("browserExperiment", checked).apply()
                }
            })
            panel.addView(Button(this).apply {
                fun title() { text = "桌面缩放   ${PlasmaProfile.scalePercent(context)}%" }
                title()
                setOnClickListener {
                    val choices = PlasmaProfile.scales
                    val w = PlasmaProfile.width(context)
                    val h = PlasmaProfile.height(context, w)
                    val labels = choices.map { percent ->
                        val logicalW = (w * 100 + percent / 2) / percent
                        val logicalH = (h * 100 + percent / 2) / percent
                        "$percent%     $logicalW × $logicalH"
                    }
                    SettingsDialog(this@MainActivity)
                        .setTitle("桌面缩放")
                        .setMessage("右侧为可用的逻辑分辨率，下次启动桌面时生效。")
                        .setSingleChoiceItems(labels.toTypedArray(),
                            choices.indexOf(PlasmaProfile.scalePercent(context))) { dialog, index ->
                            context.getSharedPreferences("plasma", MODE_PRIVATE).edit()
                                .putInt("scalePercent", choices[index]).apply()
                            title()
                            dialog.dismiss()
                        }.show()
                }
            })
        }
        val resolution = Button(this).apply {
            fun title() {
                val w = PlasmaProfile.width(context)
                text = "桌面分辨率   $w × ${PlasmaProfile.height(context, w)}"
            }
            title()
            setOnClickListener {
                val widths = PlasmaProfile.widths
                SettingsDialog(this@MainActivity)
                    .setTitle("下次启动桌面时使用")
                    .setSingleChoiceItems(widths.map { "$it × ${PlasmaProfile.height(context, it)}" }.toTypedArray(),
                        widths.indexOf(PlasmaProfile.width(context))) { dialog, index ->
                        context.getSharedPreferences("plasma", MODE_PRIVATE).edit()
                            .putInt("width", widths[index]).apply()
                        title()
                        dialog.dismiss()
                    }.show()
            }
        }
        panel.addView(resolution)
        label("全屏工具条", 20f)
        label("用手指双击屏幕左上角、按 Android 返回键或 Ctrl + Alt + Home 展开工具条。点工具条外收起。Android 返回键优先收起备用键盘。退出桌面前请先保存工作。", 15f)
        panel = groups[1]
        label("管理 Android 与 Linux 之间的文件和文字交换。", 15f)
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
                SettingsDialog(this@MainActivity)
                    .setTitle(if (enable) "开启双向文字剪贴板？" else "关闭双向文字剪贴板？")
                    .setMessage("下次启动日常桌面生效。桌面在前台时，Android 和 Linux 应用可互相读取复制的文字，进入桌面时会导入 Android 当前文字。剪贴板历史可能保留副本，请勿复制密码等敏感信息。关闭不会清除历史。")
                    .setPositiveButton(if (enable) "开启" else "关闭") { _, _ ->
                        DesktopClipboard.prefs(context).edit().putBoolean("text", enable).apply()
                        updateLabel()
                    }.setNegativeButton("取消", null).show()
            }
        })
        label("共享权限和剪贴板内容可能被桌面应用读取，按需开启。", 14f)
        panel = groups[3]
        label("本地系统镜像  ·  Debian Sid 20261218  ·  Plasma 6.8.4", 15f)
        panel.addView(Button(this).apply {
            text = "安装、备份与恢复"
            setOnClickListener {
                if (!DesktopSessionService.resume(this@MainActivity))
                    startActivity(android.content.Intent(this@MainActivity, InstallActivity::class.java))
            }
        })
        if (DesktopSlots.enabled(this)) {
            label("root 为应用内的维护入口。下方独立终端使用 Debian 13 测试环境，日用 Sid 请在 Ghostty 中维护。", 15f)
            val log = label("",14f)
            val run = Button(this).apply { text = "验证 Debian 13 启动" }
            panel.addView(run)
            fun terminal(title: String, admin: Boolean) {
                panel.addView(Button(this).apply {
                    text = title
                    setOnClickListener {
                        startActivity(android.content.Intent().setClassName(this@MainActivity, "org.celestia.estoile.TerminalActivity")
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
                        SettingsDialog(context)
                            .setTitle("Sid 独立目录 · 各自保留文件和设置")
                            .setItems(choices.map { it.first }.toTypedArray()) { _, index ->
                                val slot = choices[index].second
                                launchDesktop(slot)
                            }.setNegativeButton("取消", null).show()
                    }
                })
            }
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
        }
        for (group in groups) for (i in 0 until group.childCount) {
            val item = group.getChildAt(i)
            fun style(button: Button) {
                button.isAllCaps = false
                button.typeface = Typeface.create(Typeface.DEFAULT, 600, false)
                button.gravity = Gravity.START or Gravity.CENTER_VERTICAL
                button.surface(0xff382f3e, 16)
                button.setPadding(dp(18),dp(12),dp(18),dp(12))
                button.minHeight = dp(56)
                button.setTextColor(0xfffaeef6.toInt())
                (button.layoutParams as LinearLayout.LayoutParams).apply {
                    bottomMargin = dp(6)
                    marginEnd = dp(4)
                }
            }
            if (item is Button) style(item)
            if (item is LinearLayout) for (j in 0 until item.childCount) style(item.getChildAt(j) as Button)
        }
        val tabs = mutableListOf<TextView>()
        fun select(index: Int) {
            for ((i, tab) in tabs.withIndex()) {
                pages.getChildAt(i).visibility = if (i == index) View.VISIBLE else View.GONE
                tab.surface(if (i == index) 0xff593444 else 0x0016121b)
                tab.setTextColor(if (i == index) 0xffffd9e2.toInt() else 0xffdbcbd6.toInt())
            }
        }
        nav.addView(action("←   用户选择") { leaveSettings() }, LinearLayout.LayoutParams(-1,-2).apply { marginEnd = pad })
        nav.addView(caption("root", 30).apply { setPadding(dp(18),pad,0,dp(18)) })
        for ((i, title) in titles.withIndex()) {
            val tab = action(title) { select(i) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
            tabs.add(tab)
            nav.addView(tab, LinearLayout.LayoutParams(-1,-2).apply { marginEnd = pad; bottomMargin = dp(4) })
        }
        nav.addView(caption("Celestia-Estoile   0.30", 13, 0xffcbbac9).apply {
            gravity = Gravity.BOTTOM
            setPadding(dp(14),0,0,dp(6))
        }, LinearLayout.LayoutParams(-1,0,1f))
        fun open(page: Int) {
            select(page)
            settingsVisible = true
            row.animate().cancel()
            row.alpha = 0f
            row.translationY = dp(16).toFloat()
            row.visibility = View.VISIBLE
            row.animate().alpha(1f).translationY(0f).setDuration(280)
                .setInterpolator(android.view.animation.PathInterpolator(.2f, 0f, 0f, 1f)).start()
            row.requestFocus()
        }
        settings = row
        val screen = lobby({
            val slot = daily.getOrNull()
            if (daily.isFailure || slot == null && !legacy) {
                Toast.makeText(this,"日用桌面未就绪，请检查系统部署",Toast.LENGTH_LONG).show()
                open(3)
            } else launchDesktop(slot)
        }, { open(0) }, listOf(
            "分辨率" to { resolution.performClick(); Unit },
            "文件共享" to { Sharing.show(this); Unit },
            "剪贴板" to { open(1) },
            "试笔" to { open(2) }
        ))
        row.visibility = View.GONE
        row.isClickable = true
        screen.addView(row)
        setContentView(screen)
        if (state == null) splash(screen)
    }

    private lateinit var settings: View
    private var settingsVisible = false
    private fun leaveSettings() {
        if (!settingsVisible) return
        settingsVisible = false
        settings.animate().cancel()
        settings.animate().alpha(0f).translationY(dp(12).toFloat()).setDuration(180)
            .setInterpolator(android.view.animation.PathInterpolator(.4f, 0f, 1f, 1f))
            .withEndAction { settings.visibility = View.GONE }.start()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Deprecated("Android 12 back dispatch")
    override fun onBackPressed() {
        if (settingsVisible) leaveSettings() else super.onBackPressed()
    }

    private inner class Ink(val report: (String) -> Unit) : View(this@MainActivity) {
        private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xffffb3c1.toInt()
            strokeCap = Paint.Cap.ROUND
        }
        private var ink: Bitmap? = null
        private var id = -1
        private var x = 0f
        private var y = 0f

        init {
            setBackgroundColor(0xff16121b.toInt())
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
