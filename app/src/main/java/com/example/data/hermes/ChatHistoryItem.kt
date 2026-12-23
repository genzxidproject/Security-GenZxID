package com.example.data.hermes

/** History lists must never retain a transcript, workspace, photo or pending action. */
internal data class ChatHistoryItem(
    val id: String, val title: String, val updatedAt: Long, val excerpt: String, val hasPhoto: Boolean
)

internal fun HermesChatSession.historyItem(): ChatHistoryItem {
    val last = messages.lastOrNull { it.role != "system" && (it.hasPhoto || it.content.isNotBlank()) }
    val question = last?.takeIf { it.role == "assistant" }?.let { questions(it.content)?.firstOrNull()?.text }
    return ChatHistoryItem(id, title.take(120), updatedAt, (question ?: last?.content.orEmpty()).take(180), last?.hasPhoto == true)
}

// Legacy direct chats have no agentId. Never infer a destination from a title or a model name.
internal val HermesChatSession.historyAgent: String?
    get() = workspace?.agentId ?: messages.firstNotNullOfOrNull { it.agentId }

internal fun HermesChatSession.belongsTo(agentId: String?): Boolean =
    historyAgent == agentId && messages.none {
        (it.agentId != null || it.isSubmittedPrompt) && it.agentId != agentId
    }
