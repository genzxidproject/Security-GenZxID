package com.example.data.monitor

import android.content.Context
import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import java.io.IOException
import org.json.JSONArray

internal data class ServiceUnit(val name: String, val load: String, val active: String, val sub: String, val description: String)

internal const val SERVICES_COMMAND =
    "LC_ALL=C systemctl list-units --type=service --all --full --plain --no-legend --no-pager"

internal fun parseServices(output: String): List<ServiceUnit> = output.lineSequence().mapNotNull { line ->
    // Older versions mark failed units with a bullet even in plain output.
    val fields = line.trim().removePrefix("●").removePrefix("*").trim().split(Regex("\\s+"), limit = 5)
    if (fields.size < 4 || !fields[0].endsWith(".service")) null
    else ServiceUnit(fields[0], fields[1], fields[2], fields[3], fields.getOrElse(4) { "" })
}.sortedWith(compareBy<ServiceUnit>({ it.active != "failed" }, { it.active != "active" }, { it.name.lowercase() })).toList()

// Unit names come from the server; only conservative ones ever reach a shell command.
private val UNIT_NAME = Regex("[A-Za-z0-9][A-Za-z0-9:_.@-]{0,200}\\.service")
internal fun isPlainUnit(name: String) = UNIT_NAME.matches(name)

private fun quoted(name: String): String {
    require(isPlainUnit(name)) { "Invalid unit name" }
    return "'$name'"
}

/** True when stopped, false when running, null while it is changing or the state is not one we know. */
internal fun serviceDown(active: String, sub: String): Boolean? = when (active) {
    "active", "reloading" -> false
    "failed", "inactive" -> true
    "activating" -> if (sub == "auto-restart") true else null
    else -> null
}

internal fun serviceStatesCommand(names: List<String>) =
    "LC_ALL=C systemctl show -p ActiveState,SubState -- " + names.joinToString(" ") { quoted(it) }

/** One block per requested unit, in the same order: an alias reports another Id, so names are not compared. */
internal fun parseServiceStates(names: List<String>, output: String): Map<String, Boolean?> {
    val blocks = output.trim().split(Regex("\\R\\s*\\R")).map(::properties)
    if (blocks.size != names.size || blocks.any { "ActiveState" !in it }) throw IOException("Unexpected service states")
    return names.zip(blocks).associate { (name, block) -> name to serviceDown(block.getValue("ActiveState"), block["SubState"].orEmpty()) }
}

internal data class ServiceDetail(val state: String, val enabled: String, val since: String, val result: String, val exitCode: Int?, val restarts: Int?)

internal fun serviceDetailCommand(name: String) = "LC_ALL=C systemctl show " +
    "-p ActiveState,SubState,UnitFileState,ActiveEnterTimestamp,Result,ExecMainStatus,NRestarts -- ${quoted(name)}"

internal fun parseServiceDetail(output: String): ServiceDetail {
    val values = properties(output)
    val active = values["ActiveState"] ?: throw IOException("Unexpected service detail")
    return ServiceDetail("$active (${values["SubState"].orEmpty()})", values["UnitFileState"].orEmpty(), values["ActiveEnterTimestamp"].orEmpty(),
        values["Result"].orEmpty(), values["ExecMainStatus"]?.toIntOrNull(), values["NRestarts"]?.toIntOrNull())
}

private fun properties(text: String) = text.lineSequence().filter { '=' in it }
    .associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

// The last 100 lines, bounded again by size. Shown on this phone only.
internal fun serviceLogsCommand(name: String) = "LC_ALL=C journalctl -u ${quoted(name)} -n 100 --no-pager -o short-iso 2>&1 | tail -c 65536"

/** Which services to watch, per server. Only a hash of the server is stored. Excluded from Android backup. */
internal class ServiceWatchStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("service_watch", Context.MODE_PRIVATE)

    fun units(server: String): List<String> = runCatching {
        val items = JSONArray(prefs.getString(ServerAlerts.id(server), "[]"))
        List(items.length()) { items.getString(it) }.filter(::isPlainUnit)
    }.getOrDefault(emptyList())

    /** False when the name is refused or the list is full. */
    fun add(server: String, unit: String): Boolean {
        val current = units(server)
        if (unit in current) return true
        if (!isPlainUnit(unit) || current.size >= MAX_UNITS) return false
        prefs.edit().putString(ServerAlerts.id(server), JSONArray(current + unit).toString()).apply()
        return true
    }

    fun remove(server: String, unit: String, alerts: ServerAlerts) {
        prefs.edit().putString(ServerAlerts.id(server), JSONArray(units(server) - unit).toString()).apply()
        alerts.forget(target(server, unit), AlertKind.SERVICE)
    }

    fun clear(server: String, alerts: ServerAlerts) {
        units(server).forEach { alerts.forget(target(server, it), AlertKind.SERVICE) }
        prefs.edit().remove(ServerAlerts.id(server)).apply()
    }

    companion object {
        const val MAX_UNITS = 10
        fun target(server: String, unit: String) = "$server|$unit"
    }
}
