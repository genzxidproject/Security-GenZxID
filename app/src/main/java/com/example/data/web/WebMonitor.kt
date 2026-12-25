package com.example.data.web

import android.content.Context
import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import java.io.IOException
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * Read-only. From the access log only the time and status code of each request leave the server,
 * no address and no URL.
 */
internal const val WEB_COMMAND = """export LC_ALL=C PATH="${'$'}PATH:/usr/sbin:/sbin"
echo "now ${'$'}(date +%s)"
if command -v nginx >/dev/null; then
  echo "nginx ${'$'}(systemctl is-active nginx 2>/dev/null)"
  log=/var/log/nginx/access.log
  if [ -r "${'$'}log" ]; then
    echo "access ${'$'}(tail -n 5000 "${'$'}log" | wc -l)"
    tail -n 5000 "${'$'}log" | sed -nE 's/^[^"]*\[([0-9]{2}\/[A-Za-z]{3}\/[0-9]{4}:[0-9:]{8} [+-][0-9]{4})\] "[^"]*" ([0-9]{3}) .*/hit \2 \1/p'
  fi
else echo "nginx missing"; fi
if command -v docker >/dev/null; then
  if list=${'$'}(docker ps --all --no-trunc --format '{{.Names}}|{{.State}}|{{.Status}}' 2>/dev/null); then
    echo "docker yes"
    printf '%s\n' "${'$'}list" | head -n 200 | sed -n '/./s/^/container /p'
  else echo "docker denied"; fi
else echo "docker missing"; fi
echo web done"""

internal const val NGINX_WINDOW_MINUTES = 10
private const val LOG_LINES = 5000

internal data class Nginx(val installed: Boolean, val state: String?, val logReadable: Boolean, val formatKnown: Boolean,
                          val requests: Int, val errors: Int, val truncated: Boolean) {
    /** Null when systemd does not say. */
    val down: Boolean? get() = when (state) { "active", "reloading" -> false; "inactive", "failed" -> true; else -> null }
}

internal data class Container(val name: String, val state: String, val status: String) {
    val unhealthy get() = "(unhealthy)" in status
    val down get() = state != "running" || unhealthy
}

internal enum class DockerAccess { OK, DENIED, MISSING }

/** [time] is the server's clock. */
internal data class WebReport(val time: Long, val nginx: Nginx, val docker: DockerAccess, val containers: List<Container>)

private val CONTAINER_NAME = Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,127}")
internal fun isContainerName(name: String) = CONTAINER_NAME.matches(name)

/** Throws when the answer is incomplete, so a cut-off reply never looks like a healthy server. */
internal fun parseWeb(output: String): WebReport {
    val lines = output.lines().map { it.trimEnd() }.filter { it.isNotEmpty() }
    if (lines.lastOrNull() != "web done") throw IOException("Incomplete check")
    fun value(prefix: String) = lines.firstOrNull { it == prefix || it.startsWith("$prefix ") }?.removePrefix(prefix)?.trim()
    val time = (value("now")?.toLongOrNull() ?: throw IOException("No server time")) * 1000
    val clock = SimpleDateFormat("dd/MMM/yyyy:HH:mm:ss Z", Locale.US)
    val hits = lines.filter { it.startsWith("hit ") }.mapNotNull { line ->
        val parts = line.split(' ', limit = 3)
        val status = parts.getOrNull(1)?.toIntOrNull() ?: return@mapNotNull null
        val at = clock.parse(parts.getOrNull(2) ?: return@mapNotNull null, ParsePosition(0))?.time ?: return@mapNotNull null
        at to status
    }
    val read = value("access")?.toIntOrNull()
    val recent = hits.filter { it.first >= time - NGINX_WINDOW_MINUTES * 60_000L }
    val state = value("nginx")
    val nginx = Nginx(state != null && state != "missing", state?.takeIf { it != "missing" && it.isNotEmpty() },
        read != null, read != null && (read == 0 || hits.isNotEmpty()), recent.size, recent.count { it.second >= 500 },
        // Every line read is inside the window, so there may be more of them.
        read != null && read >= LOG_LINES && recent.size == hits.size)
    val docker = when (value("docker")) { "yes" -> DockerAccess.OK; "denied" -> DockerAccess.DENIED; "missing" -> DockerAccess.MISSING
        else -> throw IOException("No Docker answer") }
    val containers = lines.filter { it.startsWith("container ") }.mapNotNull { line ->
        val fields = line.removePrefix("container ").split('|', limit = 3)
        if (fields.size != 3 || !isContainerName(fields[0])) null
        else Container(fields[0], fields[1], fields[2].replace(Regex("[\\p{Cc}\\p{Cf}]"), "?").take(80))
    }.sortedWith(compareByDescending<Container> { it.down }.thenBy { it.name })
    return WebReport(time, nginx, docker, containers)
}

