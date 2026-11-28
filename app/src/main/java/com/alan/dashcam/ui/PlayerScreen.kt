package com.alan.dashcam.ui

import android.app.Activity
import android.content.pm.ActivityInfo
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.alan.dashcam.data.DashApi
import com.alan.dashcam.data.DashNet
import com.alan.dashcam.data.PlaybackSession
import com.alan.dashcam.data.AdpcmSidecar
import com.alan.dashcam.data.Mp4Probe
import com.alan.dashcam.data.SidecarPlayer
import com.alan.dashcam.data.SidecarSink
import com.alan.dashcam.data.StreamAudio
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** remotePath 不为空 = 在线播放记录仪上的文件；否则播放手机里的 localUri */
class PlayTarget(val title: String, val subtitle: String, val remotePath: String?, val localUri: Uri?)

@OptIn(UnstableApi::class)
@Composable
fun PlayerScreen(target: PlayTarget, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val remote = target.remotePath != null
    var error by remember { mutableStateOf<String?>(null) }
    var noAudio by remember { mutableStateOf(false) }
    var soundOn by remember { mutableStateOf(false) }
    val sidecarPlayer = remember { arrayOf<SidecarPlayer?>(null) }
    var landscape by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val holder = remember { booleanArrayOf(false) } // 是否持有回放会话

    val player = remember {
        val factory = if (remote) {
            val http = OkHttpDataSource.Factory(DashNet.client(20))
            DefaultMediaSourceFactory(
                androidx.media3.datasource.DataSource.Factory {
                    androidx.media3.datasource.TeeDataSource(http.createDataSource(), SidecarSink())
                },
            )
        } else {
            DefaultMediaSourceFactory(DefaultDataSource.Factory(ctx))
        }
        ExoPlayer.Builder(ctx).setMediaSourceFactory(factory).build()
    }

    LaunchedEffect(target) {
        try {
            val uri = if (remote) Uri.parse(DashApi.BASE + target.remotePath) else target.localUri!!
            if (remote) {
                PlaybackSession.acquire()
                holder[0] = true
                StreamAudio.sidecar = null
                val info = withContext(Dispatchers.IO) {
                    try {
                        Mp4Probe.fetchMoov(DashNet.client(20), uri.toString())?.let { Mp4Probe.parseAudio(it) }
                    } catch (e: Exception) {
                        null
                    }
                }
                if (info != null && info.isMsIma) {
                    val sc = AdpcmSidecar(info)
                    StreamAudio.sidecar = sc
                    val sp = SidecarPlayer(sc)
                    sidecarPlayer[0] = sp
                    sp.start()
                    soundOn = true
                }
            }
            player.setMediaItem(MediaItem.fromUri(uri))
            player.prepare()
            player.playWhenReady = true
        } catch (e: Exception) {
            error = e.message ?: e.javaClass.simpleName
        }
    }

    DisposableEffect(player) {
        val l = object : Player.Listener {
            override fun onPlayerError(e: PlaybackException) {
                error = "播放失败：${e.errorCodeName}" + (e.cause?.message?.let { "（$it）" } ?: "")
            }

            override fun onTracksChanged(tracks: Tracks) {
                noAudio = tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO && !it.isSupported } ||
                    (tracks.groups.isNotEmpty() && tracks.groups.none { it.type == C.TRACK_TYPE_AUDIO })
            }
        }
        player.addListener(l)
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val tick = object : Runnable {
            override fun run() {
                sidecarPlayer[0]?.let {
                    it.posMs = player.currentPosition
                    it.playing = player.isPlaying
                }
                h.postDelayed(this, 40)
            }
        }
        h.post(tick)
        onDispose {
            h.removeCallbacks(tick)
            sidecarPlayer[0]?.stop()
            sidecarPlayer[0] = null
            StreamAudio.sidecar = null
            player.removeListener(l)
            player.release()
            if (holder[0]) {
                holder[0] = false
                PlaybackSession.release()
            }
            (ctx as? Activity)?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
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
            if (!remote) GhostBtn("截图") {
                val pos = player.currentPosition
                val uri = target.localUri
                if (uri != null) scope.launch(Dispatchers.IO) {
                    val ok = saveFrame(ctx, uri, pos)
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(ctx, if (ok) "截图已保存到 Pictures/行车记录助手" else "截图失败", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            GhostBtn(if (landscape) "竖屏" else "横屏") {
                landscape = !landscape
                (ctx as? Activity)?.requestedOrientation =
                    if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().background(androidx.compose.ui.graphics.Color.Black)) {
            AndroidView(
                factory = { c -> PlayerView(c).apply { this.player = player; useController = true } },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (error != null) {
            Text(error ?: "", color = CDanger, fontSize = 13.sp, modifier = Modifier.padding(12.dp))
        } else if (noAudio && !soundOn) {
            Text(
                "提示：记录仪的声音是专用格式，在线播放没有声音。下载后会自动转成 AAC，播放有声音。",
                color = CWarn, fontSize = 12.sp, modifier = Modifier.padding(12.dp),
            )
        }
    }
}

private fun saveFrame(ctx: android.content.Context, uri: Uri, posMs: Long): Boolean {
    return try {
        val r = android.media.MediaMetadataRetriever()
        r.setDataSource(ctx, uri)
        val bmp = r.getFrameAtTime(posMs * 1000, android.media.MediaMetadataRetriever.OPTION_CLOSEST) ?: return false
        r.release()
        val v = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, "截图_${System.currentTimeMillis()}.jpg")
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/行车记录助手")
        }
        val out = ctx.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: return false
        ctx.contentResolver.openOutputStream(out)?.use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) } ?: return false
        true
    } catch (e: Exception) {
        false
    }
}
