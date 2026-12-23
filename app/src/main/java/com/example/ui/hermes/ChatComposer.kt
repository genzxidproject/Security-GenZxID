package com.example.ui.hermes

import com.example.R
import com.example.ui.components.*
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.hermes.ChatMessage
import com.example.data.preferences.AppPreferences
import com.example.ui.i18n.tr

@Composable
internal fun ChatWelcome(configured: Boolean, focused: Boolean, onSetup: () -> Unit, onAgent: (() -> Unit)?, onSuggestion: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(22.dp).testTag("chat_welcome"),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CompanionArt(Pal.Hermes, Modifier.widthIn(max = 222.dp).fillMaxWidth().aspectRatio(1.25f), focused)
        Spacer(Modifier.height(14.dp))
        Text(if (focused) "Server & Web" else tr("Mau bahas apa?", "Where should we start?"), fontWeight = FontWeight.Bold,
            fontSize = 25.sp, lineHeight = 34.sp, letterSpacing = (-.6).sp)
        Spacer(Modifier.height(20.dp))
        if (onAgent != null) {
            val action = Modifier.widthIn(max = 350.dp).fillMaxWidth().heightIn(min = 50.dp).testTag("chat_connect_hermes")
            val label = tr("Sambungkan Hermes Agent", "Connect Hermes Agent")
            if (configured) OutlinedButton(onAgent, action) { Text(label) }
            else Button(onAgent, action) {
                MiniArt(R.drawable.pal_server_mini, size = 24)
                Spacer(Modifier.width(8.dp))
                Text(label)
            }
            Spacer(Modifier.height(8.dp))
        }
        if (!configured) {
            TextButton(onSetup, Modifier.testTag("chat_setup")) { Text(tr("Atur provider AI langsung", "Set up a direct AI provider")) }
        } else {
            val prompts = if (!focused) listOf(
                Triple(Icons.Default.Lightbulb, tr("Cari ide", "Brainstorm"), tr("Bantu cari ide untuk ", "Help me brainstorm ideas for ")),
                Triple(Icons.Default.Description, tr("Ringkas tulisan", "Summarize text"), tr("Ringkas teks ini: ", "Summarize this text: ")),
                Triple(Icons.Default.Forum, tr("Pelajari hal baru", "Learn something"), tr("Jelaskan dengan contoh sederhana: ", "Explain with a simple example: "))
            ) else listOf(
                Triple(Icons.Default.Memory, tr("Cek performa server", "Check server performance"),
                    tr("Bagaimana cara mencari penyebab server lambat?", "How do I find out why my server is slow?")),
                Triple(Icons.Default.ViewInAr, tr("Cari masalah Docker", "Troubleshoot Docker"),
                    tr("Bantu cek kenapa container Docker sering restart.", "Help me check why a Docker container keeps restarting.")),
                Triple(Icons.Default.Code, tr("Buat website", "Build a website"),
                    tr("Bantu rancang dan buat website untuk ", "Help me design and build a website for "))
            )
            prompts.forEachIndexed { index, (icon, label, prompt) ->
                Row(Modifier.widthIn(max = 350.dp).fillMaxWidth().padding(vertical = 4.dp)
                    .springPress().clip(RoundedCornerShape(18.dp)).background(colors.surface)
                    .clickable { onSuggestion(prompt) }.testTag("chat_suggestion_$index")
                    .heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Icon(icon, null, Modifier.size(21.dp), tint = when (index) { 0 -> Mint; 1 -> colors.primary; else -> Lilac })
                    Text(label, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Icon(Icons.Default.NorthWest, null, Modifier.size(17.dp), tint = colors.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun ChatComposer(text: String, onChange: (String) -> Unit, preferences: AppPreferences,
    busy: Boolean, menuOpen: Boolean, onCommands: () -> Unit, onSend: () -> Unit,
    uploads: List<ChatUpload>, provider: String, onRemove: (ChatUpload) -> Unit, onModel: () -> Unit,
    modelName: String, effort: String?, onPick: (Boolean) -> Unit, loading: Boolean, reply: ChatMessage?, cancelReply: () -> Unit, jump: (String) -> Unit, agentMode: Boolean = false,
    onServerFile: (() -> Unit)? = null, uploading: Boolean = false, controlAllowed: Boolean = false,
    onStop: (() -> Unit)? = null, remoteStop: Boolean = false, onQueue: (() -> Unit)? = null,
    queueAvailable: Boolean = false, allowPdf: Boolean = false, allowPhoto: Boolean = true) {
    val upload = uploads.firstOrNull()
    val colors = MaterialTheme.colorScheme
    val enabled = controlAllowed || (!busy && (text.isNotBlank() || upload != null)) || onQueue != null
    val send = onQueue ?: onSend
    val hint = tr("Pesan untuk Hermes", "Message Hermes")
    val shape = RoundedCornerShape(26.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp)
        .background(colors.surface, shape).border(1.dp, colors.outlineVariant, shape).padding(4.dp)) {
        if (reply != null) QuotedMessage(reply, { jump(reply.id) }, cancelReply)
        if (uploads.size == 1 && upload !is ChatUpload.Photo) UploadCard(uploads.first(), provider) { onRemove(uploads.first()) }
        else if (uploads.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 6.dp).testTag("attachment_strip"),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            uploads.forEach { item -> key(item) {
                Box(Modifier.width(if (item is ChatUpload.Photo) 80.dp else 264.dp)) {
                    UploadCard(item, provider) { onRemove(item) }
                }
            } }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(value = text, onValueChange = onChange, readOnly = uploading,
                modifier = Modifier.weight(1f).testTag("hermes_chat_input").semantics { contentDescription = hint }
                    .onPreviewKeyEvent { event ->
                        if (preferences.chatEnterSends && event.key == Key.Enter && event.type == KeyEventType.KeyDown && !event.isShiftPressed) {
                            if (enabled) send()
                            true
                        } else false
                    },
                keyboardOptions = KeyboardOptions(imeAction = if (preferences.chatEnterSends) ImeAction.Send else ImeAction.Default),
                keyboardActions = KeyboardActions(onSend = { if (enabled) send() }),
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface,
                    fontSize = preferences.chatFontSize.sp, lineHeight = (preferences.chatFontSize + 6).sp),
                cursorBrush = SolidColor(colors.primary), maxLines = 4,
                decorationBox = { field ->
                    Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                        if (text.isEmpty()) Text(when {
                            upload is ChatUpload.Photo -> tr("Tanya tentang foto…", "Ask about this photo…")
                            upload != null -> tr("Tanya tentang file…", "Ask about this file…")
                            reply != null -> tr("Tulis balasan…", "Write a reply…")
                            onStop != null -> tr("Tulis pesan berikutnya…", "Write a follow-up…")
                            agentMode -> tr("Tulis pesan untuk $provider…", "Message $provider…")
                            preferences.chatFocused -> tr("Tanya server atau web…", "Ask about servers or web…")
                            else -> tr("Tanya Hermes…", "Ask Hermes…")
                        },
                            fontSize = 14.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AddToChat(!busy || (queueAvailable && !loading), menuOpen, onCommands, onPick,
                uploads.size < MAX_UPLOADS, uploads.isEmpty() && !busy, onServerFile.takeUnless { busy }, allowPdf, allowPhoto)
            val modelAction = tr("Pilih model", "Choose model")
            Row(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(16.dp))
                .clickable(enabled = !busy, onClickLabel = modelAction, onClick = onModel)
                .testTag(if (agentMode) "agent_model_button" else "chat_model_button")
                .padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ModelMark(modelName)
                Text(modelName.removePrefix("models/").ifBlank { modelAction }, Modifier.weight(1f),
                    maxLines = 1, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, overflow = TextOverflow.Ellipsis,
                    color = if (busy) colors.onSurfaceVariant else colors.onSurface)
                if (effort != null) Text(effortLabel(effort), color = colors.onSurfaceVariant, fontSize = 12.sp,
                    maxLines = 1, modifier = Modifier.widthIn(max = 66.dp), overflow = TextOverflow.Ellipsis)
                Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp), tint = colors.primary)
            }
            if (onStop == null || enabled) IconButton(send,
                Modifier.springPress().testTag(if (onQueue != null) "queue_send" else "hermes_send_button"), enabled = enabled) {
                Box(Modifier.size(40.dp).background(if (enabled) colors.primary else colors.surfaceContainerHighest, CircleShape),
                    contentAlignment = Alignment.Center) {
                    Icon(Icons.Default.ArrowUpward, if (onQueue != null) tr("Masuk antrean", "Queue message") else tr("Kirim", "Send"), Modifier.size(23.dp),
                        tint = if (enabled) colors.onPrimary else colors.onSurfaceVariant)
                }
            }
            if (onStop != null) {
                val label = if (remoteStop) tr("Hentikan tugas", "Stop task") else tr("Berhenti menunggu", "Stop waiting")
                IconButton(onStop, Modifier.springPress().testTag("cancel_generation").semantics { contentDescription = label }) {
                    Box(Modifier.size(40.dp).background(colors.error.copy(alpha = .14f), CircleShape), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(15.dp).background(colors.error, RoundedCornerShape(4.dp)))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ModelMark(model: String) {
    val id = model.substringAfterLast('/').lowercase()
    val (symbol, tint) = when {
        id.startsWith("gpt-") || id.startsWith("o3") || id.startsWith("o4") -> Icons.Default.Hub to Mint
        id.startsWith("claude") -> Icons.Default.Flare to Coral
        id.startsWith("gemini") -> Icons.Default.AutoAwesome to Lilac
        id.startsWith("deepseek") -> Icons.Default.Waves to MaterialTheme.colorScheme.primary
        else -> Icons.Default.ViewInAr to Gold
    }
    Icon(symbol, null, Modifier.size(22.dp), tint = tint)
}
