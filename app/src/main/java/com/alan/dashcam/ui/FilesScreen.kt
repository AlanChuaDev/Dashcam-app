package com.alan.dashcam.ui

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alan.dashcam.MainViewModel
import com.alan.dashcam.data.DashApi
import com.alan.dashcam.data.Kind
import com.alan.dashcam.data.RemoteFile
import com.alan.dashcam.data.Saved
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val thumbCache = LruCache<String, Bitmap>(80)
private val thumbGate = Semaphore(2)

@Composable
private fun Thumb(f: RemoteFile, onClick: () -> Unit) {
    val bmp by produceState<Bitmap?>(thumbCache.get(f.path), f.path) {
        if (value == null) {
            val b = try {
                thumbGate.withPermit { DashApi.thumb(f) }
            } catch (e: Exception) {
                null
            }
            if (b != null) thumbCache.put(f.path, b)
            value = b
        }
    }
    Box(
        Modifier.width(96.dp).height(54.dp).clip(RoundedCornerShape(8.dp)).background(CCard2).clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Box(
            Modifier.size(26.dp).clip(RoundedCornerShape(13.dp)).background(Color(0x99000000)),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(18.dp)) }
    }
}

private sealed interface Row2 {
    data class Header(val title: String, val files: List<RemoteFile>) : Row2
    data class Item(val f: RemoteFile) : Row2
}

private fun dayTitle(d: LocalDate): String {
    val today = LocalDate.now()
    return when (d) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> d.format(DateTimeFormatter.ofPattern("yyyy年M月d日"))
    } + " · " + d.format(DateTimeFormatter.ofPattern("MM-dd"))
}

