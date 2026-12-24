package com.example.data.alerts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.data.fleet.serverId
import com.example.data.model.ServerConfig
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.SshNotifications
import com.example.data.ssh.SshStop
import com.example.data.ssh.SshTerminalManager
import com.example.data.ssh.SshTerminalSession
import com.example.data.ssh.TerminalConnectionState
import com.example.ui.i18n.AppLanguage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Turns the state changes of the SSH tabs into connection alerts. */
internal class ConnectionWatch(private val alerts: ServerAlerts) {
    private class Tab(val server: String, val connected: Boolean)
    private val tabs = mutableMapOf<String, Tab>()

    @Synchronized fun observe(tab: String, server: String, state: TerminalConnectionState, stop: SshStop?,
                              name: () -> String): AlertEvent? {
        val before = tabs[tab]?.takeIf { it.server == server }
        val connected = state is TerminalConnectionState.Connected
        tabs[tab] = Tab(server, connected)
        return when {
            connected -> alerts.connectionRestored(server, name)
            // Disconnected means it was closed on purpose; a drop shows as retrying or failed.
            stop != null || state is TerminalConnectionState.Disconnected -> {
                if (stop != null) alerts.connectionClosed(server)
                null
            }
            before?.connected == true && tabs.values.none { it.server == server && it.connected } ->
                alerts.connectionLost(server, name)
            else -> null
        }
    }
}

/**
 * Lives as long as the app process. It only looks at sessions the app already has: it never
 * opens a connection, and can see nothing once Android ends the process.
 */
internal class AlertMonitor(
    context: Context,
    private val manager: SshTerminalManager,
    private val alerts: ServerAlerts = ServerAlerts(context),
    private val interval: Long = 30_000L
) {
    private val app = context.applicationContext
    private val watch = ConnectionWatch(alerts)

    fun start(scope: CoroutineScope) {
        scope.launch {
            manager.sessions.collectLatest { tabs ->
                coroutineScope {
                    tabs.forEach { tab -> launch { tab.connectionState.collect { state -> observe(tab, state) } } }
                }
            }
        }
        scope.launch {
            while (true) {
                delay(interval)
                if (alerts.enabled) sample()
            }
        }
    }

    private fun observe(tab: SshTerminalSession, state: TerminalConnectionState) {
        val config = tab.lastConfig?.takeUnless { tab.isLocal } ?: return
        watch.observe(tab.id, config.serverId, state, tab.lastStop) { nameOf(config) }?.let(::post)
    }

    private suspend fun sample() {
        val connected = manager.sessions.value
            .filter { !it.isLocal && it.connectionState.value is TerminalConnectionState.Connected }
            .distinctBy { it.lastConfig?.serverId }
        for (tab in connected) {
            val config = tab.lastConfig ?: continue
            try {
                val metrics = tab.metrics()
                alerts.reading(config.serverId, metrics.cpu, metrics.memory?.fraction) { nameOf(config) }.forEach(::post)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // No Linux metrics is not an alert; connection loss is reported separately.
            }
        }
    }

    private fun nameOf(config: ServerConfig) = runCatching {
        EncryptedStorage(app).loadProfiles().firstOrNull { it.config.serverId == config.serverId }?.name
    }.getOrNull() ?: config.sshHost

    private fun post(event: AlertEvent) {
        if (!SshNotifications.appAllowed(app)) return
        val localized = AppLanguage.context(app)
        val english = localized.resources.configuration.locales[0].language == "en"
        val notices = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) notices.createNotificationChannel(NotificationChannel(CHANNEL,
            if (english) "Server alerts" else "Peringatan server", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(app, NOTICE_BASE, Intent(app, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        // One notification per server and kind: the recovery replaces the problem it ends.
        notices.notify(NOTICE_BASE + ((event.server + event.kind.name).hashCode() and 0xffff),
            NotificationCompat.Builder(app, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle(event.name).setContentText(describe(event, english)).setContentIntent(open)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).build())
    }

    private companion object {
        const val CHANNEL = "server_alerts"
        const val NOTICE_BASE = 0x5A0000
    }
}

internal fun describe(event: AlertEvent, english: Boolean): String = when (event.kind) {
    AlertKind.CONNECTION -> if (event.raised) { if (english) "SSH connection lost" else "Koneksi SSH terputus" }
        else { if (english) "SSH connection restored" else "Koneksi SSH pulih" }
    else -> {
        val metric = if (event.kind == AlertKind.CPU) "CPU" else "RAM"
        if (event.raised) { if (english) "$metric high: ${event.percent}%" else "$metric tinggi: ${event.percent}%" }
        else { if (english) "$metric back to normal: ${event.percent}%" else "$metric kembali normal: ${event.percent}%" }
    }
}
