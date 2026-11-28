package com.alan.dashcam.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.alan.dashcam.data.DashApi
import com.alan.dashcam.data.DashNet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

// 抓包确认：VLC 用的就是这个地址，H.264，UDP，无需认证
private const val LIVE_URL = "rtsp://192.72.1.1/liveRTSP/v1"

@Composable
fun LiveScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var status by remember { mutableStateOf("点「开始」") }
    var tcp by remember { mutableStateOf(false) }

    val libVlc = remember { LibVLC(ctx, arrayListOf("--no-audio", "-vv")) }
    val player = remember { MediaPlayer(libVlc) }

    DisposableEffect(Unit) {
        DashNet.bind(ctx, true)
        // 如果记录仪还在回放模式，先退出
        CoroutineScope(Dispatchers.IO).launch { try { DashApi.playback("exit") } catch (e: Exception) { } }
        player.setEventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Opening -> status = "连接中…"
                MediaPlayer.Event.Buffering -> if (e.buffering < 100f) status = "缓冲 ${e.buffering.toInt()}%"
                MediaPlayer.Event.Playing -> status = "直播中"
                MediaPlayer.Event.EncounteredError -> status = "播放失败（RTSP 连接或解码出错）"
                MediaPlayer.Event.EndReached -> status = "已结束"
            }
        }
        onDispose {
            player.setEventListener(null)
            player.stop()
            player.detachViews()
            player.release()
            libVlc.release()
            DashNet.bind(ctx, false)
        }
    }
    BackHandler { onClose() }

    fun start() {
        status = "连接中…"
        player.stop()
        val media = Media(libVlc, Uri.parse(LIVE_URL))
        media.addOption(":network-caching=300")
        if (tcp) media.addOption(":rtsp-tcp")
        player.media = media
        media.release()
        player.play()
    }

    Column(
        Modifier.fillMaxSize().background(CBg).statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostBtn("返回") { onClose() }
            Text("实时预览", color = CText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(220.dp).background(Color.Black)) {
            AndroidView(
                factory = { c -> VLCVideoLayout(c).also { player.attachViews(it, null, false, false) } },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(status, color = CMuted, fontSize = 13.sp)
        GhostBtn(if (tcp) "传输方式：TCP（点此换 UDP）" else "传输方式：UDP（点此换 TCP）", Modifier.fillMaxWidth()) { tcp = !tcp }
        PrimaryBtn("开始", Modifier.fillMaxWidth()) { start() }
    }
}
