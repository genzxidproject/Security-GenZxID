package com.example.data.hermes

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

// A queue is made by explicit taps for one chat. Never restored from history or saved state.
internal class FollowUp(val message: ChatMessage, val photos: List<String> = emptyList(),
    val caption: String = message.content, val documents: List<Pair<String, String>> = emptyList(),
    val photoNames: List<String> = emptyList(), val pdfs: List<PdfAttachment> = emptyList()) {
    val binarySize = photos.sumOf(String::length) + pdfs.sumOf { it.base64.length }
}
internal class FollowUps(val session: String, val profile: String, val agentId: String?) {
    private val items = MutableStateFlow<List<FollowUp>>(emptyList())
    val pending = items.asStateFlow()
    var paused = false
        private set

    fun enqueue(item: FollowUp): Boolean {
        val next = item.message
        val current = items.value
        if (paused || current.size >= 5 || current.any { it.message.id == next.id } ||
            next.agentId != agentId || next.role != "user" || next.remoteId != null || next.isError ||
            next.content.isBlank() || next.content.trimStart().startsWith('/') || next.hasPhoto != item.photos.isNotEmpty() ||
            next.hasPdf != item.pdfs.isNotEmpty() || (next.hasPdf && agentId != null) ||
            item.documents.size + item.photos.size + item.pdfs.size > 4 ||
            current.sumOf { it.binarySize } + item.binarySize > 8 * 1024 * 1024 ||
            current.sumOf { it.message.content.length } + next.content.length > 1_100_000) return false
        items.value = current + item
        return true
    }

    fun remove(item: FollowUp): Boolean {
        val current = items.value
        if (item !in current) return false
        items.value = current - item
        return true
    }

    fun pause() { paused = true }
    fun take(): FollowUp? {
        if (paused) return null
        val item = items.value.firstOrNull() ?: return null
        remove(item)
        return item
    }
}
