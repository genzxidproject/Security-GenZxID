package com.example.ui.terminal

import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.ssh.SshTerminalSession
import com.example.data.ssh.TerminalConnectionState
import com.example.ui.components.*
import com.example.ui.i18n.tr

@Composable
internal fun DisconnectSshDialog(cancel: () -> Unit, disconnect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    val policy = com.example.data.ssh.SshBackgroundPolicy
    var quick by remember { mutableStateOf(policy.quickDisconnect(context)) }
    androidx.compose.ui.window.Dialog(onDismissRequest = cancel,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.padding(18.dp).widthIn(max = 400.dp).fillMaxWidth().testTag("disconnect_panel"),
            shape = PanelShape, color = colors.surface) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CompanionArt(Pal.Terminal, Modifier.size(60.dp))
                    Text(tr("Putuskan semua sesi SSH?", "Disconnect all SSH sessions?"),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Text(tr("Semua koneksi SSH dan percobaan sambung ulang akan berhenti. Aplikasi tidak akan menutup sesi tmux atau terminal HP.",
                    "All SSH connections and retries will stop. The app won’t close tmux sessions or local terminals."),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Row(Modifier.fillMaxWidth().testTag("disconnect_remember").toggleable(quick,
                    role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = { quick = it }).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(checked = quick, onCheckedChange = null)
                    Text(tr("Lain kali, langsung putuskan dari notifikasi saat HP tidak terkunci",
                        "Next time, disconnect from the notification without confirmation when unlocked"),
                        style = MaterialTheme.typography.bodyMedium)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val button = Modifier.weight(1f).heightIn(min = 50.dp)
                    val padding = PaddingValues(6.dp)
                    FilledTonalButton(cancel, button, shape = FieldShape, contentPadding = padding) {
                        Text(tr("Batal", "Cancel"), fontWeight = FontWeight.SemiBold)
                    }
                    Button({
                        if (quick != policy.quickDisconnect(context)) policy.setQuickDisconnect(context, quick)
                        disconnect()
                    }, button.testTag("confirm_disconnect_ssh"), shape = FieldShape,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                        contentPadding = padding) {
                        Icon(Icons.Default.LinkOff, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("Putuskan", "Disconnect"), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

internal sealed interface TerminalSheet {
    data object Menu : TerminalSheet
    data object Sessions : TerminalSheet
    data object Shortcuts : TerminalSheet
    data class Action(val sessionId: String, val close: Boolean, val fromPanel: Boolean = false) : TerminalSheet
}

@Composable
internal fun SessionPanel(sessions: List<SshTerminalSession>, current: SshTerminalSession,
    onSelect: (String) -> Unit, onAction: (TerminalSheet.Action) -> Unit, onAdd: () -> Unit,
    onEndTmux: ((SshTerminalSession) -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
        .padding(bottom = 16.dp).testTag("session_panel"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            CompanionArt(Pal.Terminal, Modifier.size(36.dp), current.id)
            Spacer(Modifier.width(10.dp))
            Text(tr("Sesi terminal", "Terminal sessions"), Modifier.weight(1f), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = ShellInk)
            Text("${sessions.size} / 5", Modifier.background(ShellKey, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 5.dp),
                color = ShellMuted, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
        }
        sessions.forEachIndexed { index, item ->
            key(item.id) { SessionRow(item, index, item.id == current.id, onSelect, onAction, onEndTmux) }
        }
        val canAdd = sessions.size < 5
        Button(onClick = onAdd, enabled = canAdd, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = FieldShape) {
            if (canAdd) {
                Icon(Icons.Default.Add, null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(if (canAdd) tr("Tambah sesi", "Add session") else tr("Maksimal lima sesi", "Maximum five sessions"), fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun ShortcutPanel(shortcuts: List<TerminalShortcut>, extra: Boolean, onSave: (List<TerminalShortcut>) -> Unit, onCancel: () -> Unit) {
    var draft by remember(shortcuts) { mutableStateOf(shortcuts) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)
        .padding(bottom = 16.dp).testTag("shortcut_panel"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CompanionArt(Pal.Terminal, Modifier.size(36.dp), "shortcuts")
            Text(tr("Atur pintasan", "Edit shortcuts"), fontSize = 21.sp, fontWeight = FontWeight.Bold, color = ShellInk)
        }
        ShortcutEditor(draft, extra, onReorder = { draft = it }, onCancel = onCancel, onSave = { onSave(draft) })
    }
}

@Composable
private fun SessionRow(item: SshTerminalSession, index: Int, active: Boolean,
                       onSelect: (String) -> Unit, onAction: (TerminalSheet.Action) -> Unit,
                       onEndTmux: ((SshTerminalSession) -> Unit)?) {
    val title by item.title.collectAsState()
    val connection by item.connectionState.collectAsState()
    val detail = when (val state = connection) {
        is TerminalConnectionState.Connected -> if (item.isLocal) tr("Terminal HP", "Device terminal") else "${state.user}@${state.host}"
        TerminalConnectionState.Connecting -> tr("Menghubungkan…", "Connecting…")
        is TerminalConnectionState.Error -> tr("Koneksi gagal", "Connection failed")
        TerminalConnectionState.Disconnected -> if (item.isLocal) tr("Shell HP ditutup", "Device shell closed") else tr("Terputus", "Disconnected")
    }
    Row(Modifier.fillMaxWidth().clip(FieldShape).background(if (active) ShellSelected else ShellCanvas)
        .padding(end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 72.dp).clickable { onSelect(item.id) }.semantics { selected = active }
            .testTag("pick_session_$index").padding(start = 14.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MiniArt(if (item.isLocal) R.drawable.pal_keyboard else R.drawable.pal_server_mini, size = 30)
            Column(Modifier.weight(1f)) {
                Text(title, color = ShellInk, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (item.usesTmux) "tmux · $detail" else detail, color = ShellMuted, fontSize = 12.sp, lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (active) Icon(Icons.Default.CheckCircle, tr("Sesi aktif", "Active session"), tint = ShellAccent, modifier = Modifier.size(20.dp))
        }
        if (item.tmuxTarget != null && onEndTmux != null) {
            IconButton({ onEndTmux(item) }, Modifier.testTag("end_tmux_tab_$index")) {
                MiniArt(R.drawable.pal_trash, tr("Akhiri $title di server", "End $title on server"), size = 26)
            }
        }
        Box {
            var expanded by remember { mutableStateOf(false) }
            IconButton({ expanded = true }, Modifier.testTag("session_options_$index")) {
                Icon(Icons.Default.MoreHoriz, tr("Opsi sesi $title", "Options for $title"), tint = ShellInk)
            }
            AppMenu(expanded, { expanded = false }) {
                DropdownMenuItem(text = { Text(tr("Ganti nama sesi", "Rename session")) },
                    leadingIcon = { MiniArt(R.drawable.pal_pencil, size = 24) }, modifier = Modifier.testTag("rename_session"),
                    onClick = { expanded = false; onAction(TerminalSheet.Action(item.id, close = false, fromPanel = true)) })
                if (!item.isLocal && (connection is TerminalConnectionState.Connected || connection is TerminalConnectionState.Connecting)) {
                    DropdownMenuItem(text = { Text(when {
                        connection is TerminalConnectionState.Connecting -> tr("Batalkan koneksi", "Cancel connection")
                        item.usesTmux -> tr("Lepas tmux dan putuskan SSH", "Detach tmux and disconnect SSH")
                        else -> tr("Putuskan SSH", "Disconnect SSH")
                    }) },
                        leadingIcon = { Icon(Icons.Default.LinkOff, null, tint = ShellTheme.error) }, modifier = Modifier.testTag("disconnect_ssh_button"),
                        onClick = { expanded = false; item.disconnect() })
                }
                HorizontalDivider(Modifier.padding(horizontal = 12.dp))
                DropdownMenuItem(text = { Text(if (item.usesTmux) tr("Tutup tab", "Close tab") else tr("Tutup sesi", "Close session"), color = ShellTheme.error) },
                    leadingIcon = { Icon(Icons.Default.Close, null, tint = ShellTheme.error) }, modifier = Modifier.testTag("close_session"),
                    onClick = { expanded = false; onAction(TerminalSheet.Action(item.id, close = true, fromPanel = true)) })
            }
        }
    }
}

@Composable
internal fun SessionActionPanel(target: SshTerminalSession, close: Boolean, onCancel: () -> Unit,
                                onRename: (String) -> Unit, onClose: () -> Unit) {
    val name by target.title.collectAsState()
    var text by remember(target.id) { mutableStateOf(name.take(60)) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 18.dp)
        .testTag(if (close) "close_session_panel" else "rename_session_panel"), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CompanionArt(Pal.Terminal, Modifier.size(48.dp), target.id)
            Column(Modifier.weight(1f)) {
                Text(when {
                    !close -> tr("Ganti nama sesi", "Rename session")
                    target.usesTmux -> tr("Tutup tab “$name”?", "Close tab “$name”?")
                    else -> tr("Tutup sesi “$name”?", "Close session “$name”?")
                },
                    fontWeight = FontWeight.Bold, fontSize = 21.sp, lineHeight = 27.sp, color = ShellInk)
                Text(if (target.isLocal) tr("Terminal HP", "Device terminal") else "SSH", fontSize = 14.sp, color = ShellMuted)
            }
        }
        if (close) {
            Text(if (target.isLocal) tr("Shell di HP akan berhenti dan tab ini akan ditutup. File yang sudah disimpan tetap ada.",
                "This device shell will stop and its tab will close. Saved files will remain.")
                else if (target.usesTmux) tr(
                    "SSH akan terputus. Sesi tmux tetap di server. Pilih host yang sama dengan mode tmux aktif untuk melanjutkan.",
                    "SSH will disconnect. The tmux session stays on the server. Choose the same host with tmux on to resume.")
                else tr("Tab ditutup dan SSH diputus. Proses shell bisa berhenti. Sambung ulang membuka shell baru.",
                    "This closes the tab and disconnects SSH. Shell processes may stop. Reconnecting opens a new shell."),
                color = ShellMuted, fontSize = 15.sp, lineHeight = 22.sp)
        } else {
            OutlinedTextField(text, { text = it.take(60) }, singleLine = true, shape = FieldShape,
                modifier = Modifier.fillMaxWidth().testTag("session_name"), label = { Text(tr("Nama sesi", "Session name")) },
                trailingIcon = {
                    if (text.isNotEmpty()) IconButton({ text = "" }) {
                        Icon(Icons.Default.Cancel, tr("Kosongkan nama", "Clear name"), tint = ShellMuted)
                    }
                }, colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = ShellCanvas, unfocusedContainerColor = ShellCanvas,
                    focusedBorderColor = ShellAccent, unfocusedBorderColor = ShellKey, focusedTextColor = ShellInk, unfocusedTextColor = ShellInk))
        }
        SessionButtons(onCancel, onConfirm = { if (close) onClose() else onRename(text.trim()) },
            enabled = close || text.isNotBlank(), close = close, detach = target.usesTmux)
    }
}

@Composable
internal fun SessionButtons(onCancel: () -> Unit, onConfirm: () -> Unit, enabled: Boolean = true, close: Boolean = false, detach: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val button = Modifier.weight(1f).heightIn(min = 50.dp)
        val padding = PaddingValues(horizontal = 8.dp, vertical = 10.dp)
        Button(onCancel, button, shape = FieldShape, contentPadding = padding,
            colors = ButtonDefaults.buttonColors(containerColor = ShellKey, contentColor = ShellInk)) {
            Text(tr("Batal", "Cancel"), fontWeight = FontWeight.SemiBold)
        }
        Button(onConfirm, button.testTag("confirm_session_action"), enabled = enabled, shape = FieldShape, contentPadding = padding,
            colors = ButtonDefaults.buttonColors(containerColor = if (close) ShellTheme.error else ShellAccent,
                contentColor = if (close) ShellTheme.onError else ShellCanvas)) {
            Text(when {
                !close -> tr("Simpan", "Save")
                detach -> tr("Tutup tab", "Close tab")
                else -> tr("Tutup sesi", "Close session")
            }, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
internal fun TerminalMenuRow(icon: ImageVector, label: String, modifier: Modifier = Modifier, danger: Boolean = false, onSelect: () -> Unit) {
    val color = if (danger) MaterialTheme.colorScheme.error else ShellInk
    val accent = when {
        danger -> color
        icon == Icons.Default.ClearAll -> ShellTheme.tertiary
        else -> ShellAccent
    }
    Row(modifier.fillMaxWidth().springPress().clip(FieldShape)
        .background(if (danger) color.copy(alpha = .09f) else ShellKey)
        .clickable(onClick = onSelect).heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val art = if (danger) null else when (icon) {
            Icons.Default.Terminal -> R.drawable.pal_terminal
            Icons.Default.Edit -> R.drawable.pal_pencil
            Icons.Default.Tune -> R.drawable.pal_tune
            Icons.Default.ContentCopy -> R.drawable.pal_copy
            Icons.Default.ClearAll -> R.drawable.pal_pocket
            Icons.Default.History -> R.drawable.pal_history
            else -> null
        }
        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
            if (art != null) MiniArt(art, size = 28)
            else Icon(icon, null, tint = accent, modifier = Modifier.size(19.dp))
        }
        Text(label, Modifier.weight(1f), color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (icon == Icons.Default.Terminal || icon == Icons.Default.Edit || icon == Icons.Default.Tune)
            Icon(Icons.Default.ChevronRight, null, tint = ShellMuted, modifier = Modifier.size(18.dp))
    }
}
