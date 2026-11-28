package com.alan.dashcam.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import java.time.LocalDateTime

/** 记录仪（AIT 固件）的 HTTP 接口，全部是普通 GET */
object DashApi {
    const val HOST = "192.72.1.1"
    const val BASE = "http://$HOST"

    private fun p2(v: Int): String = if (v < 10) "0$v" else v.toString()

    private fun cfgRequest(query: String, withTs: Boolean): Request {
        val ts = if (withTs) "&timestamp=${System.currentTimeMillis()}" else ""
        return Request.Builder()
            .url("$BASE/cgi-bin/Config.cgi?$query$ts")
            .header("_os_", "Android")
            .header("_ver_", "1.0.2")
            .header("_product_", "mijiaApp")
            .header("User-Agent", "volley/0")
            .build()
    }

    suspend fun cfg(query: String, withTs: Boolean = true, timeoutSec: Long = 8): String =
        withContext(Dispatchers.IO) {
            DashNet.client(timeoutSec).newCall(cfgRequest(query, withTs)).execute().use { r ->
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) throw IOException("记录仪返回 HTTP ${r.code}")
                body
            }
        }

    suspend fun readClock(): LocalDateTime {
        val m = Parsers.kv(cfg("action=get&property=Camera.Preview.MJPEG.TimeStamp.*"))
        fun g(k: String): Int = m["Camera.Preview.MJPEG.TimeStamp.$k"]?.toIntOrNull()
            ?: throw IOException("读不到记录仪时间（$k）")
        return LocalDateTime.of(g("year"), g("month"), g("day"), g("hour"), g("minute"), g("second"))
    }

    suspend fun setClock(t: LocalDateTime) {
        val v = "${t.year}%24${p2(t.monthValue)}%24${p2(t.dayOfMonth)}%24${p2(t.hour)}%24${p2(t.minute)}%24${p2(t.second)}%24"
        val r = cfg("action=set&property=TimeSettings&value=$v")
        if (!Parsers.isOk(r)) throw IOException("校时被拒绝：${r.trim()}")
    }

    suspend fun menu(): Map<String, String> = Parsers.kv(cfg("action=get&property=Camera.Menu.*"))

    suspend fun status(): Map<String, String> = Parsers.kv(cfg("action=get&property=Camera.Preview.MJPEG.status.*"))

    suspend fun playback(v: String): String = cfg("action=set&property=Playback&value=$v")

    /** 修改设置（实验）：set&property=Key&value=Val，返回后读回确认 */
    suspend fun setOption(key: String, value: String): String = cfg("action=set&property=$key&value=$value")

    suspend fun wifiOff(): String = cfg("action=set&property=WiFi&value=off")

    suspend fun list(kind: Kind, from: Int, count: Int = 30): List<RemoteFile> {
        val xml = cfg(
            "property=${kind.dir}&format=all&count=$count&action=dir&backward=1&from=$from",
            withTs = false,
            timeoutSec = 15,
        )
        return Parsers.parseList(xml, kind)
    }

    suspend fun delete(f: RemoteFile): Boolean {
        val r = cfg("action=del&property=\$SD\$${f.kind.dir}\$${f.name}")
        return Parsers.isOk(r)
    }

    suspend fun thumbBytes(f: RemoteFile): ByteArray = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(BASE + f.thumbPath).build()
        DashNet.client(10).newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("缩略图 HTTP ${r.code}")
            r.body?.bytes() ?: ByteArray(0)
        }
    }

    suspend fun thumb(f: RemoteFile): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val b = thumbBytes(f)
            BitmapFactory.decodeByteArray(b, 0, b.size)
        } catch (e: Throwable) {
            null
        }
    }
}
