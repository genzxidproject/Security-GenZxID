package com.example.data.ssh

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

internal data class TerminalStatus(val connected: Int, val connecting: Int, val local: Boolean, val offline: Boolean = false) {
    val hasSsh get() = connected + connecting > 0
}

internal fun List<SshTerminalSession>.terminalStatus(): TerminalStatus {
    var connected = 0
    var connecting = 0
    var local = false
    for (session in this) {
        when (session.connectionState.value) {
            is TerminalConnectionState.Connected -> if (session.isLocal) local = true else connected++
            is TerminalConnectionState.Connecting -> if (session.isLocal) local = true else connecting++
            else -> Unit
        }
    }
    return TerminalStatus(connected, connecting, local)
}

@OptIn(ExperimentalCoroutinesApi::class)
class SshConnectionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private lateinit var manager: SshTerminalManager
    private lateinit var disconnect: QuickDisconnect
    private val policyListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (foreground && (key == null || key == SshBackgroundPolicy.QUICK)) refreshStatus()
    }
    private var lastStartId = 0
    private var foreground = false
    private var stopMonitoring: (() -> Unit)? = null

    override fun onCreate() {
        super.onCreate()
        manager = SshSessionHost.manager(this)
        disconnect = QuickDisconnect(this, manager)
        SshBackgroundPolicy.preferences(this).registerOnSharedPreferenceChangeListener(policyListener)
        SshNotifications.createChannels(this)
        val initial = manager.sessions.value.terminalStatus()
        // Promotion is mandatory even without POST_NOTIFICATIONS. Android may revoke
        // background-start eligibility between the activity request and service creation.
        try {
            ServiceCompat.startForeground(this, SshNotifications.STATUS_ID,
                SshNotifications.ongoing(this, initial, disconnect.action()),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
            foreground = true
        } catch (error: RuntimeException) {
            if (error !is IllegalStateException && error !is SecurityException) throw error
            android.util.Log.w("SshConnectionService", "SSH foreground promotion denied", error)
            stopSelf()
            return
        }
        stopMonitoring = manager.network.monitor(getSystemService(android.net.ConnectivityManager::class.java))
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:ssh").apply { setReferenceCounted(false) }
        scope.launch {
            manager.sessions.flatMapLatest { sessions ->
                if (sessions.isEmpty()) flowOf(sessions.terminalStatus())
                else combine(sessions.map { session ->
                    session.connectionState.combine(session.disconnectTarget) { _, _ -> Unit }
                }) { sessions.terminalStatus() }
            }.combine(manager.network.state) { status, network ->
                status.copy(offline = network?.online == false && status.connected == 0 && status.connecting > 0)
            }.onEach { status ->
                val action = disconnect.action()
                if (status.hasSsh || status.local) SshNotifications.update(this@SshConnectionService, status, action)
            }.distinctUntilChanged { previous, next -> previous == next || previous.hasSsh && next.hasSsh && previous.offline == next.offline }.collectLatest { status ->
                if (status.offline) return@collectLatest
                if (status.hasSsh) {
                    // Renew a bounded lease through connect and backoff, independent of tab counts.
                    try {
                        while (isActive) {
                            wakeLock?.acquire(120_000L)
                            delay(60_000L)
                        }
                    } finally {
                        releaseWakeLock()
                    }
                } else if (!status.local) {
                    delay(750)
                    val current = manager.sessions.value.terminalStatus()
                    if (!current.hasSsh && !current.local) stopSelfResult(lastStartId)
                }
            }
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // A permission/channel change does not emit a new terminal state.
        if (foreground && lastStartId != 0) {
            refreshStatus()
        }
        lastStartId = startId
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (SshBackgroundPolicy.keepAfterSwipe(this) && manager.sessions.value.terminalStatus().hasSsh) return
        manager.disconnectRemoteSessions(SshStop.REMOVED)
        if (!manager.sessions.value.terminalStatus().local) stopSelf()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!foreground) return
        SshNotifications.createChannels(this)
        refreshStatus()
    }

    private fun refreshStatus() {
        val current = manager.sessions.value.terminalStatus()
        val action = disconnect.action()
        if (current.hasSsh || current.local) SshNotifications.update(this, current, action)
    }

    override fun onDestroy() {
        SshBackgroundPolicy.preferences(this).unregisterOnSharedPreferenceChangeListener(policyListener)
        disconnect.close()
        scope.cancel()
        stopMonitoring?.invoke()
        stopMonitoring = null
        releaseWakeLock()
        if (foreground) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
