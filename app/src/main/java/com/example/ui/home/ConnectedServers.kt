package com.example.ui.home

import androidx.compose.runtime.*
import com.example.data.fleet.serverId
import com.example.data.ssh.SshTerminalManager
import com.example.data.ssh.SshTerminalSession
import com.example.data.ssh.TerminalConnectionState

/** The servers connected over SSH right now, one tab each, updated as tabs connect and disconnect. */
@Composable
internal fun connectedServers(manager: SshTerminalManager): List<Pair<String, SshTerminalSession>> {
    val tabs by manager.sessions.collectAsState()
    return tabs.mapNotNull { tab ->
        key(tab.id) {
            val state by tab.connectionState.collectAsState()
            // Read the state first: a tab that has no server yet must still be watched.
            val connected = state is TerminalConnectionState.Connected
            tab.lastConfig?.serverId?.takeIf { connected && !tab.isLocal }?.let { it to tab }
        }
    }.distinctBy { it.first }
}
