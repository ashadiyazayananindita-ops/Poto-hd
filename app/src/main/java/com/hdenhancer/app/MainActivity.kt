package com.hdenhancer.app

import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.media3.common.Effects
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.*
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@UnstableApi
class MainActivity : ComponentActivity() {

    private lateinit var status: TextView
    private lateinit var bar: ProgressBar
    private lateinit var photoScale: Spinner
    private lateinit var videoRes: Spinner
    private val main = Handler(Looper.getMainLooper())

    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { it?.let(::processPhoto) }
    private val pickVideo = registerForActivityResult(ActivityResultContracts.GetContent()) { it?.let(::processVideo) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (20 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        fun title(t: String) = TextView(this).apply { text = t; textSize = 22f; setPadding(0, pad, 0, pad / 2) }

        root.addView(title("HD Enhancer"))

        root.addView(TextView(this).apply { text = "Foto — pembesaran" })
        photoScale = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("2x", "3x", "4x"))
        }
        root.addView(photoScale)
        root.addView(Button(this).apply { text = "Pilih Foto"; setOnClickListener { pickPhoto.launch("image/*") } })

        root.addView(TextView(this).apply { text = "Video — resolusi tujuan"; setPadding(0, pad, 0, 0) })
        videoRes = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("1080p (Full HD)", "1440p (2K)", "2160p (4K)"))
        }
        root.addView(videoRes)
        root.addView(Button(this).apply { text = "Pilih Video"; setOnClickListener { pickVideo.launch("video/*") } })

        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; visibility = android.view.View.GONE }
        root.addView(bar, LinearLayout.LayoutParams(-1, -2))
        status = TextView(this).apply { text = "Pilih foto atau video."; setPadding(0, pad, 0, 0) }
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun say(t: String) = main.post { status.text = t }

    // ---------- FOTO ----------
    private fun processPhoto(uri: Uri) {
        val wanted = photoScale.selectedItemPosition + 2
        say("Memproses foto…")
        thread {
            try {
                val src = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }
                    ?: throw IllegalStateException("Foto tidak bisa dibaca")
                val maxPixels = 24_000_000.0
                val s = min(wanted.toDouble(), sqrt(maxPixels / (src.width.toDouble() * src.height)))
                if (s < 1.05) { say("Foto sudah sangat besar, tidak diperbesar lagi."); return@thread }
                val tw = (src.width * s).toInt(); val th = (src.height * s).toInt()
                var cur = src
                while (cur.width * 2 < tw) {
                    cur = Bitmap.createScaledBitmap(cur, cur.width * 2, cur.height * 2, true)
                }
                cur = Bitmap.createScaledBitmap(cur, tw, th, true)
                val out = sharpen(cur)
                saveImage(out)
                say("Selesai ✔ ${src.width}x${src.height} → ${tw}x${th}\nTersimpan di Pictures/HD")
            } catch (e: Throwable) { say("Gagal: ${e.message}") }
        }
    }

    // sharpen 3x3, dikerjakan per baris agar hemat memori
    private fun sharpen(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val up = IntArray(w); val mid = IntArray(w); val dn = IntArray(w); val row = IntArray(w)
        val amount = 0.5f
        for (y in 0 until h) {
            src.getPixels(up, 0, w, 0, max(y - 1, 0), w, 1)
            src.getPixels(mid, 0, w, 0, y, w, 1)
            src.getPixels(dn, 0, w, 0, min(y + 1, h - 1), w, 1)
            for (x in 0 until w) {
                val l = max(x - 1, 0); val r = min(x + 1, w - 1)
                var px = 0xFF shl 24
                for (s in 16 downTo 0 step 8) {
                    val c = (mid[x] shr s) and 0xFF
                    val v = 5 * c - ((up[x] shr s) and 0xFF) - ((dn[x] shr s) and 0xFF) -
                            ((mid[l] shr s) and 0xFF) - ((mid[r] shr s) and 0xFF)
                    val res = (c + amount * (v - c)).toInt().coerceIn(0, 255)
                    px = px or (res shl s)
                }
                row[x] = px
            }
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        return out
    }

    private fun saveImage(bmp: Bitmap) {
        val v = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "HD_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/HD")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v)!!
        contentResolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.JPEG, 98, it) }
    }

    // ---------- VIDEO ----------
    private fun processVideo(uri: Uri) {
        val target = intArrayOf(1080, 1440, 2160)[videoRes.selectedItemPosition]
        val bitrate = intArrayOf(16_000_000, 30_000_000, 50_000_000)[videoRes.selectedItemPosition]
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(this, uri)
            val w = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 0
            val h = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 0
            val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toInt() ?: 0
            val height = if (rot == 90 || rot == 270) w else h
            if (height in 1 until target) say("Video asli ${height}p → ${target}p…") else say("Memproses video…")
        } catch (e: Exception) { say("Memproses video…") } finally { mmr.release() }

        val outFile = File(cacheDir, "hd_${System.currentTimeMillis()}.mp4")
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(uri))
            .setEffects(Effects(listOf(), listOf(Presentation.createForHeight(target))))
            .build()
        val encoder = DefaultEncoderFactory.Builder(this)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
            .build()
        val transformer = Transformer.Builder(this)
            .setEncoderFactory(encoder)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    bar.visibility = android.view.View.GONE
                    thread {
                        try { saveVideo(outFile); say("Selesai ✔ Tersimpan di Movies/HD") }
                        catch (e: Throwable) { say("Gagal menyimpan: ${e.message}") }
                        finally { outFile.delete() }
                    }
                }
                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    bar.visibility = android.view.View.GONE
                    say("Gagal: ${exportException.message}")
                }
            })
            .build()

        bar.progress = 0; bar.visibility = android.view.View.VISIBLE
        transformer.start(edited, outFile.absolutePath)
        val holder = ProgressHolder()
        val poll = object : Runnable {
            override fun run() {
                if (transformer.getProgress(holder) != Transformer.PROGRESS_STATE_NOT_STARTED) {
                    bar.progress = holder.progress
                }
                if (bar.visibility == android.view.View.VISIBLE) main.postDelayed(this, 500)
            }
        }
        main.postDelayed(poll, 500)
    }

    private fun saveVideo(file: File) {
        val v = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "HD_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/HD")
        }
        val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v)!!
        contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
    }
}
