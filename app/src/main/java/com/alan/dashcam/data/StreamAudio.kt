package com.alan.dashcam.data

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSink
import androidx.media3.datasource.DataSpec
import java.util.concurrent.atomic.AtomicReferenceArray
import kotlin.math.abs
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
    private val offsets = info.chunkOffsets
    private val n = offsets.size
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

/** 跟着播放器的时间走，把解码好的声音送进 AudioTrack。posMs / playing 由界面线程定时更新。 */
class SidecarPlayer(private val sc: AdpcmSidecar) {
    @Volatile
    var posMs = 0L

    @Volatile
    var playing = false

    @Volatile
    private var running = true
    private var thread: Thread? = null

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
            .setBufferSizeInBytes(maxOf(min, sc.rate * sc.ch * 2))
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

    private fun loop() {
        var track: AudioTrack? = null
        var base = -1L // 此刻 AudioTrack 开头对应的绝对帧号
        var written = 0L
        val silence = ShortArray(sc.rate / 50 * sc.ch)
        try {
            while (running) {
                if (!playing) {
                    try { track?.pause() } catch (e: Exception) { }
                    Thread.sleep(30)
                    continue
                }
                val want = posMs * sc.rate / 1000
                var t = track
                val head = if (t != null) t.playbackHeadPosition.toLong() else 0L
                if (t == null || base < 0 || abs(base + head - want) > sc.rate / 5) {
                    try { t?.release() } catch (e: Exception) { }
                    t = newTrack()
                    track = t
                    base = want
                    written = 0
                    t.play()
                } else if (t.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    t.play()
                }
                val ahead = written - head
                if (ahead < sc.rate * 4 / 10) {
                    val abs = base + written
                    val idx = (abs / sc.spb).toInt()
                    val within = (abs % sc.spb).toInt()
                    val data = sc.chunk(idx)
                    if (data != null) {
                        val frames = sc.spb - within
                        t.write(data, within * sc.ch, frames * sc.ch, AudioTrack.WRITE_BLOCKING)
                        written += frames
                    } else {
                        t.write(silence, 0, silence.size, AudioTrack.WRITE_BLOCKING)
                        written += silence.size / sc.ch
                    }
                } else {
                    Thread.sleep(20)
                }
            }
        } catch (e: InterruptedException) {
        } catch (e: Exception) {
        } finally {
            try { track?.stop() } catch (e: Exception) { }
            try { track?.release() } catch (e: Exception) { }
        }
    }
}
