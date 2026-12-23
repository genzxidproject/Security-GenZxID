package com.example.ui.files

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.sftp.DownloadedDocument
import com.example.data.sftp.RemoteFileItem
import com.example.ui.components.CompanionArt
import com.example.ui.components.FixedListDialog
import com.example.ui.components.Pal
import com.example.ui.i18n.tr

internal data class TransferChoice(val name: String, val size: Long = -1, val replaces: Boolean = false)

@Composable
internal fun DownloadReview(files: List<RemoteFileItem>, onDismiss: () -> Unit, onConfirm: (Boolean) -> Unit) {
    TransferReview(files.map { TransferChoice(it.name, it.sizeBytes) }, files.size, destination = null,
        canOpen = files.singleOrNull()?.canAutoOpen() == true, onDismiss = onDismiss, onConfirm = onConfirm)
}

@Composable
internal fun TransferReview(files: List<TransferChoice>, count: Int, destination: String?, canOpen: Boolean,
                            onDismiss: () -> Unit, uploadError: String? = null,
                            uploadOptions: (@Composable (Int) -> Unit)? = null, onConfirm: (Boolean) -> Unit) {
    val upload = destination != null
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val size = if (files.isNotEmpty() && files.all { it.size >= 0 }) Formatter.formatShortFileSize(context, files.sumOf { it.size }) else null
    val replacements = files.count { it.replaces }
    val title = if (upload) tr("Unggah $count file", if (count == 1) "Upload 1 file" else "Upload $count files")
        else tr("Unduh $count file", if (count == 1) "Download 1 file" else "Download $count files")
    FixedListDialog(onDismiss) {
        Column(Modifier.fillMaxWidth().padding(10.dp).testTag("transfer_review"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CompanionArt(if (upload) Pal.Server else Pal.Folder, Modifier.size(64.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    val route = if (upload) tr("HP → Server", "Device → Server") else tr("Server → HP", "Server → Device")
                    Text(listOfNotNull(route, size).joinToString("  ·  "), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 380.dp)
                .background(colors.surfaceContainer, RoundedCornerShape(18.dp)), contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
                    Text(destination ?: tr("Pilih folder di HP. File dengan nama yang sama akan disimpan sebagai salinan.",
                        "Choose a folder on your device. Matching names will be saved as copies."),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
                if (uploadError != null) item { Text(uploadError, color = colors.error) }
                else if (files.isEmpty()) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                itemsIndexed(files) { index, file ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        FileArt(FileCategory.forName(file.name), Modifier.size(36.dp))
                        Column(Modifier.weight(1f)) {
                            Text(file.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            if (file.replaces) Text(tr("Mengganti file yang ada", "Replaces existing file"), color = colors.error,
                                style = MaterialTheme.typography.labelMedium)
                        }
                        if (count > 1 && file.size >= 0) Text(Formatter.formatShortFileSize(context, file.size),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    uploadOptions?.invoke(index)
                }
            }
            if (replacements > 0) Text(tr("$replacements file di server akan diganti.",
                if (replacements == 1) "1 server file will be replaced." else "$replacements server files will be replaced."),
                style = MaterialTheme.typography.bodyMedium, color = colors.error)
            if (canOpen && !upload) Row(Modifier.fillMaxWidth().toggleable(open, role = Role.Checkbox, onValueChange = { open = it })
                .heightIn(min = 48.dp).testTag("download_auto_open"), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(open, null, Modifier.padding(end = 12.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("Buka setelah diunduh", "Open after download"), style = MaterialTheme.typography.titleSmall)
                    Text(tr("Hanya saat tab Berkas masih terbuka.", "Only while the Files tab stays open."),
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onDismiss) { Text(tr("Batal", "Cancel")) }
                Button({ onConfirm(open) }, enabled = files.size == count && count > 0,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("transfer_confirm")) {
                    Icon(if (upload) Icons.Default.FileUpload else Icons.Default.FolderOpen, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(when {
                        replacements > 0 -> tr("Timpa dan unggah", "Replace and upload")
                        upload -> tr("Unggah", "Upload")
                        else -> tr("Pilih folder", "Choose folder")
                    })
                }
            }
        }
    }
}

@Composable
internal fun DownloadPanel(state: FilesUiState, onCancel: () -> Unit, onDismiss: () -> Unit,
                           onRetry: (() -> Unit)? = null, onOpen: (DownloadedDocument, DownloadAction) -> Unit) {
    val result = state.downloadResult
    if (!state.isDownloading && result == null) return
    val colors = MaterialTheme.colorScheme
    val failed = result != null && result.saved.size < result.total && !result.cancelled
    var index by remember(result) { mutableIntStateOf(0) }
    val file = result?.saved?.getOrNull(index)
    val title = when {
        result == null -> stringResource(R.string.files_downloading)
        result.cancelled -> tr("Unduhan dibatalkan", "Download cancelled")
        failed && file == null -> tr("Unduhan gagal", "Download failed")
        result.total == 1 -> tr("File tersimpan", "File saved")
        else -> tr("${result.saved.size}/${result.total} file tersimpan", "${result.saved.size}/${result.total} files saved")
    }
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("download_panel"),
        shape = RoundedCornerShape(20.dp), color = colors.surface) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CompanionArt(if (state.isDownloading) Pal.Folder else if (failed || result?.cancelled == true) Pal.Cloud else Pal.Gift, Modifier.size(48.dp))
                Column(Modifier.weight(1f)) {
                    Text(title + (state.downloadPercent?.let { " · $it%" } ?: ""), fontWeight = FontWeight.Bold,
                        color = if (failed) colors.error else colors.onSurface, style = MaterialTheme.typography.titleSmall)
                    val name = state.downloadingFileName ?: file?.name ?: result?.failedNames?.firstOrNull()
                    if (name != null) Text(name, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                IconButton(if (state.isDownloading) onCancel else onDismiss) {
                    Icon(Icons.Default.Close, if (state.isDownloading) stringResource(R.string.files_download_cancel) else tr("Tutup", "Close"), tint = com.example.ui.components.Coral)
                }
            }
            if (state.isDownloading) {
                if (state.downloadPercent != null) LinearProgressIndicator(progress = { state.downloadPercent / 100f }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (result?.cancelled == true && file != null) Text(stringResource(R.string.files_download_cancelled),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (failed) Text(stringResource(R.string.files_download_failed) + if (file != null) "\n" + result?.failedNames?.take(3)?.joinToString(", ") else "",
                style = MaterialTheme.typography.bodySmall, color = colors.error, maxLines = 4, overflow = TextOverflow.Ellipsis)
            if (file != null) {
                if (result.saved.size > 1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ index-- }, enabled = index > 0) { Icon(Icons.Default.ChevronLeft, tr("Sebelumnya", "Previous")) }
                    Text("${index + 1} / ${result.saved.size}", style = MaterialTheme.typography.labelMedium)
                    IconButton({ index++ }, enabled = index < result.saved.lastIndex) { Icon(Icons.Default.ChevronRight, tr("Berikutnya", "Next")) }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton({ onOpen(file, DownloadAction.OPEN_FOLDER) }, Modifier.weight(1f).testTag("download_open_folder"), contentPadding = PaddingValues(8.dp)) {
                        Text(tr("Buka folder", "Open folder"))
                    }
                    Button({ onOpen(file, DownloadAction.OPEN_WITH) }, Modifier.weight(1f).testTag("download_open_with"), contentPadding = PaddingValues(8.dp)) {
                        Text(tr("Buka dengan", "Open with"))
                    }
                }
            }
            if (onRetry != null) TextButton(onRetry, Modifier.testTag("download_retry")) {
                Text(tr("Coba lagi", "Try again"))
            }
        }
    }
}
