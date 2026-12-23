package com.example.data.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.example.BuildConfig
import com.example.MainActivity
import com.example.R
import com.example.ui.i18n.AppLanguage
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object UpdateStatus {
    const val ACTION = "${BuildConfig.APPLICATION_ID}.REVIEW_UPDATE"
    private const val CHANNEL = "app_updates"
    private const val NOTICE = 7219
    val revision = kotlinx.coroutines.flow.MutableStateFlow(0L)
    private fun prefs(context: Context) = context.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("automatic", false)
    fun cached(context: Context): AppUpdate? {
        val raw = prefs(context).getString("candidate", null) ?: return null
        return runCatching { AppUpdate.decode(raw) }.getOrNull()?.takeIf { it.code > BuildConfig.VERSION_CODE }
    }

    fun unseen(context: Context): Boolean = enabled(context) &&
        (cached(context)?.code ?: 0) > prefs(context).getInt("seen", 0)

    fun reviewed(context: Context, update: AppUpdate?) {
        if (update != null) prefs(context).edit().putInt("seen", update.code).apply()
        context.getSystemService(NotificationManager::class.java).cancel(NOTICE)
    }

    fun channel(context: Context) =
        if (prefs(context).getString("channel", null) == UpdateChannel.STABLE.name) UpdateChannel.STABLE else UpdateChannel.BETA

    /** A candidate found on the other channel must not be offered after switching. */
    fun setChannel(context: Context, channel: UpdateChannel) {
        prefs(context).edit().putString("channel", channel.name).remove("candidate").apply()
        context.getSystemService(NotificationManager::class.java).cancel(NOTICE)
        revision.value++
    }

    fun history(context: Context): List<ReleaseEntry> = runCatching {
        val items = org.json.JSONArray(prefs(context).getString("history", "[]"))
        List(items.length()) { ReleaseEntry.from(items.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    fun recordHistory(context: Context, entries: List<ReleaseEntry>) {
        val items = org.json.JSONArray()
        entries.forEach { items.put(it.json()) }
        prefs(context).edit().putString("history", items.toString()).apply()
    }

    fun schedule(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("automatic", enabled).apply()
        val manager = WorkManager.getInstance(context)
        if (!enabled) {
            manager.cancelUniqueWork(CHANNEL)
            context.getSystemService(NotificationManager::class.java).cancel(NOTICE)
            return
        }
        val work = PeriodicWorkRequestBuilder<UpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        manager.enqueueUniquePeriodicWork(CHANNEL, ExistingPeriodicWorkPolicy.KEEP, work)
    }

    @Synchronized fun record(context: Context, update: AppUpdate?, background: Boolean) {
        val prefs = prefs(context)
        if (background && !enabled(context)) return
        prefs.edit().putString("candidate", update?.encode()).apply()
        revision.value++
        if (!background || update == null) { reviewed(context, update); return }
        if (!unseen(context) || prefs.getInt("notified", 0) >= update.code) return
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        val localized = AppLanguage.context(context)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, localized.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = Intent(context, MainActivity::class.java).setAction(ACTION)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val tap = PendingIntent.getActivity(context, NOTICE, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notice = NotificationCompat.Builder(context, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(localized.getString(R.string.update_available, update.tag))
            .setContentText(localized.getString(R.string.update_review)).setContentIntent(tap).setAutoCancel(true).build()
        manager.notify(NOTICE, notice)
        prefs.edit().putInt("notified", update.code).apply()
    }
}

class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!UpdateStatus.enabled(applicationContext)) return@withContext Result.success()
        try {
            val channel = UpdateStatus.channel(applicationContext)
            val releases = AppUpdates().releases()
            UpdateStatus.recordHistory(applicationContext, releaseHistory(releases))
            // Ignore the answer if the channel changed while the request was running.
            if (channel == UpdateStatus.channel(applicationContext)) UpdateStatus.record(applicationContext,
                findUpdate(releases, BuildConfig.VERSION_CODE, previewBuild, channel), background = true)
            Result.success()
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { if (runAttemptCount < 2) Result.retry() else Result.failure() }
    }
}
