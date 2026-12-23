package com.example.ui.home

import androidx.compose.foundation.background
import com.example.ui.components.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.ssh.ContainerDetail
import com.example.data.ssh.DockerAction
import com.example.data.ssh.DockerContainer
import com.example.data.ssh.isControllableContainer
import com.example.data.ssh.SshTerminalSession
import com.example.ui.i18n.tr
import com.example.ui.theme.glassBorder
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Operations on one container of the connected server. Names are validated before any command is built. */
internal class DockerControl(
    val detail: suspend (String) -> ContainerDetail,
    val logs: suspend (String) -> String,
    val act: suspend (String, DockerAction) -> Unit
)

@Composable
internal fun DockerPanel(session: SshTerminalSession, refresh: Int, active: Boolean) {
    val owner = LocalLifecycleOwner.current
    var containers by remember { mutableStateOf<List<DockerContainer>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var sampledAt by remember { mutableStateOf(0L) }
    var handled by remember { mutableStateOf(refresh to retry) }
    // Independent of the Linux sample. Missing Docker or restricted permissions leave metrics intact.
    LaunchedEffect(session, owner, refresh, retry, active) {
        if (!active) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (handled == (refresh to retry)) {
                val age = System.currentTimeMillis() - sampledAt
                delay(if (containers != null && age in 0L..30_000L) 30_000L - age else 250L)
            }
            handled = refresh to retry
            while (true) {
                failed = false
                try {
                    containers = session.containers()
                    sampledAt = System.currentTimeMillis()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    containers = null
                    failed = true
                    break
                }
                delay(30_000)
            }
        }
    }
    val control = remember(session) {
        DockerControl({ session.containerDetail(it) }, { session.containerLogs(it) }, { name, action -> session.containerAction(name, action) })
    }
    val target = session.lastConfig?.let { "${it.sshUser}@${it.sshHost}" }.orEmpty()
    DockerOverview(containers, failed, control, target, onChanged = { retry++ }, onRetry = { retry++ })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DockerOverview(containers: List<DockerContainer>?, failed: Boolean,
    control: DockerControl? = null, target: String = "", onChanged: () -> Unit = {}, onRetry: () -> Unit) {
    var showAll by remember { mutableStateOf(false) }
    var opened by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var stateFilter by remember { mutableStateOf(DockerFilter.ALL) }
    val colors = MaterialTheme.colorScheme
    val total = containers?.size ?: 0
    val running = containers?.count { it.state == "running" } ?: 0
    val caption = when {
        failed -> tr("Gagal · Coba lagi", "Unavailable · Retry")
        containers == null -> tr("Memuat…", "Loading…")
        total == 0 -> tr("Belum ada container.", "No containers yet.")
        else -> tr("Container aktif", "Running containers")
    }
    val action: (() -> Unit)? = when {
        failed -> onRetry
        total > 0 -> ({ showAll = true })
        else -> null
    }
    Surface(Modifier.fillMaxWidth().testTag(if (failed) "docker_retry" else "docker_all"), shape = RoundedCornerShape(20.dp),
        color = colors.surface, border = glassBorder()) {
        Row(Modifier.then(if (action == null) Modifier else Modifier.springPress().clickable(onClick = action))
            .heightIn(min = 56.dp).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Outlined.ViewInAr, null, Modifier.size(24.dp), tint = colors.primary)
            Column(Modifier.weight(1f)) {
                Text("Docker", fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(caption, color = colors.onSurfaceVariant, fontSize = 12.sp, lineHeight = 16.sp)
            }
            Text(if (total > 0) "$running/$total" else if (containers != null) "0" else "—", fontSize = 20.sp, fontWeight = FontWeight.Bold)
            if (action != null) Icon(Icons.Default.ChevronRight, null, Modifier.size(16.dp))
        }
    }
    if (showAll && opened == null) FixedListDialog(onDismiss = { showAll = false }) {
        Column(Modifier.fillMaxWidth().testTag("docker_list")) {
            Row(Modifier.padding(start = 14.dp).testTag("docker_header"), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ViewInAr, null, Modifier.padding(8.dp).size(32.dp), tint = colors.primary)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 12.dp)) {
                    Text("Docker · $total", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    if (containers != null) Text(tr("$running aktif · ${total - running} tidak aktif",
                        "$running running · ${total - running} not running"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                IconButton({ showAll = false }) { Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = com.example.ui.components.Coral) }
            }
            val visible = containers.orEmpty().filter { it.matches(query, stateFilter) }
            if (!failed && total > 4) ContainerFilter(query, { query = it }, stateFilter, { stateFilter = it })
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).testTag("docker_rows"),
                overscrollEffect = null, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failed) item { Text(tr("Docker tidak bisa dibaca. Cek layanan dan izin akun SSH.",
                    "Docker unavailable. Check the service and SSH account permissions."), Modifier.padding(16.dp)) }
                else if (containers != null && containers.isEmpty()) item { Text(caption, Modifier.padding(16.dp)) }
                else if (visible.isEmpty()) item { Text(tr("Tidak ada container yang cocok.", "No matching containers."),
                    Modifier.padding(16.dp).testTag("docker_no_match"), color = colors.onSurfaceVariant) }
                else itemsIndexed(visible) { _, container ->
                    ContainerRow(container, if (control != null) ({ opened = container.name }) else null)
                }
            }
        }
    }

    // Resolve by name so a refresh keeps the dialog on the same container.
    val current = containers?.firstOrNull { it.name == opened }
    if (control != null && opened != null && current != null) ContainerDialog(current, control, target,
        onDismiss = { opened = null }, onChanged = onChanged)
}

