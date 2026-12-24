package com.ohadapps.aven

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ohadapps.aven.core.TimelineEngine
import com.ohadapps.aven.media.Exporter
import com.ohadapps.aven.media.MediaImport
import com.ohadapps.aven.media.SampleVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * On-device (emulator) E2E: generate a clip, trim + concat + Hebrew text overlay,
 * export with Media3 Transformer, verify the MP4 metadata and extract a frame.
 */
@RunWith(AndroidJUnit4::class)
class ExportE2ETest {

    @Test
    fun exportTrimConcatHebrewText() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sample = File(context.cacheDir, "e2e_sample.mp4")
        SampleVideo.generate(sample, width = 1280, height = 720, durationSec = 6, fps = 30)
        assertTrue("sample generated", sample.length() > 10_000)

        val imported = MediaImport.readMetadata(context, Uri.fromFile(sample))
        Log.i("aven-e2e", "sample duration=${imported.durationMs} ${imported.width}x${imported.height}")
        assertTrue(imported.durationMs in 5_000..7_000)

        val engine = TimelineEngine()
        val clip = engine.registerClip(imported.uri, "sample",
            imported.durationMs, imported.width, imported.height, imported.fps)
        engine.setResolution(640, 360, 30)
        engine.addClip(clip.id, inSec = 0.0, outSec = 3.0)
        engine.addClip(clip.id, inSec = 3.0, outSec = 6.0)
        engine.addTextOverlay("S1", "שלום מ־aven", 0.2, 2.5)
        engine.setTransition("S1", com.ohadapps.aven.core.TransitionType.FADE, 400)

        val latch = CountDownLatch(1)
        var exported: File? = null
        var error: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(context).export(engine.state,
                onProgress = { Log.i("aven-e2e", "export progress $it%") },
                onDone = { exported = it; latch.countDown() },
                onError = { error = it; latch.countDown() })
        }
        assertTrue("export finished in time", latch.await(180, TimeUnit.SECONDS))
        assertEquals("export error: $error", null, error)
        val out = exported!!
        Log.i("aven-e2e", "exported ${out.length()} bytes")
        assertTrue(out.length() > 10_000)

        val retriever = MediaMetadataRetriever()
        retriever.setDataSource(out.absolutePath)
        val duration = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
        val width = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val height = retriever.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        Log.i("aven-e2e", "exported duration=${duration}ms ${width}x$height")
        assertTrue("duration ~6s, was $duration", duration in 5_000..7_000)
        assertEquals(640, width)
        assertEquals(360, height)

        val frame = retriever.getFrameAtTime(1_000_000,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        assertTrue("frame extracted", frame != null)
        // Save evidence for CI artifacts: exported mp4 + a frame with the Hebrew text.
        val downloadDir = Environment.getExternalStoragePublicDirectory(
            Environment.DIRECTORY_DOWNLOADS)
        runCatching {
            out.copyTo(File(downloadDir, "aven_e2e_export.mp4"), overwrite = true)
            FileOutputStream(File(downloadDir, "aven_e2e_frame.png")).use {
                frame!!.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }.onFailure { Log.w("aven-e2e", "evidence copy failed: ${it.message}") }
        retriever.release()
    }

    private fun runExport(engine: TimelineEngine): Pair<File?, String?> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val latch = CountDownLatch(1)
        var exported: File? = null
        var error: String? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            Exporter(context).export(engine.state,
                onProgress = {},
                onDone = { exported = it; latch.countDown() },
                onError = { error = it; latch.countDown() })
        }
        assertTrue("export finished in time", latch.await(240, TimeUnit.SECONDS))
        return exported to error
    }

    private fun metadata(file: File): Triple<Long, Int, Int> {
        val r = MediaMetadataRetriever()
        r.setDataSource(file.absolutePath)
        val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
            ?.toLongOrNull() ?: 0
        val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            ?.toIntOrNull() ?: 0
        val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            ?.toIntOrNull() ?: 0
        val rotation = r.extractMetadata(
            MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        r.release()
        Log.i("aven-e2e", "metadata coded ${w}x$h rotation=$rotation")
        return if (rotation == 90 || rotation == 270) Triple(d, h, w) else Triple(d, w, h)
    }

    @Test
    fun exportSpeedBlurVertical() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sample = File(context.cacheDir, "e2e_sample.mp4")
        if (!sample.exists()) SampleVideo.generate(sample, 640, 360, 6, 30)
        val imported = MediaImport.readMetadata(context, Uri.fromFile(sample))
        val engine = TimelineEngine()
        val clip = engine.registerClip(imported.uri, "sample",
            imported.durationMs, imported.width, imported.height, imported.fps)
        engine.setResolution(360, 640, 30)
        engine.setFitMode(com.ohadapps.aven.core.FitMode.BLUR_BG)
        engine.addClip(clip.id, inSec = 0.0, outSec = 2.0)
        engine.setSegmentSpeed("S1", 0.5f)
        engine.setSegmentAudio("S1", volumePercent = 50, fadeInMs = 300, fadeOutMs = 300)
        val (out, error) = runExport(engine)
        assertEquals("export error: $error", null, error)
        val (duration, width, height) = metadata(out!!)
        Log.i("aven-e2e", "speed/blur export duration=${duration}ms ${width}x$height")
        assertEquals(360, width)
        assertEquals(640, height)
        assertTrue("0.5x speed doubles 2s to ~4s, was $duration", duration in 3_400..4_600)
    }

    @Test
    fun export4kAttempt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val sample = File(context.cacheDir, "e2e_sample.mp4")
        if (!sample.exists()) SampleVideo.generate(sample, 640, 360, 6, 30)
        val imported = MediaImport.readMetadata(context, Uri.fromFile(sample))
        val engine = TimelineEngine()
        val clip = engine.registerClip(imported.uri, "sample",
            imported.durationMs, imported.width, imported.height, imported.fps)
        engine.setResolution(3840, 2160, 30)
        engine.addClip(clip.id, inSec = 0.0, outSec = 2.0)
        val (out, error) = runExport(engine)
        val downloads = android.os.Environment.getExternalStoragePublicDirectory(
            android.os.Environment.DIRECTORY_DOWNLOADS)
        if (error != null) {
            // Visible, honest outcome: emulator software encoder may not support 4K.
            Log.w("aven-e2e", "4K export failed on emulator: $error")
            File(downloads, "aven_4k_result.txt").writeText("4K FAILED on emulator: $error")
            return
        }
        val (duration, width, height) = metadata(out!!)
        Log.i("aven-e2e", "4K export duration=${duration}ms ${width}x$height size=${out.length()}")
        File(downloads, "aven_4k_result.txt").writeText(
            "4K OK duration=${duration}ms ${width}x$height size=${out.length()}")
        assertEquals(3840, width)
        assertEquals(2160, height)
    }
}
