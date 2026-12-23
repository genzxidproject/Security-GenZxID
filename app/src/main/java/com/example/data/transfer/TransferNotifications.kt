package com.example.data.transfer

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
import androidx.work.WorkManager
import com.example.MainActivity
import com.example.R
import com.example.ui.i18n.AppLanguage
import java.util.UUID

object TransferNotifications {
    private const val PROGRESS = "sftp_upload_progress_v2"
    private const val RESULTS = "sftp_upload_results_v2"
    private const val RESULT_ID = 7403
    private const val MARKER = "hermes_upload"

    @Synchronized fun opened(context: Context, batchId: String) {
        val prefs = context.applicationContext.getSharedPreferences("hermes_notification_state", Context.MODE_PRIVATE)
        val opened = LinkedHashSet(prefs.getStringSet("opened_batches", emptySet()).orEmpty())
        opened.remove(batchId)
        opened.add(batchId)
        prefs.edit().putStringSet("opened_batches", opened.toList().takeLast(256).toSet()).apply()
        dismissResults(context, setOf(batchId))
    }

    internal fun dismissResults(context: Context, batchIds: Set<String>) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter {
            !it.isOngoing && it.id == RESULT_ID && (it.tag ?: it.notification.extras.getString(TransferNavigation.EXTRA_BATCH)) in batchIds
        }.forEach { manager.cancel(it.tag, it.id) }
    }

    fun clearStale(context: Context, running: Set<UUID>) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val activeIds = running.map { it.hashCode() and Int.MAX_VALUE }.toSet()
        manager.activeNotifications.filter {
            val channel = if (Build.VERSION.SDK_INT >= 26) it.notification.channelId else null
            val progress = channel == PROGRESS || (it.notification.extras.getBoolean(MARKER) && it.isOngoing)
            (progress && it.id !in activeIds) || channel == "sftp_uploads"
        }.forEach { manager.cancel(it.tag, it.id) }
    }

    private fun channels(context: Context) {
        if (Build.VERSION.SDK_INT >= 26) context.getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(NotificationChannel(PROGRESS, context.getString(R.string.uploads_running), NotificationManager.IMPORTANCE_LOW))
            createNotificationChannel(NotificationChannel(RESULTS, context.getString(R.string.upload_results), NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    fun destination(context: Context, id: String, folder: Boolean = false, progress: Boolean = false): PendingIntent = PendingIntent.getActivity(context,
        (id + folder).hashCode(), Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            data = android.net.Uri.parse("hermes://transfer/$id?folder=$folder&progress=$progress")
            putExtra(TransferNavigation.EXTRA_BATCH, id)
            putExtra(TransferNavigation.EXTRA_FOLDER, folder)
            putExtra(TransferNavigation.EXTRA_PROGRESS, progress)
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun builder(context: Context, channel: String, id: String): NotificationCompat.Builder {
        val ongoing = channel == PROGRESS
        val icon = if (ongoing) android.R.drawable.stat_sys_upload else android.R.drawable.stat_sys_upload_done
        val publicVersion = NotificationCompat.Builder(context, channel).setSmallIcon(icon)
            .setContentTitle(context.getString(if (ongoing) R.string.uploads_running else R.string.upload_results))
            .setContentText(context.getString(R.string.upload_unlock)).setOngoing(ongoing).build()
        return NotificationCompat.Builder(context, channel).setSmallIcon(icon)
            .addExtras(android.os.Bundle().apply { putBoolean(MARKER, true); putString(TransferNavigation.EXTRA_BATCH, id) })
            .setContentIntent(destination(context, id, progress = ongoing)).setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(publicVersion)
    }

    fun progress(rawContext: Context, id: String, workId: UUID, name: String = "", index: Int = 0,
                 count: Int = 0, percent: Int = 0, determinate: Boolean = false): Notification {
        val context = AppLanguage.context(rawContext)
        channels(context)
        val label = if (index > 0) context.getString(R.string.upload_progress_count, index, count)
            else context.getString(R.string.uploads_running)
        val value = percent.coerceIn(0, 100)
        val title = if (determinate) context.getString(R.string.upload_progress_percent, label, value) else label
        val text = if (index > 0) displayUploadName(name, context.getString(R.string.upload_file_fallback))
            else context.getString(R.string.upload_preparing)
        return builder(context, PROGRESS, id).setContentTitle(title).setContentText(text)
            .setOngoing(true).setProgress(100, value, !determinate)
            .addAction(0, context.getString(R.string.cancel_upload), WorkManager.getInstance(context).createCancelPendingIntent(workId))
            .build()
    }

    internal fun resultLines(context: Context, batch: UploadBatch): List<String> {
        val groups = listOf(UploadState.FAILED to R.string.transfer_failed, UploadState.SUCCEEDED to R.string.transfer_done,
            UploadState.CANCELLED to R.string.transfer_cancelled)
        return groups.mapNotNull { (state, label) ->
            val entries = batch.entries.filter { it.state == state }
            if (entries.isEmpty()) return@mapNotNull null
            val names = entries.take(2).joinToString(", ") { displayUploadName(it.name, context.getString(R.string.upload_file_fallback)) }
            val preview = if (entries.size > 2) context.getString(R.string.upload_more_names, names, entries.size - 2) else names
            context.getString(R.string.upload_result_names, context.getString(label), preview)
        }
    }

    @Synchronized fun finished(rawContext: Context, batch: UploadBatch) {
        if (batch.active || batch.entries.isEmpty()) return
        val context = AppLanguage.context(rawContext)
        val manager = context.getSystemService(NotificationManager::class.java)
        if (context.getSharedPreferences("hermes_notification_state", Context.MODE_PRIVATE)
                .getStringSet("opened_batches", emptySet()).orEmpty().contains(batch.id)) return
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        channels(context)
        val title = context.getString(when {
            batch.cancelled > 0 -> R.string.upload_cancelled
            batch.failed > 0 && batch.succeeded == 0 -> R.string.upload_failed
            batch.failed > 0 -> R.string.upload_partial
            else -> R.string.upload_complete
        })
        val summary = context.getString(R.string.upload_summary_short, batch.succeeded, batch.entries.size)
        val lines = resultLines(context, batch)
        val notification = builder(context, RESULTS, batch.id).setContentTitle(title).setContentText(lines.joinToString(" · "))
            .setStyle(NotificationCompat.BigTextStyle().bigText(lines.joinToString("\n")).setSummaryText(summary))
            .setAutoCancel(true)
            .addAction(0, context.getString(R.string.upload_view_result), destination(context, batch.id))
        if (batch.succeeded > 0 && batch.entries.map { it.destination }.distinct().size == 1) {
            notification.addAction(0, context.getString(R.string.upload_view_folder), destination(context, batch.id, true))
        }
        // The tag gives each batch its own replaceable result, independent of ongoing work.
        manager.notify(batch.id, RESULT_ID, notification.build())
    }
}
