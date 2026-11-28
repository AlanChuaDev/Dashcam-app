package com.alan.dashcam.ui

import android.app.Activity
import android.content.pm.ActivityInfo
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
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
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
private const val LIVE_URL_AV = "rtsp://192.72.1.1/liveRTSP/av1" // 尝试带声音的地址（未验证）

@Composable
fun LiveScreen(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    var status by remember { mutableStateOf("点「开始」") }
    var tcp by remember { mutableStateOf(false) }
    var withAudio by remember { mutableStateOf(false) }
    var full by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    val libVlc = remember { LibVLC(ctx, arrayListOf("-vv")) }
    val player = remember { MediaPlayer(libVlc) }

    // 全屏：横屏 + 隐藏状态栏/导航栏（从屏幕边缘滑一下可临时唤出）
    fun setFull(on: Boolean) {
        full = on
        val a = activity ?: return
        a.requestedOrientation =
            if (on) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val w = a.window
        val c = WindowCompat.getInsetsController(w, w.decorView)
        if (on) {
            c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            c.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            c.show(WindowInsetsCompat.Type.systemBars())
        }
    }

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
            // 退出时恢复竖屏和系统栏
            activity?.let { a ->
                a.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val w = a.window
                WindowCompat.getInsetsController(w, w.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    BackHandler { if (full) setFull(false) else onClose() }

    fun start() {
        status = "连接中…"
        player.stop()
        val media = Media(libVlc, Uri.parse(if (withAudio) LIVE_URL_AV else LIVE_URL))
        media.addOption(":network-caching=300")
        if (tcp) media.addOption(":rtsp-tcp")
        player.media = media
        media.release()
        player.play()
    }

    // 注意：视频框在两种模式下是同一个位置，画面不会被重建
    Column(
        (if (full) Modifier.fillMaxSize().background(Color.Black)
        else Modifier.fillMaxSize().background(CBg).statusBarsPadding().verticalScroll(scroll).padding(16.dp)),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!full) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostBtn("返回") { onClose() }
                Text("实时预览", color = CText, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
        }
        Box(
            (if (full) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(220.dp)).background(Color.Black),
        ) {
            AndroidView(
                factory = { c -> VLCVideoLayout(c).also { player.attachViews(it, null, false, false) } },
                modifier = Modifier.fillMaxSize(),
            )
            GhostBtn(if (full) "退出全屏" else "全屏", Modifier.align(Alignment.TopEnd).padding(8.dp)) { setFull(!full) }
            if (full) {
                Text(
                    status, color = Color.White, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                )
            }
        }
        if (!full) {
            Text(status, color = CMuted, fontSize = 13.sp)
            GhostBtn(if (withAudio) "地址：av1（试带声音，点此换回 v1）" else "地址：v1（仅视频，点此试 av1 带声音）", Modifier.fillMaxWidth()) { withAudio = !withAudio }
            GhostBtn(if (tcp) "传输方式：TCP（点此换 UDP）" else "传输方式：UDP（点此换 TCP）", Modifier.fillMaxWidth()) { tcp = !tcp }
            PrimaryBtn("开始", Modifier.fillMaxWidth()) { start() }
        }
    }
}
