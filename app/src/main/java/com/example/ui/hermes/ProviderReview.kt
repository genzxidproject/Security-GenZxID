package com.example.ui.hermes

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.hermes.ProviderCheck
import com.example.data.model.LlmProvider
import com.example.data.model.ServerConfig
import com.example.data.ssh.DOCKER_COMMAND
import com.example.data.ssh.METRICS_COMMAND
import com.example.ui.components.CompanionArt
import com.example.ui.components.Pal
import com.example.ui.i18n.tr

internal fun providerRecipient(config: ServerConfig): String {
    val provider = config.providerLabel()
    val host = runCatching { java.net.URI(config.hermesBaseUrl).let { uri ->
        uri.host?.let { if (uri.port == -1) it else "$it:${uri.port}" }
    } }.getOrNull()
    return if (host.isNullOrBlank()) provider else "$provider ($host)"
}

@Composable
internal fun ProviderReview(check: ProviderCheck, config: ServerConfig, decide: (Boolean) -> Unit) {
    val system = check == ProviderCheck.SYSTEM
    val colors = MaterialTheme.colorScheme
    var details by remember(check) { mutableStateOf(false) }
    val recipient = remember(config) { providerRecipient(config) }
    Surface(Modifier.fillMaxWidth().testTag("provider_review"), shape = RoundedCornerShape(22.dp), color = colors.surface) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CompanionArt(Pal.Shield, Modifier.size(40.dp), check)
                Column {
                    Text(if (system) tr("Cek kondisi server?", "Check server health?") else tr("Cek Docker?", "Check Docker?"),
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("${config.sshUser}@${config.sshHost}:${config.sshPort}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Text(if (system) tr("Kirim pemakaian CPU, RAM, disk utama, dan waktu aktif ke $recipient.",
                "Send CPU, RAM, root disk usage and uptime to $recipient.") else tr("Kirim jumlah kontainer total dan aktif ke $recipient, tanpa nama atau log.",
                "Send total and running container counts to $recipient, without names or logs."), style = MaterialTheme.typography.bodyMedium)
            TextButton({ details = !details }, Modifier.testTag("provider_command"), contentPadding = PaddingValues(0.dp)) {
                Text(if (details) tr("Sembunyikan perintah", "Hide command") else tr("Hanya baca · Lihat perintah", "Read only · Show command"))
            }
            if (details) Text(if (system) METRICS_COMMAND else DOCKER_COMMAND, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                OutlinedButton({ decide(false) }, Modifier.testTag("provider_deny"),
                    border = BorderStroke(1.dp, colors.onSurfaceVariant.copy(alpha = .72f))) {
                    Text(tr("Tolak", "Deny"), color = colors.onSurface, fontWeight = FontWeight.SemiBold)
                }
                Button({ decide(true) }, Modifier.testTag("provider_once")) { Text(tr("Izinkan sekali", "Allow once")) }
            }
        }
    }
}
