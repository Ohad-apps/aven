package com.ohadapps.aven.core

class EditException(message: String) : Exception(message)

/**
 * Deterministic timeline engine. Every mutation is validated here in code;
 * the agent model can only act through these operations.
 * Undo/redo keep full immutable snapshots.
 */
class TimelineEngine(initial: ProjectState = ProjectState()) {
    var state: ProjectState = initial
        private set

    private val undoStack = ArrayDeque<ProjectState>()
    private val redoStack = ArrayDeque<ProjectState>()
    private var batchSnapshot: ProjectState? = null

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val undoDepth: Int get() = undoStack.size
    val redoDepth: Int get() = redoStack.size

    fun load(newState: ProjectState) {
        state = newState
        undoStack.clear(); redoStack.clear(); batchSnapshot = null
    }

    private fun commit(newState: ProjectState) {
        if (batchSnapshot == null) {
            undoStack.addLast(state)
            if (undoStack.size > 100) undoStack.removeFirst()
            redoStack.clear()
        }
        state = newState
    }

    /** Batch transaction: ops inside do not push undo entries; rollback restores. */
    fun beginBatch() {
        check(batchSnapshot == null) { "batch already open" }
        batchSnapshot = state
    }

    fun commitBatch() {
        val snap = batchSnapshot ?: return
        batchSnapshot = null
        if (snap != state) {
            undoStack.addLast(snap)
            if (undoStack.size > 100) undoStack.removeFirst()
            redoStack.clear()
        }
    }

    fun rollbackBatch() {
        batchSnapshot?.let { state = it }
        batchSnapshot = null
    }

    fun undo(): String {
        if (undoStack.isEmpty()) throw EditException("אין מה לבטל")
        redoStack.addLast(state)
        state = undoStack.removeLast()
        return "בוטלה הפעולה האחרונה"
    }

    fun redo(): String {
        if (redoStack.isEmpty()) throw EditException("אין מה לשחזר")
        undoStack.addLast(state)
        state = redoStack.removeLast()
        return "שוחזרה הפעולה"
    }

    // ---------- project / clips ----------

    fun renameProject(name: String) {
        commit(state.copy(name = name.ifBlank { state.name }))
    }

    fun setResolution(width: Int, height: Int, fps: Int, auto: Boolean = false) {
        if (width !in 144..7680 || height !in 144..7680) throw EditException("רזולוציה לא תקינה: ${width}x$height")
        if (fps !in 1..120) throw EditException("קצב פריימים לא תקין: $fps")
        commit(state.copy(width = width, height = height, fps = fps, autoResolution = auto))
    }

    fun setFitMode(mode: FitMode) = commit(state.copy(fitMode = mode))

    /** Register an imported source file. Returns the assigned C-id. */
    fun registerClip(uri: String, displayName: String, durationMs: Long,
                     width: Int, height: Int, fps: Float): SourceClip {
        if (durationMs <= 0) throw EditException("לא הצלחתי לקרוא את אורך הסרטון")
        val clip = SourceClip("C${state.nextClipNum}", uri, displayName, durationMs, width, height, fps)
        var s = state.copy(clips = state.clips + clip, nextClipNum = state.nextClipNum + 1)
        if (s.autoResolution && s.clips.size == 1 && width > 0 && height > 0) {
            s = s.copy(width = width, height = height,
                fps = if (fps in 1f..120f) fps.toInt().coerceAtLeast(1) else s.fps)
        }
        commit(s)
        return clip
    }

    fun setClipDescription(clipId: String, description: String) {
        val clip = state.clip(clipId) ?: throw EditException("סרטון $clipId לא קיים")
        commit(state.copy(clips = state.clips.map {
            if (it.id == clip.id) it.copy(description = description) else it
        }))
    }

    fun removeClipFromPool(clipId: String): String {
        val clip = state.clip(clipId) ?: throw EditException("סרטון $clipId לא קיים")
        val removedSegs = state.segments.filter { it.clipId == clip.id }.map { it.id }.toSet()
        commit(state.copy(
            clips = state.clips.filter { it.id != clip.id },
            segments = state.segments.filter { it.clipId != clip.id },
            overlays = state.overlays.filter { it.segmentId !in removedSegs },
        ))
        return "הוסר ${clip.id} מהגלריה ומהטיימליין (הקובץ המקורי לא נגע)"
    }

