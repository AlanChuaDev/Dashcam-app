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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.alan.dashcam.data.DashApi
import com.alan.dashcam.data.DashNet
import com.alan.dashcam.data.PlaybackSession
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

private fun fmtTime(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** 在线回放（记录仪上的文件）：用 VLC 播放，VLC 自带解码记录仪的 ADPCM 声音 */
@Composable
fun VlcPlayerScreen(target: PlayTarget, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as? Activity
    var status by remember { mutableStateOf("连接中…") }
    var error by remember { mutableStateOf<String?>(null) }
    var isPlayingNow by remember { mutableStateOf(false) }
    var timeMs by remember { mutableStateOf(0L) }
    var lengthMs by remember { mutableStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableStateOf(0f) }
    var landscape by remember { mutableStateOf(false) }
    val holder = remember { booleanArrayOf(false) } // 是否持有回放会话

    val libVlc = remember { LibVLC(ctx, arrayListOf("--network-caching=3000")) }
    val player = remember { MediaPlayer(libVlc) }

    fun startPlay() {
        val media = Media(libVlc, Uri.parse(DashApi.BASE + (target.remotePath ?: "")))
        media.addOption(":network-caching=3000")
        player.media = media
        media.release()
        player.play()
    }

    DisposableEffect(Unit) {
        DashNet.bind(ctx, true) // 让 VLC 走记录仪的 Wi-Fi
        player.setEventListener { e ->
            when (e.type) {
                MediaPlayer.Event.Opening -> status = "连接中…"
                MediaPlayer.Event.Buffering -> status = if (e.buffering < 100f) "缓冲 ${e.buffering.toInt()}%" else ""
                MediaPlayer.Event.Playing -> {
                    isPlayingNow = true
                    status = ""
                }
                MediaPlayer.Event.Paused -> isPlayingNow = false
                MediaPlayer.Event.Stopped -> isPlayingNow = false
                MediaPlayer.Event.EndReached -> {
                    isPlayingNow = false
                    status = "播放结束"
                }
                MediaPlayer.Event.EncounteredError -> error = "播放失败：无法打开或解码这个视频"
                MediaPlayer.Event.TimeChanged -> timeMs = e.timeChanged
                MediaPlayer.Event.LengthChanged -> lengthMs = e.lengthChanged
            }
        }
        onDispose {
            player.setEventListener(null)
            player.stop()
            player.detachViews()
            player.release()
            libVlc.release()
            DashNet.bind(ctx, false)
            if (holder[0]) {
                holder[0] = false
                PlaybackSession.release()
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    LaunchedEffect(Unit) {
        try {
            PlaybackSession.acquire()
            holder[0] = true
            startPlay()
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    BackHandler { onClose() }

    Column(Modifier.fillMaxSize().background(CBg).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GhostBtn("返回") { onClose() }
            Column(Modifier.weight(1f)) {
                Text(target.title, color = CText, fontSize = 13.sp, maxLines = 1)
                if (target.subtitle.isNotEmpty()) Text(target.subtitle, color = CMuted, fontSize = 11.sp)
            }
            GhostBtn(if (landscape) "竖屏" else "横屏") {
                landscape = !landscape
                activity?.requestedOrientation =
                    if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            AndroidView(
                factory = { c -> VLCVideoLayout(c).also { player.attachViews(it, null, false, false) } },
                modifier = Modifier.fillMaxSize(),
            )
            if (status.isNotEmpty()) {
                Text(status, color = Color.White, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center))
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GhostBtn(if (isPlayingNow) "暂停" else "播放") {
                if (isPlayingNow) {
                    player.pause()
                } else if (status == "播放结束") {
                    player.stop()
                    startPlay()
                } else {
                    player.play()
                }
            }
            Text("${fmtTime(if (dragging) dragValue.toLong() else timeMs)} / ${fmtTime(lengthMs)}", color = CText, fontSize = 12.sp)
            val maxV = if (lengthMs > 0) lengthMs.toFloat() else 1f
            Slider(
                value = (if (dragging) dragValue else timeMs.toFloat()).coerceIn(0f, maxV),
                onValueChange = {
                    dragging = true
                    dragValue = it
                },
                onValueChangeFinished = {
                    player.time = dragValue.toLong()
                    dragging = false
                },
                valueRange = 0f..maxV,
                modifier = Modifier.weight(1f),
            )
        }
        if (error != null) {
            Text(error ?: "", color = CDanger, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
        }
    }
}
