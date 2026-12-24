package com.ohadapps.aven.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.GaussianBlurWithFrameOverlaid
import androidx.media3.effect.OverlayEffect
import androidx.media3.common.OverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.effect.Presentation
import androidx.media3.effect.StaticOverlaySettings
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.common.audio.SpeedProvider
import com.ohadapps.aven.core.FitMode
import com.ohadapps.aven.core.ProjectState
import com.ohadapps.aven.core.Segment
import com.ohadapps.aven.core.TextOverlayItem
import com.ohadapps.aven.core.TextPosition
import com.ohadapps.aven.core.TransitionType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi

/** Volume + fade audio processor (16-bit PCM). Gain is a function of item-local time. */
@OptIn(UnstableApi::class)
class VolumeFadeAudioProcessor(
    private val volumePercent: Int,
    private val fadeInMs: Long,
    private val fadeOutMs: Long,
    private val itemDurationMs: Long,
) : BaseAudioProcessor() {
    private var sampleRate = 44100
    private var channelCount = 2
    private var framesProcessed = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        return AudioProcessor.AudioFormat(sampleRate, channelCount, C.ENCODING_PCM_16BIT)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        val out = replaceOutputBuffer(remaining)
        val input = inputBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        out.order(ByteOrder.LITTLE_ENDIAN)
        val baseGain = volumePercent / 100f
        var i = 0
        while (i + 1 < remaining) {
            val frameIndex = framesProcessed + (i / 2) / channelCount
            val tMs = frameIndex * 1000 / sampleRate
            var gain = baseGain
            if (fadeInMs > 0 && tMs < fadeInMs) gain *= tMs.toFloat() / fadeInMs
            val remainMs = itemDurationMs - tMs
            if (fadeOutMs > 0 && remainMs < fadeOutMs)
                gain *= (remainMs.coerceAtLeast(0)).toFloat() / fadeOutMs
            val sample = input.getShort(i)
            out.putShort(i, (sample * gain).toInt().coerceIn(-32768, 32767).toShort())
            i += 2
        }
        framesProcessed += (remaining / 2) / channelCount
        inputBuffer.position(inputBuffer.limit())
        out.position(remaining)
        out.flip()
    }

    override fun onFlush() { framesProcessed = 0 }
    override fun onReset() { framesProcessed = 0 }
}

/** Timed bitmap overlay: alpha 0 outside [startMs, startMs+durationMs] of item-local time. */
@OptIn(UnstableApi::class)
class TimedBitmapOverlay(
    private val bitmap: Bitmap,
    private val startMs: Long,
    private val durationMs: Long,
    private val anchorY: Float,
    private val scaleX: Float,
    private val scaleY: Float,
    private val fadeInMs: Long = 150,
    private val fadeOutMs: Long = 150,
) : BitmapOverlay() {
    private var baseTimeUs: Long = -1

    override fun getBitmap(presentationTimeUs: Long): Bitmap = bitmap

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        if (baseTimeUs < 0) baseTimeUs = presentationTimeUs
        val elapsedMs = (presentationTimeUs - baseTimeUs) / 1000
        var alpha = 1f
        when {
            elapsedMs < startMs || elapsedMs > startMs + durationMs -> alpha = 0f
            fadeInMs > 0 && elapsedMs < startMs + fadeInMs ->
                alpha = (elapsedMs - startMs).toFloat() / fadeInMs
            fadeOutMs > 0 && elapsedMs > startMs + durationMs - fadeOutMs ->
                alpha = ((startMs + durationMs - elapsedMs).toFloat() / fadeOutMs).coerceIn(0f, 1f)
        }
        return StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0f, anchorY)
            .setOverlayFrameAnchor(0f, 0f)
            .setScale(scaleX, scaleY)
            .setAlphaScale(alpha.coerceIn(0f, 1f))
            .build()
    }
}

/** Black overlay whose alpha ramps at item start (fade-in) and/or end (fade-out). */
@OptIn(UnstableApi::class)
class FadeBlackOverlay(
    private val itemDurationMs: Long,
    private val fadeInMs: Long,
    private val fadeOutMs: Long,
) : BitmapOverlay() {
    private val black: Bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        .apply { eraseColor(Color.BLACK) }
    private var baseTimeUs: Long = -1

    override fun getBitmap(presentationTimeUs: Long): Bitmap = black

    override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings {
        if (baseTimeUs < 0) baseTimeUs = presentationTimeUs
        val elapsedMs = (presentationTimeUs - baseTimeUs) / 1000
        var alpha = 0f
        if (fadeInMs > 0 && elapsedMs < fadeInMs)
            alpha = maxOf(alpha, 1f - elapsedMs.toFloat() / fadeInMs)
        val remainMs = itemDurationMs - elapsedMs
        if (fadeOutMs > 0 && remainMs < fadeOutMs)
            alpha = maxOf(alpha, 1f - remainMs.coerceAtLeast(0).toFloat() / fadeOutMs)
        return StaticOverlaySettings.Builder()
            .setBackgroundFrameAnchor(0f, 0f)
            .setOverlayFrameAnchor(0f, 0f)
            .setScale(2f, 2f)
            .setAlphaScale(alpha.coerceIn(0f, 1f))
            .build()
    }
}

/**
 * Renders the text plate onto a full-frame transparent bitmap. Overlay scale
 * semantics squeeze small bitmaps unpredictably, so the overlay is always
 * exactly frame-sized and drawn where it belongs.
 */
