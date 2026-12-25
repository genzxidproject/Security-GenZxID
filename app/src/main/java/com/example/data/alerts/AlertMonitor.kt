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
import com.example.data.metrics.MetricHistoryStore
import com.example.data.metrics.MetricRecording
import com.example.data.metrics.MetricSample
import com.example.data.monitor.ServiceChecker
import com.example.data.monitor.ServiceWatchStore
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
    private val interval: Long = 30_000L,
    private val serviceInterval: Long = 300_000L,
    private val recording: MetricRecording = MetricRecording(context),
    private val history: MetricHistoryStore = MetricHistoryStore(context)
) {
    private val app = context.applicationContext
    private val watch = ConnectionWatch(alerts)
    private val watched = ServiceWatchStore(context)
    private val guarded = com.example.data.guard.GuardStore(context)
    private val webWatched = com.example.data.web.WebWatchStore(context)

    fun start(scope: CoroutineScope) {
        scope.launch {
            manager.sessions.collectLatest { tabs ->
                coroutineScope {
                    tabs.forEach { tab -> launch { tab.connectionState.collect { state -> observe(tab, state) } } }
                }
            }
        }
        scope.launch {
            try {
                while (true) {
                    delay(interval)
                    postHeld(app, alerts)
                    if (alerts.enabled || recording.everyServer) sample()
                }
            } finally { history.close() }
        }
        scope.launch {
            val checker = ServiceChecker(app, alerts)
            delay(interval)
            while (true) {
                if (alerts.enabled) try {
                    (checker.urls() + checker.backups(manager)).forEach { postAlert(app, it) }
                    guard()
                    web()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    android.util.Log.w("AlertMonitor", "Service check failed: ${error.javaClass.simpleName}")
                }
                delay(serviceInterval)
            }
        }
    }

    private fun observe(tab: SshTerminalSession, state: TerminalConnectionState) {
        val config = tab.lastConfig?.takeUnless { tab.isLocal } ?: return
        watch.observe(tab.id, config.serverId, state, tab.lastStop) { nameOf(config) }?.let { postAlert(app, it) }
    }

    /** One reading of every connected server, side by side so a slow one cannot delay the others. */
    internal suspend fun sample() = coroutineScope {
        manager.sessions.value
            .filter { !it.isLocal && it.connectionState.value is TerminalConnectionState.Connected }
            .distinctBy { it.lastConfig?.serverId }
            .forEach { tab ->
                tab.lastConfig?.let { config ->
                    launch { sample(tab, config) }
                    launch { services(tab, config) }
                }
            }
    }

    /** Security Guard of every connected server the user chose to watch. */
    internal suspend fun guard() = coroutineScope {
        if (!alerts.enabled) return@coroutineScope
        manager.sessions.value.filter { !it.isLocal && it.connectionState.value is TerminalConnectionState.Connected }
            .distinctBy { it.lastConfig?.serverId }.forEach { tab ->
                val config = tab.lastConfig?.takeIf { guarded.watched(it.serverId) } ?: return@forEach
                launch {
                    val report = try {
                        tab.securityGuard()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        return@launch // Unknown is not a state.
                    }
                    if (tab.lastConfig?.serverId != config.serverId || !guarded.watched(config.serverId)) return@launch
                    com.example.data.guard.GuardResults.byServer[config.serverId] = report
                    com.example.data.guard.guardAlerts(report, config.serverId, guarded, alerts) { nameOf(config) }.forEach { postAlert(app, it) }
                }
            }
    }

    /** Nginx and the chosen Docker containers, only on servers where something is watched. */
    internal suspend fun web() = coroutineScope {
        if (!alerts.enabled) return@coroutineScope
        manager.sessions.value.filter { !it.isLocal && it.connectionState.value is TerminalConnectionState.Connected }
            .distinctBy { it.lastConfig?.serverId }.forEach { tab ->
                val config = tab.lastConfig?.takeIf { webWatched.watchesAnything(it.serverId) } ?: return@forEach
                launch {
                    val report = try {
                        tab.webStatus()
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        return@launch // Unknown is not a state.
                    }
                    if (tab.lastConfig?.serverId != config.serverId) return@launch
                    com.example.data.web.WebResults.byServer[config.serverId] = report
                    com.example.data.web.webAlerts(report, config.serverId, webWatched, alerts) { nameOf(config) }.forEach { postAlert(app, it) }
                }
            }
    }

    /** Only the services the user starred; without any, no command is sent. */
    private suspend fun services(tab: SshTerminalSession, config: ServerConfig) {
        val server = config.serverId
        val names = watched.units(server)
        if (!alerts.enabled || names.isEmpty()) return
        val states = try {
            tab.serviceStates(names)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return // Unknown is not down.
        }
        if (tab.lastConfig?.serverId != server) return
        val still = watched.units(server)
        for ((unit, down) in states) if (down != null && unit in still) {
            alerts.check(ServiceWatchStore.target(server, unit), AlertKind.SERVICE, down, null, ServerAlerts.REPEATS, owner = server) {
                "${nameOf(config)} · ${unit.removeSuffix(".service")}"
            }?.let { postAlert(app, it) }
        }
    }

    private suspend fun sample(tab: SshTerminalSession, config: ServerConfig) {
        val metrics = try {
            tab.metrics()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            return // No Linux metrics is not an alert; connection loss is reported separately.
        }
        val server = config.serverId
        // The tab may have moved to another server while the probe ran.
        if (tab.lastConfig?.serverId != server) return
        val now = System.currentTimeMillis()
        // A full phone must not stop the alerts.
        if (recording.everyServer) runCatching {
            // The Dashboard already records the server it shows, more often than this.
            val last = history.lastReading(server)
            if (last == null || now - last !in 0L until DASHBOARD_PACE_MS)
                history.record(server, MetricSample(now, metrics.cpu, metrics.memory?.fraction, metrics.root?.fraction))
            history.pruneIfDue(now)
        }
        alerts.reading(server, metrics.cpu, metrics.memory?.fraction, metrics.root?.fraction) { nameOf(config) }
            .forEach { postAlert(app, it) }
    }

    private fun nameOf(config: ServerConfig) = runCatching {
        EncryptedStorage(app).loadProfiles().firstOrNull { it.config.serverId == config.serverId }?.name
    }.getOrNull() ?: config.sshHost
}

