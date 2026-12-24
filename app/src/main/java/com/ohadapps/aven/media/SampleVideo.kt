package com.ohadapps.aven.media

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * Generates a small synthetic test clip on-device (gradient + moving circle + counter).
 * Used for the in-app demo and for CI E2E export verification. No external files needed.
 */
object SampleVideo {
    fun generate(outFile: File, width: Int = 1280, height: Int = 720,
                 durationSec: Int = 6, fps: Int = 30): File {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 4_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var track = -1
        var muxerStarted = false
        val bufferInfo = MediaCodec.BufferInfo()
        val totalFrames = durationSec * fps
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun drain(endOfStream: Boolean) {
            while (true) {
                val idx = codec.dequeueOutputBuffer(bufferInfo, if (endOfStream) 10_000 else 0)
                when {
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        track = muxer.addTrack(codec.outputFormat)
                        muxer.start(); muxerStarted = true
                    }
                    idx >= 0 -> {
                        val buffer = codec.getOutputBuffer(idx)!!
                        if (bufferInfo.size > 0 && muxerStarted) {
                            buffer.position(bufferInfo.offset)
                            buffer.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(track, buffer, bufferInfo)
                        }
                        codec.releaseOutputBuffer(idx, false)
                        if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                    else -> return
                }
            }
        }

        for (frame in 0 until totalFrames) {
            val canvas: Canvas = surface.lockCanvas(null)
            val t = frame.toFloat() / totalFrames
            // sage gradient background
            for (y in 0 until height step 24) {
                val f = y.toFloat() / height
                paint.color = Color.rgb(
                    (46 + (110 - 46) * f).toInt(),
                    (64 + (155 - 64) * f).toInt(),
                    (54 + (126 - 54) * f).toInt())
                canvas.drawRect(0f, y.toFloat(), width.toFloat(), (y + 24).toFloat(), paint)
            }
            // moving circle
            paint.color = Color.rgb(247, 243, 234)
            val cx = width * (0.15f + 0.7f * t)
            val cy = height * 0.5f + (sin(t * PI * 4) * height * 0.18f).toFloat()
            canvas.drawCircle(cx, cy, height * 0.11f, paint)
            // counter text
            paint.color = Color.WHITE
            paint.textSize = height * 0.09f
            paint.isFakeBoldText = true
            canvas.drawText("aven ${(frame / fps) + 1}s", width * 0.06f, height * 0.16f, paint)
            surface.unlockCanvasAndPost(canvas)
            drain(false)
            // Pace frames in real time: the encoder timestamps come from the surface clock.
            Thread.sleep((1000L / fps).coerceAtLeast(1))
        }
        codec.signalEndOfInputStream()
        drain(true)
        codec.stop(); codec.release()
        if (muxerStarted) muxer.stop()
        muxer.release()
        surface.release()
        return outFile
    }
}
