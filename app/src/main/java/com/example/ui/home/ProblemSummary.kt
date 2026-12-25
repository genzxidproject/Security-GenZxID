package com.example.ui.home

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.alerts.AlertEvent
import com.example.data.alerts.AlertKind
import com.example.data.alerts.ServerAlerts
import com.example.data.alerts.describe
import com.example.data.monitor.ServiceWatchStore
import com.example.data.ssh.SshTerminalManager
import com.example.ui.i18n.tr
import com.example.ui.theme.glassBorder
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.delay

private const val SHORT_LIST = 3
private val readOverSsh = setOf(AlertKind.CPU, AlertKind.MEMORY, AlertKind.DISK, AlertKind.BACKUP, AlertKind.SERVICE,
    AlertKind.LOGIN_FAILURES, AlertKind.LOGIN_BREACH, AlertKind.FAIL2BAN, AlertKind.FIREWALL,
    AlertKind.NGINX_DOWN, AlertKind.NGINX_ERRORS, AlertKind.CONTAINER)

/** Unrecovered alerts of every server, as last recorded by Server alerts. It checks nothing itself. */
@Composable
internal fun ProblemSummary(manager: SshTerminalManager, active: Boolean, onAlerts: () -> Unit) {
    val context = LocalContext.current
    val alerts = remember(context) { ServerAlerts(context) }
    var enabled by remember { mutableStateOf(alerts.enabled) }
    var problems by remember { mutableStateOf(alerts.problems()) }
    LaunchedEffect(active) {
        while (active) {
            enabled = alerts.enabled
            problems = alerts.problems()
            delay(5_000)
        }
    }
    val connected = connectedServers(manager).map { it.first }.toSet()
    val watched = remember(context) { ServiceWatchStore(context) }
    val webWatched = remember(context) { com.example.data.web.WebWatchStore(context) }
    val known = remember(connected, problems) {
        connected.map { ServerAlerts.id(it) }.toSet() +
            connected.flatMap { server -> watched.units(server).map { ServerAlerts.id(ServiceWatchStore.target(server, it)) } } +
            connected.flatMap { server -> webWatched.containers(server).map { ServerAlerts.id(com.example.data.web.WebWatchStore.target(server, it)) } }
    }
    ProblemCard(enabled, problems, known, connected.size, onAlerts) { alerts.hide(it); problems = alerts.problems() }
}

/** [connected] holds the hashed ids of the servers, and their watched services, being read now from [servers] servers. */
@Composable
internal fun ProblemCard(enabled: Boolean, problems: List<AlertEvent>, connected: Set<String>, servers: Int, onAlerts: () -> Unit,
                         onHide: (AlertEvent) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val english = tr("id", "en") == "en"
    var expanded by rememberSaveable { mutableStateOf(false) }
    val bad = enabled && problems.isNotEmpty()
    Surface(Modifier.fillMaxWidth().testTag("problem_summary"), shape = RoundedCornerShape(18.dp), color = colors.surface,
        border = glassBorder()) {
        Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(when {
                    bad -> Icons.Default.Warning
                    enabled -> Icons.Default.CheckCircle
                    else -> Icons.Default.Notifications
                }, null, Modifier.size(20.dp), tint = if (bad) colors.error else if (enabled) colors.primary else colors.onSurfaceVariant)
                Text(when {
                    !enabled -> tr("Peringatan server mati", "Server alerts are off")
                    bad -> tr("${problems.size} masalah aktif", if (problems.size == 1) "1 active problem" else "${problems.size} active problems")
                    else -> tr("Tidak ada masalah tercatat", "No recorded problems")
                }, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                TextButton(onAlerts, Modifier.testTag("problem_open")) {
                    Text(if (enabled) tr("Detail", "Details") else tr("Aktifkan", "Turn on"), fontSize = 12.sp)
                }
            }
            if (bad) for (problem in if (expanded) problems else problems.take(SHORT_LIST)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                        Text("${problem.name} · ${describe(problem, english)}", fontSize = 13.sp, lineHeight = 17.sp)
                        val since = if (problem.time == 0L) null else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                            .format(Date(problem.time)).let { tr("Sejak $it", "Since $it") }
                        // Without a connection nobody knows whether it has recovered.
                        val stale = tr("server tidak tersambung, kondisi terakhir", "server not connected, last known state")
                            .takeIf { problem.kind in readOverSsh && problem.server !in connected }
                        val detail = listOfNotNull(since, stale).joinToString(" · ")
                        if (detail.isNotEmpty()) Text(detail, color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp)
                    }
                    IconButton({ onHide(problem) }, Modifier.testTag("problem_hide_${problem.kind.name.lowercase()}")) {
                        Icon(Icons.Default.Close, tr("Sembunyikan ${problem.name}", "Hide ${problem.name}"), Modifier.size(18.dp),
                            tint = colors.onSurfaceVariant)
                    }
                }
            }
            if (bad && problems.size > SHORT_LIST) TextButton({ expanded = !expanded }, Modifier.testTag("problem_more")) {
                Text(if (expanded) tr("Ringkas", "Show less") else tr("${problems.size - SHORT_LIST} lagi", "${problems.size - SHORT_LIST} more"),
                    fontSize = 12.sp)
            }
            Text(when {
                !enabled -> tr("Masalah server tidak dipantau.", "Server problems are not being watched.")
                servers == 0 -> tr("Tidak ada server tersambung, jadi CPU, RAM, dan disk tidak dibaca.",
                    "No server is connected, so CPU, RAM and disk are not read.")
                else -> tr("CPU, RAM, dan disk dibaca dari $servers server tersambung.",
                    "CPU, RAM and disk are read from $servers connected server${if (servers == 1) "" else "s"}.")
            }, color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp)
        }
    }
}
