package com.alan.dashcam.data

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.max
import kotlin.math.min

/**
 * 记录仪视频里的声音是 MS IMA ADPCM（非常规格式），手机播放器/相册/微信大多不认。
 * 这里自己解析 MP4 的音频轨，并把 ADPCM 解码成 PCM，后面再交给 AAC 编码器。
 */
class AudioTrackInfo(
    val fourcc: Int,
    val channels: Int,
    val sampleRate: Int,
    val blockAlign: Int,
    val chunkOffsets: LongArray,
    private val stscFirst: IntArray,
    private val stscSpc: IntArray,
    val totalFrames: Long,
) {
    val isMsIma: Boolean get() = fourcc == FOURCC_MS_IMA && channels in 1..2 && blockAlign >= 4 * channels * 2

    /** 每个数据块解出多少个采样（每声道） */
    val samplesPerBlock: Int get() = 1 + ((blockAlign - 4 * channels) / (4 * channels)) * 8

    /** 第 chunk1 个（从 1 开始）chunk 含多少采样 */
    fun samplesPerChunk(chunk1: Int): Int {
        var r = if (stscSpc.isNotEmpty()) stscSpc[0] else samplesPerBlock
        for (i in stscFirst.indices) {
            if (stscFirst[i] <= chunk1) r = stscSpc[i] else break
        }
        return r
    }

    companion object {
        const val FOURCC_MS_IMA = 0x6d730011 // 'm' 's' 0x00 0x11
    }
}

object Mp4Probe {
    private class Box(val type: String, val start: Int, val end: Int)

    private fun u16(b: ByteArray, i: Int): Int = ((b[i].toInt() and 0xFF) shl 8) or (b[i + 1].toInt() and 0xFF)
    private fun u32(b: ByteArray, i: Int): Long =
        ((b[i].toLong() and 0xFF) shl 24) or ((b[i + 1].toLong() and 0xFF) shl 16) or
            ((b[i + 2].toLong() and 0xFF) shl 8) or (b[i + 3].toLong() and 0xFF)

    private fun u64(b: ByteArray, i: Int): Long = (u32(b, i) shl 32) or u32(b, i + 4)
    private fun u16le(b: ByteArray, i: Int): Int = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
    private fun u32le(b: ByteArray, i: Int): Long =
        (b[i].toLong() and 0xFF) or ((b[i + 1].toLong() and 0xFF) shl 8) or
            ((b[i + 2].toLong() and 0xFF) shl 16) or ((b[i + 3].toLong() and 0xFF) shl 24)

    private fun kids(b: ByteArray, s: Int, e: Int): List<Box> {
        val r = ArrayList<Box>()
        var p = s
        while (p + 8 <= e) {
            var size = u32(b, p)
            val t = String(b, p + 4, 4, Charsets.ISO_8859_1)
            var hs = 8
            if (size == 1L) {
                if (p + 16 > e) break
                size = u64(b, p + 8)
                hs = 16
            } else if (size == 0L) {
                size = (e - p).toLong()
            }
            if (size < hs || p + size > e) break
            r.add(Box(t, p + hs, (p + size).toInt()))
            p += size.toInt()
        }
        return r
    }

    private fun readMoov(raf: RandomAccessFile): ByteArray? {
        val len = raf.length()
        val hdr = ByteArray(16)
        var pos = 0L
        while (pos + 8 <= len) {
            raf.seek(pos)
            raf.readFully(hdr, 0, 8)
            var size = u32(hdr, 0)
            val type = String(hdr, 4, 4, Charsets.ISO_8859_1)
            var hs = 8
            if (size == 1L) {
                raf.readFully(hdr, 8, 8)
                size = u64(hdr, 8)
                hs = 16
            } else if (size == 0L) {
                size = len - pos
            }
            if (size < hs) return null
            if (type == "moov") {
                val n = size - hs
                if (n <= 0 || n > 64L * 1024 * 1024) return null
                val buf = ByteArray(n.toInt())
                raf.seek(pos + hs)
                raf.readFully(buf)
                return buf
            }
            pos += size
        }
        return null
    }

    /** 没有声音轨时返回 null */
    fun readAudio(file: File): AudioTrackInfo? {
        val moov = RandomAccessFile(file, "r").use { readMoov(it) } ?: return null
        return parseAudio(moov)
    }

