package com.alan.dashcam.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alan.dashcam.MainViewModel

private val editable = linkedMapOf(
    "LoopingVideo" to ("循环录像分段" to listOf("1MIN", "3MIN", "5MIN")),
    "Flicker" to ("抗闪烁频率" to listOf("50HZ", "60HZ")),
    "GSensor" to ("碰撞灵敏度" to listOf("OFF", "LOW", "MID", "HIGH")),
    "UpsideDown" to ("画面翻转" to listOf("OFF", "ON")),
    "StatusLights" to ("状态灯" to listOf("OFF", "ON")),
    "SoundIndicator" to ("提示音" to listOf("OFF", "ON")),
)

@Composable
fun SettingsScreen(vm: MainViewModel, onClose: () -> Unit) {
    val menu by vm.menu.collectAsState()
    LaunchedEffect(Unit) { vm.loadMenu() }
    BackHandler { onClose() }
    Column(
        Modifier.fillMaxSize().background(CBg).statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostBtn("返回") { onClose() }
            Text("记录仪设置（实验）", color = CText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Text("修改后会重新读取确认。如果数值没变，说明记录仪不接受这种改法，请告诉我。", color = CWarn, fontSize = 12.sp)
        if (menu.isEmpty()) Text("读取中，或未连接记录仪", color = CMuted)
        editable.forEach { (key, def) ->
            val cur = menu["Camera.Menu.$key"] ?: return@forEach
            CardBox {
                Text("${def.first}（$key）", color = CText, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    def.second.forEach { v ->
                        val on = cur == v
                        Box(
                            Modifier.clip(RoundedCornerShape(20.dp)).background(if (on) CAccent else CCard2)
                                .clickable { if (!on) vm.setOption(key, v) }.padding(horizontal = 12.dp, vertical = 6.dp),
                        ) { Text(v, color = if (on) CAccentDark else CText, fontSize = 12.sp) }
                    }
                }
                if (cur !in def.second) Text("当前值：$cur", color = CMuted, fontSize = 12.sp)
            }
        }
        CardBox {
            Text("其他设置（只读）", color = CText, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            menu.filterKeys { it.removePrefix("Camera.Menu.") !in editable.keys }.forEach { (k, v) ->
                Text("${k.removePrefix("Camera.Menu.")} = $v", color = CMuted, fontSize = 12.sp)
            }
        }
    }
}
