package com.alan.dashcam.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

enum class TState { QUEUED, DOWNLOADING, CONVERTING, DONE, FAILED, CANCELED, PAUSED }

data class DlTask(
    val file: RemoteFile,
    val state: TState = TState.QUEUED,
    val done: Long = 0,
    val total: Long = file.size,
    val speed: Long = 0,
    val note: String = "",
) {
    val active: Boolean get() = state == TState.QUEUED || state == TState.DOWNLOADING || state == TState.CONVERTING
}

/**
 * 下载队列：一个一个下载 → 声音转 AAC → 存到手机相册（Movies/行车记录助手/日期/）。
 * 断线自动重试并断点续传（记录仪支持的话）。
 */
object DownloadEngine {
    private var app: Context? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val running = AtomicBoolean(false)
    private val reasons = ConcurrentHashMap<String, String>()

    @Volatile
    private var current: Pair<String, Job>? = null

    val tasks = MutableStateFlow<List<DlTask>>(emptyList())

    @Volatile
    var busy: Boolean = false
        private set

    @Synchronized
    fun init(ctx: Context) {
        if (app == null) {
            app = ctx.applicationContext
            Saved.init(ctx)
        }
    }

    private fun ctx(): Context = app ?: throw IllegalStateException("DownloadEngine 未初始化")

    private fun partDir(): File {
        val c = ctx()
        val d = c.getExternalFilesDir("parts") ?: File(c.filesDir, "parts")
        d.mkdirs()
        return d
    }

    @Synchronized
    private fun mutate(f: (List<DlTask>) -> List<DlTask>) {
        tasks.value = f(tasks.value)
    }

    private fun update(path: String, f: (DlTask) -> DlTask) {
        mutate { list -> list.map { if (it.file.path == path) f(it) else it } }
    }

    /** 加入队列，返回实际新增的个数 */
    @Synchronized
    fun enqueue(files: List<RemoteFile>): Int {
        val m = tasks.value.toMutableList()
        var added = 0
        for (f in files) {
            val i = m.indexOfFirst { it.file.path == f.path }
            if (i < 0) {
                m.add(DlTask(f))
                added++
            } else if (!m[i].active && m[i].state != TState.DONE) {
                m[i] = DlTask(f)
                added++
            }
        }
        tasks.value = m
        if (added > 0) {
            startService()
            ensureWorker()
        }
        return added
    }

    private fun startService() {
        try {
            val c = ctx()
            ContextCompat.startForegroundService(c, Intent(c, DownloadService::class.java))
        } catch (e: Exception) {
            // 在后台时系统可能不允许；下载仍会继续，只是没有通知栏提示
        }
    }

    private fun ensureWorker() {
        if (running.compareAndSet(false, true)) {
            scope.launch {
                try {
                    loop()
                } finally {
                    running.set(false)
                    if (tasks.value.any { it.state == TState.QUEUED }) ensureWorker()
                }
            }
        }
    }

    private suspend fun loop() {
        busy = true
        PlaybackSession.acquire()
        try {
            while (true) {
                val next = tasks.value.firstOrNull { it.state == TState.QUEUED } ?: break
                val path = next.file.path
                val job = scope.launch { process(path) }
                current = path to job
                job.join()
                current = null
            }
        } finally {
            PlaybackSession.release()
            busy = false
        }
    }

    fun pauseAll() {
        mutate { list ->
            list.map { if (it.state == TState.QUEUED) it.copy(state = TState.PAUSED, note = "已暂停") else it }
        }
        val c = current
        if (c != null) {
            reasons[c.first] = "pause"
            c.second.cancel()
        }
    }

    fun resumeAll() {
        mutate { list ->
            list.map {
                if (it.state == TState.PAUSED || it.state == TState.FAILED) it.copy(state = TState.QUEUED, note = "", speed = 0) else it
            }
        }
        if (tasks.value.any { it.state == TState.QUEUED }) {
            startService()
            ensureWorker()
        }
    }

    fun cancel(path: String) {
        val c = current
        if (c != null && c.first == path) {
            reasons[path] = "cancel"
            c.second.cancel()
        } else {
            mutate { list -> list.filterNot { it.file.path == path } }
            File(partDir(), path.substringAfterLast('/') + ".part").delete()
        }
    }

    fun clearFinished() {
        mutate { list -> list.filter { it.active || it.state == TState.PAUSED } }
    }

    private suspend fun process(path: String) {
        val task = tasks.value.firstOrNull { it.file.path == path } ?: return
        val file = task.file
        update(path) { it.copy(state = TState.DOWNLOADING, note = "", speed = 0) }
        val part = File(partDir(), file.name + ".part")
        try {
            checkSpace(file, part)
            download(file, part)
            val note = finish(file, part)
            update(path) { it.copy(state = TState.DONE, done = it.total, speed = 0, note = note) }
        } catch (e: CancellationException) {
            val why = reasons.remove(path)
            if (why == "cancel") {
                part.delete()
                update(path) { it.copy(state = TState.CANCELED, note = "已取消", speed = 0) }
            } else {
                update(path) { it.copy(state = TState.PAUSED, note = "已暂停", speed = 0) }
            }
            throw e
        } catch (e: Exception) {
            update(path) { it.copy(state = TState.FAILED, note = e.message ?: e.javaClass.simpleName, speed = 0) }
        }
    }

