package com.example.data.alerts

import android.content.Context
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal enum class AlertKind { CONNECTION, CPU, MEMORY, DISK, HTTP, SSL, BACKUP, REACHABLE, SERVICE, LOGIN_FAILURES, LOGIN_BREACH, FAIL2BAN, FIREWALL, NGINX_DOWN, NGINX_ERRORS, CONTAINER }

/** One change of state: [raised] is the problem appearing, otherwise it recovered. */
internal data class AlertEvent(
    val time: Long, val server: String, val name: String, val kind: AlertKind, val raised: Boolean, val percent: Int?,
    /** The server a finer target such as a service belongs to; null when [server] already is that server. */
    val owner: String? = null
)

/**
 * Decides when a server's state changes. A problem is reported once, then stays active until it
 * recovers, across app restarts. Thresholds need [REPEATS] readings in a row and recover only
 * [MARGIN] points below, so a value hovering at the limit cannot flap.
 */
internal class ServerAlerts(context: Context, private val clock: () -> Long = System::currentTimeMillis) {
    private val prefs = context.applicationContext.getSharedPreferences("server_alerts", Context.MODE_PRIVATE)
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", false)
        set(value) = synchronized(LOCK) {
            val edit = prefs.edit().putBoolean("enabled", value)
            // Nothing was watched while off, so no earlier problem may be assumed to persist.
            if (!value) prefs.all.keys.filter { it.startsWith("active_") }.forEach { edit.remove(it) }
            if (!value) edit.remove("held_since")
            streaks.clear()
            edit.apply()
        }

    /** The hourly reachability check that also runs while the app is closed. */
    var checkWhenClosed: Boolean
        get() = prefs.getBoolean("check_when_closed", true)
        set(value) = synchronized(LOCK) {
            val edit = prefs.edit().putBoolean("check_when_closed", value)
            if (!value) prefs.all.keys.filter { it.startsWith("active_") && it.endsWith(AlertKind.REACHABLE.name) }.forEach { edit.remove(it) }
            edit.apply()
        }

    /** Whole hours in the phone's own time zone. [from] later than [to] runs past midnight. */
    data class QuietHours(val on: Boolean, val from: Int, val to: Int) {
        fun covers(hour: Int) = on && if (from <= to) hour in from until to else hour >= from || hour < to
    }

    var quietHours: QuietHours
        get() = QuietHours(prefs.getBoolean("quiet_on", false), prefs.getInt("quiet_from", 22), prefs.getInt("quiet_to", 7))
        set(value) = prefs.edit().putBoolean("quiet_on", value.on).putInt("quiet_from", value.from).putInt("quiet_to", value.to).apply()

    private fun quietNow() = quietHours.covers(java.util.Calendar.getInstance().apply { timeInMillis = clock() }.get(java.util.Calendar.HOUR_OF_DAY))

    /** Null [hours] mutes until [unmute]. */
    fun mute(server: String, hours: Int?) = prefs.edit()
        .putLong("muted_${id(server)}", if (hours == null) Long.MAX_VALUE else clock() + hours * 3_600_000L).apply()
    fun unmute(server: String) = prefs.edit().remove("muted_${id(server)}").apply()
    fun mutedUntil(server: String): Long? = mutedUntilId(id(server))
    private fun mutedUntilId(id: String) = prefs.getLong("muted_$id", 0).takeIf { it > clock() }
    private fun muted(event: AlertEvent) = mutedUntilId(event.owner ?: event.server) != null

    /** Whether this event must not make a notification now. A problem held back by quiet hours is remembered for [takeHeld]. */
    fun silenced(event: AlertEvent): Boolean = synchronized(LOCK) {
        if (muted(event)) return@synchronized true
        if (!quietNow()) return@synchronized false
        if (event.raised && !prefs.contains("held_since")) prefs.edit().putLong("held_since", event.time).apply()
        true
    }

    /** Once after quiet hours: what was held back and has still not recovered. */
    fun takeHeld(): List<AlertEvent> = synchronized(LOCK) {
        val since = prefs.getLong("held_since", -1)
        if (!enabled || since < 0 || quietNow()) return@synchronized emptyList()
        prefs.edit().remove("held_since").apply()
        problems().filter { it.time >= since && !muted(it) }
    }

    /** Percent, or 0 when this threshold is off. */
    fun threshold(kind: AlertKind): Int = prefs.getInt("threshold_${kind.name}", DEFAULT_THRESHOLD)
    fun setThreshold(kind: AlertKind, percent: Int) = synchronized(LOCK) {
        streaks.clear()
        val edit = prefs.edit().putInt("threshold_${kind.name}", percent.coerceIn(0, 99))
        if (percent == 0) prefs.all.keys.filter { it.startsWith("active_") && it.endsWith(kind.name) }.forEach { edit.remove(it) }
        edit.apply()
    }

    fun connectionLost(server: String, name: () -> String): AlertEvent? = change(server, AlertKind.CONNECTION, true, null, null, name)
    fun connectionRestored(server: String, name: () -> String): AlertEvent? = change(server, AlertKind.CONNECTION, false, null, null, name)

