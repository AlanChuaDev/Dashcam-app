package com.alan.dashcam.data

import android.app.Service
import android.content.Intent
import android.os.IBinder
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 在「最近任务」里把 App 划掉时，系统会回调 onTaskRemoved，
 * 这里趁机让记录仪退出回放模式，恢复正常录像。
 */
class RestoreService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Thread {
            try {
                runBlocking { withTimeoutOrNull(5000) { PlaybackSession.forceExit() } }
            } catch (e: Exception) {
            }
            stopSelf()
        }.start()
    }
}
