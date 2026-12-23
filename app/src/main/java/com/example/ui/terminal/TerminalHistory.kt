package com.example.ui.terminal

import com.example.ui.components.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.CustomSnippet
import com.example.data.ssh.SshTerminalSession
import com.example.data.ssh.TerminalEngine
import com.example.ui.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Match only known, complete commands already echoed at a prompt. Never collect raw input,
// arbitrary arguments, hidden password prompts or output from a full-screen editor.
private val commonCommands = listOf("ls", "ls -l", "ls -la", "ls -a", "pwd", "cd ..", "whoami", "date",
    "uptime", "uname -a", "free -h", "df -h", "top", "htop", "docker ps", "docker ps -a", "docker stats",
    "docker compose ps", "docker images", "systemctl status", "tailscale status", "git status")
    .map { CustomSnippet(id = "builtin:$it", name = it, command = it) }
private val prompt = Regex("""^(?:(?:[\w.-]+@[\w.-]+(?::[^\r\n]*)?)?[$#%] |[\w.-]+@[\w.-]+ +(?:~|/)[\w./-]* +[➜➔➤❯→] +)(.+)$""")

internal fun recentCommands(engine: TerminalEngine, saved: List<CustomSnippet>, ids: List<String>): List<CustomSnippet> {
    val known = (commonCommands + saved).associateBy { it.command }
    val inserted = ids.mapNotNull { id -> saved.find { it.id == id } }
    val echoed = synchronized(engine.lock) {
        val terminal = engine.emulator
        val screen = terminal.screen
        val found = linkedSetOf<CustomSnippet>()
        if (!terminal.isAlternateBufferActive) {
            val oldest = -screen.activeTranscriptRows
            for (row in terminal.cursorRow - 1 downTo maxOf(oldest, terminal.cursorRow - 180)) {
                if (screen.getLineWrap(row) || (row > oldest && screen.getLineWrap(row - 1))) continue
                val line = screen.getSelectedText(0, row, terminal.mColumns - 1, row)
                val text = prompt.matchEntire(line)?.groupValues?.get(1) ?: continue
                known[text]?.let { found.add(it) }
                if (found.size == 12) break
            }
        }
        found
    }
    return (inserted + echoed).distinctBy { it.command }.take(12)
}

@Composable
internal fun TerminalHistory(session: SshTerminalSession, saved: List<CustomSnippet>, review: (CustomSnippet) -> Unit,
                             onPrevious: () -> Unit, onNext: () -> Unit, onBrowse: () -> Unit) {
    val ids by session.recentSnippetIds.collectAsState()
    var recent by remember(session) { mutableStateOf<List<CustomSnippet>?>(null) }
    LaunchedEffect(session, saved, ids) {
        recent = withContext(Dispatchers.Default) { recentCommands(session.engine, saved, ids) }
    }
    LazyColumn(Modifier.fillMaxSize().testTag("terminal_recents"), contentPadding = PaddingValues(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CompanionArt(Pal.Terminal, Modifier.size(48.dp), session.id)
                Text(tr("Terakhir dipakai", "Recent commands"), Modifier.weight(1f), color = ShellInk,
                    fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
                TextButton(onClick = onBrowse) { Text(tr("Pintasan", "Snippets")) }
            }
            if (!recent.isNullOrEmpty()) Text(tr("Ketuk perintah untuk meninjau sebelum disisipkan.",
                "Tap a command to review before inserting."), color = ShellMuted, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (recent?.isEmpty() == true) item {
            Column(Modifier.fillMaxWidth().background(ShellKey, FieldShape).padding(16.dp).testTag("recent_empty"),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("Belum ada perintah yang dikenali", "No recognized commands yet"), color = ShellInk, fontWeight = FontWeight.SemiBold)
                Text(tr("Coba jalankan ls atau pilih pintasan. Hanya perintah umum dan pintasan sesi ini yang muncul di sini.",
                    "Try running ls or choose a snippet. Only common commands and this session’s snippets appear here."),
                    color = ShellMuted, fontSize = 13.sp, lineHeight = 19.sp)
            }
        }
        items(recent.orEmpty(), key = { it.id }) { snippet ->
            CommandRow(snippet, review) { Icon(Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = ShellMuted) }
        }
        if (session.lastConfig != null || session.isLocal) item {
            Text(tr("Riwayat shell", "Shell history"), color = ShellInk, modifier = Modifier.padding(vertical = 8.dp), fontWeight = FontWeight.SemiBold)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onPrevious, Modifier.weight(1f).heightIn(min = 48.dp).springPress(), shape = FieldShape,
                    contentPadding = PaddingValues(6.dp)) { Text(tr("↑ Sebelumnya", "↑ Previous")) }
                FilledTonalButton(onNext, Modifier.weight(1f).heightIn(min = 48.dp).springPress(), shape = FieldShape,
                    contentPadding = PaddingValues(6.dp)) { Text(tr("↓ Berikutnya", "↓ Next")) }
            }
        }
    }
}
