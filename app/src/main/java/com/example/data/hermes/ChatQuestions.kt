package com.example.data.hermes

import org.json.JSONObject

internal data class ChatQuestion(val text: String, val options: List<String>, val multiple: Boolean)

// A text-only clarification format. Never dispatch tool calls, permission answers or shell actions.
internal fun questions(raw: String): List<ChatQuestion>? {
    if (raw.length > 16000) return null
    val body = raw.trim().removePrefix("```json").removeSuffix("```").trim()
    if (!body.startsWith('{') || !body.endsWith('}')) return null
    return runCatching {
        val root = JSONObject(body)
        require(root.length() == 2 && root.getString("type") == "question")
        val items = root.getJSONArray("questions")
        require(items.length() in 1..5)
        List(items.length()) { index ->
            val item = items.getJSONObject(index)
            require(item.keys().asSequence().all { it in setOf("question", "multiple", "options") })
            val text = (item.get("question") as String).trim()
            require(text.length in 1..500)
            val options = item.getJSONArray("options")
            require(options.length() in 2..8)
            val choices = List(options.length()) { (options.get(it) as String).trim().also { value ->
                require(value.length in 1..120 && value.none(Char::isISOControl))
            } }
            require(choices.distinct().size == choices.size)
            ChatQuestion(text, choices, if (item.has("multiple")) item.get("multiple") as Boolean else false)
        }
    }.getOrNull()
}