private const val DASHBOARD_PACE_MS = 20_000L
private const val CHANNEL = "server_alerts"
private const val NOTICE_BASE = 0x5A0000

internal fun postAlert(context: Context, event: AlertEvent) {
    val app = context.applicationContext
    if (ServerAlerts(app).silenced(event)) {
        // A problem that is over must not stay on screen, but its recovery makes no sound.
        if (!event.raised) app.getSystemService(NotificationManager::class.java).cancel(noticeId(event))
        return
    }
    // One notification per target and kind: the recovery replaces the problem it ends.
    notify(context, noticeId(event), event.name) { english -> describe(event, english) }
}

/** The single summary after quiet hours, only when something is still wrong. */
internal fun postHeld(context: Context, alerts: ServerAlerts = ServerAlerts(context)) {
    val held = alerts.takeHeld()
    if (held.isEmpty()) return
    notify(context, NOTICE_BASE + 0x10000, null) { english ->
        (if (english) "Since quiet hours, not recovered: " else "Sejak jam tenang, belum pulih: ") +
            held.take(5).joinToString("; ") { "${it.name}: ${describe(it, english)}" } + if (held.size > 5) " … (${held.size})" else ""
    }
}

private fun noticeId(event: AlertEvent) = NOTICE_BASE + ((event.server + event.kind.name).hashCode() and 0xffff)

private fun notify(context: Context, id: Int, title: String?, text: (english: Boolean) -> String) {
    val app = context.applicationContext
    if (!SshNotifications.appAllowed(app)) return
    val localized = AppLanguage.context(app)
    val english = localized.resources.configuration.locales[0].language == "en"
    val notices = app.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= 26) notices.createNotificationChannel(NotificationChannel(CHANNEL,
        if (english) "Server alerts" else "Peringatan server", NotificationManager.IMPORTANCE_DEFAULT))
    val open = PendingIntent.getActivity(app, NOTICE_BASE, Intent(app, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    notices.notify(id,
        NotificationCompat.Builder(app, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(title ?: if (english) "Server alerts" else "Peringatan server").setContentText(text(english))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text(english))).setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setAutoCancel(true).build())
}