    private fun checkSpace(file: RemoteFile, part: File) {
        val have = if (part.exists()) part.length() else 0L
        val need = (file.size - have) + file.size + 100L * 1024 * 1024
        val free = partDir().usableSpace
        if (free < need) {
            throw IOException("手机存储空间不足（需要约 ${need / 1024 / 1024} MB，剩 ${free / 1024 / 1024} MB）")
        }
    }

    private suspend fun download(file: RemoteFile, part: File) {
        var attempt = 0
        while (true) {
            try {
                downloadOnce(file, part)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                attempt++
                if (attempt >= 5) throw IOException("下载中断：${e.message ?: e.javaClass.simpleName}")
                update(file.path) { it.copy(note = "连接中断，3 秒后重试（$attempt/5）", speed = 0) }
                delay(3000)
            }
        }
    }

    private fun parseRangeTotal(h: String?): Long? {
        // Content-Range: bytes 100-999/1000
        val s = h?.substringAfter('/', "") ?: return null
        return s.trim().toLongOrNull()
    }

    private suspend fun downloadOnce(file: RemoteFile, part: File) {
        var have = if (part.exists()) part.length() else 0L
        val rb = Request.Builder().url(DashApi.BASE + file.path)
        if (have > 0) rb.header("Range", "bytes=$have-")
        val call = DashNet.client(30).newCall(rb.build())
        val job = currentCoroutineContext()[Job]
        val reg = job?.invokeOnCompletion { call.cancel() }
        try {
            call.execute().use { resp ->
                val append: Boolean
                var total: Long
                when (resp.code) {
                    206 -> {
                        append = true
                        val len = resp.body?.contentLength() ?: -1L
                        total = parseRangeTotal(resp.header("Content-Range")) ?: if (len >= 0) have + len else file.size
                    }
                    200 -> {
                        append = false
                        have = 0L
                        val len = resp.body?.contentLength() ?: -1L
                        total = if (len > 0) len else file.size
                    }
                    416 -> return // 本地已经是完整文件
                    else -> throw IOException("记录仪返回 HTTP ${resp.code}")
                }
                val body = resp.body ?: throw IOException("记录仪返回空内容")
                update(file.path) { it.copy(done = have, total = total, note = if (append) "断点续传" else "") }
                FileOutputStream(part, append).use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = have
                    var lastT = SystemClock.elapsedRealtime()
                    var lastBytes = done
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastT >= 500) {
                                val sp = (done - lastBytes) * 1000 / (now - lastT)
                                lastT = now
                                lastBytes = done
                                val d = done
                                update(file.path) { it.copy(done = d, total = total, speed = sp) }
                            }
                        }
                    }
                    if (done < total) throw IOException("文件不完整（$done / $total）")
                    val d = done
                    update(file.path) { it.copy(done = d, total = total, speed = 0) }
                }
            }
        } finally {
            reg?.dispose()
        }
    }

    /** 声音转换 + 保存到相册，返回结果说明 */
    private suspend fun finish(file: RemoteFile, part: File): String {
        update(file.path) { it.copy(state = TState.CONVERTING, note = "正在处理声音…", speed = 0) }
        val resolver = ctx().contentResolver
        val collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val rel = "Movies/行车记录助手/${file.time.toLocalDate()}"
        val takenMs = file.time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val displayName = file.name.substringBeforeLast('.') + ".mp4"

        fun newRow(): Uri {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
                put(MediaStore.MediaColumns.RELATIVE_PATH, rel)
                put(MediaStore.Video.Media.DATE_TAKEN, takenMs)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            return resolver.insert(collection, v) ?: throw IOException("无法在相册里创建文件")
        }

        val ctxJob = currentCoroutineContext()[Job]
        val info = try {
            Mp4Probe.readAudio(part)
        } catch (e: Exception) {
            null
        }
        var uri = newRow()
        var converted = false
        var note = "已保存"
        if (info != null && info.isMsIma) {
            try {
                val pfd = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("无法打开输出文件")
                pfd.use {
                    AudioFix.convert(
                        src = part,
                        info = info,
                        outFd = it.fileDescriptor,
                        onProgress = { pct ->
                            update(file.path) { t -> t.copy(note = "正在处理声音 $pct%") }
                        },
                        cancelled = { ctxJob?.isActive == false },
                    )
                }
                converted = true
                note = "已保存 · 声音已转为通用格式"
            } catch (e: CancellationException) {
                resolver.delete(uri, null, null)
                throw e
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                uri = newRow()
                note = "已保存 · 声音转换失败，保存了原文件（${e.message ?: e.javaClass.simpleName}）"
            }
        } else if (info != null) {
            note = "已保存 · 声音格式无需转换"
        } else {
            note = "已保存 · 视频没有声音轨"
        }
        if (!converted) {
            val out = resolver.openOutputStream(uri, "w") ?: throw IOException("无法写入相册文件")
            out.use { o -> part.inputStream().use { it.copyTo(o, 256 * 1024) } }
        }
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        resolver.update(uri, done, null, null)
        part.delete()
        Saved.add(file.name)
        return note
    }
}
