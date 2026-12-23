package com.example.data.codex

import com.example.data.hermes.ChatMessage
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSource
import org.json.JSONArray
import org.json.JSONObject

/** Direct ChatGPT/Codex transport. No gateway, arbitrary endpoints, or generation fallback. */
internal class CodexResponsesClient(
    private val store: CodexAuthStore,
    private val auth: CodexAuthClient = CodexAuthClient(),
    baseClient: OkHttpClient = OkHttpClient()
) {
    private val client = codexHttpClient(baseClient)

    suspend fun listModels(reference: String): Result<List<String>> = codexResult {
        val credentials = credentials(reference)
        val request = authenticated("$BASE/models", credentials).url(okhttp3.HttpUrl.Builder()
            .scheme("https").host("chatgpt.com").addPathSegments("backend-api/codex/models")
            .addQueryParameter("client_version", CODEX_CLIENT_VERSION).build()).header("version", CODEX_CLIENT_VERSION).get().build()
        val root = client.codexJson(request, "Memuat model ChatGPT")
        ensureCurrent(reference, credentials)
        val models = root.optJSONArray("models") ?: throw IOException("Daftar model ChatGPT tidak valid.")
        (0 until models.length()).mapNotNull { i ->
            val model = models.optJSONObject(i) ?: return@mapNotNull null
            val slug = model.optString("slug")
            if (slug.isNotBlank() && model.has("use_responses_lite")) liteModels[slug] = model.optBoolean("use_responses_lite")
            slug.takeIf { it.isNotBlank() && model.optString("visibility", "list") != "hide" }
        }.distinct()
    }

    /** Every network request and every potentially delivered generation is attempted exactly once. */
    suspend fun sendMessages(
        reference: String,
        model: String,
        messages: List<ChatMessage>,
        instructions: String,
        reasoningEffort: String? = null,
        onConnected: () -> Unit = {},
        onDelta: (String) -> Unit = {},
        onUsage: (JSONObject?, String?) -> Unit = { _, _ -> },
        currentConnection: () -> Boolean = { true }
    ): Result<String> = codexResult {
        require(model.isNotBlank()) { "Pilih model ChatGPT dari daftar." }
        require(messages.none { it.hasPhoto || it.hasPdf }) { "Lampiran belum didukung pada koneksi ChatGPT ini." }
        check(currentConnection()) { "Koneksi chat sudah berubah." }
        val credentials = credentials(reference)
        val lite = usesResponsesLite(model)
        val body = codexRequestBody(model, messages, instructions, reasoningEffort, lite)
        ensureCurrent(reference, credentials)
        check(currentConnection()) { "Koneksi chat sudah berubah." }
        val session = java.util.UUID.randomUUID().toString()
        val request = authenticated("$BASE/responses", credentials).header("Accept", "text/event-stream")
            .header("version", CODEX_CLIENT_VERSION).header("session_id", session).header("x-client-request-id", session)
            .apply { if (lite) header("x-openai-internal-codex-responses-lite", "true") }
            .post(codexJsonBody(body)).build()
        val coroutine = currentCoroutineContext()
        client.codexAwait(request) { response ->
            coroutine.ensureActive()
            if (!response.isSuccessful) throw codexHttpFailure(response)
            ensureCurrent(reference, credentials)
            check(currentConnection()) { "Koneksi chat sudah berubah." }
            // Like the Codex CLI, a missing content type is still read as SSE. JSON or HTML is a rejection with a reason.
            val type = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase().orEmpty()
            if (type.isNotEmpty() && type != "text/event-stream") throw codexUnexpectedBody(response, type)
            onConnected()
            val source = response.body?.source() ?: throw IOException("Jawaban ChatGPT kosong.")
            val result = readCodexStream(source, onDelta = { delta ->
                coroutine.ensureActive()
                ensureCurrent(reference, credentials)
                check(currentConnection()) { "Koneksi chat sudah berubah." }
                onDelta(delta)
            }, onUsage = { usage, responseModel ->
                coroutine.ensureActive()
                ensureCurrent(reference, credentials)
                check(currentConnection()) { "Koneksi chat sudah berubah." }
                onUsage(usage, responseModel)
            })
            ensureCurrent(reference, credentials)
            check(currentConnection()) { "Koneksi chat sudah berubah." }
            result
        }
    }

    private suspend fun credentials(reference: String): CodexCredentials = refreshLock.withLock {
        val current = store.load(reference) ?: throw IOException("Login ChatGPT belum tersedia untuk profil ini. Login ulang.")
        if (current.expiresAtMillis > System.currentTimeMillis() + 60_000) return@withLock current
        val refreshed = auth.refresh(current)
        if (!store.saveRefreshed(reference, current, refreshed)) throw IOException("Sesi ChatGPT berubah saat diperbarui. Coba lagi.")
        refreshed
    }

    private fun ensureCurrent(reference: String, credentials: CodexCredentials) {
        val stored = store.load(reference)
        check(stored != null && stored.accountId == credentials.accountId && stored.accessToken == credentials.accessToken) {
            "Sesi ChatGPT sudah berubah."
        }
    }

    private fun authenticated(url: String, credentials: CodexCredentials) = Request.Builder().url(url)
        .header("Authorization", "Bearer ${credentials.accessToken}").header("ChatGPT-Account-Id", credentials.accountId)

    private companion object {
        const val BASE = "https://chatgpt.com/backend-api/codex"
        // Filled from the model catalog (use_responses_lite). Names below are the fallback before it loads.
        val liteModels = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        val knownLite = setOf("gpt-6.3-astra", "gpt-6.2-sol", "gpt-6.1-sol", "gpt-6.1-terra", "gpt-6-sol", "gpt-6-luna")
        fun usesResponsesLite(model: String) = liteModels[model] ?: (model in knownLite)
        // A rotating refresh token must never be used concurrently across client instances.
        val refreshLock = Mutex()
    }
}

