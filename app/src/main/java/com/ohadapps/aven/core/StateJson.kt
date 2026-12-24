package com.ohadapps.aven.core

import org.json.JSONArray
import org.json.JSONObject

fun ProjectState.toJson(): String {
    val o = JSONObject()
    o.put("name", name); o.put("width", width); o.put("height", height); o.put("fps", fps)
    o.put("fitMode", fitMode.name); o.put("autoResolution", autoResolution)
    o.put("nextClipNum", nextClipNum); o.put("nextSegmentNum", nextSegmentNum)
    o.put("nextOverlayNum", nextOverlayNum)
    o.put("clips", JSONArray().apply {
        clips.forEach { c ->
            put(JSONObject().apply {
                put("id", c.id); put("uri", c.uri); put("displayName", c.displayName)
                put("durationMs", c.durationMs); put("width", c.width); put("height", c.height)
                put("fps", c.fps.toDouble()); put("description", c.description)
            })
        }
    })
    o.put("segments", JSONArray().apply {
        segments.forEach { s ->
            put(JSONObject().apply {
                put("id", s.id); put("clipId", s.clipId); put("inMs", s.inMs); put("outMs", s.outMs)
                put("speed", s.speed.toDouble()); put("volumePercent", s.volumePercent)
                put("muted", s.muted); put("fadeInMs", s.fadeInMs); put("fadeOutMs", s.fadeOutMs)
                put("transitionAfter", s.transitionAfter.name)
                put("transitionDurationMs", s.transitionDurationMs)
            })
        }
    })
    o.put("overlays", JSONArray().apply {
        overlays.forEach { t ->
            put(JSONObject().apply {
                put("id", t.id); put("segmentId", t.segmentId); put("text", t.text)
                put("startOffsetMs", t.startOffsetMs); put("durationMs", t.durationMs)
                put("position", t.position.name)
            })
        }
    })
    return o.toString()
}

fun projectStateFromJson(json: String): ProjectState {
    val o = JSONObject(json)
    val clips = mutableListOf<SourceClip>()
    o.optJSONArray("clips")?.let { arr ->
        for (i in 0 until arr.length()) {
            val c = arr.getJSONObject(i)
            clips += SourceClip(c.getString("id"), c.getString("uri"), c.optString("displayName"),
                c.getLong("durationMs"), c.optInt("width"), c.optInt("height"),
                c.optDouble("fps", 0.0).toFloat(), c.optString("description"))
        }
    }
    val segments = mutableListOf<Segment>()
    o.optJSONArray("segments")?.let { arr ->
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            segments += Segment(s.getString("id"), s.getString("clipId"),
                s.getLong("inMs"), s.getLong("outMs"),
                s.optDouble("speed", 1.0).toFloat(), s.optInt("volumePercent", 100),
                s.optBoolean("muted"), s.optLong("fadeInMs"), s.optLong("fadeOutMs"),
                runCatching { TransitionType.valueOf(s.optString("transitionAfter", "NONE")) }
                    .getOrDefault(TransitionType.NONE),
                s.optLong("transitionDurationMs", 500))
        }
    }
    val overlays = mutableListOf<TextOverlayItem>()
    o.optJSONArray("overlays")?.let { arr ->
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i)
            overlays += TextOverlayItem(t.getString("id"), t.getString("segmentId"),
                t.getString("text"), t.optLong("startOffsetMs"), t.optLong("durationMs", 3000),
                runCatching { TextPosition.valueOf(t.optString("position", "BOTTOM")) }
                    .getOrDefault(TextPosition.BOTTOM))
        }
    }
    return ProjectState(
        name = o.optString("name", "פרויקט חדש"),
        width = o.optInt("width", 1920), height = o.optInt("height", 1080),
        fps = o.optInt("fps", 30),
        fitMode = runCatching { FitMode.valueOf(o.optString("fitMode", "FIT")) }.getOrDefault(FitMode.FIT),
        autoResolution = o.optBoolean("autoResolution", true),
        clips = clips, segments = segments, overlays = overlays,
        nextClipNum = o.optInt("nextClipNum", clips.size + 1),
        nextSegmentNum = o.optInt("nextSegmentNum", segments.size + 1),
        nextOverlayNum = o.optInt("nextOverlayNum", overlays.size + 1),
    )
}
