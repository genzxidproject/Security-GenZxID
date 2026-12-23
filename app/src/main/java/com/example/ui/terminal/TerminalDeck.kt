package com.example.ui.terminal

import com.example.R
import com.example.ui.components.*
import android.view.KeyEvent
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.CustomSnippet
import com.example.data.preferences.AppPreferences
import com.example.data.preferences.TerminalPalette
import com.example.ui.i18n.tr
import com.example.ui.theme.TerminalFont

internal enum class Tool { KEYS, SNIPPETS, HISTORY, APPEARANCE }

private val arrows = listOf("←" to KeyEvent.KEYCODE_DPAD_LEFT, "↑" to KeyEvent.KEYCODE_DPAD_UP,
    "↓" to KeyEvent.KEYCODE_DPAD_DOWN, "→" to KeyEvent.KEYCODE_DPAD_RIGHT)
private val editing = listOf("Tab" to KeyEvent.KEYCODE_TAB, "Ins" to KeyEvent.KEYCODE_INSERT,
    "Del" to KeyEvent.KEYCODE_FORWARD_DEL, "⌫" to KeyEvent.KEYCODE_DEL)
private val paging = listOf("Home" to KeyEvent.KEYCODE_MOVE_HOME, "PgUp" to KeyEvent.KEYCODE_PAGE_UP,
    "PgDn" to KeyEvent.KEYCODE_PAGE_DOWN, "End" to KeyEvent.KEYCODE_MOVE_END)
private val functions = (1..12).map { "F$it" to KeyEvent.KEYCODE_F1 + it - 1 }.chunked(6)

@Composable
private fun KeyCap(label: String, modifier: Modifier, active: Boolean = false, flat: Boolean = false, action: () -> Unit) {
    val shape = RoundedCornerShape(10.dp)
    Box(modifier.height(48.dp).widthIn(min = 48.dp).clip(shape).clickable(onClick = action).semantics { selected = active }
        .padding(3.dp).background(when { active -> ShellAccent; flat -> Color.Transparent; else -> ShellKey }, shape)
        .padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Text(label, color = when { active -> ShellCanvas; flat -> ShellAccent; else -> ShellInk }, fontFamily = TerminalFont,
            fontSize = if (label.length == 1) 19.sp else 12.sp, maxLines = 1)
    }
}

@Composable
internal fun ShortcutStrip(order: List<TerminalShortcut>, extra: Boolean, ctrl: Boolean, alt: Boolean,
    onCtrl: () -> Unit, onAlt: () -> Unit, send: (Int) -> Unit, reverseTab: () -> Unit, interrupt: () -> Unit,
    menu: () -> Unit, compose: () -> Unit, paste: () -> Unit, search: () -> Unit, searching: Boolean, snippets: () -> Unit) {
    val scroll = key(order, extra) { rememberScrollState() }
    Row(Modifier.fillMaxWidth().height(52.dp).horizontalScroll(scroll).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        for (shortcut in order) {
            if (shortcut.extra && !extra) continue
            val action: () -> Unit = when (shortcut) {
                TerminalShortcut.MENU -> menu
                TerminalShortcut.COMPOSE -> compose
                TerminalShortcut.PASTE -> paste
                TerminalShortcut.SEARCH -> search
                TerminalShortcut.SNIPPETS -> snippets
                TerminalShortcut.REVERSE_TAB -> reverseTab
                TerminalShortcut.CTRL -> onCtrl
                TerminalShortcut.ALT -> onAlt
                TerminalShortcut.INTERRUPT -> interrupt
                else -> ({ send(checkNotNull(shortcut.code)) })
            }
            val tag = Modifier.testTag(if (shortcut == TerminalShortcut.SNIPPETS) "terminal_snippets" else "shortcut_${shortcut.id}")
            val icon = shortcut.icon(searching)
            if (icon != null) {
                IconButton(action, tag) {
                    Icon(icon, shortcut.label(searching), tint = ShellAccent, modifier = Modifier.size(21.dp))
                }
            } else {
                val active = (shortcut == TerminalShortcut.CTRL && ctrl) || (shortcut == TerminalShortcut.ALT && alt)
                KeyCap(checkNotNull(shortcut.keyLabel), tag, active, flat = true, action = action)
            }
        }
    }
}