    // ---------- segment ops (agent tools) ----------

    private fun requireClip(id: String) =
        state.clip(id) ?: throw EditException("סרטון $id לא קיים. קיימים: ${state.clips.joinToString { it.id }.ifEmpty { "אין" }}")

    private fun requireSegment(id: String) =
        state.segment(id) ?: throw EditException("מקטע $id לא קיים. קיימים: ${state.segments.joinToString { it.id }.ifEmpty { "אין" }}")

    private fun insertIndex(position: String?, refA: String?, refB: String?): Int {
        val segs = state.segments
        return when (position?.lowercase()) {
            null, "", "end" -> segs.size
            "start" -> 0
            "before" -> {
                val ref = requireSegment(refA ?: throw EditException("חסר ref_segment_a"))
                segs.indexOfFirst { it.id == ref.id }
            }
            "after" -> {
                val ref = requireSegment(refA ?: throw EditException("חסר ref_segment_a"))
                segs.indexOfFirst { it.id == ref.id } + 1
            }
            "between" -> {
                val a = requireSegment(refA ?: throw EditException("חסר ref_segment_a"))
                val b = requireSegment(refB ?: throw EditException("חסר ref_segment_b"))
                val ia = segs.indexOfFirst { it.id == a.id }
                val ib = segs.indexOfFirst { it.id == b.id }
                if (ib != ia + 1) throw EditException("${a.id} ו-${b.id} אינם צמודים בטיימליין")
                ib
            }
            else -> throw EditException("position לא תקין: $position (start/end/before/after/between)")
        }
    }

    fun addClip(clipId: String, inSec: Double? = null, outSec: Double? = null,
                fromStartSec: Double? = null, fromEndSec: Double? = null,
                position: String? = null, refA: String? = null, refB: String? = null): String {
        val clip = requireClip(clipId)
        val durSec = clip.durationMs / 1000.0
        var inS = inSec ?: fromStartSec ?: 0.0
        var outS = outSec ?: if (fromEndSec != null) durSec - fromEndSec else durSec
        if (inS < 0 || outS > durSec + 0.001 || inS >= outS)
            throw EditException("טווח לא תקין עבור ${clip.id}: $inS–$outS שניות (אורך הסרטון $durSec)")
        inS = inS.coerceIn(0.0, durSec); outS = outS.coerceIn(0.0, durSec)
        val seg = Segment("S${state.nextSegmentNum}", clip.id,
            (inS * 1000).toLong(), (outS * 1000).toLong())
        val idx = insertIndex(position, refA, refB)
        val segs = state.segments.toMutableList().apply { add(idx, seg) }
        commit(state.copy(segments = segs, nextSegmentNum = state.nextSegmentNum + 1))
        return "נוסף מקטע ${seg.id} (${clip.id}, ${fmtTime(seg.inMs)}–${fmtTime(seg.outMs)}) במיקום ${idx + 1}"
    }

    fun splitSegment(segmentId: String, atSec: Double): String {
        val seg = requireSegment(segmentId)
        val atMs = (atSec * 1000).toLong()
        if (atMs <= 100 || atMs >= seg.timelineDurationMs - 100)
            throw EditException("נקודת חיתוך $atSec שניות מחוץ למקטע ${seg.id} (אורך ${seg.timelineDurationMs / 1000.0} שניות)")
        val cutSourceMs = seg.inMs + (atMs * seg.speed).toLong()
        val left = seg.copy(outMs = cutSourceMs, transitionAfter = TransitionType.NONE)
        val right = Segment("S${state.nextSegmentNum}", seg.clipId, cutSourceMs, seg.outMs,
            speed = seg.speed, volumePercent = seg.volumePercent, muted = seg.muted,
            fadeOutMs = seg.fadeOutMs, transitionAfter = seg.transitionAfter,
            transitionDurationMs = seg.transitionDurationMs)
        val idx = state.segments.indexOfFirst { it.id == seg.id }
        val segs = state.segments.toMutableList().apply { set(idx, left); add(idx + 1, right) }
        // overlays starting after the cut move to the right segment
        val overlays = state.overlays.map { ov ->
            if (ov.segmentId == seg.id && ov.startOffsetMs >= atMs)
                ov.copy(segmentId = right.id, startOffsetMs = ov.startOffsetMs - atMs) else ov
        }
        commit(state.copy(segments = segs, overlays = overlays,
            nextSegmentNum = state.nextSegmentNum + 1))
        return "מקטע ${seg.id} פוצל ל-${left.id} ו-${right.id} בשנייה $atSec"
    }

