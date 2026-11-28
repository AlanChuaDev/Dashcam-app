package com.alan.dashcam.data

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import java.nio.ByteBuffer

class AacFrame(val data: ByteArray, val ptsUs: Long)

/** 把 PCM 编成 AAC（MediaCodec 硬件/系统编码器） */
class AacEncoder(
    private val sampleRate: Int,
    private val channels: Int,
    private val pcm: AdpcmPcmReader,
) {
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private val info = MediaCodec.BufferInfo()
    private val pending = ArrayDeque<AacFrame>()
    private var inputDone = false
    private var outputDone = false
    private var samplesFed = 0L
    private var released = false

    var format: MediaFormat? = null
        private set

    init {
        val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels)
        f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        f.setInteger(MediaFormat.KEY_BIT_RATE, 128_000)
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32 * 1024)
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
    }

    private fun ptsUs(): Long = samplesFed * 1_000_000L / sampleRate

    private fun pump() {
        if (!inputDone) {
            val i = codec.dequeueInputBuffer(0)
            if (i >= 0) {
                val buf = codec.getInputBuffer(i) ?: throw IOException("编码器输入缓冲区为空")
                buf.clear()
                val n = pcm.read(buf)
                if (n <= 0) {
                    codec.queueInputBuffer(i, 0, 0, ptsUs(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(i, 0, n, ptsUs(), 0)
                    samplesFed += n / (2 * channels)
                }
            }
        }
        val o = codec.dequeueOutputBuffer(info, 10_000)
        if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
            format = codec.outputFormat
        } else if (o >= 0) {
            val ob = codec.getOutputBuffer(o)
            if (ob != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                val bytes = ByteArray(info.size)
                ob.position(info.offset)
                ob.limit(info.offset + info.size)
                ob.get(bytes)
                pending.addLast(AacFrame(bytes, info.presentationTimeUs))
            }
            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
            codec.releaseOutputBuffer(o, false)
        }
    }

    /** 一直推进，直到拿到输出格式（添加到 muxer 需要） */
    fun prime() {
        var guard = 0
        while (format == null && !outputDone) {
            pump()
            if (++guard > 200_000) throw IOException("AAC 编码器没有响应")
        }
    }

    fun next(): AacFrame? {
        var guard = 0
        while (pending.isEmpty() && !outputDone) {
            pump()
            if (++guard > 200_000) throw IOException("AAC 编码器没有响应")
        }
        return pending.removeFirstOrNull()
    }

    fun release() {
        if (released) return
        released = true
        try {
            codec.stop()
        } catch (e: Exception) {
            // 忽略
        }
        codec.release()
    }
}

object AudioFix {
    /**
     * 视频流原样复制，只把声音从 ADPCM 转成 AAC，直接写到 outFd（相册里的文件）。
     * 失败时抛出异常，由调用方改为保存原文件。
     */
    fun convert(
        src: File,
        info: AudioTrackInfo,
        outFd: FileDescriptor,
        onProgress: (Int) -> Unit,
        cancelled: () -> Boolean,
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var enc: AacEncoder? = null
        var pcm: AdpcmPcmReader? = null
        var started = false
        try {
            extractor.setDataSource(src.absolutePath)
            var vIndex = -1
            for (i in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/")) {
                    vIndex = i
                    break
                }
            }
            if (vIndex < 0) throw IOException("找不到视频轨")
            extractor.selectTrack(vIndex)
            val vFormat = extractor.getTrackFormat(vIndex)

            pcm = AdpcmPcmReader(src, info)
            enc = AacEncoder(info.sampleRate, info.channels, pcm)
            val m = MediaMuxer(outFd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = m
            val vTrack = m.addTrack(vFormat)
            enc.prime()
            val aFormat = enc.format ?: throw IOException("AAC 编码器没有输出")
            val aTrack = m.addTrack(aFormat)
            m.start()
            started = true

            val buf = ByteBuffer.allocate(4 * 1024 * 1024)
            val bi = MediaCodec.BufferInfo()
            var aFrame = enc.next()
            var vDone = false
            val total = if (src.length() > 0) src.length() else 1L
            var readBytes = 0L
            var lastPct = -1
            while (!vDone || aFrame != null) {
                if (cancelled()) throw CancellationException("cancelled")
                var vt = if (vDone) Long.MAX_VALUE else extractor.sampleTime
                if (vt < 0) {
                    vDone = true
                    vt = Long.MAX_VALUE
                }
                val at = aFrame?.ptsUs ?: Long.MAX_VALUE
                if (!vDone && vt <= at) {
                    buf.clear()
                    val n = extractor.readSampleData(buf, 0)
                    if (n < 0) {
                        vDone = true
                    } else {
                        val key = (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0
                        bi.set(0, n, vt, if (key) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                        m.writeSampleData(vTrack, buf, bi)
                        readBytes += n
                        extractor.advance()
                        val pct = (readBytes * 100 / total).toInt().coerceIn(0, 99)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                } else if (aFrame != null) {
                    val f: AacFrame = aFrame
                    bi.set(0, f.data.size, f.ptsUs, 0)
                    m.writeSampleData(aTrack, ByteBuffer.wrap(f.data), bi)
                    aFrame = enc.next()
                }
            }
            m.stop()
            started = false
        } finally {
            try {
                enc?.release()
            } catch (e: Exception) {
                // 忽略
            }
            try {
                pcm?.close()
            } catch (e: Exception) {
                // 忽略
            }
            try {
                if (started) muxer?.stop()
            } catch (e: Exception) {
                // 忽略
            }
            try {
                muxer?.release()
            } catch (e: Exception) {
                // 忽略
            }
            extractor.release()
        }
    }
}