fun renderTextBitmap(text: String, outputWidth: Int, outputHeight: Int,
                     position: TextPosition): Bitmap {
    val scale = minOf(1f, 1920f / outputWidth)
    val w = (outputWidth * scale).toInt().coerceAtLeast(2)
    val h = (outputHeight * scale).toInt().coerceAtLeast(2)
    val textSize = h * 0.048f
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        this.textSize = textSize
        isFakeBoldText = true
    }
    val maxTextWidth = (w * 0.82f).toInt()
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxTextWidth)
        .setAlignment(Layout.Alignment.ALIGN_CENTER)
        .setLineSpacing(0f, 1.15f)
        .build()
    var textWidth = 0f
    for (i in 0 until layout.lineCount) textWidth = maxOf(textWidth, layout.getLineWidth(i))
    val padX = textSize * 0.7f
    val padY = textSize * 0.45f
    val plateW = textWidth + padX * 2
    val plateH = layout.height + padY * 2
    val plateX = (w - plateW) / 2
    val plateY = when (position) {
        TextPosition.TOP -> h * 0.06f
        TextPosition.CENTER -> (h - plateH) / 2
        TextPosition.BOTTOM -> h * 0.94f - plateH
    }
    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(165, 20, 32, 26) }
    canvas.drawRoundRect(RectF(plateX, plateY, plateX + plateW, plateY + plateH),
        textSize * 0.35f, textSize * 0.35f, bg)
    canvas.save()
    canvas.translate(plateX + padX + (textWidth - layout.width) / 2, plateY + padY)
    layout.draw(canvas)
    canvas.restore()
    return bitmap
}

@OptIn(UnstableApi::class)
object CompositionBuilder {

    fun build(state: ProjectState): Composition {
        require(state.segments.isNotEmpty()) { "הטיימליין ריק" }
        val items = state.segments.mapIndexed { index, seg ->
            buildItem(state, seg, index)
        }
        val sequence = EditedMediaItemSequence.withAudioAndVideoFrom(items)
        val presentation = Presentation.createForWidthAndHeight(
            state.width, state.height, Presentation.LAYOUT_STRETCH_TO_FIT)
        return Composition.Builder(sequence)
            .setEffects(Effects(emptyList(), listOf(presentation)))
            .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
            .build()
    }

    private fun buildItem(state: ProjectState, seg: Segment, index: Int): EditedMediaItem {
        val clip = state.clip(seg.clipId)
            ?: throw IllegalStateException("מקטע ${seg.id} מפנה לסרטון חסר ${seg.clipId}")
        val mediaItem = MediaItem.Builder()
            .setUri(Uri.parse(clip.uri))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(seg.inMs)
                    .setEndPositionMs(seg.outMs)
                    .build())
            .build()

        val audioProcessors = mutableListOf<AudioProcessor>()
        if (!seg.muted && (seg.volumePercent != 100 || seg.fadeInMs > 0 || seg.fadeOutMs > 0)) {
            audioProcessors += VolumeFadeAudioProcessor(
                seg.volumePercent, seg.fadeInMs, seg.fadeOutMs, seg.timelineDurationMs)
        }

        val videoEffects = mutableListOf<androidx.media3.common.Effect>()
        val outAspect = state.width.toFloat() / state.height
        videoEffects += Presentation.createForAspectRatio(outAspect,
            if (state.fitMode == FitMode.FILL) Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP
            else Presentation.LAYOUT_SCALE_TO_FIT)

        if (state.fitMode == FitMode.BLUR_BG && clip.width > 0 && clip.height > 0) {
            val clipAspect = clip.width.toFloat() / clip.height
            val (sharpX, sharpY) = if (clipAspect > outAspect)
                1f to (outAspect / clipAspect) else (clipAspect / outAspect) to 1f
            if (sharpX < 0.999f || sharpY < 0.999f) {
                videoEffects += GaussianBlurWithFrameOverlaid(
                    28f * state.height / 1080f, sharpX, sharpY)
            }
        }

        val overlays = mutableListOf<TextureOverlay>()
        // fade transition: out on this segment, in on the next
        val fadeOut = if (seg.transitionAfter != TransitionType.NONE)
            seg.transitionDurationMs else 0L
        val prev = state.segments.getOrNull(index - 1)
        val fadeIn = if (prev != null && prev.transitionAfter != TransitionType.NONE)
            prev.transitionDurationMs else 0L
        if (fadeIn > 0 || fadeOut > 0) {
            overlays += FadeBlackOverlay(seg.timelineDurationMs, fadeIn, fadeOut)
        }
        state.overlays.filter { it.segmentId == seg.id }.forEach { ov ->
            overlays += textOverlay(state, ov)
        }
        if (overlays.isNotEmpty()) videoEffects += OverlayEffect(overlays)
        videoEffects += Presentation.createForWidthAndHeight(
            state.width, state.height, Presentation.LAYOUT_STRETCH_TO_FIT)

        val builder = EditedMediaItem.Builder(mediaItem)
            .setDurationUs(clip.durationMs * 1000)
            .setFrameRate(state.fps)
            .setRemoveAudio(seg.muted)
            .setEffects(Effects(audioProcessors, videoEffects))
        if (seg.speed != 1f) {
            val speed = seg.speed
            builder.setSpeed(object : SpeedProvider {
                override fun getSpeed(presentationTimeUs: Long): Float = speed
                override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
            })
        }
        return builder.build()
    }

    private fun textOverlay(state: ProjectState, ov: TextOverlayItem): TimedBitmapOverlay {
        val bitmap = renderTextBitmap(ov.text, state.width, state.height, ov.position)
        // Full-frame bitmap; overlay scale 2.0 spans the whole frame in NDC units.
        return TimedBitmapOverlay(bitmap, ov.startOffsetMs, ov.durationMs, 0f, 2f, 2f)
    }
}
