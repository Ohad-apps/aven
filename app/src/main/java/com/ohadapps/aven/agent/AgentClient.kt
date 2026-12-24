package com.ohadapps.aven.agent

import com.ohadapps.aven.core.AgentTools
import com.ohadapps.aven.core.EditException
import com.ohadapps.aven.core.TimelineEngine
import com.ohadapps.aven.core.normalizeChips
import com.ohadapps.aven.data.Settings
import com.ohadapps.aven.data.sanitizeForLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.random.Random

data class AgentReply(
    val text: String,
    val toolSummaries: List<String>,
    val modelUsed: String,
)

/**
 * BYOK OpenAI-compatible client. One configured model, no silent fallback:
 * failures are returned as visible errors with the reason.
 */
class AgentClient(private val settings: Settings) {
    private val requestMutex = Mutex()
    private val http = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .build()

    private val systemPrompt = """
        You are aven, a video editing agent inside a tablet editor. The user speaks Hebrew.
        Edit ONLY through the provided tools. Clips are C1, C2...; timeline segments are S1, S2...;
        text overlays are T1, T2... Token chips in the user message were already normalized to these ids.
        Times are in seconds. For multi-step edits prefer one batch_edits call so everything
        applies atomically or rolls back. If a tool returns an error, read it, fix the arguments,
        and retry once; if it still fails, explain the problem in Hebrew.
        Never invent clip or segment ids. After editing, reply in short Hebrew summarizing what changed.
        If the user only asks a question, answer from the project context without tools.
    """.trimIndent()

    suspend fun chat(engine: TimelineEngine, userMessage: String,
                     onStatus: (String) -> Unit): AgentReply =
        requestMutex.withLock { chatLocked(engine, userMessage, onStatus) }

