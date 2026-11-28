package com.alan.dashcam.ui

import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alan.dashcam.SavedVideo
import com.alan.dashcam.data.EditItem
import com.alan.dashcam.data.Editor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val fmtTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

private fun mmss(ms: Long): String {
    val s = ms / 1000
    return "%d:%02d".format(s / 60, s % 60)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(videos: List<SavedVideo>, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val single = videos.size == 1
    var durationMs by remember { mutableStateOf(0L) }
    var range by remember { mutableStateOf(0f..1f) }
    var heightSel by remember { mutableStateOf(0) } // 0 原画 720 480
    var watermark by remember { mutableStateOf(false) }
    var baseText by remember { mutableStateOf(fmtTime.format(Date(videos.first().takenMs))) }
    var progress by remember { mutableStateOf(-1) }
    var resultUri by remember { mutableStateOf<Uri?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val cancel = remember { arrayOf<(() -> Unit)?>(null) }

    LaunchedEffect(videos) {
        if (single) {
            durationMs = withContext(Dispatchers.IO) {
                try {
                    val r = MediaMetadataRetriever()
                    r.setDataSource(ctx, videos[0].uri)
                    val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    r.release()
                    d
                } catch (e: Exception) {
                    0L
                }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { cancel[0]?.invoke() } }
    BackHandler { onClose() }

    val startMs = (durationMs * range.start).toLong()
    val endMs = (durationMs * range.endInclusive).toLong()
    val working = progress in 0..99

    fun go() {
        message = null
        resultUri = null
        progress = 0
        val h = if (heightSel == 0) null else heightSel
        val items: List<EditItem>
        val name: String
        if (single) {
            val v = videos[0]
            val base: Long? = if (watermark) {
                try { fmtTime.parse(baseText.trim())?.time } catch (e: Exception) { null }
            } else null
            if (watermark && base == null) {
                message = "时间格式不对，应为 2026-11-28 13:30:00"
                progress = -1
                return
            }
            val trimmed = durationMs > 0 && (range.start > 0.001f || range.endInclusive < 0.999f)
            items = listOf(
                EditItem(
                    v.uri,
                    if (trimmed) startMs else 0,
                    if (trimmed) endMs else -1,
                    base?.let { it + (if (trimmed) startMs else 0) },
                ),
            )
            name = "编辑_" + v.name.substringBeforeLast('.')
        } else {
            items = videos.sortedBy { it.takenMs }.map { EditItem(it.uri, 0, -1, if (watermark) it.takenMs else null) }
            name = "合并_" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        }
        cancel[0] = Editor.export(ctx, items, h, name, { progress = it }) { uri, err ->
            progress = -1
            resultUri = uri
            message = err ?: "完成，已保存到 Movies/行车记录助手/编辑"
        }
    }

    Column(
        Modifier.fillMaxSize().background(CBg).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostBtn("返回") { onClose() }
            Text(if (single) "编辑视频" else "合并 ${videos.size} 个视频", color = CText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        CardBox {
            videos.forEach { Text(it.name, color = CText, fontSize = 13.sp) }
        }
        if (single) {
            CardBox {
                Text("剪切", color = CText, fontWeight = FontWeight.SemiBold)
                if (durationMs > 0) {
                    RangeSlider(value = range, onValueChange = { range = it })
                    Text("${mmss(startMs)} → ${mmss(endMs)}（共 ${mmss(endMs - startMs)} / 原长 ${mmss(durationMs)}）", color = CMuted, fontSize = 12.sp)
                } else {
                    Text("读取时长中…", color = CMuted, fontSize = 12.sp)
                }
            }
        } else {
            CardBox { Text("按拍摄时间先后依次合并。", color = CMuted, fontSize = 13.sp) }
        }
        CardBox {
            Text("压缩（方便分享）", color = CText, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to "原画", 720 to "720p", 480 to "480p").forEach { (h, t) ->
                    val on = heightSel == h
                    Box(
                        Modifier.clip(RoundedCornerShape(20.dp)).background(if (on) CAccent else CCard2)
                            .clickable { heightSel = h }.padding(horizontal = 14.dp, vertical = 6.dp),
                    ) { Text(t, color = if (on) CAccentDark else CText, fontSize = 13.sp) }
                }
            }
        }
        CardBox {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("叠加时间水印", color = CText, fontWeight = FontWeight.SemiBold)
                    Text("画面左下角显示走动的时间", color = CMuted, fontSize = 12.sp)
                }
                Switch(checked = watermark, onCheckedChange = { watermark = it })
            }
            if (watermark && single) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = baseText, onValueChange = { baseText = it },
                    label = { Text("视频开头对应的真实时间（可改来校正）") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (working) {
            Bar(progress / 100f)
            Text("处理中 $progress%（可能要几分钟，请别离开）", color = CMuted, fontSize = 12.sp)
        }
        message?.let { Text(it, color = if (resultUri != null) CGood else CDanger, fontSize = 13.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryBtn(if (working) "处理中…" else "开始导出", Modifier.weight(1f), enabled = !working && (!single || durationMs > 0)) { go() }
            if (resultUri != null) {
                GhostBtn("分享", Modifier.weight(1f)) {
                    val i = Intent(Intent.ACTION_SEND).setType("video/mp4")
                        .putExtra(Intent.EXTRA_STREAM, resultUri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    ctx.startActivity(Intent.createChooser(i, "分享视频"))
                }
            }
        }
    }
}
