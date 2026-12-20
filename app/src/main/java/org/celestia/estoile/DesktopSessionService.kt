package org.celestia.estoile

import android.app.*
import android.content.Intent
import android.os.IBinder

/** The main looper serializes creation, reattachment, and shutdown. */
class DesktopSessionService : Service() {
    companion object {
        private const val CHANNEL = "desktop"
        private var current: SessionEngine? = null
        internal fun busy() = current != null

        internal fun acquire(activity: WaylandActivity): SessionEngine {
            current?.takeUnless { it.stopped }?.let { return it }
            val session = SessionEngine(activity.applicationContext, Intent(activity.intent))
            current = session
            try {
                activity.startForegroundService(Intent(activity, DesktopSessionService::class.java))
            } catch (e: RuntimeException) {
                current = null
                throw e
            }
            return session
        }

        internal fun resume(activity: Activity): Boolean {
            val session = current?.takeUnless { it.stopped } ?: return false
            activity.startActivity(Intent(session.intent).addFlags(
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            return true
        }
    }

    private var running: SessionEngine? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val session = current
        val channel = NotificationChannel(CHANNEL, "Linux 桌面", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open = Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE)
        startForeground(39, Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_desktop)
            .setContentTitle("Celestia-Estoile")
            .setContentText("Plasma 桌面正在运行，点按返回会话")
            .setOngoing(true).setContentIntent(pending).build())
        if (session == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        running = session
        session.start {
            if (current === session) {
                current = null
                running = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running?.stop()
        if (current === running) current = null
        running = null
        super.onDestroy()
    }
}
