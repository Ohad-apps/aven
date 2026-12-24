package com.ohadapps.aven.core

import org.json.JSONArray
import org.json.JSONObject

/** Agent tool definitions (OpenAI-compatible function calling schema) + dispatch. */
object AgentTools {

    private fun tool(name: String, description: String, props: JSONObject, required: List<String>): JSONObject =
        JSONObject().apply {
            put("type", "function")
            put("function", JSONObject().apply {
                put("name", name)
                put("description", description)
                put("parameters", JSONObject().apply {
                    put("type", "object")
                    put("properties", props)
                    put("required", JSONArray(required))
                })
            })
        }

    private fun prop(type: String, desc: String, enum: List<String>? = null): JSONObject =
        JSONObject().apply {
            put("type", type); put("description", desc)
            if (enum != null) put("enum", JSONArray(enum))
        }

    private val positionProps = listOf("start", "end", "before", "after", "between")

    fun schema(): JSONArray = JSONArray().apply {
        put(tool("add_clip", "Add a source clip (or part of it) to the timeline as a new segment",
            JSONObject().apply {
                put("clip_id", prop("string", "Source clip id, e.g. C1"))
                put("in_sec", prop("number", "Start second inside the source clip"))
                put("out_sec", prop("number", "End second inside the source clip"))
                put("from_start_sec", prop("number", "Alternative: skip this many seconds from clip start"))
                put("from_end_sec", prop("number", "Alternative: cut this many seconds from clip end"))
                put("position", prop("string", "Where to insert", positionProps))
                put("ref_segment_a", prop("string", "Reference segment for before/after/between"))
                put("ref_segment_b", prop("string", "Second reference segment for between"))
            }, listOf("clip_id")))
        put(tool("split_segment", "Split a timeline segment at a second offset from its start",
            JSONObject().apply {
                put("segment_id", prop("string", "e.g. S2"))
                put("at_sec", prop("number", "Seconds from segment start"))
            }, listOf("segment_id", "at_sec")))
        put(tool("trim_segment", "Trim a segment's in/out points inside its source clip",
            JSONObject().apply {
                put("segment_id", prop("string", "e.g. S2"))
                put("new_in_sec", prop("number", "New start second in source"))
                put("new_out_sec", prop("number", "New end second in source"))
                put("trim_start_sec", prop("number", "Cut this many seconds from segment start"))
                put("trim_end_sec", prop("number", "Cut this many seconds from segment end"))
            }, listOf("segment_id")))
        put(tool("move_segment", "Move a segment to another timeline position",
            JSONObject().apply {
                put("segment_id", prop("string", "e.g. S2"))
                put("position", prop("string", "Destination", positionProps))
                put("ref_segment_a", prop("string", "Reference segment"))
                put("ref_segment_b", prop("string", "Second reference for between"))
            }, listOf("segment_id", "position")))
        put(tool("delete_segment", "Remove segments from the timeline (source files untouched)",
            JSONObject().apply {
                put("segment_ids", JSONObject().apply {
                    put("type", "array"); put("items", JSONObject().put("type", "string"))
                    put("description", "Segment ids to delete")
                })
            }, listOf("segment_ids")))
        put(tool("set_segment_audio", "Set volume/mute/fades for a segment",
            JSONObject().apply {
                put("segment_id", prop("string", "e.g. S2"))
                put("volume_percent", prop("integer", "0-200"))
                put("muted", prop("boolean", "Mute on/off"))
                put("fade_in_ms", prop("integer", "Audio fade-in length ms"))
                put("fade_out_ms", prop("integer", "Audio fade-out length ms"))
            }, listOf("segment_id")))
        put(tool("set_segment_speed", "Set playback speed (0.25 slow motion to 4 timelapse)",
            JSONObject().apply {
                put("segment_id", prop("string", "e.g. S2"))
                put("speed", prop("number", "0.25-4"))
            }, listOf("segment_id", "speed")))
        put(tool("set_transition", "Set transition after a segment",
            JSONObject().apply {
                put("segment_id", prop("string", "e.g. S2"))
                put("type", prop("string", "Transition type", listOf("none", "fade", "crossfade")))
                put("duration_ms", prop("integer", "50-5000"))
            }, listOf("segment_id", "type")))
        put(tool("add_text_overlay", "Add Hebrew text overlay on a segment",
            JSONObject().apply {
                put("segment_id", prop("string", "e.g. S2"))
                put("text", prop("string", "Text to show"))
                put("start_offset_sec", prop("number", "Seconds from segment start"))
                put("duration_sec", prop("number", "How long to show"))
                put("position", prop("string", "Screen position", listOf("top", "center", "bottom")))
            }, listOf("segment_id", "text")))
        put(tool("remove_text_overlay", "Remove a text overlay by id",
            JSONObject().apply { put("overlay_id", prop("string", "e.g. T1")) },
            listOf("overlay_id")))
        put(tool("find_clips", "Search source clips by description or name",
            JSONObject().apply { put("query", prop("string", "Search text")) },
            listOf("query")))
        put(tool("batch_edits", "Run several edit actions as one transaction; all succeed or none apply",
            JSONObject().apply {
                put("actions", JSONObject().apply {
                    put("type", "array")
                    put("description", "List of {tool, args} objects")
                    put("items", JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject().apply {
                            put("tool", prop("string", "Tool name"))
                            put("args", prop("object", "Tool arguments"))
                        })
                        put("required", JSONArray(listOf("tool", "args")))
                    })
                })
            }, listOf("actions")))
        put(tool("undo", "Undo the last edit", JSONObject(), emptyList()))
        put(tool("redo", "Redo the last undone edit", JSONObject(), emptyList()))
    }

    private fun JSONObject.optDoubleOrNull(key: String): Double? =
        if (has(key) && !isNull(key)) optDouble(key).takeIf { !it.isNaN() } else null

    private fun JSONObject.optIntOrNull(key: String): Int? =
        if (has(key) && !isNull(key)) optInt(key) else null

    private fun JSONObject.optLongOrNull(key: String): Long? =
        if (has(key) && !isNull(key)) optLong(key) else null

    private fun JSONObject.optBoolOrNull(key: String): Boolean? =
        if (has(key) && !isNull(key)) optBoolean(key) else null

    private fun JSONObject.str(key: String): String =
        optString(key).ifBlank { throw EditException("חסר פרמטר $key") }

    /** Dispatch one tool call. Throws EditException with a clear message on invalid input. */
    fun dispatch(engine: TimelineEngine, name: String, args: JSONObject): String = when (name) {
        "add_clip" -> engine.addClip(
            args.str("clip_id"), args.optDoubleOrNull("in_sec"), args.optDoubleOrNull("out_sec"),
            args.optDoubleOrNull("from_start_sec"), args.optDoubleOrNull("from_end_sec"),
            args.optString("position").ifBlank { null },
            args.optString("ref_segment_a").ifBlank { null },
            args.optString("ref_segment_b").ifBlank { null })
        "split_segment" -> engine.splitSegment(args.str("segment_id"),
            args.optDoubleOrNull("at_sec") ?: throw EditException("חסר at_sec"))
        "trim_segment" -> engine.trimSegment(args.str("segment_id"),
            args.optDoubleOrNull("new_in_sec"), args.optDoubleOrNull("new_out_sec"),
            args.optDoubleOrNull("trim_start_sec"), args.optDoubleOrNull("trim_end_sec"))
        "move_segment" -> engine.moveSegment(args.str("segment_id"),
            args.optString("position").ifBlank { null },
            args.optString("ref_segment_a").ifBlank { null },
            args.optString("ref_segment_b").ifBlank { null })
        "delete_segment" -> {
            val ids = mutableListOf<String>()
            args.optJSONArray("segment_ids")?.let { arr ->
                for (i in 0 until arr.length()) ids += arr.optString(i)
            }
            if (ids.isEmpty()) args.optString("segment_id").ifBlank { null }?.let { ids += it }
            engine.deleteSegments(ids)
        }
        "set_segment_audio" -> engine.setSegmentAudio(args.str("segment_id"),
            args.optIntOrNull("volume_percent"), args.optBoolOrNull("muted"),
            args.optLongOrNull("fade_in_ms"), args.optLongOrNull("fade_out_ms"))
        "set_segment_speed" -> engine.setSegmentSpeed(args.str("segment_id"),
            (args.optDoubleOrNull("speed") ?: throw EditException("חסר speed")).toFloat())
        "set_transition" -> engine.setTransition(args.str("segment_id"),
            when (args.str("type").lowercase()) {
                "none" -> TransitionType.NONE
                "fade" -> TransitionType.FADE
                "crossfade" -> TransitionType.CROSSFADE
                else -> throw EditException("סוג מעבר לא תקין: ${args.optString("type")}")
            }, args.optLongOrNull("duration_ms") ?: 500)
        "add_text_overlay" -> engine.addTextOverlay(args.str("segment_id"), args.str("text"),
            args.optDoubleOrNull("start_offset_sec") ?: 0.0,
            args.optDoubleOrNull("duration_sec") ?: 3.0,
            when (args.optString("position", "bottom").lowercase()) {
                "top" -> TextPosition.TOP
                "center" -> TextPosition.CENTER
                else -> TextPosition.BOTTOM
            })
        "remove_text_overlay" -> engine.removeTextOverlay(args.str("overlay_id"))
        "find_clips" -> engine.findClips(args.optString("query"))
        "undo" -> engine.undo()
        "redo" -> engine.redo()
        "batch_edits" -> batch(engine, args)
        else -> throw EditException("כלי לא מוכר: $name")
    }

    private fun batch(engine: TimelineEngine, args: JSONObject): String {
        val actions = args.optJSONArray("actions")
            ?: throw EditException("חסר actions ב-batch_edits")
        if (actions.length() == 0) throw EditException("batch_edits ריק")
        engine.beginBatch()
        val results = mutableListOf<String>()
        try {
            for (i in 0 until actions.length()) {
                val a = actions.getJSONObject(i)
                val toolName = a.optString("tool").ifBlank { a.optString("name") }
                if (toolName == "batch_edits") throw EditException("batch בתוך batch לא נתמך")
                val toolArgs = a.optJSONObject("args") ?: a.optJSONObject("arguments") ?: JSONObject()
                results += dispatch(engine, toolName, toolArgs)
            }
        } catch (e: EditException) {
            engine.rollbackBatch()
            throw EditException("הפעולה נכשלה והכול בוטל (rollback): ${e.message}")
        }
        engine.commitBatch()
        return results.joinToString("\n")
    }
}