/**
 * Request body as the Codex CLI builds it: instructions travel as a developer message at the start of
 * input. Responses Lite models take no top-level tools and no parallel tool calls.
 */
internal const val CODEX_FALLBACK_INSTRUCTIONS = "You are a helpful assistant. Answer the user's message directly and concisely."

/**
 * Builds a Codex Responses body the way the Codex CLI does.
 * Lite models carry tools and instructions as input prefix items and require reasoning.context = all_turns.
 * Standard models take top-level instructions and tools.
 */
internal fun codexRequestBody(model: String, messages: List<ChatMessage>, instructions: String, reasoningEffort: String?, lite: Boolean): JSONObject {
    val prompt = instructions.trim().ifBlank { CODEX_FALLBACK_INSTRUCTIONS }
    val input = JSONArray()
    if (lite) {
        input.put(JSONObject().put("type", "additional_tools").put("role", "developer").put("tools", JSONArray()))
        input.put(JSONObject().put("type", "message").put("role", "developer").put("content", JSONArray()
            .put(JSONObject().put("type", "input_text").put("text", prompt))))
    }
    messages.filter { !it.isError && it.role in setOf("user", "assistant") && it.content.isNotBlank() }.forEach {
        input.put(JSONObject().put("type", "message").put("role", it.role).put("content", JSONArray().put(JSONObject()
            .put("type", if (it.role == "assistant") "output_text" else "input_text").put("text", it.content))))
    }
    require((0 until input.length()).any { input.getJSONObject(it).optString("role") == "user" }) { "Pesan chat kosong." }
    val body = JSONObject().put("model", model).put("stream", true).put("store", false).put("input", input).put("tool_choice", "auto")
    val requested = reasoningEffort?.takeIf { it in setOf("none", "minimal", "low", "medium", "high", "xhigh") }
    val effort = if (lite) (requested ?: "medium").let { if (it == "none" || it == "minimal") "low" else it } else requested ?: "low"
    val reasoning = JSONObject().put("effort", effort)
    if (lite) {
        body.put("instructions", "").put("parallel_tool_calls", false)
        reasoning.put("context", "all_turns")
    } else {
        body.put("instructions", prompt).put("tools", JSONArray())
        reasoning.put("summary", "auto")
    }
    body.put("reasoning", reasoning)
    body.put("include", if (effort != "none") JSONArray().put("reasoning.encrypted_content") else JSONArray())
    return body
}

