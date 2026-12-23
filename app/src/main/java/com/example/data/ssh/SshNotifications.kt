package com.example.data.ssh

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.ui.i18n.AppLanguage

internal object SshNotifications {
    const val STATUS_ID = 7400
    private const val LOSS_ID = 7402
    const val STATUS_CHANNEL = "ssh_connections"
    const val LOSS_CHANNEL = "ssh_loss"
    const val OPEN = "com.example.OPEN_TERMINAL"
    const val CONFIRM_DISCONNECT = "com.example.CONFIRM_DISCONNECT_SSH"

    fun needsPermission(context: Context) = Build.VERSION.SDK_INT >= 33 &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED

    fun appAllowed(context: Context) = !needsPermission(context) &&
        context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun allowed(context: Context, loss: Boolean = false): Boolean {
        if (!appAllowed(context)) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return Build.VERSION.SDK_INT < 26 || manager.getNotificationChannel(if (loss) LOSS_CHANNEL else STATUS_CHANNEL)
            ?.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun activity(context: Context, action: String) = PendingIntent.getActivity(
        context, STATUS_ID, Intent(context, MainActivity::class.java).setAction(action)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val localized = AppLanguage.context(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(STATUS_CHANNEL,
            localized.getString(R.string.ssh_notification_channel), NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(LOSS_CHANNEL,
            localized.getString(R.string.ssh_loss_channel), NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun builder(context: Context, channel: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(android.R.drawable.stat_sys_upload_done)
        .setContentIntent(activity(context, OPEN))
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setOnlyAlertOnce(true)

    fun ongoing(context: Context, status: TerminalStatus, direct: PendingIntent? = null): Notification {
        val localized = AppLanguage.context(context)
        val notification = builder(context, STATUS_CHANNEL).setOngoing(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (status.hasSsh) {
            notification.setContentTitle(localized.getString(R.string.ssh_status_title))
                .setContentText(if (status.offline) localized.getString(R.string.ssh_waiting_network)
                    else localized.getString(R.string.ssh_status_counts, status.connected, status.connecting))
                .addAction(NotificationCompat.Action.Builder(0, localized.getString(
                    if (direct == null) R.string.ssh_disconnect_confirm else R.string.ssh_disconnect_action),
                    direct ?: activity(context, CONFIRM_DISCONNECT)).setAuthenticationRequired(direct != null).build())
        } else {
            notification.setContentTitle(localized.getString(if (status.local) R.string.ssh_local_active else R.string.app_name))
                .setContentText(localized.getString(R.string.ssh_open_terminal))
        }
        return notification.build()
    }

    // A permission or channel can be revoked between the check and notify().
    fun update(context: Context, status: TerminalStatus, direct: PendingIntent? = null) {
        if (!allowed(context)) return
        try {
            context.getSystemService(NotificationManager::class.java).notify(STATUS_ID, ongoing(context, status, direct))
        } catch (_: SecurityException) { }
    }

    fun unexpectedLoss(context: Context) {
        if (!SshBackgroundPolicy.notifyLoss(context) || !allowed(context, loss = true)) return
        val localized = AppLanguage.context(context)
        try {
            createChannels(context)
            context.getSystemService(NotificationManager::class.java).notify(LOSS_ID,
                builder(context, LOSS_CHANNEL).setAutoCancel(true)
                    .setContentTitle(localized.getString(R.string.ssh_loss_title))
                    .setContentText(localized.getString(R.string.ssh_loss_summary)).build())
        } catch (_: SecurityException) { }
    }

    fun clearLoss(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(LOSS_ID)
}