internal fun describe(event: AlertEvent, english: Boolean): String = when (event.kind) {
    AlertKind.CONNECTION -> if (event.raised) { if (english) "SSH connection lost" else "Koneksi SSH terputus" }
        else { if (english) "SSH connection restored" else "Koneksi SSH pulih" }
    AlertKind.HTTP -> if (event.raised) { (if (english) "URL check failed" else "Pemeriksaan URL gagal") +
        (event.percent?.let { " (HTTP $it)" } ?: "") } else { if (english) "URL is reachable again" else "URL bisa diakses lagi" }
    AlertKind.SSL -> if (event.raised) { if (english) "Certificate days left: ${event.percent}" else "Sisa masa sertifikat: ${event.percent} hari" }
        else { if (english) "Certificate renewed" else "Sertifikat sudah diperbarui" }
    AlertKind.BACKUP -> if (event.raised) { if (english) "Backup failed, stale or unreadable" else "Backup gagal, usang, atau tidak terbaca" }
        else { if (english) "Backup succeeded again" else "Backup berhasil lagi" }
    AlertKind.REACHABLE -> if (event.raised) { if (english) "SSH port does not answer" else "Port SSH tidak menjawab" }
        else { if (english) "SSH port answers again" else "Port SSH menjawab lagi" }
    AlertKind.SERVICE -> if (event.raised) { if (english) "Service is not running" else "Layanan tidak berjalan" }
        else { if (english) "Service is running again" else "Layanan berjalan lagi" }
    AlertKind.LOGIN_FAILURES -> if (event.raised) { if (english) "Repeated failed SSH logins: ${event.percent}" else "Login SSH gagal berulang: ${event.percent} kali" }
        else { if (english) "Failed SSH logins have calmed down" else "Login SSH gagal sudah mereda" }
    AlertKind.LOGIN_BREACH -> if (event.raised) { if (english) "Successful login from an address that kept failing" else "Login berhasil dari alamat yang berulang gagal" }
        else { if (english) "No such login in the last 24 hours" else "Tidak ada lagi login seperti itu dalam 24 jam" }
    AlertKind.FAIL2BAN -> if (event.raised) { if (english) "Fail2Ban is not active" else "Fail2Ban tidak aktif" }
        else { if (english) "Fail2Ban is active again" else "Fail2Ban aktif lagi" }
    AlertKind.FIREWALL -> if (event.raised) { if (english) "No firewall on the server" else "Server tanpa firewall" }
        else { if (english) "Firewall is active again" else "Firewall aktif lagi" }
    AlertKind.NGINX_DOWN -> if (event.raised) { if (english) "Nginx is not running" else "Nginx tidak berjalan" }
        else { if (english) "Nginx is running again" else "Nginx berjalan lagi" }
    AlertKind.NGINX_ERRORS -> if (event.raised) { if (english) "Nginx server errors (5xx): ${event.percent}" else "Galat server Nginx (5xx): ${event.percent}" }
        else { if (english) "Nginx server errors have calmed down" else "Galat server Nginx sudah mereda" }
    AlertKind.CONTAINER -> if (event.raised) { if (english) "Container stopped or unhealthy" else "Container berhenti atau tidak sehat" }
        else { if (english) "Container is healthy again" else "Container normal lagi" }
    AlertKind.CPU, AlertKind.MEMORY, AlertKind.DISK -> {
        val metric = when (event.kind) { AlertKind.CPU -> "CPU"; AlertKind.MEMORY -> "RAM"; else -> "Disk /" }
        if (event.raised) { if (english) "$metric high: ${event.percent}%" else "$metric tinggi: ${event.percent}%" }
        else { if (english) "$metric back to normal: ${event.percent}%" else "$metric kembali normal: ${event.percent}%" }
    }
}