@Composable
fun FilesScreen(vm: MainViewModel, onPlay: (RemoteFile) -> Unit) {
    val connected by vm.dash.collectAsState()
    val normal by vm.normal.collectAsState()
    val event by vm.event.collectAsState()
    val moreN by vm.moreNormal.collectAsState()
    val moreE by vm.moreEvent.collectAsState()
    val busy by vm.listBusy.collectAsState()
    val err by vm.listError.collectAsState()
    val sel by vm.selected.collectAsState()
    val savedNames by Saved.names.collectAsState()
    var tab by remember { mutableStateOf(0) } // 0 全部 1 循环 2 事件
    var confirmDel by remember { mutableStateOf(false) }
    var confirmClean by remember { mutableStateOf(false) }

    val files = when (tab) {
        1 -> normal
        2 -> event
        else -> (normal + event)
    }.sortedByDescending { it.time }
    val rows = ArrayList<Row2>()
    files.groupBy { it.time.toLocalDate() }.forEach { (d, l) ->
        rows.add(Row2.Header(dayTitle(d), l))
        l.forEach { rows.add(Row2.Item(it)) }
    }
    val recording = connected.recording == true
    val newestNormal = normal.maxByOrNull { it.time }?.path
    val selFiles = files.filter { it.path in sel }
    val selSize = selFiles.sumOf { it.size }
    val hasMore = when (tab) { 1 -> moreN; 2 -> moreE; else -> moreN || moreE }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("文件", color = CText, fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            TextButton(onClick = { vm.refreshLists() }, enabled = !busy && connected.connected) { Text("刷新") }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("全部", "循环录像", "事件锁定").forEachIndexed { i, t ->
                val on = tab == i
                Box(
                    Modifier.clip(RoundedCornerShape(20.dp))
                        .background(if (on) CAccent else CCard2)
                        .clickable { tab = i }
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) { Text(t, color = if (on) CAccentDark else CText, fontSize = 13.sp) }
            }
        }
        Spacer(Modifier.height(8.dp))

        if (!connected.connected) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("未连接记录仪，请先到首页连接", color = CMuted)
            }
        } else {
            val cleanable = normal.filter { it.name in savedNames && !(recording && it.path == newestNormal) }
            if (cleanable.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("已下载的循环录像 ${cleanable.size} 个，占 ${fmtSize(cleanable.sumOf { it.size })}", color = CMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = { confirmClean = true }) { Text("清理空间", fontSize = 12.sp) }
                }
            }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (err != null) {
                    item { Text(err ?: "", color = CDanger, modifier = Modifier.padding(16.dp), fontSize = 13.sp) }
                }
                if (rows.isEmpty() && !busy && err == null) {
                    item { Text("没有文件", color = CMuted, modifier = Modifier.padding(16.dp)) }
                }
                items(rows) { r ->
                    when (r) {
                        is Row2.Header -> {
                            val all = r.files.all { it.path in sel }
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(r.title, color = CMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                                val paths = r.files.filter { !(recording && it.path == newestNormal) }.map { it.path }.toSet()
                                TextButton(onClick = {
                                    vm.setSelected(if (all) sel - paths else sel + paths)
                                }) { Text(if (all) "取消" else "全选", fontSize = 12.sp) }
                            }
                        }
                        is Row2.Item -> {
                            val f = r.f
                            val isRec = recording && f.path == newestNormal
                            val checked = f.path in sel
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = !isRec) { vm.toggle(f.path) }
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.size(22.dp).clip(RoundedCornerShape(6.dp))
                                        .background(if (checked) CAccent else CCard2),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (checked) Icon(Icons.Filled.Check, null, tint = CAccentDark, modifier = Modifier.size(16.dp))
                                }
                                Spacer(Modifier.width(10.dp))
                                Thumb(f) { if (!isRec) onPlay(f) }
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(f.time.format(DateTimeFormatter.ofPattern("HH:mm:ss")), color = CText, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                                    Text("${fmtSize(f.size)} · ${f.seconds.toInt()} 秒 · ${f.height}P", color = CMuted, fontSize = 12.sp)
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (f.kind == Kind.EVENT) Tag("事件", CWarn, CWarnBg)
                                        if (f.name in savedNames) Tag("已下载")
                                        if (isRec) Tag("录像中", CDanger, CDangerBg)
                                    }
                                }
                            }
                        }
                    }
                }
                item {
                    if (hasMore) {
                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                            GhostBtn(if (busy) "加载中…" else "加载更多", enabled = !busy) {
                                if (tab != 2 && moreN) vm.loadMore(Kind.NORMAL)
                                else vm.loadMore(Kind.EVENT)
                            }
                        }
                    } else if (busy) {
                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) { Text("加载中…", color = CMuted) }
                    }
                }
            }
            if (sel.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().background(CCard).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("已选 ${sel.size} 个 · ${fmtSize(selSize)}", color = CText, fontSize = 13.sp, modifier = Modifier.weight(1f))
                    GhostBtn("删除", danger = true) { confirmDel = true }
                    PrimaryBtn("下载") { vm.downloadSelected() }
                }
            }
        }
    }

    LaunchedEffect(connected.connected) {
        if (!connected.connected) vm.setSelected(emptySet())
    }

    if (confirmDel) {
        AlertDialog(
            onDismissRequest = { confirmDel = false },
            title = { Text("删除 ${sel.size} 个文件？") },
            text = { Text("会直接从记录仪 SD 卡删除，无法恢复。没下载的视频将永久丢失。") },
            confirmButton = { TextButton(onClick = { confirmDel = false; vm.deleteSelected() }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { confirmDel = false }) { Text("取消") } },
        )
    }

    if (confirmClean) {
        val list = normal.filter { it.name in savedNames && !(recording && it.path == newestNormal) }
        AlertDialog(
            onDismissRequest = { confirmClean = false },
            title = { Text("清理 ${list.size} 个已下载的视频？") },
            text = { Text("这些已经保存在手机里，会从记录仪 SD 卡删除，腾出 ${fmtSize(list.sumOf { it.size })}。事件锁定视频不会动。") },
            confirmButton = { TextButton(onClick = { confirmClean = false; vm.deleteFiles(list) }) { Text("清理") } },
            dismissButton = { TextButton(onClick = { confirmClean = false }) { Text("取消") } },
        )
    }
}
