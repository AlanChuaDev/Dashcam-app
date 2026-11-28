package com.alan.dashcam.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 浏览/下载记录仪文件前要先"进入回放模式"，期间每隔几秒发一次心跳，用完再"退出回放"。
 * 多个地方（文件页、下载队列）同时使用时，只有最后一个用完才会真正退出。
 */
object PlaybackSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var users = 0
    private var hb: Job? = null

    suspend fun acquire() {
        mutex.withLock {
            users++
            if (users == 1) {
                try {
                    DashApi.playback("enter")
                } catch (e: Exception) {
                    // 忽略，后面读文件列表时会报告连接问题
                }
                hb = scope.launch {
                    while (isActive) {
                        delay(4000)
                        try {
                            DashApi.playback("heartbeat")
                        } catch (e: Exception) {
                            // 忽略
                        }
                    }
                }
            }
        }
    }

    /** 强制让记录仪退出回放模式（退出 App 时用）：清零计数、停止心跳、发送退出 */
    suspend fun forceExit() {
        mutex.withLock {
            users = 0
            hb?.cancel()
            hb = null
            try {
                DashApi.playback("exit")
            } catch (e: Exception) {
                // 忽略
            }
        }
    }

    fun release() {
        scope.launch {
            mutex.withLock {
                if (users > 0) users--
                if (users == 0) {
                    hb?.cancel()
                    hb = null
                    try {
                        DashApi.playback("exit")
                    } catch (e: Exception) {
                        // 忽略
                    }
                }
            }
        }
    }
}