/** Bounded server reason from a rejected request. Never echoes the request or credentials. */
private fun codexReason(response: okhttp3.Response): String {
    val text = runCatching { response.peekBody(16_384).string() }.getOrDefault("")
    val json = runCatching { JSONObject(text) }.getOrNull()
    val error = json?.optJSONObject("error")
    val message = (error?.optString("message") ?: json?.optString("detail") ?: json?.optString("message")).orEmpty()
        .ifBlank { json?.optJSONObject("detail")?.optString("message").orEmpty() }
    val code = error?.optString("code").orEmpty().ifBlank { error?.optString("type").orEmpty() }
    return listOf(code.take(60), message.replace(Regex("\\s+"), " ").take(240)).filter { it.isNotBlank() }.joinToString(": ")
}

private fun codexHttpFailure(response: okhttp3.Response): IOException {
    val reason = codexReason(response)
    val base = codexHttpError(response.code, "ChatGPT")
    return if (reason.isBlank()) base else CodexRequestException("ChatGPT menolak permintaan (HTTP ${response.code}): $reason", response.code)
}

private fun codexUnexpectedBody(response: okhttp3.Response, type: String): IOException {
    val reason = codexReason(response)
    return IOException(when {
        reason.isNotBlank() -> "ChatGPT menolak permintaan: $reason"
        type.contains("html") -> "ChatGPT mengirim halaman web, bukan jawaban (kemungkinan diblokir jaringan atau pemeriksaan keamanan). Coba jaringan lain."
        else -> "ChatGPT mengirim format $type, bukan aliran jawaban."
    } + " Pesan tidak dikirim ulang.")
}

private suspend fun <T> codexResult(block: suspend () -> T): Result<T> = try { Result.success(block()) }
catch (e: CancellationException) { throw e }
catch (e: Exception) { Result.failure(e) }