@Composable
internal fun ToolTray(tool: Tool, onSelect: (Tool) -> Unit, onKeyboard: () -> Unit, onEdit: () -> Unit,
                      content: @Composable () -> Unit) {
    // Measure with the keyboard insets, without recomposing the canvas on every IME frame.
    Column(Modifier.fillMaxWidth().layout { measurable, constraints ->
        val height = (constraints.maxHeight - 124.dp.roundToPx()).coerceIn(96.dp.roundToPx(), 398.dp.roundToPx())
            .coerceAtMost(constraints.maxHeight)
        val tray = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
        layout(tray.width, tray.height) { tray.placeRelative(0, 0) }
    }.testTag("terminal_tray")) {
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp)) { content() }
        HorizontalDivider(color = ShellKey)
        Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
            @Composable fun RowScope.tab(page: Tool, @androidx.annotation.DrawableRes icon: Int, label: String) {
                val active = tool == page
                IconButton({ onSelect(page) }, Modifier.weight(1f).semantics { selected = active }.testTag("tool_${page.name.lowercase()}")) {
                    Box(Modifier.size(44.dp, 38.dp).background(if (active) ShellSelected else Color.Transparent, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                        MiniArt(icon, label, if (active) 29 else 26)
                    }
                }
            }
            tab(Tool.KEYS, R.drawable.pal_keys, tr("Pintasan", "Shortcuts"))
            tab(Tool.SNIPPETS, R.drawable.pal_braces, tr("Perintah tersimpan", "Saved commands"))
            tab(Tool.HISTORY, R.drawable.pal_history, tr("Riwayat", "History"))
            tab(Tool.APPEARANCE, R.drawable.pal_paint, tr("Tampilan", "Appearance"))
            IconButton(onEdit, Modifier.weight(1f).testTag("edit_shortcuts_tab")) {
                MiniArt(R.drawable.pal_tune, tr("Atur pintasan", "Edit shortcuts"), 26)
            }
            Box(Modifier.width(1.dp).height(22.dp).background(ShellKey))
            IconButton(onKeyboard, Modifier.weight(1f)) { MiniArt(R.drawable.pal_keyboard, tr("Ketik di terminal", "Type in terminal")) }
        }
    }
}

@Composable
internal fun KeyGrid(ctrl: Boolean, alt: Boolean, onCtrl: () -> Unit, onAlt: () -> Unit,
                     send: (Int) -> Unit, reverseTab: () -> Unit, interrupt: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).padding(vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth()) {
                KeyCap("Shift+Tab", Modifier.weight(1.55f), action = reverseTab)
                KeyCap("Ctrl", Modifier.weight(1f), ctrl, action = onCtrl)
                KeyCap("Alt", Modifier.weight(1f), alt, action = onAlt)
                KeyCap("Esc", Modifier.weight(1f)) { send(KeyEvent.KEYCODE_ESCAPE) }
            }
            for (row in listOf(arrows, editing, paging) + functions) {
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { (name, code) -> KeyCap(name, Modifier.weight(1f)) { send(code) } }
                }
            }
            Row(Modifier.fillMaxWidth()) {
                KeyCap("Ctrl+C", Modifier.weight(1f), action = interrupt)
                KeyCap("Enter", Modifier.weight(1f)) { send(KeyEvent.KEYCODE_ENTER) }
            }
        }
    }
}

