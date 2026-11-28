package com.alan.dashcam.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import com.alan.dashcam.data.DashNet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.alan.dashcam.data.DashApi

private val candidates = listOf(
    "rtsp://192.72.1.1:554/liveRTSP/av1",
    "rtsp://192.72.1.1:554/liveRTSP/v1",
    "rtsp://192.72.1.1:554/xxxx.sdp",
    "rtsp://192.72.1.1:554/live",
    "rtsp://192.72.1.1:554/",
    "rtsp://192.72.1.1/liveRTSP/av1",
    "rtsp://192.72.1.1/liveRTSP/v1",
    "rtsp://192.72.1.1/xxxx.sdp",
)

@OptIn(UnstableApi::class)
@Composable
fun LiveScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf(candidates[0]) }
    var status by remember { mutableStateOf("选一个地址，点「开始」") }
    var tcp by remember { mutableStateOf(false) }
    val player = remember { ExoPlayer.Builder(ctx).build() }

    DisposableEffect(Unit) {
        DashNet.bind(ctx, true)
        CoroutineScope(Dispatchers.IO).launch { try { DashApi.playback("exit") } catch (e: Exception) { } }
        val l = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                status = "失败：${e.errorCodeName} ${e.cause?.message ?: e.message ?: ""}"
            }

            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_READY) status = "直播中"
                if (state == Player.STATE_BUFFERING) status = "缓冲中…"
            }
        }
        player.addListener(l)
        onDispose {
            player.removeListener(l)
            player.release()
            DashNet.bind(ctx, false)
        }
    }
    BackHandler { onClose() }

    fun start() {
        status = "连接中…"
        val src = RtspMediaSource.Factory().setForceUseRtpTcp(tcp).setTimeoutMs(8000)
            .createMediaSource(MediaItem.fromUri(Uri.parse(url.trim())))
        player.setMediaSource(src)
        player.prepare()
        player.playWhenReady = true
    }

    Column(
        Modifier.fillMaxSize().background(CBg).statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            GhostBtn("返回") { onClose() }
            Text("实时预览（实验）", color = CText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        }
        Box(Modifier.fillMaxWidth().height(220.dp).background(Color.Black)) {
            AndroidView(
                factory = { c -> PlayerView(c).apply { this.player = player; useController = false } },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(status, color = CMuted, fontSize = 13.sp)
        OutlinedTextField(value = url, onValueChange = { url = it }, label = { Text("RTSP 地址") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        candidates.forEach { c ->
            GhostBtn(c.removePrefix("rtsp://"), Modifier.fillMaxWidth()) { url = c; start() }
        }
        GhostBtn(if (tcp) "传输方式：TCP（点此换 UDP）" else "传输方式：UDP（点此换 TCP）", Modifier.fillMaxWidth()) { tcp = !tcp }
        PrimaryBtn("开始", Modifier.fillMaxWidth()) { start() }
        Text(
            "554 端口确定是 RTSP，但路径仍是猜的。每个都点一下，把底部状态文字（失败原因）截图发我。",
            color = CWarn, fontSize = 12.sp,
        )
    }
}
