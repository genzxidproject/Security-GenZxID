package com.example.data.ssh

import com.jcraft.jsch.Session

internal object SshConnectionPolicy {
    fun configure(session: Session) {
        session.serverAliveInterval = 20_000
        session.serverAliveCountMax = 3
    }

    // Interactive shells often sit idle on a mobile network. Let JSch probe the
    // transport itself and tolerate short handoffs without writing to the PTY.
    fun configureTerminal(session: Session) {
        session.serverAliveInterval = 15_000
        session.serverAliveCountMax = 6
    }

    const val MAX_RETRIES = 6
    fun retryDelay(attempt: Int): Long? = if (attempt in 1..MAX_RETRIES) (2_000L shl (attempt - 1)).coerceAtMost(30_000L) else null

    // Opening a channel that immediately drops must not reset the retry budget.
    fun nextRetryAfterDrop(attempt: Int, connectedMillis: Long) = if (connectedMillis >= 30_000) 1 else attempt + 1

    private val permanentErrors = listOf("auth fail", "auth cancel", "authentication", "permission denied",
        "hostkey", "host key", "reject host", "algorithm negotiation", "too many authentication failures")

    fun canRetry(error: Throwable): Boolean = generateSequence(error) { it.cause }.take(10).none { cause ->
        val message = cause.message.orEmpty().lowercase()
        cause is java.util.concurrent.CancellationException || cause is SecurityException || permanentErrors.any(message::contains)
    }
}
