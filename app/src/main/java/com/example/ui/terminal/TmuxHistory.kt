package com.example.ui.terminal

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.preferences.AppPreferences
import com.example.data.preferences.TerminalPalette
import com.example.ui.i18n.tr
import kotlinx.coroutines.CancellationException

@Composable
internal fun TmuxHistory(preferences: AppPreferences, offset: Int, load: suspend () -> List<String>, close: () -> Unit) {
    val palette = TerminalPalette.from(preferences.terminalPalette)
    val size = preferences.terminalFontSize
    var attempt by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<String>?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(attempt) {
        failed = false
        try { rows = load() }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
    }
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("tmux_history"), color = Color(palette.background), contentColor = Color(palette.ink)) {
            Column(Modifier.safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Riwayat tmux", "tmux history"), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(close, Modifier.testTag("tmux_history_close")) {
                        Text(tr("Ke terminal", "Back to terminal"), color = Color(palette.cursor))
                    }
                }
                HorizontalDivider(color = Color(palette.ink).copy(alpha = .16f))
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val lines = rows
                    when {
                        failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(tr("Riwayat belum bisa dibaca.", "Couldn’t load history."))
                            TextButton({ attempt++ }) { Text(tr("Coba lagi", "Retry"), color = Color(palette.cursor)) }
                        }
                        lines == null -> CircularProgressIndicator(color = Color(palette.cursor))
                        lines.isEmpty() || (lines.size == 1 && lines.first().isBlank()) -> Text(tr("Belum ada riwayat.", "No history yet."))
                        else -> {
                            val scroll = rememberLazyListState(initialFirstVisibleItemIndex = minOf(offset, lines.lastIndex))
                            SelectionContainer {
                                LazyColumn(Modifier.fillMaxSize().testTag("tmux_lines"), state = scroll, reverseLayout = true,
                                    contentPadding = PaddingValues(10.dp)) {
                                    items(lines.size) { i ->
                                        Text(lines[i], fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = (size + 4).sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
