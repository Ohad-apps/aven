package com.ohadapps.aven.media

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.ohadapps.aven.core.ProjectState
import java.io.File

/**
 * Media3 Transformer export to a cache file, then copied to the user's SAF destination.
 * Encoder fallback is disabled so a 4K request that the device cannot encode fails
 * visibly instead of silently producing a lower resolution.
 */
@OptIn(UnstableApi::class)
class Exporter(private val context: Context) {
    private var transformer: Transformer? = null
    private val handler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null

    fun export(state: ProjectState, onProgress: (Int) -> Unit,
               onDone: (File) -> Unit, onError: (String) -> Unit) {
        val composition: Composition = try {
            CompositionBuilder.build(state)
        } catch (e: Exception) {
            onError(e.message ?: "שגיאה בבניית הקומפוזיציה"); return
        }
        val outFile = File(context.cacheDir, "aven_export_${System.currentTimeMillis()}.mp4")
        val t = Transformer.Builder(context)
            .setVideoMimeType(MimeTypes.VIDEO_H264)
            .setAudioMimeType(MimeTypes.AUDIO_AAC)
            .setPortraitEncodingEnabled(true)
            .setEncoderFactory(
                DefaultEncoderFactory.Builder(context).setEnableFallback(false).build())
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    stopPolling()
                    onProgress(100)
                    onDone(outFile)
                }

                override fun onError(composition: Composition, exportResult: ExportResult,
                                     exception: ExportException) {
                    stopPolling()
                    outFile.delete()
                    onError("הייצוא נכשל: ${exception.message ?: exception.errorCodeName}")
                }
            })
            .build()
        transformer = t
        t.start(composition, outFile.absolutePath)
        val holder = ProgressHolder()
        progressRunnable = object : Runnable {
            override fun run() {
                val stateCode = t.getProgress(holder)
                if (stateCode == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress)
                }
                handler.postDelayed(this, 500)
            }
        }
        handler.post(progressRunnable!!)
    }

    fun cancel() {
        stopPolling()
        transformer?.cancel()
        transformer = null
    }

    private fun stopPolling() {
        progressRunnable?.let { handler.removeCallbacks(it) }
        progressRunnable = null
    }

    /** Copy the finished cache file into the user-chosen SAF document. */
    fun copyToSaf(source: File, destination: Uri): Boolean = runCatching {
        context.contentResolver.openOutputStream(destination, "wt")?.use { out ->
            source.inputStream().use { it.copyTo(out) }
        } ?: return false
        true
    }.getOrDefault(false)
}
