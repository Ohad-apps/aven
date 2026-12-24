package com.ohadapps.aven

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ohadapps.aven.agent.AgentClient
import com.ohadapps.aven.core.TimelineEngine
import com.ohadapps.aven.data.Settings
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Live agent E2E against NVIDIA, only when CI passes the org secret as an
 * instrumentation argument. The key is stored via Keystore settings, never logged.
 */
@RunWith(AndroidJUnit4::class)
class AgentE2ETest {

    @Test
    fun agentEditsTimelineWithTools() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        val key = args.getString("nvidia_key")
        assumeTrue("no nvidia_key instrumentation arg, skipping live agent test",
            !key.isNullOrBlank())
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = Settings(context)
        settings.baseUrl = Settings.DEFAULT_BASE_URL
        settings.model = Settings.DEFAULT_MODEL
        settings.setApiKey(key!!)

        val engine = TimelineEngine()
        engine.registerClip("content://train", "train.mp4", 24_000, 1920, 1080, 30f)
        engine.registerClip("content://mountain", "mountain.mp4", 15_000, 1920, 1080, 30f)
        engine.addClip("C1", inSec = 5.0, outSec = 18.0)

        val reply = AgentClient(settings).chat(engine,
            "תחתוך את C2 מהשנייה 9 עד 15 ושים אותו בסוף, ותוסיף טקסט \"ההר\" " +
                "על המקטע החדש למטה ל-3 שניות") { status ->
            Log.i("aven-agent-e2e", status)
        }
        Log.i("aven-agent-e2e", "model=${reply.modelUsed} summaries=${reply.toolSummaries}")
        Log.i("aven-agent-e2e", "reply=${reply.text}")
        val downloads = android.os.Environment.getExternalStoragePublicDirectory(
            android.os.Environment.DIRECTORY_DOWNLOADS)
        java.io.File(downloads, "aven_agent_result.txt").writeText(
            "model=${reply.modelUsed}\nsummaries=${reply.toolSummaries}\nreply=${reply.text}\n" +
                "segments=${engine.state.segments.map { it.id }}\n" +
                "overlays=${engine.state.overlays.map { it.text }}")
        assertTrue("agent added a segment: ${engine.state.segments}",
            engine.state.segments.size >= 2)
        assertTrue("agent added text overlay: ${engine.state.overlays}",
            engine.state.overlays.any { it.text.contains("ההר") })
    }
}
