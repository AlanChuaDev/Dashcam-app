package com.alan.dashcam.data

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
import java.io.File
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 在线播放时声音的旁路：ExoPlayer 下载视频文件时，数据会经过这里，
 * 我们顺手把其中的 ADPCM 声音块挑出来解码成 PCM，再用 AudioTrack 与画面同步播放。
 */
object StreamAudio {
    @Volatile
    var sidecar: AdpcmSidecar? = null
}

class AdpcmSidecar(val info: AudioTrackInfo) {
    // 和「下载后转 AAC」的解析保持一致：一个 chunk 里可能有好几个连续的 ADPCM 块，
    // 这里把每个块单独列出来（块的序号 × 每块采样数 = 时间）。
    private val offsets: LongArray = run {
        val l = ArrayList<Long>()
        for (c in info.chunkOffsets.indices) {
            val blocks = max(1, Math.round(info.samplesPerChunk(c + 1).toDouble() / info.samplesPerBlock).toInt())
            for (b in 0 until blocks) l.add(info.chunkOffsets[c] + b.toLong() * info.blockAlign)
        }
        l.toLongArray()
    }
    private val n = offsets.size
    val total: Int get() = n

    fun decodedBlocks(): Int {
        var c = 0
        for (i in 0 until n) if (pcm.get(i) != null) c++
        return c
    }
    private val bA = info.blockAlign
    val spb = info.samplesPerBlock
    val ch = info.channels
    val rate = info.sampleRate
    private val pcm = AtomicReferenceArray<ShortArray>(n)

    private var pos = 0L
    private val cur = ByteArray(bA)
    private var curIdx = -1
    private var curFill = 0

    fun chunk(i: Int): ShortArray? = if (i in 0 until n) pcm.get(i) else null

    @Synchronized
    fun onOpen(position: Long) {
        pos = position
        curIdx = -1
        curFill = 0
    }

    @Synchronized
    fun onBytes(b: ByteArray, off: Int, len: Int) {
        var o = off
        var left = len
        while (left > 0) {
            var i = java.util.Arrays.binarySearch(offsets, pos)
            if (i < 0) i = -i - 2
            if (i >= 0 && i < n && pos < offsets[i] + bA) {
                val rel = (pos - offsets[i]).toInt()
                val take = min(left, bA - rel)
                if (rel == 0) {
                    curIdx = i
                    curFill = 0
                }
                if (curIdx == i && curFill == rel) {
                    System.arraycopy(b, o, cur, rel, take)
                    curFill += take
                    if (curFill == bA) {
                        if (pcm.get(i) == null) {
                            val out = ShortArray(spb * ch)
                            try {
                                Adpcm.decodeBlock(cur, bA, ch, out, 0)
                                pcm.set(i, out)
                            } catch (e: Exception) {
                            }
                        }
                        curIdx = -1
                    }
                } else {
                    curIdx = -1
                }
                o += take
                left -= take
                pos += take
            } else {
                val next = i + 1
                val gap = if (next < n) offsets[next] - pos else left.toLong()
                val take = min(left.toLong(), gap).toInt().coerceAtLeast(1)
                o += take
                left -= take
                pos += take
            }
        }
    }
}

@UnstableApi
class SidecarSink : DataSink {
    override fun open(dataSpec: DataSpec) {
        StreamAudio.sidecar?.onOpen(dataSpec.position)
    }

    override fun write(buffer: ByteArray, offset: Int, length: Int) {
        StreamAudio.sidecar?.onBytes(buffer, offset, length)
    }

    override fun close() {}
}

/** 在线回放的磁盘缓存（最多 512MB，LRU 自动清理） */
@UnstableApi
object VideoCache {
    @Volatile
    private var cache: SimpleCache? = null

    @Synchronized
    fun get(ctx: android.content.Context): SimpleCache =
        cache ?: SimpleCache(
            File(ctx.applicationContext.cacheDir, "play_cache"),
            LeastRecentlyUsedCacheEvictor(512L * 1024 * 1024),
            StandaloneDatabaseProvider(ctx.applicationContext),
        ).also { cache = it }
}

/**
 * 跟着播放器的时间走，把解码好的声音送进 AudioTrack。
 * 界面线程定时调用 update()；这里用系统时钟在两次更新之间推算位置，
 * 所以界面线程卡一下也不会让声音跳回去重放。
 */