private enum class ContainerPane { DETAIL, LOGS }

internal enum class DockerFilter { ALL, RUNNING, STOPPED }

internal fun DockerContainer.matches(query: String, filter: DockerFilter): Boolean {
    val up = state == "running"
    if (filter == DockerFilter.RUNNING && !up) return false
    if (filter == DockerFilter.STOPPED && up) return false
    val needle = query.trim()
    return needle.isEmpty() || name.contains(needle, ignoreCase = true) || image.contains(needle, ignoreCase = true)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContainerFilter(query: String, onQuery: (String) -> Unit, filter: DockerFilter, onFilter: (DockerFilter) -> Unit) {
    Column(Modifier.padding(horizontal = 12.dp).testTag("docker_filter"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(query, onQuery, Modifier.fillMaxWidth().testTag("docker_search"), singleLine = true, shape = FieldShape,
            placeholder = { Text(tr("Cari nama atau image", "Search name or image")) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(DockerFilter.ALL to tr("Semua", "All"), DockerFilter.RUNNING to tr("Menyala", "Up"),
                DockerFilter.STOPPED to tr("Nonaktif", "Down")).forEach { (value, label) ->
                FilterChip(filter == value, { onFilter(value) }, { Text(label) }, Modifier.testTag("docker_filter_${value.name.lowercase()}"))
            }
        }
    }
}

@Composable
private fun ContainerDialog(item: DockerContainer, control: DockerControl, target: String, onDismiss: () -> Unit, onChanged: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val manageable = isControllableContainer(item.name)
    var pane by remember(item.name) { mutableStateOf(ContainerPane.DETAIL) }
    var detail by remember(item.name) { mutableStateOf<ContainerDetail?>(null) }
    var detailFailed by remember(item.name) { mutableStateOf(false) }
    var logs by remember(item.name) { mutableStateOf<String?>(null) }
    var logsFailed by remember(item.name) { mutableStateOf(false) }
    var reload by remember(item.name) { mutableIntStateOf(0) }
    var confirm by remember(item.name) { mutableStateOf<DockerAction?>(null) }
    var busy by remember(item.name) { mutableStateOf<DockerAction?>(null) }
    var result by remember(item.name) { mutableStateOf<Pair<Boolean, String>?>(null) }
    val status = detail?.status ?: item.state

    LaunchedEffect(item.name, reload) {
        if (!manageable) return@LaunchedEffect
        detailFailed = false
        try { detail = control.detail(item.name) } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { detailFailed = true }
    }
    LaunchedEffect(item.name, pane, reload) {
        if (!manageable || pane != ContainerPane.LOGS) return@LaunchedEffect
        logsFailed = false
        logs = null
        try { logs = control.logs(item.name) } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { logsFailed = true }
    }

    FixedListDialog(onDismiss = onDismiss) {
        Column(Modifier.fillMaxWidth().testTag("container_dialog")) {
            Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ViewInAr, null, Modifier.size(36.dp), tint = colors.primary)
                Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 12.dp)) {
                    Text(item.name, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2)
                    Text(item.image, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2)
                }
                IconButton(onDismiss) { Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = com.example.ui.components.Coral) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!manageable) Text(tr("Nama container ini tidak didukung untuk kontrol cepat. Gunakan Terminal.",
                    "This container name is not supported for quick controls. Use Terminal."), color = colors.onSurfaceVariant)
                else if (pane == ContainerPane.DETAIL) {
                    ContainerFacts(status, detail, detailFailed)
                } else {
                    ContainerLogs(logs, logsFailed, { reload++ }, { logs?.let { clipboard.setText(AnnotatedString(it)) } })
                }
                result?.let { (ok, text) ->
                    Text(text, Modifier.testTag("container_result"), color = if (ok) Mint else colors.error, style = MaterialTheme.typography.bodyMedium)
                }
                if (busy != null) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(tr("Menjalankan perintah di server…", "Running the command on the server…"), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (manageable) Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ pane = if (pane == ContainerPane.DETAIL) ContainerPane.LOGS else ContainerPane.DETAIL; result = null },
                    Modifier.fillMaxWidth().testTag("container_logs_button"), shape = FieldShape) {
                    Text(if (pane == ContainerPane.DETAIL) tr("Lihat log (200 baris)", "View logs (200 lines)") else tr("Kembali ke detail", "Back to details"))
                }
                val running = status in listOf("running", "restarting", "paused")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ContainerButton(tr("Mulai", "Start"), !running && busy == null, "container_action_start", Modifier.weight(1f)) { confirm = DockerAction.START }
                    ContainerButton(tr("Stop", "Stop"), running && busy == null, "container_action_stop", Modifier.weight(1f)) { confirm = DockerAction.STOP }
                    ContainerButton(tr("Ulang", "Restart"), busy == null, "container_action_restart", Modifier.weight(1f)) { confirm = DockerAction.RESTART }
                }
            }
        }
    }

    confirm?.let { action ->
        val label = when (action) {
            DockerAction.START -> tr("Mulai", "Start")
            DockerAction.STOP -> tr("Hentikan", "Stop")
            DockerAction.RESTART -> tr("Mulai ulang", "Restart")
        }
        val doneText = tr("Selesai: $label ${item.name}.", "Done: $label ${item.name}.")
        val timeoutText = tr("Waktu habis. Status belum diketahui; segarkan daftar.", "Timed out. The result is unknown; refresh the list.")
        val rejectedText = tr("perintah ditolak", "command rejected")
        val failedPrefix = tr("Gagal: ", "Failed: ")
        val failedText = { reason: String -> failedPrefix + reason }
        val danger = action != DockerAction.START
        AlertDialog(onDismissRequest = { confirm = null }, modifier = Modifier.testTag("container_confirm_dialog"),
            shape = PanelShape, containerColor = colors.surface,
            icon = { Icon(if (action == DockerAction.RESTART) Icons.Outlined.Refresh else Icons.Outlined.ViewInAr, null, Modifier.size(40.dp)) },
            title = { Text(tr("$label ${item.name}?", "$label ${item.name}?"), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                fontWeight = FontWeight.Bold, fontSize = 20.sp, lineHeight = 26.sp) },
            text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(when (action) {
                    DockerAction.START -> tr("Container dijalankan lagi di ${target.ifBlank { "server" }}.", "The container starts again on ${target.ifBlank { "the server" }}.")
                    DockerAction.STOP -> tr("Container berhenti dan layanan di dalamnya tidak bisa diakses sampai dijalankan lagi.",
                        "The container stops and its services are unreachable until it is started again.")
                    DockerAction.RESTART -> tr("Layanan di container ini terputus sebentar selama restart.", "Services in this container are briefly unavailable during the restart.")
                }, color = colors.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().background(colors.background, FieldShape).padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("$", fontFamily = FontFamily.Monospace, color = Mint, fontSize = 13.sp)
                    Text("docker ${action.verb} ${item.name}", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = colors.onSurface)
                }
            } },
            confirmButton = { TextButton(onClick = {
                confirm = null
                busy = action
                result = null
                scope.launch {
                    try {
                        control.act(item.name, action)
                        result = true to doneText
                    } catch (cancel: CancellationException) { throw cancel } catch (e: Exception) {
                        result = false to (if (e.message == "Probe timed out") timeoutText
                            else failedText(e.message.orEmpty().take(160).ifBlank { rejectedText }))
                    } finally {
                        busy = null
                        reload++
                        onChanged()
                    }
                }
            }, modifier = Modifier.testTag("container_confirm"), shape = FieldShape,
                colors = if (danger) ButtonDefaults.textButtonColors(containerColor = colors.errorContainer, contentColor = colors.onErrorContainer)
                    else ButtonDefaults.textButtonColors(containerColor = colors.primaryContainer, contentColor = colors.onPrimaryContainer)) {
                Text(label, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 6.dp)) } },
            dismissButton = { TextButton({ confirm = null }, shape = FieldShape) { Text(tr("Batal", "Cancel")) } })
    }
}

