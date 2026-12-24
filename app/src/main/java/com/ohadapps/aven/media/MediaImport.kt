package com.ohadapps.aven.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream

data class ImportedClip(
    val uri: String,
    val displayName: String,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Float,
    val thumbnailPath: String?,
)

object MediaImport {
    fun readMetadata(context: Context, uri: Uri): ImportedClip {
        val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "סרטון"
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            val duration = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var width = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            var height = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                val tmp = width; width = height; height = tmp
            }
            val fps = retriever.extractMetadata(
                MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull() ?: 0f
            val thumb = runCatching {
                val frame = retriever.getFrameAtTime(1_000_000,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                frame?.let { saveThumbnail(context, uri, it) }
            }.getOrNull()
            return ImportedClip(uri.toString(), name, duration, width, height, fps, thumb)
        } finally {
            runCatching { retriever.release() }
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME),
            null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun saveThumbnail(context: Context, uri: Uri, frame: Bitmap): String {
        val dir = File(context.cacheDir, "thumbs").apply { mkdirs() }
        val file = File(dir, "thumb_${uri.toString().hashCode()}.jpg")
        val scaled = Bitmap.createScaledBitmap(frame, 320,
            (320f * frame.height / frame.width.coerceAtLeast(1)).toInt().coerceAtLeast(1), true)
        FileOutputStream(file).use { scaled.compress(Bitmap.CompressFormat.JPEG, 80, it) }
        return file.absolutePath
    }

    fun thumbnailFile(context: Context, uri: String): File =
        File(File(context.cacheDir, "thumbs"), "thumb_${uri.hashCode()}.jpg")
}
