package com.example.ui.terminal

import com.example.ui.components.MiniArt
import com.example.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import com.example.ui.components.FixedListDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.data.model.ServerConfig
import com.example.data.ssh.*
import com.example.ui.components.CompanionArt
import com.example.ui.components.Pal
import com.example.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val ServerConfig.address get() = "$sshUser@$sshHost:$sshPort"
internal data class TmuxRemoval(val target: TmuxTarget, val label: String, val localOnly: Boolean)

@Composable
internal fun TmuxPicker(config: ServerConfig, store: TmuxStore, sessions: List<SshTerminalSession>,
    onDismiss: () -> Unit, onSelect: (SshTerminalSession) -> Unit,
    onStart: (TmuxTarget?) -> Unit, onPlain: () -> Unit, onRemoved: (TmuxTarget) -> Unit) {
    var saved by remember(config, store) { mutableStateOf(store.saved(config)) }
    var removal by remember(config) { mutableStateOf<TmuxRemoval?>(null) }
    val request = removal
    if (request != null) {
        ConfirmRemoval(request, config, store, onCancel = { removal = null }, onDone = {
            saved = store.saved(config)
            removal = null
            onRemoved(request.target)
        })
        return
    }
    val canAdd = sessions.size < 5 || sessions.any { it.isNewSession }
    val colors = MaterialTheme.colorScheme
    FixedListDialog(onDismiss) {
        Column(Modifier.fillMaxWidth().testTag("tmux_picker").padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CompanionArt(Pal.Terminal, Modifier.size(48.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("Pilih koneksi", "Choose connection"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(config.address, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            if (!canAdd) Text(tr("Tutup satu tab untuk membuka sesi lain.", "Close a tab to open another session."),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            ConnectionChoice(Pal.Server, tr("SSH biasa", "Plain SSH"),
                tr("Buka shell tanpa tmux", "Open a shell without tmux"), "tmux_plain", canAdd, onPlain)
            ConnectionChoice(Pal.Terminal, tr("Sesi tmux baru", "New tmux session"),
                tr("Bisa dilanjutkan saat SSH putus", "Resume after SSH disconnects"), "tmux_new", canAdd) { onStart(null) }
            if (saved.isNotEmpty()) Text(tr("Sesi tmux tersimpan", "Saved tmux sessions"),
                style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
            saved.forEachIndexed { index, item -> key(item.name) {
                val open = sessions.tmuxTab(config, item)
                val state = open?.connectionState?.collectAsState()?.value
                val running = state is TerminalConnectionState.Connected || state is TerminalConnectionState.Connecting
                val number = index + 1
                val title = open?.title?.collectAsState()?.value ?: tr("Sesi $number", "Session $number")
                val suffix = item.name.takeLast(6)
                val label = "$title · $suffix"
                Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceContainerHigh) {
                    Column {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).clickable(enabled = open != null || canAdd) {
                                if (open == null) onStart(item) else onSelect(open)
                            }.testTag("tmux_resume_${item.name}").padding(horizontal = 10.dp, vertical = 12.dp)) {
                                Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                                Text(if (running) tr("Kembali ke tab · $suffix", "Return to tab · $suffix") else tr("Lanjutkan · $suffix", "Resume · $suffix"),
                                    color = colors.primary, style = MaterialTheme.typography.labelLarge)
                            }
                            IconButton({ removal = TmuxRemoval(item, label, false) }, Modifier.testTag("tmux_end_${item.name}")) {
                                MiniArt(R.drawable.pal_trash, tr("Akhiri $label di server", "End $label on server"), size = 26)
                            }
                        }
                        if (!running) {
                            HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = colors.outlineVariant)
                            TextButton({ removal = TmuxRemoval(item, label, true) }, Modifier.padding(horizontal = 4.dp).testTag("tmux_forget_${item.name}")) {
                                Text(tr("Hapus catatan di HP", "Remove local record"), color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            } }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(tr("Batal", "Cancel")) }
        }
    }
}

@Composable
private fun ConnectionChoice(art: Pal, title: String, detail: String, tag: String, enabled: Boolean, choose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = choose, enabled = enabled, modifier = Modifier.fillMaxWidth().testTag(tag),
        color = colors.surfaceContainerHigh, shape = RoundedCornerShape(18.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CompanionArt(art, Modifier.size(40.dp), greet = false)
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun ConfirmRemoval(request: TmuxRemoval, config: ServerConfig, store: TmuxStore, onCancel: () -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val local = request.localOnly
    AlertDialog(onDismissRequest = { if (!busy) onCancel() }, icon = { CompanionArt(Pal.Terminal, Modifier.size(52.dp), busy) },
        title = { Text(if (local) tr("Hapus catatan di HP?", "Remove local record?")
            else tr("Akhiri sesi di server?", "End session on server?")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${request.label}\n${config.address}", fontWeight = FontWeight.SemiBold)
                Text(if (local) tr("Gunakan jika sesi sudah berakhir. Tab dan pintasan di HP akan hilang. Proses di server tidak disentuh.",
                    "Use this for an expired session. This removes its tab and shortcut from this device. Server processes are untouched.")
                    else tr("Semua jendela di sesi ini akan ditutup. Pekerjaan yang belum disimpan bisa hilang. Sesi lain tetap berjalan.",
                        "All windows in this session will close. Unsaved work may be lost. Other sessions will keep running."))
                if (failed) Text(tr("Belum bisa memastikan sesi berakhir. Catatan tetap disimpan. Cek koneksi dan sesi sebelum mencoba lagi.",
                    "Couldn’t confirm the session ended. Its record is saved. Check the connection and session before retrying."),
                    color = MaterialTheme.colorScheme.error)
            }
        }, confirmButton = {
            TextButton(enabled = !busy, modifier = Modifier.testTag("tmux_confirm_remove"), onClick = {
                if (busy) return@TextButton
                if (local) {
                    store.forget(request.target)
                    onDone()
                } else {
                    busy = true
                    failed = false
                    scope.launch {
                        try { store.endConfirmed(config, request.target) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { failed = true; busy = false; return@launch }
                        onDone()
                    }
                }
            }) {
                Text(when {
                    local -> tr("Hapus catatan", "Remove record")
                    busy -> tr("Mengakhiri…", "Ending…")
                    else -> tr("Akhiri sesi", "End session")
                }, color = MaterialTheme.colorScheme.error)
            }
        }, dismissButton = { TextButton(enabled = !busy, onClick = onCancel) { Text(tr("Batal", "Cancel")) } })
}

@Composable
internal fun TmuxHelp(config: ServerConfig, onDismiss: () -> Unit, onPlain: () -> Unit, onRetry: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, icon = { CompanionArt(Pal.Terminal, Modifier.size(56.dp)) },
        title = { Text(tr("tmux belum tersedia", "tmux unavailable")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(config.address, fontWeight = FontWeight.SemiBold)
                Text(tr("Buka SSH biasa dan cek sistem server. Kalau server ini memakai Debian atau Ubuntu, tinjau lalu jalankan sendiri perintah berikut jika diizinkan.",
                    "Open plain SSH and check the server OS. On Debian or Ubuntu, review and run this command yourself if authorized."))
                Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(16.dp)) {
                    SelectionContainer {
                        Text("sudo apt install tmux", Modifier.fillMaxWidth().padding(12.dp), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                    }
                }
                Text(tr("Untuk sistem lain, tanya admin server. Security GenZxID tidak memasang apa pun.",
                    "For other systems, ask the server admin. Security GenZxID never installs anything."))
            }
        }, confirmButton = { TextButton(onClick = onPlain) { Text(tr("Buka SSH biasa", "Open plain SSH")) } },
        dismissButton = { TextButton(onClick = onRetry) { Text(tr("Cek lagi", "Check again")) } })
}