    /** The user ended the session on purpose: forget the problem without announcing a recovery. */
    fun connectionClosed(server: String) = synchronized(LOCK) {
        prefs.edit().remove(activeKey(server, AlertKind.CONNECTION)).apply()
    }

    fun reading(server: String, cpu: Float?, memory: Float?, disk: Float? = null, name: () -> String): List<AlertEvent> =
        listOfNotNull(evaluate(server, AlertKind.CPU, cpu, name), evaluate(server, AlertKind.MEMORY, memory, name),
            evaluate(server, AlertKind.DISK, disk, name))

    /**
     * Problems that were reported and have not recovered, newest first. Each is the state last
     * observed: a server that is no longer connected keeps its problem until it is read again.
     */
    fun problems(): List<AlertEvent> {
        val past by lazy { history() }
        return prefs.all.mapNotNull { (key, value) ->
            if (!key.startsWith("active_")) return@mapNotNull null
            if (value is String) runCatching {
                JSONObject(value).takeUnless { it.optBoolean("hidden") }?.let(::decode)
            }.getOrNull() else {
                // Written by a version that kept only the flag: the details may still be in the history.
                val server = key.removePrefix("active_").substringBefore('_')
                val kind = AlertKind.entries.firstOrNull { it.name == key.substringAfterLast('_') } ?: return@mapNotNull null
                past.firstOrNull { it.server == server && it.kind == kind && it.raised }
                    ?: AlertEvent(0, server, "Server", kind, true, null)
            }
        }.sortedByDescending { it.time }
    }

    /** Hides a problem from the summary. It stays active, so the same condition is not announced again. */
    fun hide(problem: AlertEvent) = synchronized(LOCK) {
        val key = "active_${problem.server}_${problem.kind.name}"
        if (prefs.contains(key)) prefs.edit().remove(key).putString(key, encode(problem).put("hidden", true).toString()).apply()
    }

    /** A yes/no check that changes state after [repeats] equal answers in a row. */
    fun check(target: String, kind: AlertKind, bad: Boolean, value: Int?, repeats: Int, owner: String? = null, name: () -> String): AlertEvent? =
        synchronized(LOCK) {
            if (!enabled) return@synchronized null
            val key = activeKey(target, kind)
            val previous = streaks[key]
            val count = if (previous?.first == bad) previous.second + 1 else 1
            streaks[key] = bad to count
            if (count < repeats) null else change(target, kind, bad, value, owner, name)
        }

    /** The target is no longer watched: drop its problem without announcing a recovery. */
    fun forget(target: String, vararg kinds: AlertKind) = synchronized(LOCK) {
        val edit = prefs.edit()
        kinds.forEach { edit.remove(activeKey(target, it)); streaks.remove(activeKey(target, it)) }
        edit.apply()
    }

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
        change(server, kind, high, percent, null, name)
    }

    private fun change(server: String, kind: AlertKind, raised: Boolean, percent: Int?, owner: String?, name: () -> String): AlertEvent? =
        synchronized(LOCK) {
            val key = activeKey(server, kind)
            if (!enabled || prefs.contains(key) == raised) return@synchronized null
            val event = AlertEvent(clock(), id(server), name(), kind, raised, percent, owner?.let(::id))
            val items = JSONArray().put(encode(event))
            history().take(MAX_HISTORY - 1).forEach { items.put(encode(it)) }
            val edit = prefs.edit().putString("history", items.toString())
            if (raised) edit.putString(key, encode(event).toString()) else edit.remove(key)
            edit.apply()
            event
        }

    /** Newest first. */
    fun history(): List<AlertEvent> = runCatching {
        val items = JSONArray(prefs.getString("history", "[]"))
        List(items.length()) { index ->
            decode(items.getJSONObject(index))
        }
    }.getOrDefault(emptyList())

    fun clearHistory() = synchronized(LOCK) { prefs.edit().remove("history").apply() }

    private fun decode(item: JSONObject) = AlertEvent(item.getLong("time"), item.getString("server"), item.getString("name"),
        AlertKind.valueOf(item.getString("kind")), item.getBoolean("raised"),
        if (item.has("percent")) item.getInt("percent") else null, item.optString("owner").ifEmpty { null })

    private fun encode(event: AlertEvent) = JSONObject().put("time", event.time).put("server", event.server)
        .put("name", event.name).put("kind", event.kind.name).put("raised", event.raised)
        .apply { event.percent?.let { put("percent", it) }; event.owner?.let { put("owner", it) } }

    private fun activeKey(server: String, kind: AlertKind) = "active_${id(server)}_${kind.name}"

    companion object {
        /** Addresses are kept encrypted elsewhere, so only a hash of the server is written here. */
        fun id(server: String) =
            MessageDigest.getInstance("SHA-256").digest(server.toByteArray()).joinToString("") { "%02x".format(it) }

        // Shared, so a manual check and the background loop count the same readings.
        private val streaks = mutableMapOf<String, Pair<Boolean, Int>>()
        const val DEFAULT_THRESHOLD = 90
        const val REPEATS = 2
        const val MARGIN = 5
        const val MAX_HISTORY = 100
        private val LOCK = Any()
    }
}
