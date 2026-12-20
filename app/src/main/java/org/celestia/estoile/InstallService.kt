package org.celestia.estoile

import android.app.*
import android.content.Intent
import android.os.IBinder
import android.util.Log

class InstallService : Service() {
    internal data class Status(val text: String = "", val percent: Int = 0, val failed: Boolean = false)
    companion object {
        internal const val INSTALL = "install"
        internal const val ROLLBACK = "rollback"
        internal const val EXPORT = "export"
        internal const val RESTORE = "restore"
        @Volatile internal var status = Status()
        @Volatile internal var busy = false
            private set
    }
    override fun onBind(intent: Intent?) : IBinder? = null
    override fun onStartCommand(intent: Intent, flags: Int, startId: Int): Int {
        if (busy) return START_NOT_STICKY
        busy = true
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("install", "系统维护", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, InstallActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val notice = Notification.Builder(this, "install").setContentTitle("Celestia-Estoile")
            .setOngoing(true).setOnlyAlertOnce(true).setSmallIcon(R.drawable.ic_desktop).setContentIntent(open)
        status = Status("正在准备")
        startForeground(42, notice.setContentText(status.text).build())
        Thread({
            try {
                check(!DesktopSessionService.busy()) { "请先退出 Linux 桌面" }
                val report: Progress = { text, percent ->
                    if (status.percent != percent || text != status.text) {
                        status = Status(text, percent)
                        nm.notify(42, notice.setContentText(text).setProgress(100, percent, percent == 0).build())
                    }
                }
                val message = when (intent.action) {
                    INSTALL -> { SystemStore.install(this, requireNotNull(intent.data), report); "桌面安装完成" }
                    ROLLBACK -> { SystemStore.rollback(this); "已切换系统" }
                    EXPORT -> { HomeArchive.export(this, requireNotNull(intent.data), report); "用户文件备份完成" }
                    RESTORE -> { HomeArchive.restore(this, requireNotNull(intent.data), report); "用户文件恢复完成" }
                    else -> error("未知操作")
                }
                status = Status(message, 100)
            } catch (e: Exception) {
                Log.e("EstoileInstall", "Operation failed", e)
                val message = if (intent.action == RESTORE && e is java.io.IOException)
                    "无法读取备份，请检查文件完整性和可用空间"
                else e.message?.take(180) ?: "操作失败，请重试"
                status = Status(message, failed = true)
            } finally {
                mainExecutor.execute {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    busy = false
                    stopSelf()
                }
            }
        }, "estoile-install").start()
        return START_NOT_STICKY
    }
}
