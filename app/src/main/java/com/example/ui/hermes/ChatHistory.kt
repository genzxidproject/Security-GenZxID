package com.example.ui.hermes

import com.example.ui.components.MiniArt
import com.example.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.hermes.ChatHistoryItem
import com.example.ui.components.AppMenu
import com.example.ui.components.FieldShape
import com.example.ui.i18n.tr
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class HistoryEntry(val session: ChatHistoryItem, val title: String, val excerpt: String, val time: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatHistory(sessions: List<ChatHistoryItem>?, currentId: String, canStartNew: Boolean, onDismiss: () -> Unit,
    onNew: () -> Unit, destination: String = "Provider", onSelect: (ChatHistoryItem) -> Unit, onDelete: (ChatHistoryItem) -> Unit) {
    val colors = MaterialTheme.colorScheme
    var query by rememberSaveable { mutableStateOf("") }
    val locale = Locale.forLanguageTag(tr("id", "en"))
    val today = tr("Hari ini", "Today")
    val yesterday = tr("Kemarin", "Yesterday")
    val untitled = tr("Obrolan baru", "New chat")
    val empty = tr("Belum ada pesan", "No messages yet")
    val photo = tr("Foto", "Photo")
    val groups = remember(sessions, locale) {
        val day = SimpleDateFormat("d MMMM yyyy", locale)
        val clock = SimpleDateFormat("HH:mm", locale)
        val calendar = Calendar.getInstance()
        val todayDate = day.format(calendar.time)
        calendar.add(Calendar.DAY_OF_MONTH, -1)
        val yesterdayDate = day.format(calendar.time)
        val spaces = Regex("\\s+")
        sessions?.sortedByDescending { it.updatedAt }?.groupBy({ session ->
            when (val date = day.format(Date(session.updatedAt))) {
                todayDate -> today
                yesterdayDate -> yesterday
                else -> date
            }
        }, { session ->
            val excerpt = session.excerpt.trim().replace(spaces, " ").ifBlank { if (session.hasPhoto) photo else empty }
            HistoryEntry(session, session.title.takeUnless { it.isBlank() || it == "Obrolan Baru" } ?: untitled,
                excerpt, clock.format(Date(session.updatedAt)))
        })
    }
    val results = remember(groups, query) {
        val term = query.trim()
        if (term.isEmpty()) groups else groups?.mapValues { (_, entries) ->
            entries.filter { it.title.contains(term, ignoreCase = true) || it.excerpt.contains(term, ignoreCase = true) }
        }?.filterValues { it.isNotEmpty() }
    }
    val state = rememberLazyListState()
    LaunchedEffect(query) { state.scrollToItem(0) }
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("chat_history_sheet"),
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().fillMaxHeight(.84f)) {
            val headerLimit = maxHeight * .68f
            Column(Modifier.fillMaxSize()) {
                Column(Modifier.heightIn(max = headerLimit).verticalScroll(rememberScrollState())) {
                    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Riwayat · $destination", "History · $destination"), Modifier.weight(1f).semantics { heading() },
                            style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        IconButton(onNew, Modifier.testTag("start_new_chat_button"), enabled = canStartNew) {
                            if (canStartNew) MiniArt(R.drawable.pal_plus, untitled) else Icon(Icons.Default.Add, untitled)
                        }
                        IconButton(onDismiss) { Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = com.example.ui.components.Coral) }
                    }
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                        .testTag("chat_history_search"), placeholder = { Text(tr("Cari obrolan", "Search chats")) }, singleLine = true,
                        leadingIcon = { MiniArt(R.drawable.pal_search, size = 24) }, shape = FieldShape,
                        trailingIcon = {
                            if (query.isNotEmpty()) IconButton({ query = "" }) {
                                Icon(Icons.Default.Close, tr("Hapus pencarian", "Clear search"), tint = com.example.ui.components.Coral)
                            }
                        })
                }
                LazyColumn(Modifier.fillMaxWidth().weight(1f).testTag("chat_history_list"), state = state,
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)) {
                    if (results == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    else if (results.isEmpty()) item {
                        Text(if (query.isBlank()) tr("Belum ada riwayat", "No chats yet") else tr("Obrolan tidak ditemukan", "No matching chats"),
                            Modifier.padding(16.dp), color = colors.onSurfaceVariant)
                    } else results.forEach { (date, entries) ->
                        item(key = "date-$date") {
                            Text(date, Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp).semantics { heading() },
                                style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
                        }
                        items(entries, key = { it.session.id }) { entry ->
                            HistoryRow(entry, entry.session.id == currentId, { onSelect(entry.session) }, { onDelete(entry.session) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry, active: Boolean, onSelect: () -> Unit, onDelete: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val id = entry.session.id
    var menu by remember(id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clip(FieldShape).background(if (active) colors.primaryContainer else Color.Transparent)
        .clickable(role = Role.Button, onClick = onSelect).semantics { selected = active }.testTag("chat_session_$id")
        .padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active) Icon(Icons.Default.CheckCircle, tr("Aktif", "Active"), Modifier.size(16.dp), tint = colors.onPrimaryContainer)
                Text(entry.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    color = if (active) colors.onPrimaryContainer else colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(entry.time, style = MaterialTheme.typography.labelMedium, color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
            }
            Text(entry.excerpt, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant)
        }
        Box {
            IconButton({ menu = true }, Modifier.testTag("delete_chat_$id")) {
                Icon(Icons.Default.MoreHoriz, tr("Opsi ${entry.title}", "Options for ${entry.title}"), tint = com.example.ui.components.Lilac)
            }
            if (menu) AppMenu(true, { menu = false }) {
                DropdownMenuItem(text = { Text(tr("Buka obrolan", "Open chat")) }, leadingIcon = { MiniArt(R.drawable.pal_headset, size = 26) },
                    onClick = { menu = false; onSelect() })
                HorizontalDivider()
                // Keep confirmation next to its conversation, even when multiple titles are similar.
                Column(Modifier.width(252.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(tr("Hapus obrolan?", "Delete chat?"), style = MaterialTheme.typography.titleSmall)
                    Text(entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        color = colors.onSurfaceVariant)
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton({ menu = false }) { Text(tr("Batal", "Cancel")) }
                    TextButton({ menu = false; onDelete() }, Modifier.testTag("confirm_delete_chat")) {
                        Text(tr("Hapus", "Delete"), color = colors.error)
                    }
                }
            }
        }
    }
}
