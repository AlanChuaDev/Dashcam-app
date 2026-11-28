package com.alan.dashcam.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alan.dashcam.MainViewModel

@Composable
fun DiagScreen(vm: MainViewModel) {
    val log by vm.diagLog.collectAsState()
    val clip = LocalClipboardManager.current
    Column(
        Modifier.fillMaxSize().statusBarsPadding().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("诊断", color = CText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
        Text("用来验证记录仪的实际行为，结果可复制发给我。", color = CMuted, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostBtn("时钟", Modifier.weight(1f)) { vm.diag("clock") }
            GhostBtn("设置", Modifier.weight(1f)) { vm.diag("menu") }
            GhostBtn("状态", Modifier.weight(1f)) { vm.diag("status") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostBtn("回放会停录像？", Modifier.weight(1f)) { vm.diag("playback") }
            GhostBtn("断点续传", Modifier.weight(1f)) { vm.diag("range") }
            GhostBtn("速度/并发", Modifier.weight(1f)) { vm.diag("speed") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryBtn("复制日志", Modifier.weight(1f), enabled = log.isNotEmpty()) { clip.setText(AnnotatedString(log)) }
            GhostBtn("清空", Modifier.weight(1f)) { vm.clearLog() }
        }
        Column(
            Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(CCard)
                .verticalScroll(rememberScrollState()).padding(10.dp),
        ) {
            SelectionContainer {
                Text(
                    if (log.isEmpty()) "（还没有日志）" else log,
                    color = CText, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
    }
}
