package com.example.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.alerts.ServerAlerts
import com.example.data.fleet.serverId
import com.example.data.monitor.*
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.SshSessionHost
import com.example.data.ssh.SshTerminalSession
import com.example.data.ssh.TerminalConnectionState
import com.example.ui.i18n.tr
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shows [content] for one server that is connected right now, with a choice when there are several. */
@Composable
private fun ConnectedServer(content: @Composable (server: String, session: SshTerminalSession) -> Unit) {
    val context = LocalContext.current
    val manager = remember(context) { SshSessionHost.manager(context) }
    val names = remember(context) { EncryptedStorage(context).loadProfiles().associate { it.config.serverId to it.name } }
    val tabs by manager.sessions.collectAsState()
    val connected = tabs.mapNotNull { tab ->
        key(tab.id) {
            val state by tab.connectionState.collectAsState()
            tab.lastConfig?.serverId?.takeIf { !tab.isLocal && state is TerminalConnectionState.Connected }?.let { it to tab }
        }
    }.distinctBy { it.first }
    var chosen by remember { mutableStateOf<String?>(null) }
    val current = connected.firstOrNull { it.first == chosen } ?: connected.firstOrNull()
    if (current == null) {
        Text(tr("Belum ada server tersambung. Hubungkan server di Terminal, lalu buka halaman ini lagi.",
            "No server is connected. Connect one in Terminal, then open this page again."),
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp).testTag("inspect_not_connected"))
        return
    }
    if (connected.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((server, _) in connected) FilterChip(selected = server == current.first, onClick = { chosen = server },
            label = { Text(names[server] ?: server) })
    } else Text(names[current.first] ?: current.first, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
    key(current.first, current.second.id) { content(current.first, current.second) }
}

@Composable
internal fun AuditPanel() = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val small = MaterialTheme.typography.bodySmall
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text(tr("Hanya membaca, tanpa sudo, dan tidak mengubah apa pun di server. Ini pemeriksaan dasar: hasil bersih bukan jaminan server aman.",
        "Reads only, without sudo, and changes nothing on the server. This is a basic check: a clean result does not prove the server is secure."),
        style = small, color = muted, modifier = Modifier.padding(horizontal = 4.dp))
    ConnectedServer { server, session ->
        val scope = rememberCoroutineScope()
        var running by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        Button({
            running = true
            failed = false
            scope.launch {
                try {
                    AuditResults.byServer[server] = AuditResults.Result(System.currentTimeMillis(), session.securityAudit())
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    failed = true
                } finally { running = false }
            }
        }, enabled = !running, modifier = Modifier.fillMaxWidth().testTag("audit_run")) {
            Text(if (running) tr("Memeriksa…", "Checking…") else tr("Periksa sekarang", "Check now"))
        }
        if (failed) Text(tr("Pemeriksaan tidak selesai. Hasil lama, jika ada, tetap ditampilkan dengan waktunya.",
            "The check did not finish. An earlier result, if any, is still shown with its time."), style = small, color = MaterialTheme.colorScheme.error)
        AuditResults.byServer[server]?.let { AuditReport(it) }
    }
}

@Composable
private fun checkName(check: AuditCheck) = when (check) {
    AuditCheck.ROOT_LOGIN -> tr("Login root lewat SSH", "Root login over SSH")
    AuditCheck.PASSWORD_LOGIN -> tr("Login kata sandi SSH", "SSH password login")
    AuditCheck.FIREWALL -> "Firewall"
    AuditCheck.PORTS -> tr("Port terbuka", "Open ports")
    AuditCheck.UPDATES -> tr("Pembaruan paket", "Package updates")
    AuditCheck.REBOOT -> tr("Nyalakan ulang", "Restart")
    AuditCheck.AUTO_UPDATES -> tr("Pembaruan otomatis", "Automatic updates")
    AuditCheck.BRUTE_FORCE -> tr("Penangkal tebak kata sandi", "Password-guessing protection")
    AuditCheck.ACCOUNTS -> tr("Akun berhak root", "Accounts with root rights")
}

