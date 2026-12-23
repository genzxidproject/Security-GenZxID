package com.example.ui.hermes

import com.example.ui.components.*
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.i18n.tr
import com.example.data.model.LlmProvider
import com.example.R

@Composable
internal fun HermesChatHeader(sessionId: String, title: String, model: String, provider: LlmProvider, enabled: Boolean, focused: Boolean, canStartNew: Boolean, onMode: (Boolean) -> Unit,
    onModel: () -> Unit, onNew: () -> Unit, onHistory: () -> Unit, onClear: () -> Unit,
    onSettings: () -> Unit, onProvider: () -> Unit, onAgents: (() -> Unit)? = null, agentName: String? = null, activity: String? = null,
    onQuickAgent: (() -> Unit)? = onAgents, onClaw: (() -> Unit)? = null, customName: String = "") {
    val colors = MaterialTheme.colorScheme
    val providerName = when (provider) {
        LlmProvider.CUSTOM -> customName.ifBlank { tr("Kustom", "Custom") }
        LlmProvider.GOOGLE -> "Gemini"
        LlmProvider.CLAUDE -> "Claude"
        else -> provider.label
    }
    var menu by remember(sessionId) { mutableStateOf(false) }
    var switching by remember(sessionId, enabled) { mutableStateOf(false) }
    val chooseModel = tr("Pilih model", "Choose model")
    val actions = IconButtonDefaults.iconButtonColors(contentColor = colors.onSurface)
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CompanionArt(Pal.Chat, Modifier.size(52.dp), Triple(sessionId, enabled, activity))
        Box(Modifier.weight(1f)) {
            val mode = agentName ?: "Provider"
            Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = tr("Ganti koneksi", "Switch connection")) { switching = true }
                .testTag("chat_destination").padding(horizontal = 6.dp), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(mode, Modifier.weight(1f, fill = false), fontSize = 17.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Default.ExpandMore, null, Modifier.size(20.dp), tint = colors.primary)
                }
                Text(activity ?: title.takeUnless { it.isBlank() || it == "Obrolan Baru" }
                    ?: if (agentName == null) model.removePrefix("models/").ifBlank { chooseModel } else "SSH",
                    color = colors.onSurfaceVariant, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            AppMenu(switching, { switching = false }) {
                @Composable fun option(label: String, tag: String, selected: Boolean, select: () -> Unit) {
                    DropdownMenuItem(text = { Text(label, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
                        modifier = Modifier.testTag(tag).semantics { this.selected = selected },
                        leadingIcon = { CompanionArt(when (tag) { "switch_provider" -> Pal.Cloud; "switch_claw" -> Pal.Terminal; else -> Pal.Hermes }, Modifier.size(32.dp), greet = false) },
                        trailingIcon = { if (selected) Icon(Icons.Default.Check, null, tint = colors.primary) },
                        onClick = { switching = false; if (!selected && enabled) select() })
                }
                if (onQuickAgent != null) option("Hermes Agent", "switch_agent", agentName == "Hermes Agent", onQuickAgent)
                if (onClaw != null) option("OpenClaw", "switch_claw", agentName == "OpenClaw", onClaw)
                option("Provider · $providerName", "switch_provider", agentName == null, onProvider)
                if (onAgents != null) {
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(tr("Kelola agent SSH", "Manage SSH agents")) },
                        leadingIcon = { MiniArt(R.drawable.pal_keys) },
                        modifier = Modifier.testTag("chat_agents"), onClick = { switching = false; onAgents() })
                }
            }
        }
        IconButton(onHistory, Modifier.testTag("chat_history_button"), enabled = enabled, colors = actions) {
            MiniArt(R.drawable.pal_history, tr("Riwayat obrolan", "Chat history"))
        }
        IconButton(onNew, Modifier.testTag("new_chat_button"), enabled = canStartNew, colors = actions) {
            MiniArt(R.drawable.pal_plus, tr("Obrolan baru", "New chat"))
        }
        Box {
            IconButton({ menu = true }, Modifier.testTag("chat_more"), enabled = enabled, colors = actions) {
                Icon(Icons.Default.MoreHoriz, tr("Opsi obrolan", "Chat options"), tint = colors.primary)
            }
            com.example.ui.components.AppMenu(expanded = menu, onDismissRequest = { menu = false }) {
                Text(tr("Mode chat", "Chat mode"), Modifier.padding(start = 14.dp, top = 6.dp),
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Row(Modifier.width(280.dp).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (focusMode in listOf(true, false)) {
                        ArtChoice(if (focusMode) Pal.Server else Pal.Chat, if (focusMode) "Server & Web" else tr("Bebas", "General"),
                            Modifier.testTag(if (focusMode) "mode_focused" else "mode_general").semantics { selected = focusMode == focused },
                            selected = focusMode == focused) { menu = false; onMode(focusMode) }
                    }
                }
                HorizontalDivider()
                DropdownMenuItem(text = { Text(tr("Setelan chat", "Chat settings")) },
                    leadingIcon = { MiniArt(R.drawable.pal_tune) }, onClick = { menu = false; onSettings() })
                if (agentName != "OpenClaw") DropdownMenuItem(text = { Text(chooseModel) },
                    modifier = Modifier.testTag("hermes_model_picker"), leadingIcon = { MiniArt(R.drawable.pal_container) },
                    onClick = { menu = false; onModel() })
                HorizontalDivider()
                DropdownMenuItem(text = { Text(tr("Bersihkan obrolan", "Clear chat"), color = colors.error) },
                    leadingIcon = { MiniArt(R.drawable.pal_pocket) },
                    modifier = Modifier.testTag("clear_chat_button"), onClick = { menu = false; onClear() })
            }
        }
    }
}
