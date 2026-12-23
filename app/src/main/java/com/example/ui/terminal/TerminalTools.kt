package com.example.ui.terminal

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.i18n.tr
import com.example.ui.theme.TerminalFont

@Composable
internal fun SelectionActions(anchor: SelectionAnchor, onCopy: () -> Unit, onPaste: () -> Unit, onAll: () -> Unit) {
    // Place in canvas coordinates. Never resize the PTY or steal focus from the Android keyboard.
    Surface(Modifier.layout { measurable, constraints ->
        val margin = 8.dp.roundToPx()
        val gap = 26.dp.roundToPx()
        val popup = measurable.measure(constraints.copy(maxWidth = (constraints.maxWidth - margin * 2).coerceAtLeast(0)))
        val maxX = (constraints.maxWidth - popup.width - margin).coerceAtLeast(0)
        val maxY = (constraints.maxHeight - popup.height - margin).coerceAtLeast(0)
        val x = anchor.left.coerceIn(minOf(margin, maxX), maxX)
        val below = anchor.bottom + gap
        val above = anchor.top - gap - popup.height
        val y = when {
            below <= maxY -> below
            above >= margin -> above
            else -> maxY
        }.coerceIn(0, maxY)
        layout(constraints.maxWidth, constraints.maxHeight) { popup.place(x, y) }
    }.testTag("selection_actions"), shape = RoundedCornerShape(9.dp), color = ShellKey, shadowElevation = 5.dp) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun action(label: String, tag: String, onClick: () -> Unit) {
                TextButton(onClick, Modifier.testTag(tag).heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 11.dp)) {
                    Text(label, color = ShellInk, fontSize = 12.sp, maxLines = 1)
                }
            }
            action(tr("SALIN", "COPY"), "copy_selection", onCopy)
            action(tr("TEMPEL", "PASTE"), "paste_selection", onPaste)
            action(tr("PILIH SEMUA", "SELECT ALL"), "all_selection", onAll)
        }
    }
}

@Composable
internal fun TerminalSearch(query: String, onQuery: (String) -> Unit, index: Int, count: Int,
                            onMove: (Int) -> Unit, onClose: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(ShellPanel).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TextField(query, onQuery, singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = TerminalFont),
            placeholder = { Text(tr("Cari output", "Search"), fontSize = 13.sp, maxLines = 1) },
            colors = TextFieldDefaults.colors(unfocusedContainerColor = ShellPanel, focusedContainerColor = ShellPanel),
            modifier = Modifier.weight(1f).testTag("terminal_search"))
        if (query.isNotEmpty()) Text(if (count > 0) "${index + 1}/$count${if (count == 1000) "+" else ""}" else "0/0",
            color = ShellMuted, fontSize = 12.sp)
        IconButton(enabled = count > 0, onClick = { onMove(-1) }) { Icon(Icons.Default.KeyboardArrowUp, tr("Hasil sebelumnya", "Previous match"), tint = if (count > 0) ShellInk else ShellMuted.copy(alpha = .45f)) }
        IconButton(enabled = count > 0, onClick = { onMove(1) }) { Icon(Icons.Default.KeyboardArrowDown, tr("Hasil berikutnya", "Next match"), tint = if (count > 0) ShellInk else ShellMuted.copy(alpha = .45f)) }
        IconButton(onClick = onClose) { Icon(Icons.Default.Close, tr("Tutup pencarian", "Close search"), tint = ShellInk) }
    }
}