@Composable
internal fun AuditReport(result: AuditResults.Result) {
    val colors = MaterialTheme.colorScheme
    val english = tr("id", "en") == "en"
    val warnings = result.findings.count { it.level == AuditLevel.WARNING }
    val unknown = result.findings.count { it.level == AuditLevel.UNKNOWN }
    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(result.time))
    SettingsGroup {
        Column(Modifier.fillMaxWidth().padding(16.dp).testTag("audit_report"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Column {
                Text(tr("$warnings perlu perhatian · $unknown tidak diketahui", "$warnings need attention · $unknown unknown"),
                    fontWeight = FontWeight.Bold, color = if (warnings > 0) colors.error else colors.onSurface)
                Text(tr("Diperiksa $time. Tidak disimpan setelah aplikasi ditutup.", "Checked $time. Not kept after the app closes."),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            for (finding in result.findings) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                val (icon, tint) = when (finding.level) {
                    AuditLevel.WARNING -> Icons.Default.Warning to colors.error
                    AuditLevel.UNKNOWN -> Icons.Default.QuestionMark to colors.onSurfaceVariant
                    AuditLevel.INFO -> Icons.Default.Info to colors.tertiary
                    AuditLevel.OK -> Icons.Default.CheckCircle to colors.primary
                }
                Icon(icon, when (finding.level) {
                    AuditLevel.WARNING -> tr("Perlu perhatian", "Needs attention")
                    AuditLevel.UNKNOWN -> tr("Tidak diketahui", "Unknown")
                    AuditLevel.INFO -> "Info"
                    AuditLevel.OK -> tr("Baik", "Good")
                }, Modifier.size(20.dp), tint = tint)
                Column(Modifier.weight(1f)) {
                    Text(checkName(finding.check), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                    Text(if (english) finding.en else finding.id, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun ServicesPanel(active: Boolean) = Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
    val context = LocalContext.current
    val alerts = remember(context) { ServerAlerts(context) }
    val store = remember(context) { ServiceWatchStore(context) }
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    Text(tr("Beri bintang pada layanan yang harus selalu berjalan (maksimal ${ServiceWatchStore.MAX_UNITS} per server). Statusnya dicek sekitar tiap 30 detik " +
            "selama server tersambung dan Peringatan server aktif. Aplikasi tidak bisa memulai atau menghentikan layanan dari sini.",
        "Star the services that must always run (at most ${ServiceWatchStore.MAX_UNITS} per server). They are checked about every 30 seconds " +
            "while the server is connected and Server alerts are on. The app cannot start or stop services from here."),
        style = small, color = colors.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
    if (!alerts.enabled) Text(tr("Pemantauan mati. Nyalakan Peringatan server.", "Watching is off. Turn on Server alerts."), style = small, color = colors.error)
    ConnectedServer { server, session ->
        var units by remember { mutableStateOf<List<ServiceUnit>?>(null) }
        var failed by remember { mutableStateOf(false) }
        var watched by remember { mutableStateOf(store.units(server)) }
        var full by remember { mutableStateOf(false) }
        var open by remember { mutableStateOf<ServiceUnit?>(null) }
        LaunchedEffect(active) {
            while (active) {
                try {
                    units = session.services()
                    failed = false
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) { units = null; failed = true }
                delay(30_000)
            }
        }
        val rows = units
        when {
            failed -> Text(tr("Daftar layanan tidak bisa dibaca. Server ini mungkin tidak memakai systemd.",
                "The service list could not be read. This server may not use systemd."), color = colors.error, style = small)
            rows == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
            else -> {
                if (full) Text(tr("Sudah ${ServiceWatchStore.MAX_UNITS} layanan dipantau.", "Already watching ${ServiceWatchStore.MAX_UNITS} services."),
                    color = colors.error, style = small)
                ServiceList(rows, watched, onOpen = { open = it }) { unit ->
                    if (unit in watched) { store.remove(server, unit, alerts); full = false } else full = !store.add(server, unit)
                    watched = store.units(server)
                }
            }
        }
        open?.let { unit -> ServiceDialog(unit, { session.serviceDetail(it) }, { session.serviceLogs(it) }) { open = null } }
    }
}

@Composable
private fun stateText(unit: ServiceUnit) = when {
    unit.active == "failed" -> tr("Gagal", "Failed")
    unit.active == "activating" && unit.sub == "auto-restart" -> tr("Berulang kali mati", "Restarting repeatedly")
    unit.active == "active" && unit.sub == "exited" -> tr("Selesai", "Finished")
    unit.active == "active" -> tr("Berjalan", "Running")
    unit.active == "inactive" -> tr("Berhenti", "Stopped")
    else -> "${unit.active} (${unit.sub})"
}

@Composable
internal fun ServiceList(units: List<ServiceUnit>, watched: List<String>, onOpen: (ServiceUnit) -> Unit, onWatch: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    var query by remember { mutableStateOf("") }
    var everything by remember { mutableStateOf(false) }
    // A watched unit that systemd no longer lists must stay visible, or it could not be removed.
    val gone = watched.filter { name -> units.none { it.name == name } }.map { ServiceUnit(it, "not-found", "inactive", "dead", "") }
    val all = gone + units
    val shown = all.filter { query.isBlank() || it.name.contains(query.trim(), true) || it.description.contains(query.trim(), true) }
        .filter { everything || query.isNotBlank() || it.name in watched || it.active != "inactive" }
        .sortedByDescending { it.name in watched }
    Text(tr("${all.count { it.active == "active" }} aktif · ${all.count { it.active == "failed" }} gagal · ${watched.size} dipantau",
        "${all.count { it.active == "active" }} active · ${all.count { it.active == "failed" }} failed · ${watched.size} watched"),
        fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp).testTag("services_summary"))
    OutlinedTextField(query, { query = it.take(80) }, Modifier.fillMaxWidth().testTag("services_search"), singleLine = true,
        label = { Text(tr("Cari layanan", "Search services")) })
    FilterChip(everything, { everything = !everything }, { Text(tr("Tampilkan yang berhenti", "Show stopped")) }, Modifier.testTag("services_all"))
    SettingsGroup {
        if (shown.isEmpty()) Text(tr("Tidak ada layanan yang cocok.", "No matching services."), Modifier.padding(16.dp), color = colors.onSurfaceVariant)
        for (unit in shown) key(unit.name) {
            Row(Modifier.fillMaxWidth().clickable(enabled = isPlainUnit(unit.name)) { onOpen(unit) }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(unit.name.removeSuffix(".service"), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(stateText(unit), style = small, color = when {
                        unit.active == "failed" || (unit.name in watched && serviceDown(unit.active, unit.sub) == true) -> colors.error
                        unit.active == "active" -> colors.primary
                        else -> colors.onSurfaceVariant
                    })
                    if (unit.description.isNotEmpty()) Text(unit.description, style = small, color = colors.onSurfaceVariant, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                }
                val name = unit.name.removeSuffix(".service")
                if (isPlainUnit(unit.name)) IconButton({ onWatch(unit.name) }, Modifier.testTag("service_watch_$name")) {
                    Icon(if (unit.name in watched) Icons.Default.Star else Icons.Outlined.StarBorder,
                        if (unit.name in watched) tr("Berhenti memantau $name", "Stop watching $name") else tr("Pantau $name", "Watch $name"),
                        tint = if (unit.name in watched) colors.primary else colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun ServiceDialog(unit: ServiceUnit, readDetail: suspend (String) -> ServiceDetail, readLogs: suspend (String) -> String, onClose: () -> Unit) {
    val small = MaterialTheme.typography.bodySmall
    var detail by remember { mutableStateOf<ServiceDetail?>(null) }
    var logs by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(unit.name) {
        try {
            detail = readDetail(unit.name)
            logs = readLogs(unit.name)
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { failed = true }
    }
    AlertDialog(onDismissRequest = onClose, modifier = Modifier.testTag("service_detail"),
        title = { Text(unit.name.removeSuffix(".service")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                detail?.let { value ->
                    Text(listOfNotNull("Status: ${value.state}",
                        value.enabled.ifEmpty { null }?.let { tr("Saat boot: $it", "At boot: $it") },
                        value.since.ifEmpty { null }?.let { tr("Aktif sejak: $it", "Active since: $it") },
                        value.result.ifEmpty { null }?.let {
                            tr("Hasil terakhir: $it", "Last result: $it") + if (value.exitCode == null) "" else " (exit ${value.exitCode})"
                        },
                        value.restarts?.let { tr("Mulai ulang otomatis: $it", "Automatic restarts: $it") }).joinToString("\n"), style = small)
                }
                if (failed) Text(tr("Tidak bisa dibaca.", "Could not be read."), color = MaterialTheme.colorScheme.error, style = small)
                else if (logs == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                logs?.let {
                    Text(tr("100 baris log terakhir. Tidak disimpan; bisa berisi data sensitif.", "Last 100 log lines. Not saved; they may contain sensitive data."),
                        style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer { Text(it.ifBlank { tr("Tidak ada log yang bisa dibaca.", "No readable logs.") },
                        fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp) }
                }
            }
        }, confirmButton = { TextButton(onClose) { Text(tr("Tutup", "Close")) } })
}
