package com.alan.dashcam.data

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

enum class Kind(val dir: String, val label: String) {
    NORMAL("Normal", "循环录像"),
    EVENT("Event", "事件锁定"),
}

data class RemoteFile(
    val path: String, // 例如 /SD/Normal/FILE261127-164844-003543.MP4
    val kind: Kind,
    val width: Int,
    val height: Int,
    val fps: Int,
    val seconds: Double,
    val size: Long,
    val time: LocalDateTime,
) {
    val name: String get() = path.substringAfterLast('/')
    val thumbPath: String get() = path.replaceFirst("/SD/", "/thumb/")
}

/** 记录仪返回的文本、XML 的解析（纯 Kotlin，不依赖 Android） */
object Parsers {
    private val timeFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private val fileRe = Regex("<file>(.*?)</file>", RegexOption.DOT_MATCHES_ALL)
    private val formatRe = Regex("<format\\s+size=\"(\\d+)x(\\d+)\"\\s+fps=\"(\\d+)\"\\s+time=\"([0-9.]+)\"")

    private fun tag(s: String, t: String): String? =
        Regex("<$t>(.*?)</$t>", RegexOption.DOT_MATCHES_ALL).find(s)?.groupValues?.get(1)?.trim()

    /** 返回 key=value 形式的文本为 Map，第一行的 "0" / "OK" 自动忽略 */
    fun kv(body: String): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        for (line in body.lineSequence()) {
            val i = line.indexOf('=')
            if (i > 0) m[line.substring(0, i).trim()] = line.substring(i + 1).trim()
        }
        return m
    }

    fun isOk(body: String): Boolean = body.lineSequence().firstOrNull()?.trim() == "0"

    fun parseList(xml: String, kind: Kind): List<RemoteFile> {
        val out = ArrayList<RemoteFile>()
        for (m in fileRe.findAll(xml)) {
            val block = m.groupValues[1]
            val path = tag(block, "name") ?: continue
            val size = tag(block, "size")?.toLongOrNull() ?: continue
            val time = try {
                LocalDateTime.parse(tag(block, "time") ?: continue, timeFmt)
            } catch (e: Exception) {
                continue
            }
            val f = formatRe.find(block)
            out.add(
                RemoteFile(
                    path = path,
                    kind = kind,
                    width = f?.groupValues?.get(1)?.toIntOrNull() ?: 0,
                    height = f?.groupValues?.get(2)?.toIntOrNull() ?: 0,
                    fps = f?.groupValues?.get(3)?.toIntOrNull() ?: 0,
                    seconds = f?.groupValues?.get(4)?.toDoubleOrNull() ?: 0.0,
                    size = size,
                    time = time,
                ),
            )
        }
        return out
    }
}