@Composable
private fun ContainerButton(label: String, enabled: Boolean, tag: String, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick, modifier.testTag(tag).heightIn(min = 48.dp), enabled = enabled, shape = FieldShape,
        contentPadding = PaddingValues(horizontal = 8.dp)) { Text(label, maxLines = 1) }
}

@Composable
private fun ContainerFacts(status: String, detail: ContainerDetail?, failed: Boolean) {
    val colors = MaterialTheme.colorScheme
    @Composable fun fact(name: String, value: String) = Row(Modifier.fillMaxWidth().background(colors.background, FieldShape).padding(12.dp)) {
        Text(name, Modifier.weight(.45f), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, Modifier.weight(.55f), fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
    }
    fact("Status", status)
    when {
        failed -> Text(tr("Detail tidak bisa dibaca. Periksa izin Docker akun SSH.", "Details unavailable. Check the SSH account's Docker permission."),
            color = colors.error, style = MaterialTheme.typography.bodySmall)
        detail == null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else -> {
            fact(tr("Dimulai (UTC)", "Started (UTC)"), detail.startedAt.take(19).replace('T', ' ').ifBlank { "—" })
            if (status != "running") detail.exitCode?.let { fact(tr("Kode keluar", "Exit code"), it.toString()) }
            fact(tr("Restart", "Restarts"), detail.restarts?.toString() ?: "—")
            fact(tr("Kebijakan restart", "Restart policy"), detail.policy.ifBlank { "no" })
            fact(tr("Port", "Ports"), detail.ports.joinToString(", ").ifBlank { "—" })
        }
    }
}

@Composable
private fun ContainerLogs(logs: String?, failed: Boolean, onReload: () -> Unit, onCopy: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    when {
        failed -> Text(tr("Log tidak bisa dibaca.", "Logs unavailable."), color = colors.error)
        logs == null -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        else -> {
            Box(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 360.dp).background(colors.background, FieldShape)
                .verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp).testTag("container_logs")) {
                Text(logs.ifBlank { tr("Belum ada log.", "No logs yet.") }, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 16.sp,
                    softWrap = false)
            }
            Text(tr("Log hanya tampil di HP ini. Periksa data sensitif sebelum menyalin.", "Logs stay on this phone. Check for sensitive data before copying."),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onReload, Modifier.testTag("container_logs_reload")) { Text(tr("Muat ulang", "Reload")) }
        TextButton(onCopy, enabled = logs != null, modifier = Modifier.testTag("container_logs_copy")) { Text(tr("Salin", "Copy")) }
    }
}

