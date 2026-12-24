package com.example.data.monitor

import android.content.Context
import com.example.data.alerts.AlertEvent
import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import com.example.data.fleet.serverId
import com.example.data.model.ConnectionProfile
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.SshTerminalManager
import com.example.data.ssh.TerminalConnectionState
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Runs the configured checks once, saves what was really observed and returns the new alerts. */
internal class ServiceChecker(
    context: Context,
    private val alerts: ServerAlerts = ServerAlerts(context),
    private val store: MonitorStore = MonitorStore(context),
    private val clock: () -> Long = System::currentTimeMillis,
    private val request: suspend (String) -> UrlResult = { checkUrl(it, clock) }
) {
    private val app = context.applicationContext

    suspend fun urls(): List<AlertEvent> = store.urls().flatMap { url ->
        val result = request(url)
        store.saveUrlResult(url, result)
        if (url !in store.urls()) return@flatMap emptyList()
        val name = { url.toHttpUrlOrNull()?.let { it.host + it.encodedPath.trimEnd('/') } ?: url }
        listOfNotNull(
            alerts.check(url, AlertKind.HTTP, !result.ok, result.code, ServerAlerts.REPEATS, name = name),
            // Without a handshake nothing is known about the certificate, so its state is left alone.
            result.certDaysLeft()?.let { days ->
                alerts.check(url, AlertKind.SSL, days <= store.certWarnDays, days.toInt(), 1, name = name)
            }
        )
    }

    /** Backup status is read only over an SSH session the user already has open. */
    suspend fun backups(manager: SshTerminalManager, profiles: List<ConnectionProfile> =
                            EncryptedStorage(app).loadProfiles()): List<AlertEvent> = profiles.mapNotNull { profile ->
        val target = store.backupTarget(profile.id) ?: return@mapNotNull null
        val server = profile.config.serverId
        val tab = manager.sessions.value.firstOrNull {
            !it.isLocal && it.lastConfig?.serverId == server && it.connectionState.value is TerminalConnectionState.Connected
        } ?: return@mapNotNull null // Not connected: keep the old result and its time.
        val result = try {
            parseBackupStatus(tab.backupStatus(target.path), target.maxAgeHours, clock())
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // A dropped connection is its own alert, not a backup problem.
            if (tab.connectionState.value !is TerminalConnectionState.Connected) return@mapNotNull null
            BackupResult(clock(), BackupState.UNREADABLE, null)
        }
        store.saveBackupResult(profile.id, result)
        record(server, result) { profile.name }
    }

    internal fun record(server: String, result: BackupResult, name: () -> String): AlertEvent? = when (result.state) {
        BackupState.RUNNING -> null
        BackupState.OK -> alerts.check(server, AlertKind.BACKUP, false, null, 1, name = name)
        BackupState.FAILED, BackupState.STALE -> alerts.check(server, AlertKind.BACKUP, true, null, 1, name = name)
        // One unreadable answer can be a file being replaced.
        BackupState.UNREADABLE -> alerts.check(server, AlertKind.BACKUP, true, null, ServerAlerts.REPEATS, name = name)
    }
}
