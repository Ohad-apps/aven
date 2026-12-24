package com.ohadapps.aven.core

enum class FitMode { FIT, FILL, BLUR_BG }
enum class TextPosition { TOP, CENTER, BOTTOM }
enum class TransitionType { NONE, FADE, CROSSFADE }

data class SourceClip(
    val id: String,               // C1, C2, ...
    val uri: String,
    val displayName: String,
    val durationMs: Long,
    val width: Int = 0,
    val height: Int = 0,
    val fps: Float = 0f,
    val description: String = "",
)

data class Segment(
    val id: String,               // S1, S2, ...
    val clipId: String,
    val inMs: Long,
    val outMs: Long,
    val speed: Float = 1f,
    val volumePercent: Int = 100,
    val muted: Boolean = false,
    val fadeInMs: Long = 0,
    val fadeOutMs: Long = 0,
    val transitionAfter: TransitionType = TransitionType.NONE,
    val transitionDurationMs: Long = 500,
) {
    val sourceDurationMs: Long get() = (outMs - inMs).coerceAtLeast(0)
    val timelineDurationMs: Long get() = (sourceDurationMs / speed).toLong().coerceAtLeast(1)
}

data class TextOverlayItem(
    val id: String,               // T1, T2, ...
    val segmentId: String,
    val text: String,
    val startOffsetMs: Long = 0,  // from segment start, timeline time
    val durationMs: Long = 3000,
    val position: TextPosition = TextPosition.BOTTOM,
)

data class ProjectState(
    val name: String = "פרויקט חדש",
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 30,
    val fitMode: FitMode = FitMode.FIT,
    val autoResolution: Boolean = true,
    val clips: List<SourceClip> = emptyList(),
    val segments: List<Segment> = emptyList(),
    val overlays: List<TextOverlayItem> = emptyList(),
    val nextClipNum: Int = 1,
    val nextSegmentNum: Int = 1,
    val nextOverlayNum: Int = 1,
) {
    fun clip(id: String): SourceClip? = clips.firstOrNull { it.id.equals(id, true) }
    fun segment(id: String): Segment? = segments.firstOrNull { it.id.equals(id, true) }
    val totalDurationMs: Long get() = segments.sumOf { it.timelineDurationMs }

    /** Timeline start time (ms) of each segment, in order. */
    fun segmentStartsMs(): List<Long> {
        var acc = 0L
        return segments.map { val s = acc; acc += it.timelineDurationMs; s }
    }

    fun segmentAtTimelineMs(ms: Long): Pair<Segment, Long>? {
        var acc = 0L
        for (seg in segments) {
            if (ms < acc + seg.timelineDurationMs) return seg to (ms - acc)
            acc += seg.timelineDurationMs
        }
        return segments.lastOrNull()?.let { it to it.timelineDurationMs }
    }
}

data class ResolutionPreset(val label: String, val width: Int, val height: Int, val fps: Int)

val RESOLUTION_PRESETS = listOf(
    ResolutionPreset("4K \u20663840×2160\u2069", 3840, 2160, 30),
    ResolutionPreset("Full HD \u20661920×1080\u2069", 1920, 1080, 30),
    ResolutionPreset("אנכי Reels \u20661080×1920\u2069", 1080, 1920, 30),
    ResolutionPreset("ריבוע \u20661080×1080\u2069", 1080, 1080, 30),
    ResolutionPreset("4:5 \u20661080×1350\u2069", 1080, 1350, 30),
)

fun fmtTime(ms: Long): String {
    val totalSec = ms / 1000
    val m = totalSec / 60
    val s = totalSec % 60
    val tenth = (ms % 1000) / 100
    return "%02d:%02d.%d".format(m, s, tenth)
}
