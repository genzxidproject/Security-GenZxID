package com.example.data.ssh

import android.content.Context

/** Terminal and agent tunnels share this policy. Update checks have their own preferences. */
object SshBackgroundPolicy {
    private const val KEEP = "keep_connected"
    private const val KEEP_AFTER_SWIPE = "keep_after_swipe"
    private const val TMUX = "terminal_tmux"
    internal const val QUICK = "quick_disconnect"
    private const val LOSS = "notify_loss"
    private const val ASKED = "asked_notification_permission"

    internal fun askedForNotifications(context: Context) = preferences(context).getBoolean(ASKED, false)
    internal fun markNotificationsAsked(context: Context) {
        preferences(context).edit().putBoolean(ASKED, true).apply()
    }

    internal fun preferences(context: Context) =
        context.getSharedPreferences("ssh_background", Context.MODE_PRIVATE)

    fun keepConnected(context: Context): Boolean = preferences(context).getBoolean(KEEP, true)
    internal fun keepAfterSwipe(context: Context) = keepConnected(context) && preferences(context).getBoolean(KEEP_AFTER_SWIPE, false)
    internal fun setKeepAfterSwipe(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEEP_AFTER_SWIPE, enabled && keepConnected(context)).apply()
    }
    internal fun tmuxEnabled(context: Context) = preferences(context).getBoolean(TMUX, false)
    internal fun setTmuxEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(TMUX, enabled).apply()
    }

    internal fun quickDisconnect(context: Context) = preferences(context).getBoolean(QUICK, false)
    internal fun setQuickDisconnect(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(QUICK, enabled).apply()
    }

    internal fun notifyLoss(context: Context) = preferences(context).getBoolean(LOSS, false)

    internal fun setKeepConnected(context: Context, keep: Boolean) {
        preferences(context).edit().putBoolean(KEEP, keep).apply { if (!keep) remove(KEEP_AFTER_SWIPE) }.apply()
    }

    internal fun setNotifyLoss(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(LOSS, enabled).apply()
        if (!enabled) SshNotifications.clearLoss(context)
    }

    internal fun reset(context: Context) {
        preferences(context).edit().clear().apply()
        SshNotifications.clearLoss(context)
    }
}