/** What to watch on which server. Excluded from Android backup with every other preference. */
internal class WebWatchStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("web_watch", Context.MODE_PRIVATE)

    fun nginx(server: String) = prefs.getBoolean("nginx_${ServerAlerts.id(server)}", false)

    fun setNginx(server: String, on: Boolean, alerts: ServerAlerts) {
        prefs.edit().putBoolean("nginx_${ServerAlerts.id(server)}", on).apply()
        if (!on) alerts.forget(server, AlertKind.NGINX_DOWN, AlertKind.NGINX_ERRORS)
    }

    var errorLimit: Int
        get() = prefs.getInt("errors", 10)
        set(value) = prefs.edit().putInt("errors", value.coerceIn(1, 1000)).apply()

    fun containers(server: String): List<String> =
        prefs.getString("containers_${ServerAlerts.id(server)}", "").orEmpty().split(',').filter(::isContainerName)

    /** False when the name is refused or the list is full. */
    fun watch(server: String, name: String): Boolean {
        val current = containers(server)
        if (name in current) return true
        if (!isContainerName(name) || current.size >= MAX_CONTAINERS) return false
        save(server, current + name)
        return true
    }

    fun unwatch(server: String, name: String, alerts: ServerAlerts) {
        save(server, containers(server) - name)
        alerts.forget(target(server, name), AlertKind.CONTAINER)
    }

    fun clear(server: String, alerts: ServerAlerts) {
        containers(server).forEach { unwatch(server, it, alerts) }
        setNginx(server, false, alerts)
    }

    fun watchesAnything(server: String) = nginx(server) || containers(server).isNotEmpty()

    private fun save(server: String, names: List<String>) =
        prefs.edit().putString("containers_${ServerAlerts.id(server)}", names.joinToString(",")).apply()

    companion object {
        const val MAX_CONTAINERS = 10
        fun target(server: String, name: String) = "$server|container|$name"
    }
}

/** What was not read changes nothing: it neither raises a problem nor ends one. */
internal fun webAlerts(report: WebReport, server: String, store: WebWatchStore, alerts: ServerAlerts, name: () -> String) = buildList {
    if (store.nginx(server) && report.nginx.installed) {
        report.nginx.down?.let { add(alerts.check(server, AlertKind.NGINX_DOWN, it, null, ServerAlerts.REPEATS, name = name)) }
        if (report.nginx.logReadable && report.nginx.formatKnown) {
            add(alerts.check(server, AlertKind.NGINX_ERRORS, report.nginx.errors >= store.errorLimit, report.nginx.errors, 1, name = name))
        }
    }
    if (report.docker == DockerAccess.OK) for (watched in store.containers(server)) {
        // A watched container that is gone is down too.
        val down = report.containers.firstOrNull { it.name == watched }?.down ?: true
        add(alerts.check(WebWatchStore.target(server, watched), AlertKind.CONTAINER, down, null, ServerAlerts.REPEATS, owner = server) {
            "${name()} · $watched"
        })
    }
}.filterNotNull()

/** The last check of each server while the app process lives. */
internal object WebResults {
    val byServer = androidx.compose.runtime.mutableStateMapOf<String, WebReport>()
}
