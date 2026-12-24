package com.example.ui.home

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.example.ui.components.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.data.model.ServerConfig
import com.example.data.model.ServiceLink
import com.example.data.model.CustomSnippet
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.*
import com.example.ui.i18n.tr
import com.example.ui.theme.MemoryAccent
import com.example.ui.theme.CpuAccent
import com.example.data.metrics.MetricSample
import com.example.data.metrics.MetricHistoryStore
import com.example.data.metrics.MetricRecording
import com.example.data.fleet.serverId
import com.example.data.metrics.HistoryRange
import com.example.data.model.ConnectionProfile
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@Composable
internal fun HomeScreen(
    manager: SshTerminalManager, config: ServerConfig, vault: EncryptedStorage, active: Boolean,
    onSettings: () -> Unit, onTerminal: (CustomSnippet?) -> Unit,
    onSelectProfile: ((ConnectionProfile) -> Unit)? = null, onAlerts: () -> Unit = {}
) {
    val session by manager.activeSession.collectAsState()
    val connection by session.connectionState.collectAsState()
    val local = session.isLocal
    val connected = connection is TerminalConnectionState.Connected && !local
    val target = if (connected || connection is TerminalConnectionState.Connecting) session.lastConfig ?: config else config
    val owner = LocalLifecycleOwner.current
    var refresh by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var metrics by remember(session, connection, target) { mutableStateOf<ServerMetrics?>(null) }
    var updated by remember(session, connection, target) { mutableStateOf(0L) }
    var failed by remember(session, connection, target) { mutableStateOf(false) }
    var handledRefresh by remember { mutableIntStateOf(0) }
    val appContext = LocalContext.current.applicationContext
    val store = remember(appContext) { MetricHistoryStore(appContext) }
    DisposableEffect(store) { onDispose { store.close() } }
    val server = target.serverId
    var range by rememberSaveable { mutableStateOf(HistoryRange.HOUR) }
    var stored by remember { mutableIntStateOf(0) }  // bumped after every write or delete
    var view by remember(server) { mutableStateOf(HistoryView()) }
    val scope = rememberCoroutineScope()
    // Reading again when the screen becomes active moves the time axis even without a connection.
    LaunchedEffect(server, range, stored, active, target.isSshConfigured) {
        if (!active || !target.isSshConfigured) return@LaunchedEffect
        view = withContext(Dispatchers.IO) {
            val now = System.currentTimeMillis()
            runCatching {
                store.pruneIfDue(now)
                HistoryView(range, now, store.query(server, range, now), store.hasHistory(server))
            }.getOrDefault(HistoryView(range, now))
        }
    }
    val recording = remember(appContext) { MetricRecording(appContext) }
    var recordAll by remember { mutableStateOf(recording.everyServer) }
    val chart = HistoryControls(view.range, view.now, onRange = { range = it }, everyServer = recordAll,
        onEveryServer = { recording.everyServer = it; recordAll = it }) { everyServer ->
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { store.clear(if (everyServer) null else server) } }
            stored++
        }
    }
    LaunchedEffect(session, connection, target, active, owner, refresh) {
        if (!active || !connected) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            if (handledRefresh == refresh) {
                // Don't start an SSH channel for a passing tab tap. Keep the
                // current sample for its normal interval when coming back.
                val age = System.currentTimeMillis() - updated
                delay(if (metrics != null && age in 0L..10_000L) 10_000L - age else 200L)
            }
            handledRefresh = refresh
            while (true) {
                loading = true
                try {
                    val sample = session.metrics()
                    metrics = sample
                    updated = System.currentTimeMillis()
                    val reading = MetricSample(updated, sample.cpu, sample.memory?.fraction, sample.root?.fraction)
                    // A full disk must not turn a successful measurement into a metrics failure.
                    withContext(Dispatchers.IO) { runCatching { store.record(server, reading) } }
                    stored++
                    failed = false
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    metrics = null
                    failed = true
                } finally {
                    loading = false
                }
                if (failed) break
                delay(10_000)
            }
        }
    }
    val host = if (local) tr("Terminal HP", "Device terminal") else if (target.isSshConfigured)
        "${target.sshUser}@${target.sshHost}:${target.sshPort}" else tr("Belum ada host", "No host configured")
    HomeLayout(host, onSettings, if (connected) ({ refresh++ }) else null, loading) {
        if (onSelectProfile != null) ServerSwitcher(manager, vault, store, target, onSelectProfile)
        if (target.isSshConfigured) ProblemSummary(manager, active, onAlerts)
        if (connected) {
            ServerOverview(metrics, updated, failed, onRefresh = { refresh++ }, onTerminal = { onTerminal(null) }, history = view.samples, chart = chart) {
                key(session, connection, target) { DockerPanel(session, refresh, active) }
            }
        } else {
            val connecting = connection is TerminalConnectionState.Connecting
            ConnectionHero(
                title = when {
                    local -> tr("Sesi di perangkat ini", "On this device")
                    connecting -> tr("Menghubungkan…", "Connecting…")
                    connection is TerminalConnectionState.Error -> tr("Koneksi gagal", "Connection failed")
                    else -> tr("Pantau server Linux", "Monitor a Linux server")
                },
                detail = if (local) tr("Pilih sesi SSH di Terminal untuk melihat data server.", "Choose an SSH session in Terminal to view server data.")
                    else tr("Lihat CPU, RAM, disk, uptime, dan container Docker lewat SSH.",
                        "View CPU, RAM, disk, uptime and Docker containers over SSH."),
                action = when {
                    local -> tr("Buka Terminal", "Open Terminal")
                    !target.isSshConfigured -> tr("Atur koneksi", "Set up connection")
                    else -> tr("Hubungkan SSH", "Connect SSH")
                }, connecting = connecting
            ) {
                when {
                    local -> onTerminal(null)
                    !target.isSshConfigured -> onSettings()
                    else -> manager.connect(target)
                }
            }
            // Earlier readings stay readable while disconnected.
            if (!local && target.isSshConfigured && view.stored) UsageChart(view.samples, CpuAccent, MemoryAccent,
                MaterialTheme.colorScheme.primary, chart)
        }
        if (active && !local && target.isSshConfigured) key(target.sshHost, target.sshPort, target.sshUser) {
            Services(vault, target)
        }
        if (active && connected) {
            var snippets by remember(vault) { mutableStateOf(emptyList<CustomSnippet>()) }
            LaunchedEffect(vault) {
                snippets = withContext(Dispatchers.IO) { vault.loadCustomSnippets().sortedBy { it.isDefault } }
            }
            QuickCommands(snippets, onTerminal)
        }
    }
}

