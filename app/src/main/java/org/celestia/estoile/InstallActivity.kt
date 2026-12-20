package org.celestia.estoile

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*

class InstallActivity : Activity() {
    private lateinit var screen: FrameLayout
    private var last: Pair<Boolean, InstallService.Status>? = null
    private var starting = false
    private val tick = object : Runnable {
        override fun run() {
            if (!starting || InstallService.busy || InstallService.status.text.isNotEmpty()) {
                starting = false
                val snapshot = InstallService.busy to InstallService.status
                if (last != snapshot) {
                    last = snapshot
                    render(snapshot.first, snapshot.second)
                }
            }
            screen.postDelayed(this, 250)
        }
    }
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        immersive()
        screen = FrameLayout(this).apply {
            addView(wallpaper())
            addView(View(this@InstallActivity).apply { setBackgroundColor(0x65100a18) })
        }
        setContentView(screen)
    }
    override fun onResume() { super.onResume(); tick.run() }
    override fun onPause() { screen.removeCallbacks(tick); super.onPause() }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }
    private fun home() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
        finish()
    }
    @Deprecated("Android 12 back dispatch")
    override fun onBackPressed() {
        if (starting || InstallService.busy) moveTaskToBack(true)
        else if (SystemStore.current(this) != null) home()
        else finish()
    }
    private fun begin(op: String, uri: Uri? = null) {
        if (InstallService.busy || starting) return
        if (DesktopSessionService.busy()) {
            Toast.makeText(this, "请先退出桌面", Toast.LENGTH_SHORT).show()
            return
        }
        starting = true
        last = null
        InstallService.status = InstallService.Status()
        startForegroundService(Intent(this, InstallService::class.java).apply { action = op; data = uri })
    }
    @Suppress("DEPRECATION")
    private fun select(code: Int) {
        val save = code == 2
        val pick = Intent(if (save) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType(if (save) "application/octet-stream" else "*/*")
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
        if (save) pick.putExtra(Intent.EXTRA_TITLE, "Celestia-${System.currentTimeMillis()}.estoilebak")
        startActivityForResult(pick, code)
    }
    @Deprecated("Activity result")
    override fun onActivityResult(code: Int, result: Int, intent: Intent?) {
        super.onActivityResult(code, result, intent)
        if (result != RESULT_OK) return
        val uri = intent?.data ?: return
        if (uri.scheme != "content" || uri.authority == "$packageName.documents") {
            Toast.makeText(this, "请选择 Android 内部存储或 USB 存储中的文件", Toast.LENGTH_LONG).show()
            return
        }
        begin(when(code) { 1 -> InstallService.INSTALL; 2 -> InstallService.EXPORT; 3 -> InstallService.RESTORE; else -> return },uri)
    }
    private fun confirm(title: String, explanation: String, go: () -> Unit) {
        SettingsDialog(this).setTitle(title).setMessage(explanation)
            .setPositiveButton("继续") { _, _ -> go() }.setNegativeButton("取消", null).show()
    }
    private fun render(busy: Boolean, status: InstallService.Status) {
        if (busy) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val slots = SystemStore.slots(this)
        val installed = slots.isNotEmpty()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(32),dp(26),dp(32),dp(26))
            background = shape(0xf5211b26, 32)
        }
        fun line(text: String, size: Int, color: Long = 0xffeadce6) {
            card.addView(caption(text,size,color).apply {
                gravity = Gravity.CENTER
                setPadding(0,dp(5),0,dp(5))
            })
        }
        fun button(text: String, primary: Boolean = false, click: () -> Unit) {
            card.addView(action(text, primary, click), LinearLayout.LayoutParams(-1,-2).apply { topMargin = dp(10) })
        }
        line("CELESTIA-ESTOILE     /     0.30", 13, 0xffffb3c1)
        line(if (busy) status.text else if (installed) "系统维护" else "安装 Linux 桌面", 28)
        line("Debian Sid    ·    Plasma 6.8.4    ·    Adreno 660", 15)
        if (busy) {
            val bar = ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal).apply {
                progressTintList = android.content.res.ColorStateList.valueOf(0xffffb3c1.toInt())
                progress = status.percent
                isIndeterminate = status.percent == 0
            }
            card.addView(bar,LinearLayout.LayoutParams(-1,dp(18)).apply { topMargin = dp(20) })
            val percent = if (status.percent == 0) "" else "${status.percent}%   ·   "
            line(percent + "请勿断开存储设备", 14)
        } else {
            if (status.text.isNotEmpty()) line(status.text, 15, if (status.failed) 0xffffb4ab else 0xffb0e6ce)
            if (installed) {
                val ids = slots.map { it.substringAfter('.') }
                line("当前  " + ids.first() + (ids.getOrNull(1)?.let { "     备用  $it" } ?: ""), 14)
                button("返回登录界面", true) { home() }
            }
            val free = filesDir.usableSpace.toDouble() / (1L shl 30)
            line("可用 %.1f GiB    ·    安装需要 7 GiB".format(free), 14)
            if (!SystemStore.compatible) line("需要 DBY2-W00 指定版本固件", 15, 0xffffb4ab)
            else if (filesDir.usableSpace >= SystemStore.SPACE || SystemStore.partial(this)) {
                line(SystemStore.NAME, 14, 0xffcdbecd)
                button(if (installed) "从本地镜像重新安装" else "选择本地系统镜像", !installed) {
                    if (installed) confirm("安装新的系统副本", "保留当前系统供回退，替换更早的备用系统。两个系统共用 HOME，APT 额外安装的软件不会自动迁移。建议先备份。") { select(1) }
                    else select(1)
                }
            }
            if (installed) {
                if (slots.size == 2) button("切换到备用系统") {
                    confirm("切换系统", "保留当前 HOME。两套系统安装的软件可能不同。") { begin(InstallService.ROLLBACK) }
                }
                button("导出 HOME 备份") {
                    confirm("导出用户文件", "备份未加密，可能含浏览器登录信息和 SSH 私钥。请保存在可信位置。排除缓存、特殊文件和不安全链接。") { select(2) }
                }
                button("从备份恢复 HOME") {
                    confirm("恢复用户文件", "仅导入自己生成的可信备份。将替换整个 HOME，包括设置、文档和用户级软件。恢复后需重新开启 HOME 共享。请先导出当前数据。") { select(3) }
                }
            }
        }
        if (screen.childCount > 2) screen.removeViewAt(2)
        screen.addView(ScrollView(this).apply { addView(card) },FrameLayout.LayoutParams(dp(520), -2, Gravity.CENTER).apply {
            setMargins(dp(20),dp(20),dp(20),dp(20))
        })
    }
}
