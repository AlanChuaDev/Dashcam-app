package com.alan.dashcam.data

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import com.alan.dashcam.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 前台服务：只负责保持进程存活并在通知栏显示进度，真正的下载在 DownloadEngine 里 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannel()
        startForeground(NOTIF_ID, build("准备下载…", 0, 0, true), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        if (job == null) {
            job = scope.launch {
                DownloadEngine.tasks.collect { list ->
                    val active = list.filter { it.active }
                    if (active.isEmpty()) {
                        stopForeground(STOP_FOREGROUND_REMOVE)
                        stopSelf()
                    } else {
                        val total = active.sumOf { it.total }
                        val done = active.sumOf { it.done }
                        val cur = active.firstOrNull { it.state != TState.QUEUED } ?: active.first()
                        val title = "下载中 · 剩 ${active.size} 个"
                        val text = if (cur.speed > 0) "${cur.file.name}  ${speedText(cur.speed)}" else cur.file.name
                        val max = 1000
                        val prog = if (total > 0) (done * max / total).toInt() else 0
                        notify(build(title, max, prog, false, text))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun speedText(bps: Long): String = String.format("%.1f MB/s", bps / 1024.0 / 1024.0)

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "下载进度", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun build(title: String, max: Int, progress: Int, indeterminate: Boolean, text: String = ""): Notification {
        val pi = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pi)
            .setProgress(max, progress, indeterminate)
            .build()
    }

    private fun notify(n: Notification) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, n)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "download"
        private const val NOTIF_ID = 1
    }
}