@Composable
internal fun TerminalAppearance(prefs: AppPreferences, update: (AppPreferences) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val size = prefs.terminalFontSize
            IconButton({ update(prefs.copy(terminalFontSize = size - 1)) }, Modifier.testTag("deck_smaller"), enabled = size > 10) {
                Icon(Icons.Default.Remove, tr("Perkecil huruf", "Smaller text"), tint = if (size > 10) ShellAccent else ShellMuted)
            }
            Text("$size sp", fontSize = 13.sp, color = ShellInk, fontWeight = FontWeight.Bold)
            IconButton({ update(prefs.copy(terminalFontSize = size + 1)) }, Modifier.testTag("deck_larger"), enabled = size < 24) {
                Icon(Icons.Default.Add, tr("Perbesar huruf", "Larger text"), tint = if (size < 24) ShellAccent else ShellMuted)
            }
            Box(Modifier.weight(1f)) {
                var expanded by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(12.dp)).background(ShellKey)
                    .clickable { expanded = true }.testTag("deck_font").padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (prefs.terminalFont == "fira") "Fira Code" else "JetBrains Mono", Modifier.weight(1f), color = ShellInk,
                        fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Default.ExpandMore, null, tint = ShellMuted, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded, { expanded = false }) {
                    listOf("jetbrains" to "JetBrains Mono", "fira" to "Fira Code").forEach { (id, name) ->
                        DropdownMenuItem(text = { Text(name) }, trailingIcon = { if (id == prefs.terminalFont) Icon(Icons.Default.Check, null, tint = ShellAccent) },
                            onClick = { expanded = false; update(prefs.copy(terminalFont = id)) })
                    }
                }
            }
        }
        TerminalPalette.entries.chunked(3).forEach { colors ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                colors.forEach { color ->
                    val active = prefs.terminalPalette == color.id
                    val shape = RoundedCornerShape(13.dp)
                    Column(Modifier.weight(1f).clip(shape).border(if (active) 2.dp else 1.dp, if (active) ShellAccent else ShellKey, shape)
                        .clickable { update(prefs.copy(terminalPalette = color.id)) }.testTag("palette_${color.id}").semantics { selected = active }.padding(5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Column(Modifier.fillMaxWidth().background(Color(color.background), RoundedCornerShape(9.dp)).padding(9.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            for (w in listOf(.94f, .64f, .78f)) Box(Modifier.fillMaxWidth(w).height(5.dp).background(Color(if (w == .64f) color.cursor else color.ink), RoundedCornerShape(4.dp)))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("$ ", color = Color(color.cursor), fontFamily = TerminalFont, fontSize = 12.sp)
                                Box(Modifier.size(6.dp, 11.dp).background(Color(color.cursor)))
                            }
                        }
                        Text(color.label, Modifier.padding(top = 4.dp), color = if (active) ShellAccent else ShellMuted, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SnippetTray(snippets: List<CustomSnippet>, onReview: (CustomSnippet) -> Unit,
    onEdit: (CustomSnippet?) -> Unit, onDelete: (CustomSnippet) -> Unit) {
    var query by remember { mutableStateOf("") }
    val filtered = snippets.filter { it.name.contains(query, true) || it.command.contains(query, true) }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(query, { query = it }, shape = FieldShape,
                placeholder = { Text(tr("Cari perintah", "Search commands"), fontSize = 14.sp) },
                colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = ShellKey, unfocusedContainerColor = ShellKey),
                singleLine = true, modifier = Modifier.weight(1f).testTag("snippet_search"), leadingIcon = { MiniArt(R.drawable.pal_search, size = 24) },
                trailingIcon = if (query.isEmpty()) null else ({
                    IconButton({ query = "" }) { Icon(Icons.Default.Close, tr("Hapus pencarian", "Clear search"), tint = ShellTheme.error) }
                }))
            FilledIconButton({ onEdit(null) }, Modifier.size(50.dp).springPress().testTag("add_terminal_snippet"), shape = FieldShape) {
                MiniArt(R.drawable.pal_plus, tr("Tambah perintah", "Add command"))
            }
        }
        if (filtered.isEmpty()) Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            CompanionArt(Pal.Terminal, Modifier.size(72.dp))
            Text(if (snippets.isEmpty()) tr("Belum ada perintah", "No saved commands") else tr("Perintah tidak ditemukan", "No matching commands"), color = ShellMuted)
            TextButton({ onEdit(null) }) { Text(tr("Buat perintah", "Create command")) }
        } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp), contentPadding = PaddingValues(bottom = 6.dp)) {
            items(filtered, key = { it.id }) { snippet ->
                CommandRow(snippet, onReview) {
                    if (!snippet.isDefault) {
                        IconButton({ onEdit(snippet) }) { Icon(Icons.Default.Edit, tr("Ubah", "Edit") + " ${snippet.name}", tint = ShellMuted) }
                        IconButton({ onDelete(snippet) }) { MiniArt(R.drawable.pal_trash, tr("Hapus", "Delete") + " ${snippet.name}", size = 24) }
                    } else Icon(Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = ShellMuted)
                }
            }
        }
    }
}

@Composable
internal fun CommandRow(snippet: CustomSnippet, review: (CustomSnippet) -> Unit, actions: @Composable RowScope.() -> Unit) {
    val icon = when (snippet.command.substringBefore(" --")) {
        "df -h" -> Icons.Default.Storage
        "free -h" -> Icons.Default.Memory
        "uptime" -> Icons.Default.Schedule
        "docker ps", "docker ps -a" -> Icons.Default.ViewInAr
        "uname -a" -> Icons.Default.Dns
        else -> Icons.Default.Terminal
    }
    Row(Modifier.fillMaxWidth().springPress().clip(FieldShape).background(ShellKey).clickable { review(snippet) }
        .heightIn(min = 48.dp).padding(start = 10.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(36.dp).background(ShellSelected, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = ShellAccent)
        }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 5.dp)) {
            if (snippet.name != snippet.command) Text(snippet.name, fontWeight = FontWeight.SemiBold, color = ShellInk,
                fontSize = 14.sp, lineHeight = 20.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(snippet.command, color = if (snippet.name == snippet.command) ShellInk else ShellMuted,
                fontSize = 13.sp, lineHeight = 18.sp, fontFamily = TerminalFont, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}