/** SSE grammar: blank line dispatch, comments, multiline data, CRLF and an explicit completion. */
internal fun readCodexStream(
    source: BufferedSource,
    onDelta: (String) -> Unit = {},
    onUsage: (JSONObject?, String?) -> Unit = { _, _ -> }
): String {
    val text = StringBuilder()
    val data = StringBuilder()
    val finished = StringBuilder()
    var completed = false
    var firstLine = true
    fun dispatch() {
        if (data.isEmpty()) return
        val payload = data.toString().removeSuffix("\n")
        data.setLength(0)
        if (payload == "[DONE]") return
        val event = try { JSONObject(payload) } catch (_: org.json.JSONException) { throw IOException("Format aliran ChatGPT tidak dikenali.") }
        when (event.optString("type")) {
            "response.output_item.done" -> {
                // Some completions carry the message only here, not as text deltas.
                val item = event.optJSONObject("item")
                if (item != null && item.optString("type") == "message") {
                    val content = item.optJSONArray("content") ?: JSONArray()
                    for (j in 0 until content.length()) {
                        val part = content.optJSONObject(j) ?: continue
                        if (part.optString("type") == "output_text") finished.append(part.optString("text"))
                    }
                    if (finished.length > 4_194_304) throw IOException("Jawaban ChatGPT terlalu panjang.")
                }
            }
            "response.output_text.delta" -> {
                val delta = event.optString("delta")
                if (text.length + delta.length > 4_194_304) throw IOException("Jawaban ChatGPT terlalu panjang.")
                text.append(delta)
                if (delta.isNotEmpty()) onDelta(delta)
            }
            "error" -> throw codexStreamError(event.optJSONObject("error") ?: event, "error")
            "response.failed" -> throw codexStreamError(event.optJSONObject("response")?.optJSONObject("error"), "response.failed")
            "response.incomplete" -> throw IOException("Jawaban ChatGPT terpotong" + (event.optJSONObject("response")
                ?.optJSONObject("incomplete_details")?.optString("reason")?.takeIf { it.isNotBlank() }
                ?.let { " ($it)" }.orEmpty()) + ". Pesan tidak dikirim ulang.")
            "response.completed" -> {
                val response = event.optJSONObject("response") ?: throw IOException("Penyelesaian ChatGPT tidak valid.")
                val status = response.optString("status")
                if (status.isNotBlank() && status != "completed") throw IOException("Jawaban ChatGPT belum selesai.")
                if (text.isEmpty() && finished.isNotEmpty()) {
                    text.append(finished)
                    onDelta(text.toString())
                }
                if (text.isEmpty()) {
                    val output = response.optJSONArray("output") ?: JSONArray()
                    for (i in 0 until output.length()) {
                        val item = output.optJSONObject(i) ?: continue
                        if (item.optString("type") != "message") continue
                        val content = item.optJSONArray("content") ?: continue
                        for (j in 0 until content.length()) {
                            val part = content.optJSONObject(j) ?: continue
                            if (part.optString("type") == "output_text") text.append(part.optString("text"))
                        }
                    }
                    if (text.length > 4_194_304) throw IOException("Jawaban ChatGPT terlalu panjang.")
                    if (text.isNotEmpty()) onDelta(text.toString())
                }
                onUsage(response.optJSONObject("usage"), response.optString("model").takeIf { it.isNotBlank() })
                completed = true
            }
        }
    }
    while (!completed) {
        val raw = source.readUtf8LineStrictOrNull(1_048_576) ?: break
        val line = if (firstLine) raw.removePrefix("\uFEFF") else raw
        firstLine = false
        when {
            line.isEmpty() -> dispatch()
            line.startsWith("data:") -> {
                data.append(line.substring(5).removePrefix(" ")).append('\n')
                if (data.length > 2_097_152) throw IOException("SSE ChatGPT terlalu besar.")
            }
        }
    }
    // A final complete event may end at EOF without a trailing blank line.
    if (!completed) dispatch()
    if (!completed) throw IOException("Koneksi terputus sebelum ChatGPT menyelesaikan jawaban. Pesan tidak dikirim ulang.")
    return text.toString().takeIf { it.isNotBlank() } ?: throw IOException("Model ChatGPT tidak mengembalikan teks.")
}

/** Server-provided code and message, bounded. Never includes the request or any credential. */
private fun codexStreamError(error: JSONObject?, kind: String): IOException {
    val code = error?.optString("code").orEmpty().ifBlank { error?.optString("type").orEmpty() }.take(60)
    val message = error?.optString("message").orEmpty().replace(Regex("\\s+"), " ").take(240)
    val detail = listOf(code, message).filter { it.isNotBlank() }.joinToString(": ")
    return IOException("ChatGPT gagal menyelesaikan jawaban" + (if (detail.isNotBlank()) " ($detail)" else " ($kind)") + ". Pesan tidak dikirim ulang.")
}

private fun BufferedSource.readUtf8LineStrictOrNull(limit: Long): String? {
    if (exhausted()) return null
    // readUtf8LineStrict enforces a line bound. A final unterminated line is valid SSE data.
    val newline = indexOf('\n'.code.toByte(), 0, limit + 1)
    if (newline >= 0) return readUtf8LineStrict(limit)
    if (buffer.size > limit || request(limit + 1)) throw IOException("Baris SSE ChatGPT terlalu besar.")
    return readUtf8()
}