class SidecarPlayer(private val sc: AdpcmSidecar) {
    @Volatile
    private var posMs = 0L

    @Volatile
    private var stamp = 0L

    @Volatile
    private var playing = false

    @Volatile
    private var running = true
    private var thread: Thread? = null

    fun update(pos: Long, isPlaying: Boolean) {
        posMs = pos
        stamp = SystemClock.elapsedRealtime()
        playing = isPlaying
    }

    private fun newTrack(): AudioTrack {
        val mask = if (sc.ch == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val min = AudioTrack.getMinBufferSize(sc.rate, mask, AudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build(),
            )
            .setAudioFormat(
                AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sc.rate).setChannelMask(mask).build(),
            )
            .setBufferSizeInBytes(maxOf(min, sc.rate * sc.ch * 2 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    fun start() {
        thread = Thread({ loop() }, "adpcm-audio").also { it.start() }
    }

    fun stop() {
        running = false
        thread?.interrupt()
    }

    @Volatile
    private var resyncs = 0

    @Volatile
    private var writtenFrames = 0L

    @Volatile
    private var peak = 0

    @Volatile
    private var err = ""

    /** 显示在播放页底部的调试信息 */
    fun diag(): String =
        "重对齐${resyncs}次，已送出${writtenFrames / sc.rate}秒，音量峰值${peak}" + (if (err.isNotEmpty()) "，异常：$err" else "")

    private fun loop() {
        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) } catch (e: Exception) { }
        var track: AudioTrack? = null
        var base = -1L // 此刻 AudioTrack 开头对应的绝对帧号
        var written = 0L
        val silence = ShortArray(sc.rate / 50 * sc.ch)
        val resyncFrames = sc.rate * 3 / 10 // 偏差超过 300ms 才重新对齐
        val aheadFrames = sc.rate * 8 / 10 // 提前写入 0.8 秒
        val urgentFrames = sc.rate / 4 // 少于 0.25 秒还没数据才补静音
        try {
            while (running) {
                try {
                    if (!playing) {
                        try { track?.pause() } catch (e: Exception) { }
                        Thread.sleep(30)
                        continue
                    }
                    val nowMs = posMs + (SystemClock.elapsedRealtime() - stamp)
                    val want = nowMs * sc.rate / 1000
                    var t = track
                    var head = if (t != null) t.playbackHeadPosition.toLong() else 0L
                    if (t == null || base < 0 || abs(base + head - want) > resyncFrames) {
                        // 重新对齐：销毁旧的、新建 AudioTrack（有些设备 flush 后播放进度不归零）
                        if (t != null) resyncs++
                        try { t?.release() } catch (e: Exception) { }
                        t = newTrack()
                        track = t
                        base = want
                        written = 0
                        head = 0
                        t.play()
                    } else if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        t.play()
                    }
                    val ahead = written - head
                    if (ahead < aheadFrames) {
                        val absFrame = base + written
                        val idx = (absFrame / sc.spb).toInt()
                        val within = (absFrame % sc.spb).toInt()
                        val data = sc.chunk(idx)
                        val n = if (data != null) {
                            var pk = 0
                            for (k in within * sc.ch until sc.spb * sc.ch) {
                                val v = abs(data[k].toInt())
                                if (v > pk) pk = v
                            }
                            peak = pk
                            t.write(data, within * sc.ch, (sc.spb - within) * sc.ch, AudioTrack.WRITE_BLOCKING)
                        } else if (ahead < urgentFrames) {
                            t.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING)
                        } else {
                            Thread.sleep(10) // 这块声音还没下载到，先等一下，别急着补静音
                            0
                        }
                        if (n > 0) {
                            written += n / sc.ch
                            writtenFrames += n / sc.ch
                        } else if (n < 0) {
                            err = "write=$n"
                            try { t.release() } catch (e: Exception) { }
                            track = null
                        }
                    } else {
                        Thread.sleep(20)
                    }
                } catch (e: InterruptedException) {
                    break
                } catch (e: Exception) {
                    // 出错不要让声音线程悄悄退出：记下原因，重建后继续
                    err = e.javaClass.simpleName + ":" + (e.message ?: "")
                    try { track?.release() } catch (x: Exception) { }
                    track = null
                    try { Thread.sleep(200) } catch (x: InterruptedException) { break }
                }
            }
        } finally {
            try { track?.stop() } catch (e: Exception) { }
            try { track?.release() } catch (e: Exception) { }
        }
    }
}
