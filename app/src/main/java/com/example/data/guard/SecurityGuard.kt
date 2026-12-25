package com.example.data.guard

import android.content.Context
import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import com.example.data.monitor.AuditCheck
import com.example.data.monitor.AuditFinding
import com.example.data.monitor.FIREWALL_COMMAND
import com.example.data.monitor.parseAudit
import java.io.IOException

/**
 * Read-only. sshd entries are selected by the process name journald itself records, so another
 * account cannot forge them with `logger`. What this account may not read is left out.
 */
internal const val GUARD_COMMAND = """export LC_ALL=C PATH="${'$'}PATH:/usr/sbin:/sbin"
echo "now ${'$'}(date +%s)"
echo "uid ${'$'}(id -u)"
echo "client ${'$'}{SSH_CONNECTION%% *}"
$FIREWALL_COMMAND
if command -v journalctl >/dev/null && { [ "${'$'}(id -u)" = 0 ] || id -nG | grep -qwE 'systemd-journal|adm|wheel'; }; then
  if journalctl -q -n 1 _COMM=sshd _COMM=sshd-session 2>/dev/null | grep -q .; then
    echo "journal yes"
    journalctl -q --no-pager -o short-unix --since "24 hours ago" _COMM=sshd _COMM=sshd-session 2>/dev/null | grep -E ']: (Accepted|Failed|Invalid user) ' | tail -n 2000 | sed 's/^/log /'
  fi
fi
if command -v fail2ban-client >/dev/null; then
  echo "f2b installed ${'$'}(systemctl is-active fail2ban 2>/dev/null)"
  if [ "${'$'}(id -u)" = 0 ]; then
    fail2ban-client status sshd 2>/dev/null | head -c 8000 | sed 's/^/f2b-status /'
    fail2ban-client get sshd ignoreip 2>/dev/null | head -c 4000 | sed 's/^/f2b-ignore /'
  fi
else echo "f2b missing"; fi
echo guard done"""

internal enum class LoginKind { ACCEPTED, FAILED, INVALID_USER }

internal data class LoginEvent(val time: Long, val kind: LoginKind, val user: String, val address: String, val method: String)

internal data class Fail2Ban(val installed: Boolean, val state: String?, val currentlyBanned: Int?, val totalBanned: Int?,
                             val banned: List<String>, val ignored: List<String>?)

internal data class Attacker(val address: String, val attempts: Int, val last: Long, val exempt: Boolean, val succeeded: Boolean)

/** [time] is the server's clock, the same clock as the events. */
internal data class GuardReport(val time: Long, val client: String, val logReadable: Boolean, val truncated: Boolean,
                                val events: List<LoginEvent>, val fail2ban: Fail2Ban, val firewall: AuditFinding) {
    /** Addresses with at least [limit] failed attempts within [windowMinutes] before the check, or in all 24 hours when 0. */
    fun attackers(limit: Int, windowMinutes: Int, exempt: List<String>): List<Attacker> {
        val since = if (windowMinutes == 0) 0 else time - windowMinutes * 60_000L
        return events.filter { it.kind != LoginKind.ACCEPTED && it.time >= since }.groupBy { it.address }.mapNotNull { (address, rows) ->
            // sshd logs "Invalid user" and then "Failed" for one try; key-only servers log just the first.
            val attempts = maxOf(rows.count { it.kind == LoginKind.FAILED }, rows.count { it.kind == LoginKind.INVALID_USER })
            if (attempts < limit) null else Attacker(address, attempts, rows.maxOf { it.time }, isExempt(address, exempt),
                events.any { it.kind == LoginKind.ACCEPTED && it.address == address && it.time >= rows.minOf { row -> row.time } })
        }.sortedByDescending { it.attempts }
    }
}

private const val MAX_LINES = 2000
private val LINE = Regex("""^log (\d+)(?:\.\d+)? \S+ sshd(?:-session)?\[\d+]: (.*)$""")
// The user name is chosen by whoever is trying to sign in. It is matched greedily, so the
// address is always the one sshd appended at the end.
private val ACCEPTED = Regex("""^Accepted (\S+) for (.*) from (\S+) port \d+ ssh2(?:: .*)?$""")
private val FAILED = Regex("""^Failed (\S+) for (?:invalid user )?(.*) from (\S+) port \d+(?: ssh2)?(?:: .*)?$""")
private val INVALID = Regex("""^Invalid user (.*) from (\S+)(?: port \d+)?$""")

private fun clean(text: String) = text.replace(Regex("[\\p{Cc}\\p{Cf}]"), "?").take(40)

private fun event(line: String): LoginEvent? {
    val (seconds, message) = LINE.find(line)?.destructured ?: return null
    val time = (seconds.toLongOrNull() ?: return null) * 1000
    ACCEPTED.find(message)?.destructured?.let { (method, user, address) -> return LoginEvent(time, LoginKind.ACCEPTED, clean(user), clean(address), clean(method)) }
    FAILED.find(message)?.destructured?.let { (method, user, address) -> return LoginEvent(time, LoginKind.FAILED, clean(user), clean(address), clean(method)) }
    INVALID.find(message)?.destructured?.let { (user, address) -> return LoginEvent(time, LoginKind.INVALID_USER, clean(user), clean(address), "") }
    return null
}

