package com.example.ui.hermes

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.components.FixedListDialog
import com.example.ui.components.CompanionArt
import com.example.ui.components.Pal
import com.example.ui.i18n.tr

@Composable
internal fun ChatReview(art: Pal, title: String, target: String, dismiss: () -> Unit,
    primary: String, confirm: () -> Unit, enabled: Boolean = true, danger: Boolean = false,
    secondary: String? = null, decline: () -> Unit = dismiss, tag: String = "chat_confirm",
    cancelTag: String = "chat_cancel", content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    FixedListDialog(dismiss) {
        Column(Modifier.fillMaxWidth().testTag("chat_review").padding(12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CompanionArt(art, Modifier.size(48.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(target, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
                content()
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(decline, Modifier.testTag(cancelTag).heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(secondary ?: tr("Batal", "Cancel"))
                }
                Button(confirm, Modifier.weight(1f).testTag(tag).heightIn(min = 48.dp), enabled = enabled,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    colors = if (danger) ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError) else ButtonDefaults.buttonColors()) {
                    Text(primary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun CommandText(command: String) {
    SelectionContainer {
        Text(command, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh,
            RoundedCornerShape(16.dp)).padding(14.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun CommandReview(target: String, command: String, editor: Boolean, available: Boolean,
    close: () -> Unit, phone: Boolean = false, recipient: String? = null,
    analyze: (() -> Unit)? = null, confirm: () -> Unit) {
    var share by remember(command, target, recipient) { mutableStateOf(false) }
    val title = when {
        phone -> tr("Tinjau di Terminal HP?", "Review in device terminal?")
        editor -> tr("Buka di editor?", "Open in editor?")
        else -> tr("Jalankan perintah?", "Run command?")
    }
    val label = when {
        editor -> tr("Tinjau", "Review")
        share -> tr("Jalankan & analisis", "Run & analyze")
        else -> tr("Jalankan", "Run")
    }
    ChatReview(Pal.Terminal, title, target, close, label, if (share && analyze != null) analyze else confirm, enabled = available) {
        CommandText(command)
        Text(when {
            !available -> tr("Buka Terminal HP atau hubungkan SSH dulu.", "Open a device terminal or connect SSH first.")
            editor -> tr("Periksa dan edit sebelum menjalankannya di terminal.", "Review and edit before running in the terminal.")
            else -> tr("Perintah langsung berjalan di server. Periksa dulu isinya.", "This runs immediately on the server. Check it before continuing.")
        }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!editor && available && recipient != null && analyze != null) {
            Row(Modifier.fillMaxWidth().testTag("analyze_command").toggleable(share, role = Role.Checkbox) { share = it }
                .padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Checkbox(share, onCheckedChange = null)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(tr("Langsung analisis dengan AI", "Analyze with AI right away"),
                        style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(tr("Kirim perintah dan hasilnya ke $recipient. Jangan aktifkan kalau ada data rahasia.",
                        "Send the command and output to $recipient. Leave off for sensitive data."),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
internal fun StopReview(close: () -> Unit, detach: () -> Unit, stop: () -> Unit) {
    ChatReview(Pal.Hermes, tr("Hentikan tugas?", "Stop task?"), "Hermes Agent", close,
        tr("Hentikan di server", "Stop on server"), stop, danger = true, secondary = tr("Kembali", "Back"), tag = "stop_run") {
        Text(tr("Antrean akan dijeda. Tindakan yang sudah selesai tetap berlaku.",
            "The queue will pause. Completed actions won't be undone."), style = MaterialTheme.typography.bodyMedium)
        TextButton(detach, Modifier.fillMaxWidth().testTag("detach_run")) {
            Text(tr("Berhenti menunggu di HP saja", "Just stop waiting on this device"))
        }
    }
}
