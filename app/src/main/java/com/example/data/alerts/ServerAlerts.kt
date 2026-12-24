package com.example.data.alerts

import android.content.Context
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal enum class AlertKind { CONNECTION, CPU, MEMORY }

/** One change of state: [raised] is the problem appearing, otherwise it recovered. */
internal data class AlertEvent(
    val time: Long, val server: String, val name: String, val kind: AlertKind, val raised: Boolean, val percent: Int?
)

/**
 * Decides when a server's state changes. A problem is reported once, then stays active until it
 * recovers, across app restarts. Thresholds need [REPEATS] readings in a row and recover only
 * [MARGIN] points below, so a value hovering at the limit cannot flap.
 */
internal class ServerAlerts(context: Context, private val clock: () -> Long = System::currentTimeMillis) {
    private val prefs = context.applicationContext.getSharedPreferences("server_alerts", Context.MODE_PRIVATE)
    private val streaks = mutableMapOf<String, Pair<Boolean, Int>>()

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = synchronized(LOCK) {
            val edit = prefs.edit().putBoolean("enabled", value)
            // Nothing was watched while off, so no earlier problem may be assumed to persist.
            if (!value) prefs.all.keys.filter { it.startsWith("active_") }.forEach { edit.remove(it) }
            streaks.clear()
            edit.apply()
        }

    /** Percent, or 0 when this threshold is off. */
    fun threshold(kind: AlertKind): Int = prefs.getInt("threshold_${kind.name}", DEFAULT_THRESHOLD)
    fun setThreshold(kind: AlertKind, percent: Int) = synchronized(LOCK) {
        streaks.clear()
        val edit = prefs.edit().putInt("threshold_${kind.name}", percent.coerceIn(0, 99))
        if (percent == 0) prefs.all.keys.filter { it.startsWith("active_") && it.endsWith(kind.name) }.forEach { edit.remove(it) }
        edit.apply()
    }

    fun connectionLost(server: String, name: () -> String): AlertEvent? = change(server, AlertKind.CONNECTION, true, null, name)
    fun connectionRestored(server: String, name: () -> String): AlertEvent? = change(server, AlertKind.CONNECTION, false, null, name)

    /** The user ended the session on purpose: forget the problem without announcing a recovery. */
    fun connectionClosed(server: String) = synchronized(LOCK) {
        prefs.edit().remove(activeKey(server, AlertKind.CONNECTION)).apply()
    }

    fun reading(server: String, cpu: Float?, memory: Float?, name: () -> String): List<AlertEvent> =
        listOfNotNull(evaluate(server, AlertKind.CPU, cpu, name), evaluate(server, AlertKind.MEMORY, memory, name))

    private fun evaluate(server: String, kind: AlertKind, value: Float?, name: () -> String): AlertEvent? = synchronized(LOCK) {
        val limit = threshold(kind)
        if (!enabled || limit == 0 || value == null) return@synchronized null
        val percent = Math.round(value * 100)
        val key = activeKey(server, kind)
        val high = when {
            percent >= limit -> true
            percent < limit - MARGIN -> false
            else -> { streaks.remove(key); return@synchronized null }
        }
        val previous = streaks[key]
        val count = if (previous?.first == high) previous.second + 1 else 1
        streaks[key] = high to count
        if (count < REPEATS) return@synchronized null
        change(server, kind, high, percent, name)
    }

    private fun change(server: String, kind: AlertKind, raised: Boolean, percent: Int?, name: () -> String): AlertEvent? =
        synchronized(LOCK) {
            val key = activeKey(server, kind)
            if (!enabled || prefs.getBoolean(key, false) == raised) return@synchronized null
            val event = AlertEvent(clock(), hash(server), name(), kind, raised, percent)
            val items = JSONArray().put(encode(event))
            history().take(MAX_HISTORY - 1).forEach { items.put(encode(it)) }
            val edit = prefs.edit().putString("history", items.toString())
            if (raised) edit.putBoolean(key, true) else edit.remove(key)
            edit.apply()
            event
        }

    /** Newest first. */
    fun history(): List<AlertEvent> = runCatching {
        val items = JSONArray(prefs.getString("history", "[]"))
        List(items.length()) { index ->
            val item = items.getJSONObject(index)
            AlertEvent(item.getLong("time"), item.getString("server"), item.getString("name"),
                AlertKind.valueOf(item.getString("kind")), item.getBoolean("raised"),
                if (item.has("percent")) item.getInt("percent") else null)
        }
    }.getOrDefault(emptyList())

    fun clearHistory() = synchronized(LOCK) { prefs.edit().remove("history").apply() }

    private fun encode(event: AlertEvent) = JSONObject().put("time", event.time).put("server", event.server)
        .put("name", event.name).put("kind", event.kind.name).put("raised", event.raised)
        .apply { event.percent?.let { put("percent", it) } }

    private fun activeKey(server: String, kind: AlertKind) = "active_${hash(server)}_${kind.name}"

    // Addresses are kept encrypted elsewhere, so only a hash of the server is written here.
    private fun hash(server: String) =
        MessageDigest.getInstance("SHA-256").digest(server.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        const val DEFAULT_THRESHOLD = 90
        const val REPEATS = 2
        const val MARGIN = 5
        const val MAX_HISTORY = 100
        private val LOCK = Any()
    }
}
