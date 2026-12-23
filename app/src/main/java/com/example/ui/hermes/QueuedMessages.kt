package com.example.ui.hermes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.hermes.FollowUp
import com.example.ui.components.CompanionArt
import com.example.ui.components.Pal
import com.example.ui.i18n.tr

@Composable
internal fun QueuedMessages(items: List<FollowUp>, paused: Boolean, canEdit: Boolean,
    edit: (FollowUp) -> Unit, remove: (FollowUp) -> Unit) {
    if (items.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    LaunchedEffect(items.last().message.id) { scroll.scrollTo(scroll.maxValue) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("chat_queue")) {
        Text(if (paused) tr("Antrean dijeda · Edit untuk mengirim", "Paused · Edit to send")
            else tr("Berikutnya · ${items.size}/5", "Up next · ${items.size}/5"),
            modifier = Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        Column(Modifier.heightIn(max = 120.dp).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items.forEach { item -> key(item.message.id) {
                Row(Modifier.fillMaxWidth().background(colors.primaryContainer.copy(alpha = .5f), RoundedCornerShape(18.dp))
                    .padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompanionArt(when { item.photos.isNotEmpty() -> Pal.Photo; item.documents.isNotEmpty() || item.pdfs.isNotEmpty() -> Pal.Doc; else -> Pal.Hermes }, Modifier.size(26.dp))
                    Text(item.caption.ifBlank { item.documents.firstOrNull()?.first ?: item.photoNames.firstOrNull() ?: item.pdfs.firstOrNull()?.name ?: item.message.content }, Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 2,
                        overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodySmall)
                    IconButton({ edit(item) }, enabled = canEdit, modifier = Modifier.testTag("edit_${item.message.id}")) {
                        Icon(Icons.Default.Edit, tr("Edit pesan", "Edit message"), Modifier.size(18.dp),
                            tint = if (canEdit) com.example.ui.components.Lilac else LocalContentColor.current)
                    }
                    IconButton({ remove(item) }, Modifier.testTag("remove_${item.message.id}")) {
                        Icon(Icons.Default.Close, tr("Keluarkan dari antrean", "Remove from queue"), Modifier.size(18.dp),
                            tint = com.example.ui.components.Coral)
                    }
                }
            } }
        }
    }
}
