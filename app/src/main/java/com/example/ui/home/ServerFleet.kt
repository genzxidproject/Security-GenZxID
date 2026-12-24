package com.example.ui.home

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.fleet.*
import com.example.data.metrics.MetricHistoryStore
import com.example.data.model.ConnectionProfile
import com.example.data.model.ServerConfig
import com.example.data.security.EncryptedStorage
import com.example.data.ssh.SshTerminalManager
import com.example.ui.i18n.tr
import com.example.ui.theme.glassBorder
import com.example.ui.theme.obsidianBackdrop
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The Dashboard row naming the server on screen; it opens the list of saved servers. */
@Composable
internal fun ServerSwitcher(
    manager: SshTerminalManager, vault: EncryptedStorage, store: MetricHistoryStore, shown: ServerConfig,
    onSelect: (ConnectionProfile) -> Unit
) {
    val context = LocalContext.current
    val labels = remember(context) { ServerLabels(context) }
    var open by rememberSaveable { mutableStateOf(false) }
    var changed by remember { mutableIntStateOf(0) }
    var profiles by remember { mutableStateOf(emptyList<ConnectionProfile>()) }
    var readings by remember { mutableStateOf(emptyMap<String, Long>()) }
    LaunchedEffect(vault, shown, open, changed) {
        val loaded = withContext(Dispatchers.IO) {
            val saved = vault.loadProfiles()
            val times = if (!open) emptyMap() else runCatching {
                saved.mapNotNull { profile ->
                    store.lastReading(profile.config.serverId)?.let { profile.id to it }
                }.toMap()
            }.getOrDefault(emptyMap())
            saved to times
        }
        profiles = loaded.first
        readings = loaded.second
    }
    val tabs by manager.sessions.collectAsState()
    val states = tabs.map { tab -> key(tab.id) { tab.connectionState.collectAsState().value } }
    val snapshots = tabs.mapIndexed { index, tab ->
        SessionSnapshot(tab.lastConfig?.takeUnless { tab.isLocal }?.serverId, states[index])
    }
    val activeId = vault.getActiveProfileId()
    val current = profiles.firstOrNull { it.id == activeId && it.config.serverId == shown.serverId }
        ?: profiles.firstOrNull { it.config.serverId == shown.serverId }

    Surface(onClick = { open = true }, modifier = Modifier.fillMaxWidth().testTag("server_switcher"),
        shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = glassBorder()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusDot(fleetStatus(shown, snapshots))
            Text(current?.name ?: shown.serverId, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            Text(tr("Ganti server", "Switch server"), color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
            Icon(Icons.Default.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        }
    }
    if (open) {
        val busy = tr("Semua tab Terminal sedang dipakai. Tutup salah satu dulu.", "All Terminal tabs are busy. Close one first.")
        val servers = remember(profiles, readings, snapshots, changed, current) {
            profiles.map {
                FleetServer(it, labels.favorite(it.id), labels.group(it.id), fleetStatus(it.config, snapshots),
                    readings[it.id], it.id == current?.id)
            }
        }
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            ServerFleetList(servers, onClose = { open = false },
                onSelect = { server ->
                    if (manager.focusServer(server.profile.config)) {
                        open = false
                        onSelect(server.profile)
                    } else Toast.makeText(context, busy, Toast.LENGTH_LONG).show()
                },
                onFavorite = { labels.setFavorite(it.profile.id, !it.favorite); changed++ },
                onGroup = { server, group -> labels.setGroup(server.profile.id, group); changed++ })
        }
    }
}

@Composable
private fun StatusDot(status: FleetStatus) {
    val colors = MaterialTheme.colorScheme
    val color = when (status) {
        FleetStatus.CONNECTED -> colors.primary
        FleetStatus.CONNECTING -> colors.tertiary
        FleetStatus.FAILED -> colors.error
        else -> colors.outline
    }
    Box(Modifier.size(10.dp).background(color, CircleShape))
}

@Composable
private fun statusText(status: FleetStatus) = when (status) {
    FleetStatus.CONNECTED -> tr("Tersambung", "Connected")
    FleetStatus.CONNECTING -> tr("Menghubungkan…", "Connecting…")
    FleetStatus.FAILED -> tr("Koneksi gagal", "Connection failed")
    FleetStatus.DISCONNECTED -> tr("Tidak tersambung", "Not connected")
    FleetStatus.NOT_CONFIGURED -> tr("SSH belum diatur", "SSH not set up")
}

@Composable
private fun groupName(group: ServerGroup) = when (group) {
    ServerGroup.NONE -> tr("Tanpa grup", "No group")
    ServerGroup.PRODUCTION -> tr("Produksi", "Production")
    ServerGroup.STAGING -> "Staging"
}

@Composable
internal fun ServerFleetList(
    servers: List<FleetServer>, onClose: () -> Unit, onSelect: (FleetServer) -> Unit,
    onFavorite: (FleetServer) -> Unit, onGroup: (FleetServer, ServerGroup) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(FleetFilter.ALL) }
    val shown = filterFleet(servers, query, filter)
    Column(Modifier.fillMaxSize().obsidianBackdrop().safeDrawingPadding().padding(horizontal = 16.dp).testTag("server_fleet"),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Server saya", "My servers"), color = colors.onBackground, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                val connected = servers.count { it.status == FleetStatus.CONNECTED }
                Text(tr("${servers.size} profil · $connected tersambung", "${servers.size} profiles · $connected connected"),
                    color = colors.onSurfaceVariant, fontSize = 12.sp)
            }
            IconButton(onClose, Modifier.testTag("fleet_close")) {
                Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = colors.onBackground)
            }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().testTag("fleet_search"), singleLine = true,
            shape = RoundedCornerShape(14.dp), leadingIcon = { Icon(Icons.Outlined.Search, null) },
            label = { Text(tr("Cari nama atau host", "Search name or host")) })
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (option in FleetFilter.entries) FilterChip(selected = filter == option, onClick = { filter = option },
                modifier = Modifier.testTag("fleet_filter_${option.name.lowercase()}"),
                label = {
                    Text(when (option) {
                        FleetFilter.ALL -> tr("Semua", "All")
                        FleetFilter.FAVORITE -> tr("Favorit", "Favorites")
                        FleetFilter.PRODUCTION -> groupName(ServerGroup.PRODUCTION)
                        FleetFilter.STAGING -> groupName(ServerGroup.STAGING)
                    })
                })
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp),
            contentPadding = PaddingValues(bottom = 16.dp)) {
            if (shown.isEmpty()) item {
                Text(tr("Tidak ada server yang cocok.", "No matching servers."), color = colors.onSurfaceVariant)
            }
            items(shown, key = { it.profile.id }) { server ->
                FleetRow(server, onSelect, onFavorite, onGroup)
            }
            item {
                Text(tr("Status hanya dari sesi Terminal yang dibuka aplikasi. Peringatan server juga dapat mengecek port profil aktif tiap jam; hasilnya ada di riwayat peringatan.",
                    "Status comes only from Terminal sessions the app has open. Server alerts can also check the active profile's port hourly; see the alert history."),
                    color = colors.onSurfaceVariant, fontSize = 11.sp, lineHeight = 15.sp)
            }
        }
    }
}

