package com.alan.dashcam

import android.app.Application
import android.content.ContentUris
import android.net.Uri
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.alan.dashcam.data.DashApi
import com.alan.dashcam.data.DashNet
import com.alan.dashcam.data.DownloadEngine
import com.alan.dashcam.data.Kind
import com.alan.dashcam.data.PlaybackSession
import com.alan.dashcam.data.RemoteFile
import com.alan.dashcam.data.Saved
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.abs

data class DashState(
    val connected: Boolean = false,
    val busy: Boolean = true,
    val msg: String = "正在查找记录仪…",
    val fw: String = "",
    val sd: String = "",
    val recording: Boolean? = null,
    val clockText: String = "",
    val clockChanged: Boolean = false,
)

data class SavedVideo(
    val uri: Uri,
    val name: String,
    val size: Long,
    val takenMs: Long,
    val folder: String,
)

const val PAGE = 30

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app.applicationContext

    private val _dash = MutableStateFlow(DashState())
    val dash: StateFlow<DashState> = _dash

    val normal = MutableStateFlow<List<RemoteFile>>(emptyList())
    val event = MutableStateFlow<List<RemoteFile>>(emptyList())
    val moreNormal = MutableStateFlow(false)
    val moreEvent = MutableStateFlow(false)
    val listBusy = MutableStateFlow(false)
    val listError = MutableStateFlow<String?>(null)
    val selected = MutableStateFlow<Set<String>>(emptySet())
    val saved = MutableStateFlow<List<SavedVideo>>(emptyList())
    val diagLog = MutableStateFlow("")
    val menu = MutableStateFlow<Map<String, String>>(emptyMap())

    val toasts = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val navigate = MutableSharedFlow<Int>(extraBufferCapacity = 4)

    private var connecting = false
    private var wantFiles = false
    private var acquired = false
    private val sessionLock = Mutex()
    private val timeFmt = DateTimeFormatter.ofPattern("yyyy.MM.dd HH:mm:ss")

    init {
        DownloadEngine.init(app)
        DashNet.start(app)
        viewModelScope.launch {
            var tick = 0
            while (true) {
                if (!_dash.value.connected) {
                    connect()
                } else if (!DownloadEngine.busy && !wantFiles && tick % 3 == 0) {
                    pollStatus()
                }
                tick++
                delay(5000)
            }
        }
        refreshSaved()
    }

    private fun toast(s: String) {
        toasts.tryEmit(s)
    }

    // ---------- 连接 + 自动校时 ----------

    fun connect() {
        if (connecting) return
        connecting = true
        viewModelScope.launch {
            try {
                doConnect()
            } finally {
                connecting = false
            }
        }
    }

    private fun reason(e: Exception): String = when (e) {
        is java.net.SocketTimeoutException -> "记录仪没有响应"
        is java.net.ConnectException -> "连不上记录仪"
        is IOException -> e.message ?: "网络错误"
        else -> e.message ?: e.javaClass.simpleName
    }

    private suspend fun doConnect() {
        _dash.update { it.copy(busy = true, msg = "正在连接记录仪…") }
        try {
            try {
                DashApi.playback("exit")
            } catch (e: Exception) {
                // 没进入过回放时可能报错，忽略
            }
            val before = DashApi.readClock()
            val now = LocalDateTime.now()
            val diff = abs(Duration.between(before, now).seconds)
            var changed = false
            var clockText = "时间正确 · ${before.format(timeFmt)}"
            if (diff > 5) {
                DashApi.setClock(now)
                changed = true
                clockText = "已自动校时 · ${now.format(timeFmt)}（原来是 ${before.format(timeFmt)}）"
            }
            val menu = try {
                DashApi.menu()
            } catch (e: Exception) {
                emptyMap()
            }
            val st = try {
                DashApi.status()
            } catch (e: Exception) {
                emptyMap()
            }
            _dash.value = DashState(
                connected = true,
                busy = false,
                msg = "已连接",
                fw = menu["Camera.Menu.FWversion"] ?: "",
                sd = menu["Camera.Menu.SD0"] ?: "",
                recording = st["Camera.Preview.MJPEG.status.record"]?.let { it == "Recording" },
                clockText = clockText,
                clockChanged = changed,
            )
            syncFilesSession()
        } catch (e: Exception) {
            _dash.value = DashState(connected = false, busy = false, msg = reason(e))
        }
    }

    private suspend fun pollStatus() {
        try {
            val st = DashApi.status()
            _dash.update { it.copy(recording = st["Camera.Preview.MJPEG.status.record"]?.let { r -> r == "Recording" }) }
        } catch (e: Exception) {
            markOffline(e)
        }
    }

    private fun markOffline(e: Exception) {
        _dash.value = DashState(connected = false, busy = false, msg = reason(e))
    }

    fun wifiOff() {
        viewModelScope.launch {
            try {
                DashApi.wifiOff()
                toast("已发送关闭指令，记录仪 Wi-Fi 会断开")
            } catch (e: Exception) {
                toast("没有发送成功：${reason(e)}")
            }
            markOffline(IOException("记录仪 Wi-Fi 已关闭"))
        }
    }

    // ---------- 文件列表 ----------

    /** 文件页是否可见：可见时进入回放模式并读取列表，离开后退出回放 */
    fun filesVisible(v: Boolean) {
        wantFiles = v
        viewModelScope.launch {
            try {
                syncFilesSession()
            } catch (e: Exception) {
                listError.value = "进入文件页失败：${reason(e)}"
            }
        }
    }

    private suspend fun syncFilesSession() {
        var refresh = false
        sessionLock.withLock {
            val want = wantFiles && _dash.value.connected
            if (want && !acquired) {
                PlaybackSession.acquire()
                acquired = true
                refresh = true
            } else if (!want && acquired) {
                acquired = false
                PlaybackSession.release()
            }
        }
        if (refresh) loadFresh()
    }

    fun refreshLists() {
        viewModelScope.launch { loadFresh() }
    }

    private suspend fun loadFresh() {
        if (listBusy.value) return
        listBusy.value = true
        listError.value = null
        try {
            try {
                val st = DashApi.status()
                _dash.update { it.copy(recording = st["Camera.Preview.MJPEG.status.record"]?.let { r -> r == "Recording" }) }
            } catch (e: Exception) {
                // 状态读不到不影响列表
            }
            val n = DashApi.list(Kind.NORMAL, 0)
            normal.value = n
            moreNormal.value = n.size >= PAGE
            val ev = DashApi.list(Kind.EVENT, 0)
            event.value = ev
            moreEvent.value = ev.size >= PAGE
            checkNewEvents(ev)
        } catch (e: Exception) {
            listError.value = "读取文件列表失败：${reason(e)}"
            if (e is IOException) markOffline(e)
        } finally {
            listBusy.value = false
        }
    }

    private fun checkNewEvents(ev: List<RemoteFile>) {
        val sp = ctx.getSharedPreferences("seen", android.content.Context.MODE_PRIVATE)
        val seen = sp.getStringSet("events", null)
        val now = ev.map { it.name }.toSet()
        if (seen != null) {
            val fresh = now - seen
            if (fresh.isNotEmpty()) notifyEvents(fresh.size)
        }
        sp.edit().putStringSet("events", (seen ?: emptySet()) + now).apply()
    }

    private fun notifyEvents(n: Int) {
        toast("发现 $n 个新的事件锁定视频")
        try {
            val nm = ctx.getSystemService(android.app.NotificationManager::class.java)
            nm.createNotificationChannel(
                android.app.NotificationChannel("alerts", "事件提醒", android.app.NotificationManager.IMPORTANCE_DEFAULT),
            )
            val pi = android.app.PendingIntent.getActivity(
                ctx, 1, android.content.Intent(ctx, MainActivity::class.java),
                android.app.PendingIntent.FLAG_IMMUTABLE,
            )
            val nt = android.app.Notification.Builder(ctx, "alerts")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("记录仪有新的事件锁定视频")
                .setContentText("新增 $n 个，打开应用查看")
                .setContentIntent(pi).setAutoCancel(true).build()
            nm.notify(2, nt)
        } catch (e: Exception) {
        }
    }

    fun loadMore(kind: Kind) {
        viewModelScope.launch {
            if (listBusy.value) return@launch
            listBusy.value = true
            try {
                if (kind == Kind.NORMAL) {
                    val more = DashApi.list(kind, normal.value.size)
                    normal.value = (normal.value + more).distinctBy { it.path }
                    moreNormal.value = more.size >= PAGE
                } else {
                    val more = DashApi.list(kind, event.value.size)
                    event.value = (event.value + more).distinctBy { it.path }
                    moreEvent.value = more.size >= PAGE
                }
            } catch (e: Exception) {
                listError.value = "读取更多失败：${reason(e)}"
            } finally {
                listBusy.value = false
            }
        }
    }

    fun toggle(path: String) {
        selected.update { if (path in it) it - path else it + path }
    }

    fun setSelected(paths: Set<String>) {
        selected.value = paths
    }

    private fun selectedFiles(): List<RemoteFile> {
        val s = selected.value
        return (normal.value + event.value).filter { it.path in s }
    }

    fun downloadSelected() {
        val files = selectedFiles()
        if (files.isEmpty()) return
        val fresh = files.filter { it.name !in Saved.names.value }
        val skipped = files.size - fresh.size
        selected.value = emptySet()
        val added = if (fresh.isNotEmpty()) DownloadEngine.enqueue(fresh) else 0
        toast(
            when {
                added == 0 && skipped > 0 -> "选中的 $skipped 个都已经下载过了"
                skipped > 0 -> "已加入下载 $added 个，跳过已下载 $skipped 个"
                else -> "已加入下载 $added 个"
            },
        )
        if (added > 0) navigate.tryEmit(2)
    }

    fun deleteSelected() = deleteFiles(selectedFiles())

    fun deleteFiles(files: List<RemoteFile>) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            var ok = 0
            var fail = 0
            for (f in files) {
                try {
                    if (DashApi.delete(f)) {
                        ok++
                        normal.update { l -> l.filterNot { it.path == f.path } }
                        event.update { l -> l.filterNot { it.path == f.path } }
                        selected.update { it - f.path }
                    } else {
                        fail++
                    }
                } catch (e: Exception) {
                    fail++
                }
            }
            toast(if (fail == 0) "已删除 $ok 个" else "已删除 $ok 个，$fail 个失败")
        }
    }

    // ---------- 设置（实验） ----------

    fun loadMenu() {
        viewModelScope.launch {
            try {
                menu.value = DashApi.menu()
            } catch (e: Exception) {
                toast("读取设置失败：${reason(e)}")
            }
        }
    }

    fun setOption(key: String, value: String) {
        viewModelScope.launch {
            try {
                DashApi.setOption(key, value)
                val m = DashApi.menu()
                menu.value = m
                val now = m["Camera.Menu.$key"]
                toast(if (now == value) "已改为 $value" else "记录仪没有接受（现在是 $now）")
            } catch (e: Exception) {
                toast("修改失败：${reason(e)}")
            }
        }
    }

    // ---------- 已下载 ----------

    fun refreshSaved() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { querySaved() }
            if (list != null) {
                saved.value = list
                Saved.replace(list.map { it.name.substringBeforeLast('.').uppercase() + ".MP4" }.toSet())
            }
        }
    }

    private fun querySaved(): List<SavedVideo>? {
        return try {
            val uri = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val proj = arrayOf(
                MediaStore.Video.Media._ID,
                MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.SIZE,
                MediaStore.Video.Media.DATE_TAKEN,
                MediaStore.Video.Media.RELATIVE_PATH,
            )
            val out = ArrayList<SavedVideo>()
            ctx.contentResolver.query(
                uri,
                proj,
                "${MediaStore.Video.Media.RELATIVE_PATH} LIKE ?",
                arrayOf("Movies/行车记录助手/%"),
                "${MediaStore.Video.Media.DATE_TAKEN} DESC",
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val iSize = c.getColumnIndexOrThrow(MediaStore.Video.Media.SIZE)
                val iTaken = c.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_TAKEN)
                val iRel = c.getColumnIndexOrThrow(MediaStore.Video.Media.RELATIVE_PATH)
                while (c.moveToNext()) {
                    out.add(
                        SavedVideo(
                            uri = ContentUris.withAppendedId(uri, c.getLong(iId)),
                            name = c.getString(iName) ?: "",
                            size = c.getLong(iSize),
                            takenMs = c.getLong(iTaken),
                            folder = (c.getString(iRel) ?: "").trimEnd('/').substringAfterLast('/'),
                        ),
                    )
                }
            } ?: return null
            out
        } catch (e: Exception) {
            null
        }
    }

    fun deleteSaved(v: SavedVideo) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.delete(v.uri, null, null) > 0
                } catch (e: Exception) {
                    false
                }
            }
            toast(if (ok) "已从手机删除" else "删除失败")
            refreshSaved()
        }
    }

    // ---------- 诊断 ----------

    private fun log(s: String) {
        val t = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
        diagLog.update { it + "[$t] $s\n" }
    }

    fun clearLog() {
        diagLog.value = ""
    }

    fun diag(action: String) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                when (action) {
                    "clock" -> {
                        val c = DashApi.readClock()
                        log("记录仪时间 ${c.format(timeFmt)}，手机时间 ${LocalDateTime.now().format(timeFmt)}")
                    }
                    "menu" -> {
                        val m = DashApi.menu()
                        log("设置共 ${m.size} 项：")
                        m.forEach { (k, v) -> log("  ${k.removePrefix("Camera.Menu.")} = $v") }
                    }
                    "status" -> {
                        val m = DashApi.status()
                        log("状态：" + m.entries.joinToString { "${it.key.substringAfterLast('.')}=${it.value}" })
                    }
                    "playback" -> diagPlayback()
                    "range" -> diagRange()
                    "speed" -> diagSpeed()
                }
            } catch (e: Exception) {
                log("出错：${e.javaClass.simpleName} ${e.message ?: ""}")
            }
        }
    }

    private suspend fun diagPlayback() {
        log("回放测试：先读录像状态")
        log("  现在 ${DashApi.status()["Camera.Preview.MJPEG.status.record"]}")
        PlaybackSession.acquire()
        try {
            log("  已进入回放模式，3 秒后再读")
            delay(3000)
            log("  回放中 ${DashApi.status()["Camera.Preview.MJPEG.status.record"]}")
        } finally {
            PlaybackSession.release()
        }
        delay(2500)
        log("  退出回放后 ${DashApi.status()["Camera.Preview.MJPEG.status.record"]}")
    }

    private suspend fun pickTestFile(): RemoteFile? {
        val list = DashApi.list(Kind.NORMAL, 0, 5)
        return list.getOrNull(1) ?: list.firstOrNull()
    }

    private suspend fun diagRange() {
        PlaybackSession.acquire()
        try {
            val f = pickTestFile() ?: run {
                log("没有可用于测试的文件")
                return
            }
            log("断点续传测试：${f.name}（${f.size} 字节）")
            for (range in listOf("bytes=0-1023", "bytes=1048576-1049599")) {
                val req = Request.Builder().url(DashApi.BASE + f.path).header("Range", range).build()
                withContext(Dispatchers.IO) {
                    DashNet.client(15).newCall(req).execute().use { r ->
                        val body = r.body?.bytes()?.size ?: 0
                        log("  $range → HTTP ${r.code}，Content-Range=${r.header("Content-Range")}，收到 $body 字节")
                    }
                }
            }
            log("结论：HTTP 206 表示支持断点续传；200 表示不支持")
        } finally {
            PlaybackSession.release()
        }
    }

    private suspend fun fetchSome(path: String, from: Long, bytes: Long): Pair<Long, Long> =
        withContext(Dispatchers.IO) {
            val t0 = System.nanoTime()
            val req = Request.Builder().url(DashApi.BASE + path)
                .header("Range", "bytes=$from-${from + bytes - 1}").build()
            var got = 0L
            DashNet.client(20).newCall(req).execute().use { r ->
                val src = r.body?.byteStream()
                if (src != null) {
                    val buf = ByteArray(64 * 1024)
                    while (got < bytes) {
                        val n = src.read(buf)
                        if (n < 0) break
                        got += n
                    }
                }
            }
            Pair(got, (System.nanoTime() - t0) / 1_000_000)
        }

    private suspend fun diagSpeed() {
        PlaybackSession.acquire()
        try {
            val f = pickTestFile() ?: run {
                log("没有可用于测试的文件")
                return
            }
            val mb = 4L * 1024 * 1024
            log("速度测试：${f.name}")
            val (g1, t1) = fetchSome(f.path, 0, mb)
            log("  单连接：${g1 / 1024 / 1024} MB，用时 $t1 毫秒，约 ${"%.2f".format(g1 / 1048.576 / maxOf(t1, 1))} MB/s")
            val t0 = System.nanoTime()
            val a = viewModelScope.launch(Dispatchers.IO) { fetchSome(f.path, 8 * mb, mb) }
            val b = viewModelScope.launch(Dispatchers.IO) { fetchSome(f.path, 16 * mb, mb) }
            a.join()
            b.join()
            val ms = (System.nanoTime() - t0) / 1_000_000
            log("  两个连接同时下：共 ${2 * mb / 1024 / 1024} MB，用时 $ms 毫秒，约 ${"%.2f".format(2 * mb / 1048.576 / maxOf(ms, 1))} MB/s")
            log("结论：两连接的速度明显高于单连接，才值得做多线程下载")
        } finally {
            PlaybackSession.release()
        }
    }
}
