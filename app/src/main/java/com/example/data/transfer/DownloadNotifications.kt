package com.example.data.transfer

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.ui.i18n.AppLanguage
import java.util.UUID

/** Bound to one in-process download. The notification never carries a file URI or server details. */
internal class DownloadNotifications(raw: Context, private val cancel: () -> Unit) : AutoCloseable {
    private val app = raw.applicationContext
    private val context = AppLanguage.context(app)
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val action = "${app.packageName}.STOP_DOWNLOAD.${UUID.randomUUID()}"
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == action) cancel()
        }
    }
    private var registered = false
    private var lastUpdate: Long? = null
    private var builder: NotificationCompat.Builder? = null

    private fun createBuilder(): NotificationCompat.Builder {
        val title = context.getString(R.string.files_downloading)
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW))
        val redacted = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title).setOngoing(true).build()
        val notification = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(redacted)
            .setOngoing(true).setOnlyAlertOnce(true).setTimeoutAfter(120_000)
        ContextCompat.registerReceiver(app, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
        registered = true
        val stop = PendingIntent.getBroadcast(app, ID, Intent(action).setPackage(app.packageName), PendingIntent.FLAG_IMMUTABLE)
        return notification.addAction(0, context.getString(R.string.files_download_cancel), stop)
    }

    fun update(index: Int, count: Int, percent: Int?) {
        val now = SystemClock.elapsedRealtime()
        if (lastUpdate?.let { now - it < 500 } == true) return
        lastUpdate = now
        // Notification permission, channel or binder failures must never abort the file write.
        runCatching {
            if (Build.VERSION.SDK_INT >= 33 && app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
            if (!manager.areNotificationsEnabled()) return
            val notification = builder ?: createBuilder().also { builder = it }
            val label = context.getString(R.string.files_download_count, index, count)
            val value = percent?.coerceIn(0, 100)
            notification.setContentTitle(if (value == null) label else context.getString(R.string.upload_progress_percent, label, value))
                .setProgress(100, value ?: 0, value == null)
            synchronized(DownloadNotifications::class.java) {
                owner = this
                manager.notify(CHANNEL, ID, notification.build())
            }
        }
    }

    override fun close() {
        if (registered) runCatching { app.unregisterReceiver(receiver) }
        registered = false
        synchronized(DownloadNotifications::class.java) {
            if (owner === this) {
                owner = null
                runCatching { manager.cancel(CHANNEL, ID) }
            }
        }
    }

    companion object {
        private const val CHANNEL = "files_download_progress"
        private const val ID = 7404
        private var owner: DownloadNotifications? = null

        fun clearStale(context: Context) = synchronized(DownloadNotifications::class.java) {
            if (owner == null) runCatching { context.getSystemService(NotificationManager::class.java).cancel(CHANNEL, ID) }
        }
    }
}
