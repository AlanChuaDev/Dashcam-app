package com.alan.dashcam.ui

import android.content.Intent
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alan.dashcam.MainViewModel
import com.alan.dashcam.SavedVideo
import com.alan.dashcam.data.DlTask
import com.alan.dashcam.data.DownloadEngine
import com.alan.dashcam.data.TState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DownloadsScreen(vm: MainViewModel, onPlay: (SavedVideo) -> Unit, onEdit: (List<SavedVideo>) -> Unit) {
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var seg by remember { mutableStateOf(0) }
    val tasks by DownloadEngine.tasks.collectAsState()
    val saved by vm.saved.collectAsState()
    var delTarget by remember { mutableStateOf<SavedVideo?>(null) }
    val ctx = LocalContext.current

    LaunchedEffect(seg, tasks.count { it.state == TState.DONE }) {
        if (seg == 1 || tasks.any { it.state == TState.DONE }) vm.refreshSaved()
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Text(
            "下载", color = CText, fontSize = 22.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
        )
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("进行中 (${tasks.count { it.active }})", "已下载 (${saved.size})").forEachIndexed { i, t ->
                val on = seg == i
                Box(
                    Modifier.clip(RoundedCornerShape(20.dp))
                        .background(if (on) CAccent else CCard2)
                        .clickable { seg = i }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) { Text(t, color = if (on) CAccentDark else CText, fontSize = 13.sp) }
            }
        }
        Spacer(Modifier.height(8.dp))

        if (seg == 0) {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostBtn("全部暂停") { DownloadEngine.pauseAll() }
                GhostBtn("全部继续") { DownloadEngine.resumeAll() }
                GhostBtn("清除已完成") { DownloadEngine.clearFinished() }
            }
            Spacer(Modifier.height(8.dp))
            if (tasks.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("没有下载任务", color = CMuted) }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(tasks, key = { it.file.path }) { t -> TaskCard(t) }
                }
            }
        } else {
            if (saved.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Text("还没有下载过视频", color = CMuted) }
            } else {
                if (picked.size >= 2) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryBtn("合并所选 ${picked.size} 个") { onEdit(saved.filter { it.uri.toString() in picked }); picked = emptySet() }
                        GhostBtn("取消选择") { picked = emptySet() }
                    }
                }
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(saved, key = { it.uri.toString() }) { v ->
                        CardBox {
                            Text(v.name, color = CText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(v.takenMs))
                            Text("$date · ${fmtSize(v.size)}", color = CMuted, fontSize = 12.sp)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                PrimaryBtn("播放") { onPlay(v) }
                                GhostBtn("编辑") { onEdit(listOf(v)) }
                                GhostBtn(if (v.uri.toString() in picked) "✓" else "选") {
                                    val k = v.uri.toString()
                                    picked = if (k in picked) picked - k else picked + k
                                }
                                GhostBtn("分享") {
                                    val i = Intent(Intent.ACTION_SEND).setType("video/mp4")
                                        .putExtra(Intent.EXTRA_STREAM, v.uri)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    ctx.startActivity(Intent.createChooser(i, "分享视频"))
                                }
                                GhostBtn("删除", danger = true) { delTarget = v }
                            }
                        }
                    }
                }
            }
        }
    }

    delTarget?.let { v ->
        AlertDialog(
            onDismissRequest = { delTarget = null },
            title = { Text("从手机删除？") },
            text = { Text(v.name) },
            confirmButton = { TextButton(onClick = { delTarget = null; vm.deleteSaved(v) }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { delTarget = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun TaskCard(t: DlTask) {
    val stateText = when (t.state) {
        TState.QUEUED -> "排队中"
        TState.DOWNLOADING -> "下载中"
        TState.CONVERTING -> "转换声音中"
        TState.DONE -> "完成"
        TState.FAILED -> "失败"
        TState.CANCELED -> "已取消"
        TState.PAUSED -> "已暂停"
    }
    CardBox {
        Text(t.file.name, color = CText, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(6.dp))
        val frac = if (t.total > 0) t.done.toFloat() / t.total else 0f
        if (t.state != TState.DONE) Bar(frac)
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            Text(
                "$stateText · ${fmtSize(t.done)} / ${fmtSize(t.total)} ${fmtSpeed(t.speed)}",
                color = if (t.state == TState.FAILED) CDanger else CMuted,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f),
            )
        }
        if (t.note.isNotEmpty()) Text(t.note, color = CMuted, fontSize = 12.sp)
        if (t.active || t.state == TState.PAUSED || t.state == TState.FAILED) {
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = { DownloadEngine.cancel(t.file.path) }) { Text("取消", color = CDanger) }
        }
    }
}