/** Normalize token chips like [סרטון 1] / [מקטע 2] to C1 / S2. */
fun normalizeChips(text: String): String =
    text.replace(Regex("\\[סרטון\\s*(\\d+)\\]")) { "C${it.groupValues[1]}" }
        .replace(Regex("\\[מקטע\\s*(\\d+)\\]")) { "S${it.groupValues[1]}" }
        .replace(Regex("\\[טקסט\\s*(\\d+)\\]")) { "T${it.groupValues[1]}" }

/**
 * Transparent deterministic Hebrew command parser for simple commands.
 * Used only when the user enables it or no API key is set, and always labeled in UI.
 * Returns a human summary, or null if the command is not understood.
 */
object HebrewParser {
    fun tryParse(engine: TimelineEngine, raw: String): String? {
        val text = normalizeChips(raw).trim()
        val lower = text.lowercase()
        fun segId(): String? = Regex("\\bS(\\d+)\\b", RegexOption.IGNORE_CASE)
            .find(text)?.let { "S${it.groupValues[1]}" }
        fun clipId(): String? = Regex("\\bC(\\d+)\\b", RegexOption.IGNORE_CASE)
            .find(text)?.let { "C${it.groupValues[1]}" }
        fun numberAfter(vararg words: String): Double? {
            for (w in words) {
                Regex("$w\\s*(\\d+(?:\\.\\d+)?)").find(text)?.let {
                    return it.groupValues[1].toDoubleOrNull()
                }
            }
            return null
        }
        try {
            when {
                lower in listOf("בטל", "בטל פעולה", "undo") || lower.startsWith("תבטל") ->
                    return engine.undo()
                lower in listOf("שחזר", "redo") || lower.startsWith("תשחזר") ->
                    return engine.redo()
                (lower.contains("מחק") || lower.contains("תמחק") || lower.contains("הסר")) && segId() != null ->
                    return engine.deleteSegments(listOf(segId()!!))
                (lower.contains("הוסף") || lower.contains("תוסיף") || lower.contains("שים")) && clipId() != null -> {
                    val from = numberAfter("מהשנייה", "משנייה", "מ-")
                    val to = numberAfter("עד שנייה", "עד")
                    val between = Regex("בין\\s*S(\\d+)\\s*ל-?S(\\d+)", RegexOption.IGNORE_CASE).find(text)
                    return if (between != null) engine.addClip(clipId()!!, from, to,
                        position = "between", refA = "S${between.groupValues[1]}",
                        refB = "S${between.groupValues[2]}")
                    else engine.addClip(clipId()!!, from, to)
                }
                (lower.contains("חתוך") || lower.contains("פצל") || lower.contains("תחתוך")) && segId() != null -> {
                    val at = numberAfter("בשנייה", "שנייה") ?: return null
                    return engine.splitSegment(segId()!!, at)
                }
                lower.contains("טקסט") && segId() != null -> {
                    val quoted = Regex("[\"״](.+?)[\"״]").find(text)?.groupValues?.get(1)
                        ?: return null
                    val dur = numberAfter("למשך", "ל-") ?: 3.0
                    val pos = when {
                        lower.contains("למעלה") -> TextPosition.TOP
                        lower.contains("באמצע") -> TextPosition.CENTER
                        else -> TextPosition.BOTTOM
                    }
                    return engine.addTextOverlay(segId()!!, quoted, 0.0, dur, pos)
                }
                lower.contains("השתק") && segId() != null ->
                    return engine.setSegmentAudio(segId()!!, muted = !lower.contains("בטל"))
                (lower.contains("מהירות") || lower.contains("האט") || lower.contains("זרז")) && segId() != null -> {
                    val speed = when {
                        lower.contains("חצי") -> 0.5
                        lower.contains("פי 2") || lower.contains("כפול") -> 2.0
                        else -> numberAfter("מהירות", "פי") ?: return null
                    }
                    return engine.setSegmentSpeed(segId()!!, speed.toFloat())
                }
                lower.startsWith("חפש") ->
                    return engine.findClips(text.removePrefix("חפש").trim())
                else -> return null
            }
        } catch (e: EditException) {
            return "שגיאה: ${e.message}"
        }
    }
}