@Composable
private fun FleetRow(server: FleetServer, onSelect: (FleetServer) -> Unit, onFavorite: (FleetServer) -> Unit,
                     onGroup: (FleetServer, ServerGroup) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val id = server.profile.id
    Surface(Modifier.fillMaxWidth().testTag("fleet_server_$id"), shape = RoundedCornerShape(18.dp), color = colors.surface,
        border = glassBorder()) {
        Row(Modifier.clickable { onSelect(server) }.padding(start = 14.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatusDot(server.status)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(server.profile.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(groupName(server.group), statusText(server.status),
                    tr("Dipilih", "Selected").takeIf { server.selected }).joinToString(" · "), fontSize = 12.sp)
                if (server.status != FleetStatus.NOT_CONFIGURED) Text(server.profile.config.serverId, fontSize = 11.sp,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(server.lastReading?.let {
                    val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))
                    tr("Metrik terakhir $time", "Last metrics $time")
                } ?: tr("Belum ada metrik tersimpan", "No stored metrics"), color = colors.onSurfaceVariant, fontSize = 11.sp)
            }
            IconButton({ onFavorite(server) }, Modifier.testTag("fleet_favorite_$id")) {
                Icon(if (server.favorite) Icons.Default.Star else Icons.Outlined.StarBorder,
                    if (server.favorite) tr("Hapus dari favorit", "Remove favorite") else tr("Jadikan favorit", "Add favorite"),
                    tint = if (server.favorite) colors.primary else colors.onSurfaceVariant)
            }
            Box {
                IconButton({ menu = true }, Modifier.testTag("fleet_group_$id")) {
                    Icon(Icons.Default.MoreVert, tr("Atur grup", "Set group"))
                }
                DropdownMenu(menu, { menu = false }) {
                    for (group in ServerGroup.entries) DropdownMenuItem(text = { Text(groupName(group)) },
                        modifier = Modifier.testTag("fleet_set_${group.name.lowercase()}"),
                        onClick = { menu = false; onGroup(server, group) })
                }
            }
        }
    }
}
