package com.alan.dashcam.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.SpannableString
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.Presentation
import androidx.media3.effect.TextOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.google.common.collect.ImmutableList
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class EditItem(
    val uri: Uri,
    val startMs: Long = 0,
    val endMs: Long = -1, // -1 = 到结尾
    val clockBaseMs: Long? = null, // 不为空：叠加走动的时间水印，起点对应该时间
)

@OptIn(UnstableApi::class)
private class ClockOverlay(val baseMs: Long) : TextOverlay() {
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    override fun getText(presentationTimeUs: Long): SpannableString {
        val t = fmt.format(Date(baseMs + presentationTimeUs / 1000))
        val s = SpannableString(t)
        s.setSpan(ForegroundColorSpan(Color.WHITE), 0, s.length, 0)
        s.setSpan(AbsoluteSizeSpan(48), 0, s.length, 0)
        return s
    }

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings =
        OverlaySettings.Builder()
            .setBackgroundFrameAnchor(-0.96f, -0.92f)
            .setOverlayFrameAnchor(-1f, -1f)
            .build()
}

/** 剪切 / 压缩 / 合并 / 时间水印，全部由 Media3 Transformer 完成。必须在主线程调用。 */
@OptIn(UnstableApi::class)
object Editor {
    private val main = Handler(Looper.getMainLooper())

    fun export(
        ctx: Context,
        items: List<EditItem>,
        height: Int?, // 压缩到的高度，null = 保持原画
        outName: String,
        onProgress: (Int) -> Unit,
        onDone: (Uri?, String?) -> Unit,
    ): () -> Unit {
        val app = ctx.applicationContext
        val out = File(app.cacheDir, "export_${System.currentTimeMillis()}.mp4")
        val edited = items.map { it0 ->
            val cc = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(it0.startMs)
                .apply { if (it0.endMs > 0) setEndPositionMs(it0.endMs) }
                .build()
            val mi = MediaItem.Builder().setUri(it0.uri).setClippingConfiguration(cc).build()
            val video = ArrayList<androidx.media3.common.Effect>()
            if (height != null) video.add(Presentation.createForHeight(height))
            if (it0.clockBaseMs != null) {
                video.add(OverlayEffect(ImmutableList.of<androidx.media3.effect.TextureOverlay>(ClockOverlay(it0.clockBaseMs))))
            }
            EditedMediaItem.Builder(mi).setEffects(Effects(ImmutableList.of(), ImmutableList.copyOf(video))).build()
        }
        val composition = Composition.Builder(EditedMediaItemSequence(edited)).build()
        val tf = Transformer.Builder(app)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    val uri = saveToGallery(app, out, outName)
                    out.delete()
                    onDone(uri, if (uri == null) "保存到相册失败" else null)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    out.delete()
                    onDone(null, "导出失败：${exportException.errorCodeName}")
                }
            })
            .build()
        tf.start(composition, out.absolutePath)
        val holder = ProgressHolder()
        var alive = true
        val poll = object : Runnable {
            override fun run() {
                if (!alive) return
                if (tf.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) onProgress(holder.progress)
                main.postDelayed(this, 500)
            }
        }
        main.post(poll)
        return {
            alive = false
            try { tf.cancel() } catch (e: Exception) { }
            out.delete()
        }
    }

    private fun saveToGallery(ctx: Context, f: File, name: String): Uri? {
        return try {
            val r = ctx.contentResolver
            val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val v = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4")
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/行车记录助手/编辑/$day")
                put(MediaStore.Video.Media.DATE_TAKEN, System.currentTimeMillis())
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = r.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v) ?: return null
            r.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } } ?: return null
            val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            r.update(uri, done, null, null)
            uri
        } catch (e: Exception) {
            null
        }
    }
}
