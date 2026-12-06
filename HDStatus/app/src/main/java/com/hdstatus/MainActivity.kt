package com.hdstatus

import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File

class MainActivity : ComponentActivity() {

    companion object {
        const val SEGMENT_MS = 30_000L        // batas status WhatsApp: 30 detik
        const val BITRATE = 6_000_000         // 6 Mbps, naikkan untuk lebih tajam
        const val LONG_SIDE = 1280            // sisi panjang target (portrait 720x1280)
        const val SHORT_SIDE = 720
    }

    private lateinit var info: TextView
    private lateinit var list: LinearLayout
    private lateinit var pickBtn: Button

    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) process(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        pickBtn = Button(this).apply {
            text = "Pilih video"
            setOnClickListener { picker.launch("video/*") }
        }
        info = TextView(this).apply {
            text = "Pilih video. Aplikasi memecah jadi potongan 30 detik, kualitas tinggi."
            setPadding(0, pad, 0, pad)
            gravity = Gravity.START
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(pickBtn)
        root.addView(info)
        root.addView(list)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun process(uri: Uri) {
        list.removeAllViews()
        val dir = File(cacheDir, "status").apply { deleteRecursively(); mkdirs() }

        val mmr = MediaMetadataRetriever()
        val duration: Long
        var w: Int
        var h: Int
        try {
            mmr.setDataSource(this, uri)
            duration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
            w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)!!.toInt()
            h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)!!.toInt()
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0
            if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
        } catch (e: Exception) {
            info.text = "Gagal baca video: ${e.message}"
            return
        } finally {
            mmr.release()
        }

        val portrait = h > w
        val targetH = if (portrait) LONG_SIDE else SHORT_SIDE
        val resize = h > targetH
        val count = ((duration + SEGMENT_MS - 1) / SEGMENT_MS).toInt().coerceAtLeast(1)
        pickBtn.isEnabled = false
        runPart(uri, dir, 0, count, duration, if (resize) targetH else 0)
    }

    private fun runPart(uri: Uri, dir: File, i: Int, count: Int, duration: Long, targetH: Int) {
        if (i >= count) {
            info.text = "Selesai. Ketuk tiap bagian untuk kirim ke Status WhatsApp. Kirim berurutan."
            pickBtn.isEnabled = true
            return
        }
        info.text = "Memproses bagian ${i + 1} dari $count..."
        val start = i * SEGMENT_MS
        val end = minOf(start + SEGMENT_MS, duration)
        val out = File(dir, "status_%03d.mp4".format(i + 1))

        val item = MediaItem.Builder().setUri(uri)
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(start)
                    .setEndPositionMs(end)
                    .build()
            ).build()
        val effects = if (targetH > 0)
            Effects(emptyList(), listOf(Presentation.createForHeight(targetH)))
        else Effects.EMPTY
        val edited = EditedMediaItem.Builder(item).setEffects(effects).build()

        val encoder = DefaultEncoderFactory.Builder(this)
            .setRequestedVideoEncoderSettings(
                VideoEncoderSettings.Builder().setBitrate(BITRATE).build()
            ).build()

        val transformer = Transformer.Builder(this)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setEncoderFactory(encoder)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    addShareButton(out, i + 1, count)
                    runPart(uri, dir, i + 1, count, duration, targetH)
                }
                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    info.text = "Gagal di bagian ${i + 1}: ${exportException.message}"
                    pickBtn.isEnabled = true
                }
            }).build()
        transformer.start(edited, out.absolutePath)
    }

    private fun addShareButton(file: File, n: Int, count: Int) {
        val mb = file.length() / 1024.0 / 1024.0
        list.addView(Button(this).apply {
            text = "Kirim bagian $n/$count ke WhatsApp (%.1f MB)".format(mb)
            setOnClickListener { share(file) }
        })
    }

    private fun share(file: File) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        for (pkg in listOf("com.whatsapp", "com.whatsapp.w4b")) {
            try {
                startActivity(Intent(send).setPackage(pkg))
                return
            } catch (_: ActivityNotFoundException) { }
        }
        Toast.makeText(this, "WhatsApp tidak ditemukan", Toast.LENGTH_LONG).show()
    }
}
