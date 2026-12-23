package com.example.ui.terminal

import com.example.ui.components.*
import com.example.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ConnectionProfile
import com.example.data.model.ServerConfig
import com.example.data.ssh.TerminalEngine
import com.example.data.ssh.SshTerminalSession
import com.example.data.ssh.TerminalConnectionState
import com.example.ui.i18n.tr
import com.example.ui.theme.DarkColorScheme

internal val ShellCanvas = Color(TerminalEngine.BACKGROUND)
internal val ShellPanel = Color(0xFF192234)
internal val ShellKey = Color(0xFF253047)
internal val ShellInk = Color(TerminalEngine.FOREGROUND)
internal val ShellMuted = Color(0xFFA8B5CC)
internal val ShellAccent = Color(TerminalEngine.ACCENT)
internal val ShellSelected = DarkColorScheme.primaryContainer
// App chrome shares the main dark scheme; the terminal canvas and keys keep their own palette.
internal val ShellTheme = DarkColorScheme

@Composable
private fun HostRow(icon: ImageVector, name: String, detail: String, tag: String, primary: Boolean = false,
                    mascot: Pal? = null, onFiles: (() -> Unit)? = null, onTmux: (() -> Unit)? = null, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val resume = tag == "resume_terminal"
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (primary) colors.primaryContainer else colors.surface)
        .clickable(onClick = onClick).testTag(tag).padding(start = 12.dp, end = 6.dp).heightIn(min = if (resume) 96.dp else 64.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (mascot != null) CompanionArt(mascot, Modifier.size(48.dp), greet = primary || tag == "connect_ssh_button")
        else if (icon == Icons.Default.Terminal) CompanionArt(Pal.Terminal, Modifier.size(if (resume) 72.dp else 52.dp))
        else if (icon == Icons.Default.Add) MiniArt(R.drawable.pal_plus, size = 40)
        else Box(Modifier.size(40.dp).background(colors.primaryContainer, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = colors.primary, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(name, color = MaterialTheme.colorScheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotBlank()) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (resume) Icon(Icons.Default.ChevronRight, null, tint = colors.onPrimaryContainer)
        if (onFiles != null || onTmux != null) Box {
            var open by remember { mutableStateOf(false) }
            IconButton({ open = true }, Modifier.testTag("host_options")) { Icon(Icons.Default.MoreHoriz, tr("Opsi koneksi", "Connection options"), tint = MaterialTheme.colorScheme.primary) }
            if (open) com.example.ui.components.AppMenu(true, { open = false }) {
                DropdownMenuItem(text = { Text(tr("Hubungkan SSH", "Connect SSH")) }, leadingIcon = { CompanionArt(Pal.Terminal, Modifier.size(42.dp)) },
                    trailingIcon = { Icon(Icons.Default.ChevronRight, null) }, onClick = { open = false; onClick() })
                HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                if (onTmux != null) DropdownMenuItem(modifier = Modifier.testTag("host_manage_tmux"),
                    text = { Text(tr("Kelola tmux", "Manage tmux")) }, leadingIcon = { MiniArt(R.drawable.pal_terminal, size = 42) },
                    onClick = { open = false; onTmux() })
                if (onFiles != null) DropdownMenuItem(modifier = Modifier.testTag("host_open_sftp"), text = { Text(tr("Buka SFTP", "Open SFTP")) }, leadingIcon = { CompanionArt(Pal.MiniFolder, Modifier.size(42.dp)) },
                    trailingIcon = { Icon(Icons.Default.ChevronRight, null) }, onClick = { open = false; onFiles() })
            }
        }
    }
}

@Composable
internal fun HostLibrary(profiles: List<ConnectionProfile>, config: ServerConfig, creating: Boolean,
    resume: SshTerminalSession?, canAdd: Boolean, recentIds: List<String>, onResume: () -> Unit, onDismiss: () -> Unit,
    onConnect: (ConnectionProfile) -> Unit, onConfigure: () -> Unit, onLocal: () -> Unit,
    onSettings: () -> Unit, onFiles: (() -> Unit)?, onTmux: ((ConnectionProfile) -> Unit)? = null) {
    var query by remember { mutableStateOf("") }
    var alphabetical by remember { mutableStateOf(false) }
    val hosts = remember(profiles, config) {
        val saved = profiles.filter { it.config.isSshConfigured }
        if (!config.isSshConfigured) saved else {
            val current = saved.firstOrNull { it.config == config } ?: ConnectionProfile("active", config.sshHost, config)
            listOf(current) + saved.filterNot { it.id == current.id }
        }
    }
    val filtered = remember(hosts, query, alphabetical) {
        val needle = query.trim()
        hosts.filter { it.name.contains(needle, true) || "${it.config.sshUser}@${it.config.sshHost}:${it.config.sshPort}".contains(needle, true) }
            .let { if (alphabetical) it.sortedBy { host -> host.name.lowercase() } else it }
    }
    val recent = if (alphabetical || query.isNotBlank()) emptyList() else recentIds.mapNotNull { id -> filtered.find { it.id == id } }
    val others = filtered - recent.toSet()
    val content: @Composable () -> Unit = {
        HostListFrame(creating) {
            Row(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(if (creating) onDismiss else onSettings) {
                    if (creating) Icon(Icons.Default.Close, tr("Batal", "Cancel"), tint = MaterialTheme.colorScheme.onSurface)
                    else MiniArt(R.drawable.pal_tune, tr("Pengaturan terminal", "Terminal settings"))
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(if (creating) tr("Koneksi baru", "New connection") else "Terminal", color = MaterialTheme.colorScheme.onSurface, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                }
                if (hosts.size > 1 && canAdd) IconButton({ alphabetical = !alphabetical }, modifier = Modifier.semantics { selected = alphabetical }) {
                    Box(Modifier.size(40.dp).background(if (alphabetical) MaterialTheme.colorScheme.primaryContainer else Color.Transparent, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                        MiniArt(R.drawable.pal_sort, tr("Urutkan A–Z", "Sort A–Z"))
                    }
                } else Spacer(Modifier.size(48.dp))
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)) {
                if (hosts.isNotEmpty() && canAdd) item {
                    TextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp).testTag("host_search"),
                        shape = RoundedCornerShape(28.dp), leadingIcon = { MiniArt(R.drawable.pal_search) },
                        placeholder = { Text(tr("Cari host atau user@alamat", "Search hosts or user@address"), fontSize = 14.sp) },
                        trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Default.Close, tr("Kosongkan", "Clear")) } },
                        colors = TextFieldDefaults.colors(focusedContainerColor = MaterialTheme.colorScheme.surface, unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent))
                }
                if (resume != null) item {
                    val title by resume.title.collectAsState()
                    HostRow(Icons.Default.Terminal, tr("Kembali ke sesi", "Return to session"), title, "resume_terminal", true, onClick = onResume)
                }
                if (resume == null || creating) {
                    item { HostRow(Icons.Default.Add, tr("Tambah host SSH", "Add SSH host"), if (hosts.isEmpty()) tr("Simpan koneksi pertama", "Save your first connection") else "",
                        "configure_terminal_host", hosts.isEmpty(), onClick = onConfigure) }
                    item { HostRow(Icons.Default.Terminal, tr("Terminal HP", "Device terminal"), tr("Shell Android · tanpa root", "Android shell · no root"),
                        if (creating) "new_local_session" else "local_session", onClick = onLocal) }
                }
                if (hosts.isEmpty() && resume == null) item {
                    Text(tr("Terminal HP menjalankan perintah asli dengan izin aplikasi. Gunakan SSH untuk mengakses server.", "Device commands run with app permissions. Use SSH for a remote server."),
                        modifier = Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                if (resume != null && canAdd) item {
                    HostRow(Icons.Default.Add, tr("Koneksi baru", "New connection"), "", "browse_new_session", onClick = onConfigure)
                }
                if (hosts.isNotEmpty() && filtered.isEmpty()) item { Text(tr("Host tidak ditemukan.", "No matching host."), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                if (onTmux != null && hosts.isNotEmpty()) item {
                    Text(tr("Pilih host, lalu tentukan SSH biasa atau tmux.",
                        "Choose a host, then pick plain SSH or tmux."),
                        Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (canAdd || onTmux != null) for (group in listOf(recent, others)) {
                    if (group.isEmpty()) continue
                    item { Text(if (group === recent) tr("Terakhir terhubung", "Recent connections") else tr("Host tersimpan", "Saved hosts"),
                        Modifier.padding(top = 7.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface) }
                    // Rebind the row and its menu when a Settings change reorders saved hosts.
                    // Only opaque profile IDs belong in lazy-list keys.
                    val activeId = hosts.first().id
                    items(group, key = { "${activeId.length}:$activeId:${it.id}" }) { profile ->
                        val target = profile.config
                        HostRow(Icons.Default.Dns, profile.name, "${target.sshUser}@${target.sshHost}:${target.sshPort}",
                            if (!creating && profile == hosts.first()) "connect_ssh_button" else "host_${profile.id}",
                            mascot = profile.mascot.art, onFiles = if (target == config) onFiles else null,
                            onTmux = onTmux?.let { manage -> { manage(profile) } }) { onConnect(profile) }
                    }
                }
            }
        }
    }
    if (!creating) content() else androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(Modifier.padding(16.dp).imePadding().widthIn(max = 480.dp).fillMaxWidth()
            .heightIn(max = 560.dp).testTag("new_connection_popup"),
            color = MaterialTheme.colorScheme.background, shape = com.example.ui.components.PanelShape) { content() }
    }
}

@Composable
private fun HostListFrame(creating: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val size = if (creating) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
    Column(size.background(MaterialTheme.colorScheme.background).testTag("host_library"), content = content)
}

@Composable
internal fun SessionRail(sessions: List<SshTerminalSession>, current: SshTerminalSession, onBack: () -> Unit,
    onPick: () -> Unit, onSelect: (Int) -> Unit, onClose: () -> Unit, onNew: () -> Unit,
    tools: Boolean, onToggle: () -> Unit) {
    val scroll = rememberLazyListState()
    LaunchedEffect(current.id, sessions.size) { scroll.scrollToItem(sessions.indexOf(current).coerceAtLeast(0)) }
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RailButton(Icons.Default.ChevronLeft, tr("Daftar koneksi", "Connections"), "terminal_back", onBack)
        BoxWithConstraints(Modifier.weight(1f)) {
            // Keep a complete neighbouring label visible instead of the blank tail of a tab.
            val available = maxWidth - 6.dp
            val selectedWidth = if (sessions.size == 1) maxWidth else (available * .58f).coerceAtMost(192.dp)
            val otherWidth = (available - selectedWidth).coerceAtMost(156.dp)
            LazyRow(state = scroll, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(sessions, key = { it.id }) { item ->
                    val title by item.title.collectAsState()
                    val state by item.connectionState.collectAsState()
                    val active = item == current
                    val tint = when (state) {
                        is TerminalConnectionState.Connected -> if (active) ShellAccent else ShellMuted
                        is TerminalConnectionState.Connecting -> Color(0xFFFFCF86)
                        is TerminalConnectionState.Error -> MaterialTheme.colorScheme.error
                        else -> ShellMuted
                    }
                    val tabWidth = if (active) selectedWidth else otherWidth
                    Row(Modifier.width(tabWidth).height(48.dp).padding(vertical = 6.dp).clip(RoundedCornerShape(12.dp))
                        .background(if (active) ShellSelected else ShellKey).clickable { if (active) onPick() else onSelect(sessions.indexOf(item)) }
                        .semantics { selected = active }.testTag(if (active) "terminal_session_picker" else "session_${item.id}")
                        .padding(start = if (tabWidth >= 116.dp) 10.dp else 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (active && tabWidth >= 92.dp) CompanionArt(Pal.Terminal, Modifier.size(28.dp), current.id)
                        else if (tabWidth >= 116.dp) Icon(if (item.lastConfig == null) Icons.Default.Terminal else Icons.Default.Dns, null, tint = tint, modifier = Modifier.size(16.dp))
                        Text(title, Modifier.weight(1f).padding(horizontal = 6.dp), fontWeight = FontWeight.SemiBold, color = if (active) ShellAccent else ShellInk,
                            fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (active) IconButton(onClose, Modifier.size(36.dp).testTag("rail_close")) {
                            Icon(Icons.Default.Close, tr("Tutup sesi aktif", "Close active session"), tint = ShellTheme.error, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
        if (sessions.size < 5) RailButton(Icons.Default.Add, tr("Sesi baru", "New session"), "new_terminal_session", onNew)
        RailButton(if (tools) Icons.Default.Keyboard else Icons.Default.GridView,
            if (tools) tr("Buka keyboard", "Open keyboard") else tr("Alat terminal", "Terminal tools"),
            if (tools) "terminal_keyboard" else "terminal_keypad", onToggle)
    }
}

@Composable
private fun RailButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick, Modifier.testTag(tag)) {
        Box(Modifier.size(36.dp).background(ShellKey, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            val ink = when (tag) {
                "new_terminal_session" -> Mint
                "terminal_keyboard", "terminal_keypad" -> Lilac
                else -> ShellAccent
            }
            Icon(icon, label, tint = ink, modifier = Modifier.size(21.dp))
        }
    }
}