@Composable
internal fun QuickCommands(snippets: List<CustomSnippet>, onTerminal: (CustomSnippet) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(tr("Perintah cepat", "Quick commands"), color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            snippets.forEach { snippet ->
                FilledTonalButton(onClick = { onTerminal(snippet) }, shape = RoundedCornerShape(12.dp)) {
                    Text(snippet.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 180.dp))
                }
            }
        }
    }
}

@Composable
private fun Services(vault: EncryptedStorage, target: ServerConfig) {
    val context = LocalContext.current
    var links by remember { mutableStateOf<List<ServiceLink>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ServiceLink?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val error = tr("Pintasan tidak bisa disimpan", "Could not save shortcuts")
    LaunchedEffect(vault) {
        try {
            links = withContext(Dispatchers.IO) { vault.loadServices(target) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) { failed = true }
    }
    fun save(next: List<ServiceLink>) {
        if (saving) return
        saving = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { vault.saveServices(target, next) }
                links = next
                editing = null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
            } finally { saving = false }
        }
    }
    val items = links.orEmpty()
    val openError = tr("Alamat tidak valid atau browser tidak tersedia", "Invalid address or browser unavailable")
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ServicesHeader(items.size, failed, links != null && !saving) { editing = ServiceLink("", 0, true) }
        if (items.isNotEmpty()) Surface(shape = RoundedCornerShape(18.dp)) {
            Column {
                items.forEachIndexed { i, link ->
                    val address = link.address(target.sshHost)
                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    ListItem(headlineContent = { Text(link.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(address ?: "—", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = com.example.ui.components.Mint) },
                        trailingContent = { IconButton(onClick = { editing = link }) { Icon(Icons.Default.Edit, tr("Ubah ${link.name}", "Edit ${link.name}"), tint = com.example.ui.components.Gold) } },
                        modifier = Modifier.clickable {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(requireNotNull(address)))) }
                                .onFailure { Toast.makeText(context, openError, Toast.LENGTH_SHORT).show() }
                        })
                }
            }
        }
    }
    editing?.let { original ->
        var name by remember(original) { mutableStateOf(original.name) }
        var port by remember(original) { mutableStateOf(if (original.port == 0) "" else original.port.toString()) }
        var secure by remember(original) { mutableStateOf(original.https) }
        val link = ServiceLink(name.trim(), port.toIntOrNull() ?: 0, secure)
        val address = link.address(target.sshHost)
        val colors = MaterialTheme.colorScheme
        val badPort = port.isNotEmpty() && link.port !in 1..65535
        val duplicate = link in (items - original)
        FormDialog(onDismissRequest = { editing = null }, modifier = Modifier.testTag("service_dialog"),
            title = { PanelTitle(Icons.Default.Link, tr("Pintasan layanan", "Service shortcut"), pal = Pal.Cloud) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(tr("Buka panel yang sudah berjalan di server ini lewat browser HP. Gunakan jaringan lokal atau VPN yang terhubung ke server.",
                    "Open an existing server dashboard in your browser. Connect to the server’s network or VPN first."), color = colors.onSurfaceVariant)
                OutlinedTextField(name, { name = it.take(48) }, modifier = Modifier.fillMaxWidth().testTag("service_name"),
                    shape = FieldShape, singleLine = true, label = { Text(tr("Nama", "Name")) },
                    placeholder = { Text(tr("Contoh: AdGuard Home", "Example: AdGuard Home")) })
                OutlinedTextField(port, { port = it.filter(Char::isDigit).take(5) }, modifier = Modifier.fillMaxWidth().testTag("service_port"),
                    shape = FieldShape, singleLine = true, label = { Text("Port") }, placeholder = { Text(tr("Contoh: 3000", "Example: 3000")) },
                    isError = badPort, keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (https in listOf(false, true)) {
                        val chosen = https == secure
                        Surface(onClick = { secure = https }, shape = FieldShape,
                            color = if (chosen) colors.primaryContainer else colors.background,
                            contentColor = if (chosen) colors.primary else colors.onSurfaceVariant,
                            modifier = Modifier.weight(1f).springPress().semantics { selected = chosen }) {
                            Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                                if (chosen) Icon(Icons.Default.CheckCircle, null, Modifier.size(18.dp), tint = com.example.ui.components.Mint)
                                Text(if (https) "HTTPS" else "HTTP", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                Surface(shape = FieldShape, color = colors.background) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(20.dp), tint = colors.primary)
                        Column(Modifier.weight(1f)) {
                            Text(if (address == null) tr("Server", "Server") else tr("Alamat di browser", "Browser address"),
                                style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                            Text(address ?: target.sshHost, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                val error = when {
                    badPort -> tr("Masukkan port 1–65535.", "Enter a port from 1 to 65535.")
                    port.isNotEmpty() && address == null -> tr("Periksa alamat server.", "Check the server address.")
                    duplicate -> tr("Pintasan ini sudah ada.", "This shortcut already exists.")
                    else -> null
                }
                if (error != null) Text(error, color = colors.error, style = MaterialTheme.typography.bodySmall)
                if (original in items) TextButton(enabled = !saving, onClick = { save(items - original) }) {
                    Text(tr("Hapus pintasan", "Remove shortcut"), color = MaterialTheme.colorScheme.error)
                }
            } }, confirmButton = {
                Button(shape = FieldShape, enabled = !saving && link.name.isNotBlank() && address != null && !duplicate,
                    onClick = { save(if (original in items) items.map { if (it == original) link else it } else items + link) }) {
                    Text(tr("Simpan", "Save"))
                }
            }, dismissButton = { TextButton(onClick = { editing = null }) { Text(tr("Batal", "Cancel")) } })
    }
}

/** One finished read of the stored history. */
private data class HistoryView(
    val range: HistoryRange = HistoryRange.HOUR,
    val now: Long? = null,
    val samples: List<MetricSample> = emptyList(),
    val stored: Boolean = false
)