    /** 在线读取：用 Range 请求逐个读 atom 头，找到 moov 后只下载 moov。不支持 Range 或失败返回 null。 */
    fun fetchMoov(client: okhttp3.OkHttpClient, url: String): ByteArray? {
        fun range(a: Long, b: Long): ByteArray? {
            val req = okhttp3.Request.Builder().url(url).header("Range", "bytes=$a-$b").build()
            client.newCall(req).execute().use { r ->
                if (r.code != 206) return null
                return r.body?.bytes()
            }
        }
        var pos = 0L
        repeat(64) {
            val h = range(pos, pos + 15) ?: return null
            if (h.size < 8) return null
            var size = u32(h, 0)
            val type = String(h, 4, 4, Charsets.ISO_8859_1)
            var hs = 8
            if (size == 1L) {
                if (h.size < 16) return null
                size = u64(h, 8)
                hs = 16
            }
            if (size < hs) return null
            if (type == "moov") {
                val n = size - hs
                if (n <= 0 || n > 32L * 1024 * 1024) return null
                val b = range(pos + hs, pos + size - 1) ?: return null
                return if (b.size.toLong() == n) b else null
            }
            pos += size
        }
        return null
    }

    fun parseAudio(moov: ByteArray): AudioTrackInfo? {
        for (trak in kids(moov, 0, moov.size).filter { it.type == "trak" }) {
            val mdia = kids(moov, trak.start, trak.end).firstOrNull { it.type == "mdia" } ?: continue
            val mdiaKids = kids(moov, mdia.start, mdia.end)
            val hdlr = mdiaKids.firstOrNull { it.type == "hdlr" } ?: continue
            if (hdlr.end - hdlr.start < 12) continue
            val handler = String(moov, hdlr.start + 8, 4, Charsets.ISO_8859_1)
            if (handler != "soun") continue
            val minf = mdiaKids.firstOrNull { it.type == "minf" } ?: continue
            val stbl = kids(moov, minf.start, minf.end).firstOrNull { it.type == "stbl" } ?: continue
            val sk = kids(moov, stbl.start, stbl.end)
            val stsd = sk.firstOrNull { it.type == "stsd" } ?: continue
            val entry = stsd.start + 8
            if (entry + 36 > stsd.end) continue
            val fourcc = u32(moov, entry + 4).toInt()
            var channels = u16(moov, entry + 24)
            var rate = u16(moov, entry + 32)
            var blockAlign = 0
            // 在 stsd 里找 WAVEFORMATEX：'ms\0\x11' + 0x0011(小端)
            var i = entry + 8
            while (i + 24 <= stsd.end) {
                if (moov[i] == 0x6d.toByte() && moov[i + 1] == 0x73.toByte() && moov[i + 2] == 0.toByte() &&
                    moov[i + 3] == 0x11.toByte() && moov[i + 4] == 0x11.toByte() && moov[i + 5] == 0.toByte()
                ) {
                    channels = u16le(moov, i + 6)
                    rate = u32le(moov, i + 8).toInt()
                    blockAlign = u16le(moov, i + 16)
                    break
                }
                i++
            }
            if (blockAlign <= 0) blockAlign = 256 * max(1, channels) * max(1, rate / 11025)

            // 总采样数
            var total = 0L
            sk.firstOrNull { it.type == "stts" }?.let { b ->
                val n = u32(moov, b.start + 4).toInt()
                var p = b.start + 8
                for (k in 0 until n) {
                    if (p + 8 > b.end) break
                    total += u32(moov, p) * u32(moov, p + 4)
                    p += 8
                }
            }
            // chunk -> 采样数
            val firsts = ArrayList<Int>()
            val spcs = ArrayList<Int>()
            sk.firstOrNull { it.type == "stsc" }?.let { b ->
                val n = u32(moov, b.start + 4).toInt()
                var p = b.start + 8
                for (k in 0 until n) {
                    if (p + 12 > b.end) break
                    firsts.add(u32(moov, p).toInt())
                    spcs.add(u32(moov, p + 4).toInt())
                    p += 12
                }
            }
            // chunk 偏移
            var offsets = LongArray(0)
            val stco = sk.firstOrNull { it.type == "stco" }
            val co64 = sk.firstOrNull { it.type == "co64" }
            if (stco != null) {
                val n = u32(moov, stco.start + 4).toInt()
                val cnt = min(n, (stco.end - stco.start - 8) / 4)
                offsets = LongArray(cnt) { u32(moov, stco.start + 8 + 4 * it) }
            } else if (co64 != null) {
                val n = u32(moov, co64.start + 4).toInt()
                val cnt = min(n, (co64.end - co64.start - 8) / 8)
                offsets = LongArray(cnt) { u64(moov, co64.start + 8 + 8 * it) }
            }
            return AudioTrackInfo(
                fourcc = fourcc,
                channels = channels,
                sampleRate = rate,
                blockAlign = blockAlign,
                chunkOffsets = offsets,
                stscFirst = firsts.toIntArray(),
                stscSpc = spcs.toIntArray(),
                totalFrames = total,
            )
        }
        return null
    }
}

