package com.ohadapps.aven.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.ohadapps.aven.agent.AgentClient
import com.ohadapps.aven.core.EditException
import com.ohadapps.aven.core.HebrewParser
import com.ohadapps.aven.core.ProjectState
import com.ohadapps.aven.core.TimelineEngine
import com.ohadapps.aven.data.ProjectRepository
import com.ohadapps.aven.data.Settings
import com.ohadapps.aven.data.sanitizeForLog
import com.ohadapps.aven.media.Exporter
import com.ohadapps.aven.media.MediaImport
import com.ohadapps.aven.media.SampleVideo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class ChatMsg(val role: String, val text: String) // user / agent / system / local

class AvenAppState(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    val settings = Settings(context)
    private val repo = ProjectRepository(context)
    val engine = TimelineEngine()
    private val agent = AgentClient(settings)
    private val exporter = Exporter(context)
    private val prefs = context.getSharedPreferences("aven_app", Context.MODE_PRIVATE)

    var projectId: String = prefs.getString("current_project", null) ?: UUID.randomUUID().toString()
        private set
    var state by mutableStateOf(engine.state)
        private set
    var status by mutableStateOf("")
    var busy by mutableStateOf(false)
    var selectedClipId by mutableStateOf<String?>(null)
    var selectedSegmentId by mutableStateOf<String?>(null)
    var exportProgress by mutableStateOf<Int?>(null)
    var exportMessage by mutableStateOf("")
    val chat = mutableStateListOf<ChatMsg>()
    var missingClipIds by mutableStateOf<Set<String>>(emptySet())
        private set
    private var chatJob: Job? = null
    val chips = mutableStateListOf<String>()

    fun init(demo: Boolean) {
        scope.launch {
            val loaded = repo.load(projectId)
            if (loaded != null) {
                engine.load(loaded)
                refresh(save = false)
            }
            checkMissingClips()
            if (demo && engine.state.segments.isEmpty()) addDemoClip()
        }
    }

    fun refresh(save: Boolean = true) {
        state = engine.state
        if (save) {
            val snapshot = engine.state
            val id = projectId
            scope.launch { repo.save(id, snapshot) }
        }
    }

    fun op(block: () -> String) {
        try {
            val summary = block()
            status = summary
            refresh()
        } catch (e: EditException) {
            status = "שגיאה: ${e.message}"
        } catch (e: Exception) {
            status = "שגיאה: ${sanitizeForLog(e.message ?: e.javaClass.simpleName)}"
        }
    }

    fun newProject() {
        projectId = UUID.randomUUID().toString()
        prefs.edit().putString("current_project", projectId).apply()
        engine.load(ProjectState())
        chat.clear(); chips.clear()
        selectedClipId = null; selectedSegmentId = null
        status = "פרויקט חדש"
        refresh()
    }

    suspend fun listProjects() = repo.list()

    fun openProject(id: String) {
        scope.launch {
            repo.load(id)?.let {
                projectId = id
                prefs.edit().putString("current_project", id).apply()
                engine.load(it)
                chat.clear(); chips.clear()
                status = "נטען פרויקט ${it.name}"
                refresh(save = false)
            }
        }
    }

    fun deleteProject(id: String) {
        scope.launch { repo.delete(id) }
    }

    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        busy = true
        scope.launch {
            var added = 0
            for (uri in uris) {
                runCatching {
                    context.contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val imported = withContext(Dispatchers.IO) {
                    runCatching { MediaImport.readMetadata(context, uri) }.getOrNull()
                }
                if (imported == null || imported.durationMs <= 0) {
                    status = "לא הצלחתי לקרוא סרטון אחד מהבחירה"
                    continue
                }
                try {
                    val clip = engine.registerClip(imported.uri, imported.displayName,
                        imported.durationMs, imported.width, imported.height, imported.fps)
                    engine.addClip(clip.id)
                    selectedClipId = clip.id
                    added++
                } catch (e: EditException) {
                    status = "שגיאה: ${e.message}"
                }
            }
            busy = false
            if (added > 0) status = "יובאו $added סרטונים והוספו לטיימליין"
            refresh()
            checkMissingClips()
        }
    }

    fun addDemoClip() {
        busy = true
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                val f = File(context.cacheDir, "aven_demo.mp4")
                if (!f.exists() || f.length() == 0L) SampleVideo.generate(f, 960, 540, 6, 30)
                f
            }
            val uri = Uri.fromFile(file)
            val imported = withContext(Dispatchers.IO) { MediaImport.readMetadata(context, uri) }
            try {
                val clip = engine.registerClip(imported.uri, "סרטון לדוגמה",
                    imported.durationMs, imported.width, imported.height, imported.fps)
                engine.setClipDescription(clip.id, "סרטון בדיקה עם עיגול נע")
                val summary = engine.addClip(clip.id)
                val segId = engine.state.segments.last().id
                engine.addTextOverlay(segId, "שלום מ־aven", 0.5, 3.0)
                selectedClipId = clip.id
                selectedSegmentId = segId
                status = "$summary + טקסט לדוגמה"
            } catch (e: EditException) {
                status = "שגיאה: ${e.message}"
            }
            busy = false
            refresh()
        }
    }

    /** Mark clips whose file/permission is gone, so the UI can say so plainly. */
    fun checkMissingClips() {
        val clips = engine.state.clips
        scope.launch {
            val missing = withContext(Dispatchers.IO) {
                clips.filter { clip ->
                    runCatching {
                        context.contentResolver.openInputStream(Uri.parse(clip.uri))
                            ?.use { it.read() >= 0 } ?: false
                    }.getOrDefault(false).not()
                }.map { it.id }.toSet()
            }
            missingClipIds = missing
            if (missing.isNotEmpty())
                status = "קבצים חסרים או בלי הרשאה: ${missing.joinToString()}. ייבא אותם מחדש."
        }
    }

    fun stopChat() {
        chatJob?.cancel()
        chatJob = null
        busy = false
        chat += ChatMsg("system", "הסוכן נעצר על ידך")
        status = "הסוכן נעצר"
    }

    fun injectChip(chip: String) {
        if (chip !in chips) chips += chip
    }

    fun sendChat(rawText: String) {
        val chipText = chips.joinToString(" ")
        val text = listOf(chipText, rawText).filter { it.isNotBlank() }.joinToString(" ")
        if (text.isBlank()) return
        chips.clear()
        chat += ChatMsg("user", text)
        // Transparent local parser first when enabled; clearly labeled.
        if (settings.useLocalParser) {
            val local = HebrewParser.tryParse(engine, text)
            if (local != null) {
                chat += ChatMsg("local", "מפענח מקומי: $local")
                status = local
                refresh()
                return
            }
        }
        if (!settings.hasApiKey) {
            chat += ChatMsg("system",
                "לא הבנתי את הפקודה במפענח המקומי, ואין מפתח API מוגדר. " +
                    "אפשר להגדיר מפתח בהגדרות, או לנסח פקודה פשוטה כמו: חתוך [מקטע 1] בשנייה 3")
            return
        }
        busy = true
        chatJob = scope.launch {
            try {
                val reply = agent.chat(engine, text) { s -> status = s }
                reply.toolSummaries.forEach { chat += ChatMsg("system", "✓ $it") }
                chat += ChatMsg("agent", reply.text)
                status = "המודל ${reply.modelUsed} סיים"
            } catch (e: EditException) {
                chat += ChatMsg("system", "✗ ${e.message}")
                status = "הסוכן נכשל, ראה צ׳אט"
            } catch (e: Exception) {
                chat += ChatMsg("system",
                    "✗ ${sanitizeForLog(e.message ?: e.javaClass.simpleName)}")
            }
            busy = false
            refresh()
        }
    }

    fun exportTo(destination: Uri) {
        if (engine.state.segments.isEmpty()) {
            exportMessage = "הטיימליין ריק, אין מה לייצא"
            return
        }
        exportProgress = 0
        exportMessage = "מייצא ${state.width}×${state.height}…"
        exporter.export(engine.state,
            onProgress = { exportProgress = it },
            onDone = { file ->
                scope.launch {
                    val ok = withContext(Dispatchers.IO) { exporter.copyToSaf(file, destination) }
                    exportProgress = null
                    exportMessage = if (ok)
                        "הייצוא הושלם ✓ (${file.length() / 1024}KB, ${state.width}×${state.height})"
                    else "הייצוא נוצר אבל ההעתקה ליעד נכשלה"
                    file.delete()
                }
            },
            onError = { msg ->
                exportProgress = null
                exportMessage = msg
            })
    }

    fun cancelExport() {
        exporter.cancel()
        exportProgress = null
        exportMessage = "הייצוא בוטל"
    }

    fun probeModel(model: String, onResult: (String) -> Unit) {
        scope.launch { onResult(agent.probeModel(model)) }
    }

    fun listModels(onResult: (List<String>, String?) -> Unit) {
        scope.launch {
            try {
                onResult(agent.listModels(), null)
            } catch (e: Exception) {
                onResult(emptyList(), e.message)
            }
        }
    }
}