    fun trimSegment(segmentId: String, newInSec: Double? = null, newOutSec: Double? = null,
                    trimStartSec: Double? = null, trimEndSec: Double? = null): String {
        val seg = requireSegment(segmentId)
        val clip = requireClip(seg.clipId)
        var inMs = seg.inMs
        var outMs = seg.outMs
        if (newInSec != null) inMs = (newInSec * 1000).toLong()
        if (newOutSec != null) outMs = (newOutSec * 1000).toLong()
        if (trimStartSec != null) inMs += (trimStartSec * 1000).toLong()
        if (trimEndSec != null) outMs -= (trimEndSec * 1000).toLong()
        if (inMs < 0 || outMs > clip.durationMs || inMs >= outMs - 50)
            throw EditException("חיתוך לא תקין ל-${seg.id}: ${inMs / 1000.0}–${outMs / 1000.0} שניות (אורך מקור ${clip.durationMs / 1000.0})")
        commit(state.copy(segments = state.segments.map {
            if (it.id == seg.id) it.copy(inMs = inMs, outMs = outMs) else it
        }))
        return "מקטע ${seg.id} נחתך ל-${fmtTime(inMs)}–${fmtTime(outMs)}"
    }

    fun moveSegment(segmentId: String, position: String?, refA: String? = null, refB: String? = null): String {
        val seg = requireSegment(segmentId)
        val without = state.segments.filter { it.id != seg.id }
        // compute index in the list without the segment
        val saved = state
        state = state.copy(segments = without)
        val idx = try {
            insertIndex(position, refA, refB)
        } catch (e: EditException) {
            state = saved; throw e
        }
        val segs = without.toMutableList().apply { add(idx.coerceIn(0, size), seg) }
        state = saved
        commit(state.copy(segments = segs))
        return "מקטע ${seg.id} עבר למיקום ${idx + 1}"
    }

    fun deleteSegments(segmentIds: List<String>): String {
        if (segmentIds.isEmpty()) throw EditException("לא צוינו מקטעים למחיקה")
        val ids = segmentIds.map { requireSegment(it).id }.toSet()
        commit(state.copy(
            segments = state.segments.filter { it.id !in ids },
            overlays = state.overlays.filter { it.segmentId !in ids },
        ))
        return "נמחקו מהטיימליין: ${ids.joinToString()} (הקבצים המקוריים לא נגעו)"
    }

    fun setSegmentAudio(segmentId: String, volumePercent: Int? = null, muted: Boolean? = null,
                        fadeInMs: Long? = null, fadeOutMs: Long? = null): String {
        val seg = requireSegment(segmentId)
        if (volumePercent != null && volumePercent !in 0..200)
            throw EditException("עוצמה חייבת להיות 0–200 אחוז, קיבלתי $volumePercent")
        if ((fadeInMs ?: 0) < 0 || (fadeOutMs ?: 0) < 0 ||
            (fadeInMs ?: 0) > seg.timelineDurationMs || (fadeOutMs ?: 0) > seg.timelineDurationMs)
            throw EditException("אורך דהיית שמע גדול מאורך המקטע")
        commit(state.copy(segments = state.segments.map {
            if (it.id == seg.id) it.copy(
                volumePercent = volumePercent ?: it.volumePercent,
                muted = muted ?: it.muted,
                fadeInMs = fadeInMs ?: it.fadeInMs,
                fadeOutMs = fadeOutMs ?: it.fadeOutMs,
            ) else it
        }))
        return "שמע של ${seg.id} עודכן"
    }

    fun setSegmentSpeed(segmentId: String, speed: Float): String {
        val seg = requireSegment(segmentId)
        if (speed !in 0.25f..4f) throw EditException("מהירות חייבת להיות 0.25–4, קיבלתי $speed")
        commit(state.copy(segments = state.segments.map {
            if (it.id == seg.id) it.copy(speed = speed) else it
        }))
        return "מהירות ${seg.id} נקבעה ל-${speed}x"
    }