object Adpcm {
    private val STEP = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
        50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230,
        253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963,
        1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327,
        3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487,
        12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    )
    private val INDEX = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8)

    /**
     * 解一个 MS IMA ADPCM 数据块（立体声按 4 字节交错）。
     * 输出为交错的 16 位采样，写入 out[outOff ...]，返回解出的帧数（每声道采样数）。
     */
    fun decodeBlock(b: ByteArray, len: Int, ch: Int, out: ShortArray, outOff: Int): Int {
        val pred = IntArray(ch)
        val idx = IntArray(ch)
        for (c in 0 until ch) {
            val lo = b[c * 4].toInt() and 0xFF
            val hi = b[c * 4 + 1].toInt() // 带符号
            pred[c] = (hi shl 8) or lo
            idx[c] = min(b[c * 4 + 2].toInt() and 0xFF, 88)
            out[outOff + c] = pred[c].toShort()
        }
        var frames = 1
        var pos = ch * 4
        while (pos + 4 * ch <= len) {
            for (c in 0 until ch) {
                for (k in 0 until 4) {
                    val byte = b[pos + c * 4 + k].toInt() and 0xFF
                    for (h in 0..1) {
                        val nib = if (h == 0) byte and 15 else byte shr 4
                        val step = STEP[idx[c]]
                        var diff = ((2 * (nib and 7) + 1) * step) shr 3
                        if (nib and 8 != 0) diff = -diff
                        var p = pred[c] + diff
                        if (p > 32767) p = 32767
                        if (p < -32768) p = -32768
                        pred[c] = p
                        var ni = idx[c] + INDEX[nib and 7]
                        if (ni < 0) ni = 0
                        if (ni > 88) ni = 88
                        idx[c] = ni
                        out[outOff + (frames + k * 2 + h) * ch + c] = p.toShort()
                    }
                }
            }
            pos += 4 * ch
            frames += 8
        }
        return frames
    }
}

/** 按顺序把整条音频轨解码成交错的 16 位 PCM */
class AdpcmPcmReader(src: File, private val info: AudioTrackInfo) : Closeable {
    private val raf = RandomAccessFile(src, "r")
    private val block = ByteArray(info.blockAlign)
    private var chunkIdx = 0
    private var framesLeft = info.totalFrames
    private var cur = ShortArray(0)
    private var curLen = 0
    private var curPos = 0

    /** 一次读 raf 里的一个数据块，返回读到的字节数 */
    private fun readBlock(): Int {
        var got = 0
        while (got < block.size) {
            val n = raf.read(block, got, block.size - got)
            if (n < 0) break
            got += n
        }
        return got
    }

    private fun fill(): Boolean {
        val ch = info.channels
        val spb = info.samplesPerBlock
        while (framesLeft > 0 && chunkIdx < info.chunkOffsets.size) {
            val spc = info.samplesPerChunk(chunkIdx + 1)
            val blocks = max(1, Math.round(spc.toDouble() / spb).toInt())
            val out = ShortArray(blocks * spb * ch)
            var frames = 0
            raf.seek(info.chunkOffsets[chunkIdx])
            for (bi in 0 until blocks) {
                val n = readBlock()
                if (n < block.size) break
                frames += Adpcm.decodeBlock(block, n, ch, out, frames * ch)
            }
            chunkIdx++
            if (frames > 0) {
                val use = min(frames.toLong(), framesLeft).toInt()
                cur = out
                curLen = use * ch
                curPos = 0
                framesLeft -= use
                return true
            }
        }
        return false
    }

    /** 往 dst 里填小端 16 位 PCM，返回写入字节数；全部读完返回 -1 */
    fun read(dst: java.nio.ByteBuffer): Int {
        dst.order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val ch = info.channels
        var written = 0
        while (dst.remaining() >= 2 * ch) {
            if (curPos >= curLen) {
                if (!fill()) break
            }
            val shorts = min(curLen - curPos, dst.remaining() / 2)
            val take = shorts - shorts % ch
            if (take <= 0) break
            for (k in 0 until take) dst.putShort(cur[curPos + k])
            curPos += take
            written += take * 2
        }
        return if (written == 0) -1 else written
    }

    override fun close() {
        raf.close()
    }
}
