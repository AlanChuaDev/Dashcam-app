package com.alan.dashcam.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alan.dashcam.MainViewModel

@Composable
fun HomeScreen(vm: MainViewModel, go: (Int) -> Unit, onLive: () -> Unit, onSettings: () -> Unit) {
    val d by vm.dash.collectAsState()
    val ctx = LocalContext.current
    var confirmOff by remember { mutableStateOf(false) }

    Column(
        Modifier.statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("行车记录助手", color = CText, fontSize = 22.sp, fontWeight = FontWeight.Bold)

        if (d.connected) {
            CardBox(bg = CAccentSoft, border = CAccent.copy(alpha = 0.4f)) {
                Text("● 已连接记录仪", color = CAccent, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                val rec = when (d.recording) {
                    true -> "录像中"
                    false -> "未在录像"
                    null -> "未知"
                }
                Text("录像状态：$rec", color = CText, fontSize = 14.sp)
                Text("SD 卡：${if (d.sd == "READY") "正常" else d.sd.ifEmpty { "未知" }}", color = CText, fontSize = 14.sp)
                if (d.fw.isNotEmpty()) Text("固件：${d.fw}", color = CMuted, fontSize = 12.sp)
            }
            CardBox(bg = if (d.clockChanged) CCard else CCard) {
                Text("时钟", color = CMuted, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                Text(d.clockText, color = CText, fontSize = 14.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryBtn("浏览文件", Modifier.weight(1f)) { go(1) }
                GhostBtn("已下载", Modifier.weight(1f)) { go(2) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostBtn("实时预览", Modifier.weight(1f)) { onLive() }
                GhostBtn("记录仪设置", Modifier.weight(1f)) { onSettings() }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostBtn("诊断", Modifier.weight(1f)) { go(3) }
                GhostBtn("关闭记录仪 Wi-Fi", Modifier.weight(1f), danger = true) { confirmOff = true }
            }
        } else {
            CardBox(bg = CWarnBg, border = CWarn.copy(alpha = 0.4f)) {
                Text(if (d.busy) "正在连接…" else "未连接记录仪", color = CWarn, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Spacer(Modifier.height(6.dp))
                Text(d.msg, color = CText, fontSize = 14.sp)
            }
            CardBox {
                Text("连接步骤", color = CText, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                Text("1. 在记录仪上开启 Wi-Fi\n2. 在手机 Wi-Fi 里连接记录仪热点\n3. 如果提示「无法上网」，选择「保持连接」\n4. 回到本应用，会自动连接并校时", color = CMuted, fontSize = 13.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryBtn("打开 Wi-Fi 设置", Modifier.weight(1f)) {
                    ctx.startActivity(Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                GhostBtn("重试", Modifier.weight(1f), enabled = !d.busy) { vm.connect() }
            }
            GhostBtn("已下载的视频", Modifier.fillMaxWidth()) { go(2) }
        }
    }

    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            title = { Text("关闭记录仪 Wi-Fi？") },
            text = { Text("关闭后需要在记录仪上重新开启 Wi-Fi。") },
            confirmButton = { TextButton(onClick = { confirmOff = false; vm.wifiOff() }) { Text("关闭") } },
            dismissButton = { TextButton(onClick = { confirmOff = false }) { Text("取消") } },
        )
    }
}
