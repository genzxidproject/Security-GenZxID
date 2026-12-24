package com.example.data.fleet

import android.content.Context
import com.example.data.model.ConnectionProfile
import com.example.data.model.ServerConfig
import com.example.data.ssh.SshTerminalManager
import com.example.data.ssh.SshTerminalSession
import com.example.data.ssh.TerminalConnectionState

internal enum class ServerGroup { NONE, PRODUCTION, STAGING }

/** Favorite and group per profile. Kept apart from the encrypted profiles, and holds no address or secret. */
internal class ServerLabels(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("server_fleet", Context.MODE_PRIVATE)

    fun favorite(profile: String) = prefs.getBoolean("favorite_$profile", false)
    fun setFavorite(profile: String, value: Boolean) = prefs.edit().putBoolean("favorite_$profile", value).apply()
    fun group(profile: String) = ServerGroup.entries.firstOrNull { it.name == prefs.getString("group_$profile", null) }
        ?: ServerGroup.NONE
    fun setGroup(profile: String, value: ServerGroup) = prefs.edit().putString("group_$profile", value.name).apply()
    fun remove(profile: String) = prefs.edit().remove("favorite_$profile").remove("group_$profile").apply()
}

/** How the app identifies one server: the key of its metric history too. */
internal val ServerConfig.serverId get() = "$sshUser@$sshHost:$sshPort"

internal enum class FleetStatus { CONNECTED, CONNECTING, FAILED, DISCONNECTED, NOT_CONFIGURED }

/** An SSH tab as the fleet sees it: which server it was last used for, and its state now. */
internal data class SessionSnapshot(val server: String?, val state: TerminalConnectionState)

/** Connected only when a session for this server says so right now. Nothing is probed or assumed. */
internal fun fleetStatus(config: ServerConfig, sessions: List<SessionSnapshot>): FleetStatus {
    if (!config.isSshConfigured) return FleetStatus.NOT_CONFIGURED
    val states = sessions.filter { it.server == config.serverId }.map { it.state }
    return when {
        states.any { it is TerminalConnectionState.Connected } -> FleetStatus.CONNECTED
        states.any { it is TerminalConnectionState.Connecting } -> FleetStatus.CONNECTING
        states.any { it is TerminalConnectionState.Error } -> FleetStatus.FAILED
        else -> FleetStatus.DISCONNECTED
    }
}

internal data class FleetServer(
    val profile: ConnectionProfile,
    val favorite: Boolean,
    val group: ServerGroup,
    val status: FleetStatus,
    val lastReading: Long?,
    val selected: Boolean
)

internal enum class FleetFilter { ALL, FAVORITE, PRODUCTION, STAGING }

/** Search covers name, user and host. Favorites come first, otherwise the saved order stays. */
internal fun filterFleet(servers: List<FleetServer>, query: String, filter: FleetFilter): List<FleetServer> {
    val words = query.trim()
    return servers.filter {
        when (filter) {
            FleetFilter.ALL -> true
            FleetFilter.FAVORITE -> it.favorite
            FleetFilter.PRODUCTION -> it.group == ServerGroup.PRODUCTION
            FleetFilter.STAGING -> it.group == ServerGroup.STAGING
        } && (words.isEmpty() || it.profile.name.contains(words, true) || it.profile.config.serverId.contains(words, true))
    }.sortedByDescending { it.favorite }
}

/**
 * Points the Dashboard and Terminal at [config] without disconnecting anything: an existing
 * session for it, else an idle tab, else a new idle tab. Returns false when all tabs are busy.
 */
internal fun SshTerminalManager.focusServer(config: ServerConfig): Boolean {
    val tabs = sessions.value
    fun SshTerminalSession.isFor() = !isLocal && lastConfig?.serverId == config.serverId
    fun SshTerminalSession.idle() = !isLocal && !isRunning &&
        (!usesTmux || lastConfig == null || lastConfig?.serverId == config.serverId)
    val active = activeSession.value
    val existing = tabs.indexOfFirst { it === active && it.isFor() && it.isRunning }.takeIf { it >= 0 }
        ?: tabs.indexOfFirst { it.isFor() && it.isRunning }.takeIf { it >= 0 }
        ?: tabs.indexOfFirst { it === active && it.idle() }.takeIf { it >= 0 }
        ?: tabs.indexOfFirst { it.idle() }.takeIf { it >= 0 }
    if (existing != null) selectSession(existing)
    else if (tabs.isEmpty()) return !active.isRunning
    else if (tabs.size >= MAX_TABS) return false
    else createSession()
    return true
}

private const val MAX_TABS = 5