/** Throws when the answer is incomplete, so a cut-off reply never looks like a quiet server. */
internal fun parseGuard(output: String): GuardReport {
    val lines = output.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
    if (lines.lastOrNull() != "guard done") throw IOException("Incomplete check")
    fun value(prefix: String) = lines.firstOrNull { it.startsWith("$prefix ") }?.substring(prefix.length + 1)?.trim()
    val time = value("now")?.toLongOrNull() ?: throw IOException("No server time")
    val log = lines.filter { it.startsWith("log ") }
    val firewallRows = lines.filter { it.startsWith("ufw ") || it.startsWith("unit ") || it.startsWith("rules ") }
    val firewall = parseAudit((firewallRows + "audit done").joinToString("\n")).first { it.check == AuditCheck.FIREWALL }
    val status = lines.filter { it.startsWith("f2b-status ") }
    fun field(name: String) = status.firstOrNull { "$name:" in it }?.substringAfter("$name:")?.trim()
    val ignored = lines.filter { it.startsWith("f2b-ignore ") }.map { it.removePrefix("f2b-ignore ").trim() }
    val state = value("f2b")?.takeIf { it.startsWith("installed") }?.removePrefix("installed")?.trim()
    return GuardReport(time * 1000, value("client").orEmpty(), "journal yes" in lines, log.size >= MAX_LINES,
        log.mapNotNull(::event).sortedByDescending { it.time },
        Fail2Ban(state != null, state?.ifEmpty { null }, field("Currently banned")?.toIntOrNull(), field("Total banned")?.toIntOrNull(),
            field("Banned IP list")?.split(Regex("\\s+"))?.filter { it.isNotEmpty() }.orEmpty(),
            ignored.takeIf { it.isNotEmpty() }?.map { it.trimStart('|', '`', '-', ' ') }?.filter { it.isNotEmpty() && ' ' !in it }),
        firewall)
}

private fun ipv4(text: String): Long? {
    val parts = text.split('.')
    if (parts.size != 4) return null
    return parts.fold(0L) { total, part ->
        val number = part.takeIf { it.length in 1..3 && it.all(Char::isDigit) }?.toInt()?.takeIf { it <= 255 } ?: return null
        total * 256 + number
    }
}

/** One administrator address: IPv4, an IPv4 range from /8, or an exact IPv6 address. */
internal fun isAddressEntry(entry: String): Boolean {
    if (':' in entry) return entry.length <= 45 && entry.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' || it == ':' || it == '.' }
    val prefix = if ('/' in entry) entry.substringAfter('/').toIntOrNull() ?: return false else 32
    return ipv4(entry.substringBefore('/')) != null && prefix in 8..32
}

internal fun isExempt(address: String, entries: List<String>): Boolean = entries.any { entry ->
    if (':' in entry) return@any entry.equals(address, ignoreCase = true)
    val wanted = ipv4(entry.substringBefore('/')) ?: return@any false
    val actual = ipv4(address) ?: return@any false
    val bits = 32 - (entry.substringAfter('/', "32").toIntOrNull() ?: return@any false)
    wanted shr bits == actual shr bits
}

internal const val GUARD_WINDOW_MINUTES = 10

/** Which servers are guarded and the administrator addresses. Excluded from Android backup. */
internal class GuardStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("security_guard", Context.MODE_PRIVATE)

    fun watched(server: String) = prefs.getBoolean("watch_${ServerAlerts.id(server)}", false)

    fun setWatched(server: String, on: Boolean, alerts: ServerAlerts) {
        prefs.edit().putBoolean("watch_${ServerAlerts.id(server)}", on).apply()
        if (!on) alerts.forget(server, *GUARD_KINDS)
    }

    var limit: Int
        get() = prefs.getInt("limit", 5)
        set(value) = prefs.edit().putInt("limit", value.coerceIn(3, 100)).apply()

    var adminAddresses: List<String>
        get() = prefs.getString("admins", "").orEmpty().split(',').filter(::isAddressEntry)
        set(value) = prefs.edit().putString("admins", value.filter(::isAddressEntry).take(20).joinToString(",")).apply()

    fun remove(server: String) = prefs.edit().remove("watch_${ServerAlerts.id(server)}").apply()

    companion object {
        val GUARD_KINDS = arrayOf(AlertKind.LOGIN_FAILURES, AlertKind.LOGIN_BREACH, AlertKind.FAIL2BAN, AlertKind.FIREWALL)
    }
}

/** What was not read changes nothing: an unreadable log is neither an attack nor the end of one. */
internal fun guardAlerts(report: GuardReport, server: String, store: GuardStore, alerts: ServerAlerts, name: () -> String) = buildList {
    if (report.logReadable) {
        val exempt = store.adminAddresses
        val recent = report.attackers(store.limit, GUARD_WINDOW_MINUTES, exempt).filterNot { it.exempt }
        add(alerts.check(server, AlertKind.LOGIN_FAILURES, recent.isNotEmpty(), recent.sumOf { it.attempts }, 1, name = name))
        val breached = report.attackers(store.limit, 0, exempt).any { !it.exempt && it.succeeded }
        add(alerts.check(server, AlertKind.LOGIN_BREACH, breached, null, 1, name = name))
    }
    if (report.fail2ban.installed && report.fail2ban.state != null) {
        add(alerts.check(server, AlertKind.FAIL2BAN, report.fail2ban.state != "active", null, ServerAlerts.REPEATS, name = name))
    }
    val level = report.firewall.level
    if (level == com.example.data.monitor.AuditLevel.OK || level == com.example.data.monitor.AuditLevel.WARNING) {
        add(alerts.check(server, AlertKind.FIREWALL, level == com.example.data.monitor.AuditLevel.WARNING, null, ServerAlerts.REPEATS, name = name))
    }
}.filterNotNull()

/** The last check of each server while the app process lives. Login names and addresses are never written to storage. */
internal object GuardResults {
    val byServer = androidx.compose.runtime.mutableStateMapOf<String, GuardReport>()
}