    fun setTransition(segmentId: String, type: TransitionType, durationMs: Long = 500): String {
        val seg = requireSegment(segmentId)
        if (durationMs !in 50..5000) throw EditException("אורך מעבר חייב להיות 50–5000ms")
        commit(state.copy(segments = state.segments.map {
            if (it.id == seg.id) it.copy(transitionAfter = type, transitionDurationMs = durationMs) else it
        }))
        return if (type == TransitionType.NONE) "המעבר אחרי ${seg.id} בוטל"
        else "מעבר ${type.name} אחרי ${seg.id} (${durationMs}ms)"
    }

    fun addTextOverlay(segmentId: String, text: String, startOffsetSec: Double = 0.0,
                       durationSec: Double = 3.0, position: TextPosition = TextPosition.BOTTOM): String {
        val seg = requireSegment(segmentId)
        if (text.isBlank()) throw EditException("טקסט ריק")
        if (text.length > 200) throw EditException("טקסט ארוך מדי (מקסימום 200 תווים)")
        val startMs = (startOffsetSec * 1000).toLong()
        val durMs = (durationSec * 1000).toLong()
        if (startMs < 0 || durMs <= 0 || startMs >= seg.timelineDurationMs)
            throw EditException("זמני טקסט מחוץ למקטע ${seg.id}")
        val ov = TextOverlayItem("T${state.nextOverlayNum}", seg.id, text, startMs,
            durMs.coerceAtMost(seg.timelineDurationMs - startMs), position)
        commit(state.copy(overlays = state.overlays + ov,
            nextOverlayNum = state.nextOverlayNum + 1))
        return "נוסף טקסט ${ov.id} על ${seg.id}: \"$text\""
    }

    fun removeTextOverlay(overlayId: String): String {
        val ov = state.overlays.firstOrNull { it.id.equals(overlayId, true) }
            ?: throw EditException("טקסט $overlayId לא קיים")
        commit(state.copy(overlays = state.overlays.filter { it.id != ov.id }))
        return "הוסר טקסט ${ov.id}"
    }

    fun findClips(query: String): String {
        val q = query.trim().lowercase()
        val hits = state.clips.filter {
            q.isEmpty() || it.description.lowercase().contains(q) ||
                it.displayName.lowercase().contains(q) || it.id.lowercase() == q
        }
        if (hits.isEmpty()) return "לא נמצאו סרטונים עבור \"$query\""
        return hits.joinToString("\n") {
            "${it.id}: ${it.displayName} (${fmtTime(it.durationMs)}) ${it.description}"
        }
    }

    /** Compact context sent to the model. Ids, times, descriptions only. No frames, ever. */
    fun compactContext(): String {
        val sb = StringBuilder()
        sb.appendLine("Project \"${state.name}\" ${state.width}x${state.height} ${state.fps}fps fit=${state.fitMode}")
        sb.appendLine("Clips:")
        if (state.clips.isEmpty()) sb.appendLine("(none)")
        state.clips.forEach {
            sb.appendLine("${it.id}: \"${it.displayName}\" dur=${it.durationMs / 1000.0}s ${it.width}x${it.height} desc=\"${it.description}\"")
        }
        sb.appendLine("Timeline (total ${state.totalDurationMs / 1000.0}s):")
        if (state.segments.isEmpty()) sb.appendLine("(empty)")
        val starts = state.segmentStartsMs()
        state.segments.forEachIndexed { i, s ->
            sb.appendLine("${s.id}: clip=${s.clipId} in=${s.inMs / 1000.0}s out=${s.outMs / 1000.0}s " +
                "timelineStart=${starts[i] / 1000.0}s dur=${s.timelineDurationMs / 1000.0}s speed=${s.speed} " +
                "vol=${s.volumePercent}${if (s.muted) " muted" else ""} transitionAfter=${s.transitionAfter}")
        }
        if (state.overlays.isNotEmpty()) {
            sb.appendLine("Text overlays:")
            state.overlays.forEach {
                sb.appendLine("${it.id}: on=${it.segmentId} at=${it.startOffsetMs / 1000.0}s dur=${it.durationMs / 1000.0}s pos=${it.position} text=\"${it.text}\"")
            }
        }
        return sb.toString()
    }
}
