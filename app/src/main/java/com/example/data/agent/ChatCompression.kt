package com.example.data.agent

import com.example.data.hermes.ChatMessage

// Manual, extractive compaction of the app's outgoing context. The transcript stays intact.
// Only compact text that would have gone to this exact agent anyway. Never include a failed
// turn, local command, terminal result or an old attachment outside the existing window.
internal const val COMPACT_CONTEXT = "compact_context_v1"
internal fun agentContext(history: List<ChatMessage>, owner: String): List<ChatMessage> {
    val own = history.filter { it.agentId == owner }
    val index = own.indexOfLast { it.role == "assistant" && it.actionType == COMPACT_CONTEXT && !it.isError }
    val items = own.drop(index + 1).filterIndexed { i, m ->
        !m.isError && !m.isExecutionResult && m.actionType == null && !m.isLocalCommand &&
            (m.role == "user" || m.role == "assistant") && own.getOrNull(index + i + 2)?.isError != true
    }
    return if (index < 0) items.takeLast(10) else listOf(own[index]) + items.takeLast(8)
}

internal class CompactDraft(val excerpt: String, val count: Int, val before: Int)
internal fun compactChat(history: List<ChatMessage>, owner: String): CompactDraft? {
    val context = agentContext(history, owner)
    if (context.size < 3 || context.last().role != "assistant" || history.lastOrNull()?.isError == true) return null
    val before = context.sumOf { it.content.length }
    val budget = minOf(3600, before / 2)
    if (budget < 120) return null
    // Keep goals, decisions and trailing conclusions. Keep each excerpt attached to its author.
    val weights = context.mapIndexed { i, m -> if (i == 0 || i >= context.size - 2 || m.actionType == COMPACT_CONTEXT) 2 else 1 }
    val total = weights.sum()
    val text = context.mapIndexed { i, message ->
        val source = message.content.replace(Regex("\\s+"), " ").trim()
        val size = (budget * weights[i] / total).coerceAtLeast(10)
        val value = if (source.length <= size) source else source.take(size * 2 / 3).trimEnd { it.isHighSurrogate() } +
            " … " + source.takeLast(size / 3).trimStart { it.isLowSurrogate() }
        val author = if (message.role == "user") "User" else "Hermes"
        "$author · $value"
    }.joinToString("\n")
    return if (text.length < before) CompactDraft(text, context.size, before) else null
}
