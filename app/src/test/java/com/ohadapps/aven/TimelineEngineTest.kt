package com.ohadapps.aven

import com.ohadapps.aven.core.AgentTools
import com.ohadapps.aven.core.EditException
import com.ohadapps.aven.core.HebrewParser
import com.ohadapps.aven.core.TextPosition
import com.ohadapps.aven.core.TimelineEngine
import com.ohadapps.aven.core.TransitionType
import com.ohadapps.aven.core.projectStateFromJson
import com.ohadapps.aven.core.toJson
import com.ohadapps.aven.data.sanitizeForLog
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TimelineEngineTest {

    private fun engineWithClips(): TimelineEngine {
        val e = TimelineEngine()
        e.registerClip("content://a", "train.mp4", 24_000, 1920, 1080, 30f)
        e.registerClip("content://b", "mountain.mp4", 15_000, 1920, 1080, 30f)
        return e
    }

    @Test fun autoResolutionFromFirstClip() {
        val e = engineWithClips()
        assertEquals(1920, e.state.width)
        assertEquals("C1", e.state.clips[0].id)
        assertEquals("C2", e.state.clips[1].id)
    }

    @Test fun addSplitTrimMoveDelete() {
        val e = engineWithClips()
        e.addClip("C1", fromStartSec = 5.0, fromEndSec = 6.0) // 5..18 = 13s
        assertEquals(13_000, e.state.totalDurationMs)
        e.addClip("C2", inSec = 9.0, outSec = 15.0)
        assertEquals(listOf("S1", "S2"), e.state.segments.map { it.id })
        e.splitSegment("S1", 5.0)
        assertEquals(3, e.state.segments.size)
        assertEquals(5_000, e.state.segments[0].timelineDurationMs)
        e.trimSegment("S2", trimEndSec = 1.0)
        assertEquals(5_000, e.state.segment("S2")!!.timelineDurationMs)
        e.moveSegment("S3", "start")
        assertEquals("S3", e.state.segments[0].id)
        e.deleteSegments(listOf("S3"))
        assertEquals(2, e.state.segments.size)
    }

    @Test fun addBetween() {
        val e = engineWithClips()
        e.addClip("C1"); e.addClip("C2")
        e.addClip("C1", inSec = 0.0, outSec = 2.0, position = "between",
            refA = "S1", refB = "S2")
        assertEquals(listOf("S1", "S3", "S2"), e.state.segments.map { it.id })
    }

    @Test fun validationRejectsBadInput() {
        val e = engineWithClips()
        e.addClip("C1")
        listOf<() -> Unit>(
            { e.addClip("C9") },
            { e.addClip("C1", inSec = 20.0, outSec = 30.0) },
            { e.splitSegment("S1", 99.0) },
            { e.setSegmentSpeed("S1", 10f) },
            { e.setSegmentAudio("S1", volumePercent = 500) },
            { e.deleteSegments(listOf("S9")) },
            { e.addTextOverlay("S1", "") },
        ).forEach { block ->
            try {
                block(); fail("expected EditException")
            } catch (expected: EditException) {
                assertTrue(expected.message!!.isNotBlank())
            }
        }
        assertEquals(1, e.state.segments.size)
    }

    @Test fun batchRollsBackOnFailure() {
        val e = engineWithClips()
        e.addClip("C1")
        val before = e.state
        try {
            AgentTools.dispatch(e, "batch_edits", JSONObject("""
                {"actions":[
                  {"tool":"add_clip","args":{"clip_id":"C2"}},
                  {"tool":"delete_segment","args":{"segment_ids":["S99"]}}
                ]}
            """.trimIndent()))
            fail("expected EditException")
        } catch (expected: EditException) {
            assertTrue(expected.message!!.contains("rollback"))
        }
        assertEquals(before, e.state)
    }

    @Test fun batchCommitsAsOneUndoStep() {
        val e = engineWithClips()
        AgentTools.dispatch(e, "batch_edits", JSONObject("""
            {"actions":[
              {"tool":"add_clip","args":{"clip_id":"C1","in_sec":0,"out_sec":4}},
              {"tool":"add_clip","args":{"clip_id":"C2","in_sec":0,"out_sec":3}},
              {"tool":"set_transition","args":{"segment_id":"S1","type":"fade","duration_ms":500}}
            ]}
        """.trimIndent()))
        assertEquals(2, e.state.segments.size)
        assertEquals(TransitionType.FADE, e.state.segments[0].transitionAfter)
        e.undo()
        assertEquals(0, e.state.segments.size)
        e.redo()
        assertEquals(2, e.state.segments.size)
    }

    @Test fun undoRedo() {
        val e = engineWithClips()
        e.addClip("C1")
        e.setSegmentSpeed("S1", 0.5f)
        assertEquals(48_000, e.state.totalDurationMs)
        e.undo(); assertEquals(24_000, e.state.totalDurationMs)
        e.undo(); assertEquals(0, e.state.segments.size)
        e.redo(); e.redo()
        assertEquals(48_000, e.state.totalDurationMs)
        assertFalse(e.canRedo)
    }

    @Test fun textOverlayAndFind() {
        val e = engineWithClips()
        e.setClipDescription("C1", "נסיעה ברכבת")
        e.addClip("C1")
        e.addTextOverlay("S1", "יום ראשון", 0.0, 3.0, TextPosition.BOTTOM)
        assertEquals("T1", e.state.overlays[0].id)
        assertTrue(e.findClips("רכבת").contains("C1"))
        assertTrue(e.compactContext().contains("יום ראשון"))
    }

    @Test fun hebrewParser() {
        val e = engineWithClips()
        assertTrue(HebrewParser.tryParse(e, "תוסיף [סרטון 1]")!!.contains("S1"))
        assertTrue(HebrewParser.tryParse(e, "חתוך [מקטע 1] בשנייה 5")!!.contains("פוצל"))
        assertTrue(HebrewParser.tryParse(e, "שים טקסט \"התחלה\" על [מקטע 1]")!!.contains("התחלה"))
        assertTrue(HebrewParser.tryParse(e, "השתק S1")!!.contains("שמע"))
        assertEquals(null, HebrewParser.tryParse(e, "מה שלומך היום"))
    }

    @Test fun stateJsonRoundTrip() {
        val e = engineWithClips()
        e.addClip("C1", inSec = 1.0, outSec = 9.0)
        e.addTextOverlay("S1", "שלום", 0.5, 2.0, TextPosition.TOP)
        val restored = projectStateFromJson(e.state.toJson())
        assertEquals(e.state, restored)
    }

    @Test fun sanitizeRemovesSecrets() {
        val out = sanitizeForLog(
            "failed with nvapi-abcdef123456789 and Authorization: Bearer xyz123456",
            "nvapi-abcdef123456789")
        assertFalse(out.contains("abcdef123456789"))
        assertFalse(out.contains("xyz123456"))
    }

    @Test fun toolSchemaIsValid() {
        val schema = AgentTools.schema()
        assertTrue(schema.length() >= 12)
        val names = (0 until schema.length()).map {
            schema.getJSONObject(it).getJSONObject("function").getString("name")
        }
        assertTrue(names.containsAll(listOf(
            "add_clip", "split_segment", "batch_edits", "undo", "add_text_overlay")))
    }
}
