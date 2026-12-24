package com.example.data.worker

import android.app.NotificationManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.alerts.AlertEvent
import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import com.example.data.alerts.postAlert
import com.example.data.fleet.serverId
import com.example.data.model.ConnectionProfile
import com.example.data.security.EncryptedStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * About once an hour, also while the app is closed: does the active profile's SSH port answer?
 * Part of Server alerts, so it follows that switch, reports a state once and lands in the history.
 */
class ServerHealthWorker(
    private val context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val alerts = ServerAlerts(context)
        com.example.data.alerts.postHeld(context, alerts)
        if (!alerts.enabled || !alerts.checkWhenClosed) return@withContext Result.success()
        val storage = EncryptedStorage(context)
        val active = storage.getActiveProfileId()
        val profile = storage.loadProfiles().firstOrNull { it.id == active } ?: return@withContext Result.success()
        if (!canJudge(context, profile.config.sshHost)) return@withContext Result.success()
        checkReachability(alerts, profile) { reachable(profile.config.sshHost, profile.config.sshPort) }?.let { postAlert(context, it) }
        Result.success()
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "ServerHealthPeriodicWorker"

        fun schedulePeriodicCheck(context: Context) {
            // Earlier versions repeated their own notification every hour on this channel.
            if (Build.VERSION.SDK_INT >= 26) context.getSystemService(NotificationManager::class.java)
                .deleteNotificationChannel("server_health_channel")
            val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ServerHealthWorker>(1, TimeUnit.HOURS).setConstraints(constraints).build())
        }
    }
}

internal const val REACHABILITY_ATTEMPTS = 3

/** Down only after every attempt of this run failed; a state is reported once by [ServerAlerts]. */
internal suspend fun checkReachability(alerts: ServerAlerts, profile: ConnectionProfile, wait: Long = 20_000,
                                       probe: () -> Boolean): AlertEvent? {
    if (!profile.config.isSshConfigured) return null
    var answered = false
    for (attempt in 1..REACHABILITY_ATTEMPTS) {
        answered = probe()
        if (answered) break
        if (attempt < REACHABILITY_ATTEMPTS) delay(wait)
    }
    return alerts.check(profile.config.serverId, AlertKind.REACHABLE, !answered, null, 1) { profile.name }
}

private fun reachable(host: String, port: Int): Boolean = try {
    Socket().use { it.connect(InetSocketAddress(host, port), 4_000) }
    true
} catch (_: Exception) {
    false
}

/** False when a failure would say more about the phone's network than about the server. */
private fun canJudge(context: Context, host: String): Boolean {
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
    val network = connectivity.getNetworkCapabilities(connectivity.activeNetwork ?: return false) ?: return false
    if (!isPrivateHost(host)) return network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    // LAN and Tailscale addresses are only reachable over Wi-Fi or a VPN.
    return network.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
        network.hasTransport(NetworkCapabilities.TRANSPORT_VPN) || hasTunnel()
}

private fun hasTunnel(): Boolean = runCatching {
    NetworkInterface.getNetworkInterfaces().asSequence().any { item ->
        val name = item.name.lowercase()
        item.isUp && (listOf("tun", "tap", "ppp", "ipsec").any(name::startsWith) || "tailscale" in name)
    }
}.getOrDefault(false)

internal fun isPrivateHost(host: String): Boolean {
    val name = host.trim().lowercase()
    return listOf("100.", "192.168.", "10.").any(name::startsWith) ||
        name.matches(Regex("^172\\.(1[6-9]|2[0-9]|3[0-1])\\..*")) ||
        listOf(".ts.net", ".local", ".lan", ".home").any(name::endsWith)
}
