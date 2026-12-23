package com.example.data.hermes

import android.content.Context
import android.net.ConnectivityManager
import com.example.data.ssh.SshNetwork
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull

internal data class RetryNotice(val attempt: Int, val limit: Int)

// Bound to one pending turn, including when the user leaves the chat screen.
internal class ChatReconnect {
    val notice = MutableStateFlow<RetryNotice?>(null)
    val network = SshNetwork()

    fun monitor(context: Context): () -> Unit {
        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return {}
        return network.monitor(manager)
    }

    suspend fun waitForRoute(attempt: Int, limit: Int, millis: Long): Boolean {
        notice.value = RetryNotice(attempt, limit)
        // LANs and VPNs can reach a server even without validated Internet.
        return withTimeoutOrNull(90_000L) { network.awaitRetry(millis); true } == true
    }

    fun connected() { notice.value = null }
}
