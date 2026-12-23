package com.example.ui.hermes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.agent.*
import com.example.data.model.ServerConfig
import com.example.ui.components.CompanionArt
import com.example.ui.components.Pal
import com.example.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

@Composable
internal fun AgentFileDialog(config: ServerConfig, files: List<ChatUpload.ServerFile>, recipient: String,
    authorized: () -> Boolean, onDismiss: () -> Unit, onUploaded: (List<String>) -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val allowed by rememberUpdatedState(authorized)
    val deliver by rememberUpdatedState(onUploaded)
    val batch = remember(config, files) {
        AgentUpload(config, files.map { file -> AgentFile(file.name, file.size) {
            requireNotNull(context.contentResolver.openInputStream(file.uri))
        } })
    }
    var busy by remember(batch) { mutableStateOf(false) }
    var sent by remember(batch) { mutableLongStateOf(0L) }
    var failed by remember(batch) { mutableStateOf<String?>(null) }
    val total = if (files.all { it.size != null }) files.sumOf { it.size ?: 0L } else null
    val error = tr("Pesan belum terkirim. Cek koneksi dan akses SFTP, lalu coba lagi.",
        "Message not sent. Check your connection and SFTP access, then retry.")
    val tooLarge = tr("Total file asli melebihi 50 MB.", "Original files exceed 50 MB in total.")
    fun size(n: Long) = if (n >= 1024 * 1024) "%.1f MiB".format(n / 1048576.0)
        else android.text.format.Formatter.formatFileSize(context, n)
    fun upload() {
        if (busy) return
        if (!allowed()) { onDismiss(); return }
        busy = true
        failed = null
        scope.launch {
            val paths = try { batch.send { sent = it } }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: AgentFileTooLarge) { failed = tooLarge; null }
            catch (_: Exception) { failed = error; null }
            finally { busy = false }
            ensureActive()
            if (paths != null) {
                if (allowed()) deliver(paths) else onDismiss()
            }
        }
    }
    val title = when {
        busy -> tr("Mengunggah…", "Uploading…")
        failed != null -> tr("${batch.completed} dari ${files.size} selesai", "${batch.completed} of ${files.size} uploaded")
        else -> tr("Kirim ke $recipient?", "Send to $recipient?")
    }
    ChatReview(Pal.Cloud, title, "${config.sshUser}@${config.sshHost}:${config.sshPort}", onDismiss,
        if (failed != null) tr("Coba lagi", "Retry") else tr("Unggah & kirim", "Upload & send"), ::upload,
        enabled = !busy && failed != tooLarge, tag = "confirm_agent_upload") {
        Column(Modifier.fillMaxWidth().background(colors.surfaceContainerHigh, RoundedCornerShape(16.dp)).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            files.forEach { file ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CompanionArt(Pal.Doc, Modifier.size(28.dp))
                    Text(file.name, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    file.size?.let { Text(size(it), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
                }
            }
        }
        if (busy) {
            if (total != null && total > 0) LinearProgressIndicator(progress = { (sent.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(size(sent) + (total?.let { " / ${size(it)}" } ?: ""), style = MaterialTheme.typography.labelMedium)
        }
        failed?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodyMedium) }
        Text(tr("Agent menerima lokasi file. File asli dan metadata tetap di folder Hermes-Chat-… di server, termasuk saat dibatalkan. Hapus lewat Berkas.",
            "The agent receives file paths. Originals and metadata can remain in Hermes-Chat-… on the server after cancellation. Remove them in Files."),
            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}
