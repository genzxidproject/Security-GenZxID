package com.example.ui.files

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.data.transfer.UploadChoice
import com.example.data.transfer.UploadEntry
import com.example.data.transfer.UploadIssue
import com.example.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun UploadReview(count: Int, destination: String, onDismiss: () -> Unit,
                          load: suspend () -> List<UploadChoice>, onConfirm: (List<UploadEntry>) -> Unit) {
    var choices by remember { mutableStateOf(emptyList<UploadChoice>()) }
    var issue by remember { mutableStateOf<UploadIssue?>(null) }
    var replacements by remember { mutableStateOf(emptySet<Int>()) }
    var submitted by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        try {
            choices = withContext(Dispatchers.IO) { load() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            issue = UploadIssue.from(error.message.orEmpty())
        }
    }
    val multipleFolders = choices.any { it.source.destination != choices.first().source.destination }
    val rows = choices.mapIndexed { index, choice ->
        TransferChoice(choice.source.sourceName, choice.source.size, index in replacements)
    }
    TransferReview(rows, count, destination, false, onDismiss, uploadError = issue?.let { stringResource(it.label) },
        uploadOptions = { index ->
            val choice = choices[index]
            val replace = choice.replace
            if (multipleFolders) Text(choice.source.destination, style = MaterialTheme.typography.bodySmall)
            if (replace == null) {
                if (choice.keep.name != choice.source.sourceName) Text(
                    tr("Simpan sebagai ${choice.keep.name}", "Save as ${choice.keep.name}"),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            } else {
                Column(Modifier.fillMaxWidth().selectableGroup()) {
                    Text(tr("${replace.name} sudah ada di server.", "${replace.name} already exists on the server."),
                        style = MaterialTheme.typography.bodyMedium)
                    UploadOption(tr("Simpan keduanya", "Keep both"), choice.keep.name, index !in replacements,
                        "upload_keep_$index") { replacements = replacements - index }
                    UploadOption(tr("Timpa", "Replace"), replace.name, index in replacements,
                        "upload_replace_$index") { replacements = replacements + index }
                }
            }
        }) {
        if (!submitted && choices.size == count) {
            submitted = true
            onConfirm(choices.mapIndexed { index, choice ->
                if (index in replacements) requireNotNull(choice.replace) else choice.keep
            })
        }
    }
}

@Composable
private fun UploadOption(label: String, target: String, selected: Boolean, tag: String, select: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag(tag)
        .selectable(selected, role = Role.RadioButton, onClick = select), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, modifier = Modifier.padding(end = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(target, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
