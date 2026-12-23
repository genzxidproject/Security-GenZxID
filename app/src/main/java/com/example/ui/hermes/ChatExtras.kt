package com.example.ui.hermes

import com.example.R
import com.example.ui.components.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.hermes.ChatMessage
import com.example.ui.i18n.tr

@Composable
internal fun AddToChat(enabled: Boolean, menuOpen: Boolean, onCommands: () -> Unit, onPick: (Boolean) -> Unit, canAdd: Boolean = true, canCommand: Boolean = true, onServerFile: (() -> Unit)? = null, allowPdf: Boolean = false, allowPhoto: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        IconButton({ if (menuOpen) onCommands() else open = true }, Modifier.testTag("chat_commands"), enabled = enabled && canAdd) {
            val label = tr("Lampiran dan perintah", "Attachments and commands")
            if (menuOpen || open) Icon(Icons.Default.Close, label, tint = Coral)
            else if (enabled && canAdd) MiniArt(R.drawable.pal_plus, label, 26)
            else Icon(Icons.Default.Add, label)
        }
        AppMenu(open && enabled, { open = false }) {
            Row(Modifier.width(272.dp).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (allowPhoto) ArtChoice(Pal.Photo, tr("Foto", "Photo"), Modifier.testTag("chat_add_photo")) { open = false; onPick(true) }
                ArtChoice(Pal.Doc, if (allowPdf) tr("File", "Files") else tr("File teks", "Text file"), Modifier.testTag("chat_add_document")) { open = false; onPick(false) }
            }
            if (allowPdf) Text(tr("PDF, Markdown, CSV, JSON & teks", "PDF, Markdown, CSV, JSON & text"),
                Modifier.padding(start = 16.dp, end = 12.dp, bottom = 10.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (onServerFile != null) DropdownMenuItem(text = {
                Column {
                    Text(tr("File apa saja", "Any file"), fontWeight = FontWeight.SemiBold)
                    Text(tr("PDF, ZIP, video · SFTP hingga 50 MB", "PDF, ZIP, video · SFTP up to 50 MB"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }, leadingIcon = { MiniArt(R.drawable.pal_cloud, size = 26) },
                modifier = Modifier.testTag("chat_add_any"), onClick = { open = false; onServerFile() })
            if (canCommand) HorizontalDivider(Modifier.padding(horizontal = 12.dp))
            if (canCommand) DropdownMenuItem(text = { Text(tr("Perintah chat", "Chat commands")) }, leadingIcon = { MiniArt(R.drawable.pal_prompt, size = 26) },
                modifier = Modifier.testTag("chat_show_commands"), onClick = { open = false; onCommands() })
        }
    }
}

@Composable
internal fun UploadCard(upload: ChatUpload, provider: String, remove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var preview by remember(upload) { mutableStateOf(false) }
    if (upload is ChatUpload.Photo) {
        Box(Modifier.size(80.dp).clip(RoundedCornerShape(16.dp)).testTag("chat_attachment")) {
            Image(upload.preview.asImageBitmap(), tr("Foto untuk $provider", "Photo for $provider"),
                Modifier.fillMaxSize().clickable { preview = true }.testTag("preview_attachment"), contentScale = ContentScale.Crop)
            IconButton(remove, Modifier.align(Alignment.TopEnd).size(40.dp).testTag("remove_attachment")) {
                Icon(Icons.Default.Close, tr("Lepas foto", "Remove photo"), Modifier.size(24.dp)
                    .background(Color.Black.copy(alpha = .64f), androidx.compose.foundation.shape.CircleShape).padding(4.dp), tint = Color.White)
            }
        }
    } else Row(Modifier.padding(4.dp).background(colors.background, RoundedCornerShape(18.dp)).testTag("chat_attachment"),
        verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).clickable { preview = true }.testTag("preview_attachment").padding(10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Default.Description, null, tint = colors.primary)
            Column(Modifier.weight(1f)) {
                Text(upload.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (upload is ChatUpload.ServerFile) tr("File asli · SFTP ke server", "Original file · SFTP to server")
                    else if (upload is ChatUpload.Pdf) tr("PDF asli beserta metadata ke $provider", "Original PDF and metadata to $provider")
                    else tr("Isi pratinjau akan dikirim ke $provider", "Preview content will be sent to $provider"),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        }
        IconButton(remove, Modifier.testTag("remove_attachment")) { Icon(Icons.Default.Close, tr("Lepas berkas", "Remove file"), Modifier.size(18.dp), tint = com.example.ui.components.Coral) }
    }
    if (preview) FixedListDialog({ preview = false }) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(upload.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton({ preview = false }) { Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = com.example.ui.components.Coral) }
        }
        val body = Modifier.weight(1f, fill = false).fillMaxWidth().padding(12.dp).testTag("attachment_content")
        when (upload) {
            is ChatUpload.Pdf -> Text(tr("PDF asli akan dikirim ke $provider saat kamu menekan Kirim. Pilih model yang mendukung PDF.",
                "The original PDF goes to $provider when you press Send. Choose a model that supports PDFs."), body)
            is ChatUpload.ServerFile -> Column(body, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(upload.size?.let { android.text.format.Formatter.formatFileSize(androidx.compose.ui.platform.LocalContext.current, it) }
                    ?: tr("Ukuran belum diketahui", "Unknown size"))
                Text(tr("File asli beserta metadata akan disimpan di server setelah konfirmasi. Agent menerima lokasi file, bukan isi otomatis.",
                    "The original file and metadata will be saved on the server after confirmation. The agent receives its path, not the contents directly."))
            }
            is ChatUpload.Photo -> Image(upload.preview.asImageBitmap(), upload.name, body, contentScale = ContentScale.Fit)
            is ChatUpload.Document -> Box(body) {
                SelectionContainer {
                    androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth()) {
                        items((upload.text.length + 2047) / 2048) { i ->
                            Text(upload.text.substring(i * 2048, minOf(upload.text.length, (i + 1) * 2048)),
                                fontSize = 14.sp, lineHeight = 21.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ReplyAction(message: ChatMessage, onReply: (ChatMessage) -> Unit) {
    IconButton({ onReply(message) }, Modifier.size(36.dp).testTag("reply_${message.id}")) {
        Icon(Icons.AutoMirrored.Filled.Reply, tr("Balas pesan", "Reply to message"), if (message.role == "user")
            Modifier.size(28.dp).background(Lilac.copy(alpha = .14f), androidx.compose.foundation.shape.CircleShape).padding(5.dp)
            else Modifier.size(17.dp), tint = Lilac)
    }
}

@Composable
internal fun QuotedMessage(message: ChatMessage, onJump: () -> Unit, onRemove: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val author = if (message.role == "user") tr("Kamu", "You") else "Hermes"
    Row(Modifier.padding(horizontal = 4.dp, vertical = 5.dp).clip(RoundedCornerShape(14.dp))
        .background(colors.surface.copy(alpha = .78f)), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f, fill = onRemove != null).clickable(onClick = onJump)
            .testTag(if (onRemove == null) "quote_${message.id}" else "draft_quote").padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(if (onRemove != null) tr("Membalas $author", "Replying to $author") else author,
                color = colors.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(message.content.take(180).dropLastWhile { it.isHighSurrogate() }.replace('\n', ' '), fontSize = 13.sp, color = colors.onSurfaceVariant,
                maxLines = if (onRemove == null) 2 else 1, overflow = TextOverflow.Ellipsis)
        }
        if (onRemove != null) IconButton(onRemove, Modifier.testTag("cancel_reply")) {
            Icon(Icons.Default.Close, tr("Batalkan balasan", "Cancel reply"), Modifier.size(18.dp), tint = com.example.ui.components.Coral)
        }
    }
}

@Composable
internal fun SentAgentFiles(message: ChatMessage, fontSize: Int) {
    val colors = MaterialTheme.colorScheme
    val paths = message.content.substringBefore("\n\n").removePrefix("SFTP · ").lines()
    val caption = message.content.substringAfter("\n\n")
    var expanded by remember(message.id) { mutableStateOf(false) }
    Column(Modifier.widthIn(max = 280.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        paths.take(MAX_UPLOADS).forEach { path ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.surface).clickable { expanded = !expanded }.padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.InsertDriveFile, null, Modifier.size(24.dp), tint = colors.primary)
                Column(Modifier.weight(1f)) {
                    Text(path.substringAfterLast('/').substringAfter('-'), fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp, color = colors.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("SFTP", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, tr("Lokasi file", "File location"), tint = colors.onSurfaceVariant)
            }
        }
        SelectionContainer {
            Text(if (expanded) message.content else caption.take(300).dropLastWhile { it.isHighSurrogate() } + if (caption.length > 300) "…" else "",
                color = colors.onPrimaryContainer, fontSize = fontSize.sp, lineHeight = (fontSize * 1.4f).sp)
        }
    }
}
