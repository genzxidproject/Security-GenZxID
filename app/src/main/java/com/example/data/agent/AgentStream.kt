package com.example.data.agent

import com.example.data.agent.AgentError.Reason
import com.example.data.hermes.UsageCount
import com.example.data.hermes.tokenUsage
import okio.BufferedSource
import org.json.JSONException
import org.json.JSONObject
import java.io.EOFException

internal const val AGENT_RESPONSE_LIMIT = 2_097_152L
private const val PREVIEW_LIMIT = 8_000

internal fun parseAgentAnswer(raw: String): AgentAnswer = try {
    val response = JSONObject(raw)
    val text = response.getJSONArray("choices").getJSONObject(0).getJSONObject("message").get("content") as? String
    AgentAnswer(text?.takeIf { it.isNotBlank() } ?: throw AgentError(Reason.INCOMPATIBLE),
        usage = tokenUsage(response.optJSONObject("usage")), model = response.opt("model") as? String ?: "")
} catch (_: JSONException) {
    throw AgentError(Reason.INCOMPATIBLE)
}

internal fun readHermesStream(source: BufferedSource, onPreview: (String) -> Unit): AgentAnswer {
    val text = StringBuilder()
    val data = StringBuilder()
    var event = ""
    var model = ""
    var usage = UsageCount(1)
    var bytesLeft = AGENT_RESPONSE_LIMIT
    var lastUpdate = 0L
    var previewAllowed: Boolean? = null
    var previewFull = false
    while (!source.exhausted()) {
        if (bytesLeft <= 0L) throw AgentError(Reason.TOO_LARGE)
        val line = try {
            source.readUtf8LineStrict(bytesLeft - 1)
        } catch (_: EOFException) {
            throw AgentError(if (source.buffer.size >= bytesLeft) Reason.TOO_LARGE else Reason.FAILED)
        }
        // Charge for CRLF even when a line only used LF.
        bytesLeft -= line.toByteArray(Charsets.UTF_8).size + 2L
        if (bytesLeft < 0L) throw AgentError(Reason.TOO_LARGE)
        if (line.isNotEmpty()) {
            val value = line.substringAfter(':', "").removePrefix(" ")
            when (line.substringBefore(':')) {
                "event" -> event = value
                "data" -> {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(value)
                }
            }
            continue
        }

        val payload = data.toString()
        data.setLength(0)
        val currentEvent = event
        event = ""
        if (currentEvent == "error") throw AgentError(Reason.FAILED)
        if ((currentEvent.isNotEmpty() && currentEvent != "message") || payload.isBlank()) continue
        if (payload == "[DONE]") {
            if (text.isBlank()) throw AgentError(Reason.FAILED)
            return AgentAnswer(text.toString(), usage = usage, model = model)
        }
        val frame = try { JSONObject(payload) } catch (_: JSONException) { throw AgentError(Reason.INCOMPATIBLE) }
        val choice = frame.optJSONArray("choices")?.optJSONObject(0)
        val finish = choice?.optString("finish_reason")
        if (!frame.isNull("error") || finish == "error" || finish == "cancelled") {
            throw AgentError(Reason.FAILED)
        }
        frame.optJSONObject("usage")?.let { usage = tokenUsage(it) }
        (frame.opt("model") as? String)?.takeIf(String::isNotBlank)?.let { model = it }
        val delta = choice?.optJSONObject("delta")?.opt("content") as? String ?: continue
        text.append(delta)
        if (previewFull) continue
        // Keep partial structured questions out of the chat. Render them after the final frame.
        if (previewAllowed == null) previewAllowed = delta.firstOrNull { !it.isWhitespace() }?.let { it != '{' && it != '`' }
        if (previewAllowed != true) continue
        val now = System.nanoTime()
        if (lastUpdate == 0L || now - lastUpdate >= 50_000_000L) {
            val end = minOf(text.length, PREVIEW_LIMIT)
            val preview = text.substring(0, end).trimEnd { it.isHighSurrogate() }
            if (preview.isNotBlank()) onPreview(preview)
            lastUpdate = now
            previewFull = text.length >= PREVIEW_LIMIT
        }
    }
    // A closed transport without the terminal marker must not become a saved reply.
    throw AgentError(Reason.FAILED)
}
