package com.example.data.ssh

import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.util.UUID

/** A notification must never create a new manager or act on a previous service's sessions. */
class DisconnectSshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        owner?.receive(intent)
    }

    internal companion object {
        var owner: QuickDisconnect? = null
    }
}

/** Only the running terminal service can receive this action, for the advertised sessions. */
internal class QuickDisconnect(private val context: Context, private val manager: SshTerminalManager) : AutoCloseable {
    private fun current() = manager.sessions.value.filter { !it.isLocal && it.isRunning }.map { it.disconnectTarget.value }
    private var targets = emptyList<Any>()
    private var pending: PendingIntent? = null
    private var name: String? = null
    fun receive(intent: Intent) {
        if (name == null || intent.action != name || !SshBackgroundPolicy.quickDisconnect(context)) return
        if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked || current() != targets) return
        close()
        manager.disconnectRemoteSessions()
    }

    fun action(): PendingIntent? {
        val next = if (SshBackgroundPolicy.quickDisconnect(context)) current() else emptyList()
        if (next == targets) return pending
        close()
        if (next.isEmpty()) return null
        val action = "${context.packageName}.DISCONNECT_SSH.${UUID.randomUUID()}"
        try {
            name = action
            pending = PendingIntent.getBroadcast(context, SshNotifications.STATUS_ID,
                Intent(context, DisconnectSshReceiver::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)
            DisconnectSshReceiver.owner = this
            targets = next
        } catch (_: RuntimeException) {
            close() // Fall back to confirmation if Android refuses the action.
        }
        return pending
    }

    override fun close() {
        if (DisconnectSshReceiver.owner === this) DisconnectSshReceiver.owner = null
        name = null
        pending?.cancel()
        pending = null
        targets = emptyList()
    }
}