@Composable
private fun ContainerRow(item: DockerContainer, onOpen: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val caption = when (item.state) {
        "running" -> tr("Aktif", "Running")
        "exited" -> tr("Berhenti", "Stopped")
        "dead" -> tr("Mati", "Dead")
        "paused" -> tr("Dijeda", "Paused")
        "restarting" -> tr("Mulai ulang", "Restarting")
        "created" -> tr("Dibuat", "Created")
        "removing" -> tr("Dihapus", "Removing")
        else -> item.state.take(24)
    }
    val tint = when (item.state) {
        "running" -> Mint
        "restarting", "paused" -> Gold
        "dead" -> colors.error
        else -> colors.onSurfaceVariant
    }
    Column(Modifier.fillMaxWidth().clip(FieldShape).background(colors.background)
        .then(if (onOpen != null) Modifier.clickable(role = Role.Button, onClickLabel = tr("Kelola ${item.name}", "Manage ${item.name}"), onClick = onOpen)
            .testTag("docker_row_${item.name}") else Modifier).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.ViewInAr, null, Modifier.size(22.dp), tint = colors.primary)
            Text(item.name, Modifier.weight(1f), fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
            Row(Modifier.background(tint.copy(alpha = .10f), FieldShape).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(when (item.state) {
                    "running" -> Icons.Default.PlayCircle
                    "restarting" -> Icons.Default.Refresh
                    "paused" -> Icons.Default.PauseCircle
                    else -> Icons.Default.StopCircle
                }, null, Modifier.size(14.dp), tint = tint)
                Text(caption, color = colors.onSurface, style = MaterialTheme.typography.labelMedium, modifier = Modifier.widthIn(max = 90.dp))
            }
        }
        Text(item.image, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, softWrap = true)
    }
}
