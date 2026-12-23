package com.example.ui.files

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.work.WorkManager
import com.example.R
import com.example.data.transfer.*
import com.example.data.security.EncryptedStorage
import com.example.ui.components.CompanionArt
import com.example.ui.components.Mint
import com.example.ui.components.Pal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferHistorySheet(store: TransferStore, selectedId: String?, onSelect: (String?) -> Unit,
    onOpenFolder: (UploadBatch, String) -> Unit, onDismiss: () -> Unit, onReselectSource: (UploadBatch) -> Unit = {}) {
    val context = LocalContext.current
    val batches by store.state.collectAsState()
    val selected = batches.firstOrNull { it.id == selectedId }
    val scope = rememberCoroutineScope()
    var retryTarget by remember(selectedId) { mutableStateOf<UploadBatch?>(null) }
    var issue by remember(selectedId) { mutableStateOf<UploadIssue?>(null) }
    var retrying by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("transfer_history_sheet"),
        containerColor = colors.surface, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CompanionArt(Pal.Folder, Modifier.padding(end = 12.dp).size(52.dp), selectedId)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(if (selectedId == null) R.string.transfer_history else R.string.transfer_details),
                        style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    if (selected != null) Text(
                        if (selected.active) stringResource(R.string.upload_summary_short, selected.succeeded, selected.entries.size)
                        else stringResource(R.string.upload_summary, selected.succeeded, selected.failed, selected.cancelled),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.testTag("close_transfer_history")) {
                    Icon(Icons.Default.Close, stringResource(R.string.close), tint = com.example.ui.components.Coral)
                }
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 460.dp).testTag("transfer_history_list"),
                state = key(selectedId) { rememberLazyListState() }, contentPadding = PaddingValues(vertical = 10.dp)) {
                when {
                    selectedId != null && selected == null -> item { Text(stringResource(R.string.transfer_missing)) }
                    selected != null -> {
                        item {
                            if (selected.active) OutlinedButton(onClick = {
                                runCatching { WorkManager.getInstance(context).cancelWorkById(UUID.fromString(selected.workId)) }
                            }) { Text(stringResource(R.string.cancel_upload)) }
                            else if (selected.failed > 0 && selected.host.isNotBlank()) {
                                OutlinedButton(enabled = !retrying, onClick = { retryTarget = selected }, modifier = Modifier.testTag("retry_failed_uploads")) {
                                    Text(stringResource(R.string.upload_retry_failed, selected.failed))
                                }
                            }
                            issue?.let { Text(stringResource(it.label), color = colors.error, style = MaterialTheme.typography.bodyMedium) }
                            if (issue == UploadIssue.SOURCE && selected.retryable.map { it.destination }.distinct().size == 1) {
                                TextButton(onClick = { onReselectSource(selected) }) { Text(stringResource(R.string.choose_source_files)) }
                            }
                        }
                        selected.entries.groupBy { it.destination }.forEach { (path, entries) ->
                            item {
                                Column(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                                    Text(stringResource(R.string.upload_destination, selected.profileName), color = colors.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(path, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    TextButton(onClick = { onOpenFolder(selected, path) }, contentPadding = PaddingValues(horizontal = 4.dp),
                                        modifier = Modifier.testTag("view_upload_folder")) {
                                        Icon(Icons.Default.FolderOpen, null, modifier = Modifier.size(19.dp), tint = com.example.ui.components.Gold)
                                        Spacer(Modifier.width(8.dp))
                                        Text(stringResource(R.string.upload_view_folder))
                                    }
                                }
                                HorizontalDivider(color = colors.outlineVariant)
                            }
                            items(entries, contentType = { "transfer_entry" }) { TransferFileRow(it) }
                        }
                    }
                    batches.isEmpty() -> item { Text(stringResource(R.string.no_transfers), modifier = Modifier.padding(vertical = 16.dp)) }
                    else -> items(batches, key = { it.id }, contentType = { "transfer_batch" }) { batch ->
                        Row(Modifier.fillMaxWidth().clickable { onSelect(batch.id) }.testTag("transfer_batch_${batch.id}").padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            val name = batch.entries.firstOrNull()?.name.orEmpty()
                            FileArt(FileCategory.forName(name), Modifier.size(40.dp))
                            Column(Modifier.weight(1f)) {
                                Text(displayUploadName(name, stringResource(R.string.upload_file_fallback)), fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(if (batch.active) stringResource(R.string.uploads_running) else stringResource(R.string.upload_summary_short, batch.succeeded, batch.entries.size),
                                    style = MaterialTheme.typography.bodySmall)
                                val locale = LocalConfiguration.current.locales[0]
                                val date = remember(batch.createdAt, locale, java.util.TimeZone.getDefault().id) {
                                    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(batch.createdAt))
                                }
                                Text("${batch.profileName} · $date", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                if (selectedId != null) TextButton(enabled = !retrying, onClick = { onSelect(null) }) { Text(stringResource(R.string.transfer_history)) }
                if (selectedId == null && batches.any { !it.active }) TextButton(onClick = { store.clearFinished() }) { Text(stringResource(R.string.clear_finished)) }
            }
        }
    }
    retryTarget?.let { batch ->
        val failed = batch.retryable
        val folder = failed.map { it.destination }.distinct().singleOrNull()
        UploadReview(failed.size, listOfNotNull(batch.profileName, folder).joinToString(" · "),
            onDismiss = { retryTarget = null }, load = {
                val profile = EncryptedStorage(context).loadProfiles().firstOrNull { it.id == batch.profileId }
                    ?: throw UploadException(UploadIssue.PROFILE)
                if (!batch.matchesTarget(profile.config)) throw UploadException(UploadIssue.TARGET)
                reviewUploads(failed, profile.config)
            }) { entries ->
            retryTarget = null
            retrying = true
            scope.launch {
                val result = withContext(Dispatchers.IO) { runCatching { UploadQueue.retry(context.applicationContext, batch.id, entries) } }
                retrying = false
                result.onSuccess { onSelect(it) }.onFailure { issue = (it as? UploadException)?.issue ?: UploadIssue.UNKNOWN }
            }
        }
    }
}

@Composable
internal fun TransferFileRow(entry: UploadEntry) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val (label, color) = when (entry.state) {
        UploadState.SUCCEEDED -> R.string.transfer_done to Mint
        UploadState.FAILED -> R.string.transfer_failed to colors.error
        UploadState.CANCELLED -> R.string.transfer_cancelled to colors.onSurfaceVariant
        UploadState.QUEUED -> R.string.transfer_queued to colors.onSurfaceVariant
        UploadState.UPLOADING -> R.string.transfer_uploading to colors.primary
    }
    val uploading = entry.state == UploadState.UPLOADING
    val size = when {
        uploading && entry.size > 0 -> "${Formatter.formatShortFileSize(context, entry.bytes)} / ${Formatter.formatShortFileSize(context, entry.size)}"
        entry.size >= 0 -> Formatter.formatShortFileSize(context, entry.size)
        uploading || entry.state == UploadState.SUCCEEDED -> Formatter.formatShortFileSize(context, entry.bytes)
        else -> stringResource(R.string.upload_size_unknown)
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FileArt(FileCategory.forName(entry.name), Modifier.size(42.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(displayUploadName(entry.name, stringResource(R.string.upload_file_fallback)), fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("${stringResource(label)} · $size", color = color, style = MaterialTheme.typography.labelMedium)
            if (uploading) {
                if (entry.size > 0) LinearProgressIndicator(progress = { (entry.bytes.toFloat() / entry.size).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (entry.state == UploadState.FAILED) Text(stringResource(UploadIssue.from(entry.error).label),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}