    private suspend fun chatLocked(engine: TimelineEngine, userMessage: String,
                     onStatus: (String) -> Unit): AgentReply = withContext(Dispatchers.IO) {
        val apiKey = settings.apiKey()
            ?: throw EditException("לא הוגדר מפתח API. פתח הגדרות והזן מפתח, או השתמש במפענח המקומי.")
        val model = settings.model
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            put(JSONObject().put("role", "user").put("content",
                "Project context:\n${engine.compactContext()}\nUser: ${normalizeChips(userMessage)}"))
        }
        val summaries = mutableListOf<String>()
        var rounds = 0
        while (rounds < 6) {
            rounds++
            onStatus("המודל $model חושב…")
            val response = postChat(apiKey, model, messages, onStatus)
            val choice = response.optJSONArray("choices")?.optJSONObject(0)
                ?: throw EditException("תשובה ריקה מהמודל: ${sanitizeForLog(response.toString().take(300), apiKey)}")
            val message = choice.optJSONObject("message")
                ?: throw EditException("תשובה לא תקינה מהמודל")
            val toolCalls = message.optJSONArray("tool_calls")
            if (toolCalls == null || toolCalls.length() == 0) {
                val text = message.optString("content").ifBlank { "בוצע." }
                return@withContext AgentReply(text, summaries, model)
            }
            messages.put(message)
            for (i in 0 until toolCalls.length()) {
                val call = toolCalls.getJSONObject(i)
                val fn = call.optJSONObject("function") ?: JSONObject()
                val name = fn.optString("name")
                val argsRaw = fn.optString("arguments", "{}")
                val args = runCatching { JSONObject(argsRaw) }.getOrElse { JSONObject() }
                onStatus("מבצע $name…")
                val result = try {
                    AgentTools.dispatch(engine, name, args).also { summaries += it }
                } catch (e: EditException) {
                    "ERROR: ${e.message}"
                } catch (e: Exception) {
                    "ERROR: ${sanitizeForLog(e.message ?: e.javaClass.simpleName, apiKey)}"
                }
                messages.put(JSONObject().apply {
                    put("role", "tool")
                    put("tool_call_id", call.optString("id", "call_$i"))
                    put("content", result)
                })
            }
        }
        AgentReply("הגעתי למגבלת סבבי כלים. מה שבוצע עד כה מופיע למעלה.", summaries, model)
    }

    private suspend fun postChat(apiKey: String, model: String, messages: JSONArray,
                                 onStatus: (String) -> Unit): JSONObject {
        val body = JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("tools", AgentTools.schema())
            put("tool_choice", "auto")
            put("temperature", 0.2)
            put("max_tokens", 2048)
            if (settings.baseUrl.contains("nvidia.com")) {
                put("chat_template_kwargs",
                    JSONObject().put("enable_thinking", false))
            }
        }
        var attempt = 0
        while (true) {
            attempt++
            val request = Request.Builder()
                .url("${settings.baseUrl}/chat/completions")
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val (code, text, retryAfter) = try {
                http.newCall(request).execute().use { resp ->
                    Triple(resp.code, resp.body?.string() ?: "",
                        resp.header("Retry-After")?.toLongOrNull())
                }
            } catch (e: Exception) {
                throw EditException("שגיאת רשת: ${sanitizeForLog(e.message ?: "unknown", apiKey)}")
            }
            if (code in 200..299) {
                return runCatching { JSONObject(text) }.getOrElse {
                    throw EditException("תשובת שרת לא תקינה (HTTP $code)")
                }
            }
            val retryable = code == 429 || code == 503 || code == 502
            if (retryable && attempt <= 3) {
                val waitSec = retryAfter ?: (attempt * 2L)
                onStatus("השרת עמוס (HTTP $code). ממתין $waitSec שניות ומנסה שוב ($attempt/3)…")
                delay(waitSec * 1000 + Random.nextLong(0, 500))
                continue
            }
            throw EditException(
                "המודל $model נכשל (HTTP $code): " +
                    sanitizeForLog(text.take(400), apiKey) +
                    "\nלא עברתי למודל אחר בשקט. אפשר לנסות שוב או להחליף מודל בהגדרות.")
        }
    }

    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val apiKey = settings.apiKey() ?: throw EditException("לא הוגדר מפתח API")
        val request = Request.Builder()
            .url("${settings.baseUrl}/models")
            .header("Authorization", "Bearer $apiKey")
            .get().build()
        http.newCall(request).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful)
                throw EditException("טעינת מודלים נכשלה (HTTP ${resp.code}): ${sanitizeForLog(text.take(200), apiKey)}")
            val data = JSONObject(text).optJSONArray("data") ?: JSONArray()
            (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id") }
                .filter { it.isNotBlank() }.sorted()
        }
    }

    /** Short latency + tool-calling probe. Returns a visible report, never switches models. */
    suspend fun probeModel(model: String): String = withContext(Dispatchers.IO) {
        val apiKey = settings.apiKey() ?: return@withContext "אין מפתח API"
        val body = JSONObject().apply {
            put("model", model)
            put("messages", JSONArray().put(JSONObject().apply {
                put("role", "user")
                put("content", "Call the find_clips tool with query \"test\". Do not answer in text.")
            }))
            put("tools", AgentTools.schema())
            put("tool_choice", "auto")
            put("max_tokens", 256)
        }
        val request = Request.Builder()
            .url("${settings.baseUrl}/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val start = System.currentTimeMillis()
        try {
            http.newCall(request).execute().use { resp ->
                val ms = System.currentTimeMillis() - start
                val text = resp.body?.string() ?: ""
                if (!resp.isSuccessful) return@withContext "$model ✗ HTTP ${resp.code} (${ms}ms)"
                val msg = JSONObject(text).optJSONArray("choices")?.optJSONObject(0)
                    ?.optJSONObject("message")
                val calls = msg?.optJSONArray("tool_calls")
                if (calls != null && calls.length() > 0)
                    "$model ✓ tool calling עובד (${ms}ms)"
                else
                    "$model ⚠ ענה בלי קריאת כלי (${ms}ms) — לא מתאים לעריכה"
            }
        } catch (e: Exception) {
            "$model ✗ ${sanitizeForLog(e.message ?: "network error", apiKey)}"
        }
    }
}
