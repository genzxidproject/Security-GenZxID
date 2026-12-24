package com.example.data.ssh

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.example.data.alerts.AlertMonitor
import com.example.data.alerts.ServerAlerts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

object SshSessionHost {
    private var scope: CoroutineScope? = null
    private var instance: SshTerminalManager? = null

    // MainActivity is the app's only activity. Track visibility across overlapping instances.
    private var startedActivities = 0

    internal fun activityStarted() { startedActivities++ }

    internal fun activityStopped(context: Context, changingConfiguration: Boolean): Boolean {
        startedActivities--
        val background = startedActivities == 0 && !changingConfiguration
        if (background && !SshBackgroundPolicy.keepConnected(context)) instance?.disconnectRemoteSessions(SshStop.BACKGROUND)
        return background
    }

    @Synchronized fun manager(context: Context): SshTerminalManager {
        instance?.let { return it }
        val app = context.applicationContext
        val owner = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = owner
        return SshTerminalManager(owner, onUnexpectedLoss = {
            // Server alerts report the same drop with the server's name, so don't notify twice.
            owner.launch { if (!ServerAlerts(app).enabled) SshNotifications.unexpectedLoss(app) }
        }, terminalText = { id, en ->
            val localized = com.example.ui.i18n.AppLanguage.context(app)
            if (localized.resources.configuration.locales[0].language == "en") en else id
        }) { startOwnerService(app) }.also {
            instance = it
            AlertMonitor(app, it).start(owner)
        }
    }

    @Synchronized fun close() {
        instance?.destroy()
        scope?.cancel()
        instance = null
        scope = null
    }

    // Restore a missing service or repost its status after returning from Android settings.
    // Never create a manager, open a socket or restart a stopped session on resume.
    @Synchronized internal fun refreshOwner(context: Context) {
        if (instance?.sessions?.value?.any { it.isRunning } == true) startOwnerService(context.applicationContext)
    }

    private fun startOwnerService(app: Context) {
        runCatching { ContextCompat.startForegroundService(app, Intent(app, SshConnectionService::class.java)) }
            .onFailure { android.util.Log.w("SshSessionHost", "Cannot start SSH foreground service", it) }
    }
}
