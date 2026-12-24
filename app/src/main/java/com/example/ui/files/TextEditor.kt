package com.example.ui.files

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.ServerConfig
import com.example.data.sftp.EditIssue
import com.example.data.sftp.EditableText
import com.example.data.sftp.FilePreview
import com.example.data.sftp.RemoteFileItem
import com.example.data.sftp.accessBits
import com.example.ui.i18n.tr

/** An open file. Kept only in memory, and it always saves to the server it came from. */
internal data class TextEditor(
    val path: String, val config: ServerConfig, val document: EditableText? = null, val text: String = "",
    val busy: Boolean = true, val issue: EditIssue? = null, val saved: Boolean = false
) {
    val changed get() = document != null && document.text != text
}

internal fun RemoteFileItem.canEditText() = !isDirectory && permissions.startsWith('-') && sizeBytes in 0L..EditableText.MAX_BYTES &&
    !FilePreview.isImage(name) && name.substringAfterLast('.', "").lowercase() !in binaryExtensions

@Composable
internal fun issueText(issue: EditIssue) = when (issue) {
    EditIssue.TOO_LARGE -> tr("Terlalu besar. Batas editor 128 KB.", "Too large. The editor's limit is 128 KB.")
    EditIssue.NOT_TEXT -> tr("Ini bukan teks UTF-8.", "This is not UTF-8 text.")
    EditIssue.NOT_REGULAR -> tr("Tautan simbolis dan berkas khusus tidak bisa diubah di sini. Buka berkas aslinya.",
        "Symbolic links and special files cannot be changed here. Open the original file.")
    EditIssue.MISSING -> tr("File atau foldernya tidak ada lagi di server.", "The file or its folder is no longer on the server.")
    EditIssue.CHANGED -> tr("File di server berubah sejak dibuka. Tidak ada yang ditimpa. Salin perubahan Anda, lalu buka ulang filenya.",
        "The file changed on the server since it was opened. Nothing was overwritten. Copy your changes, then open the file again.")
    EditIssue.OWNER -> tr("Pemilik atau grup file tidak bisa dipertahankan dengan akun SSH ini, jadi tidak disimpan. File asli tidak berubah.",
        "This SSH account cannot keep the file's owner or group, so nothing was saved. The original is unchanged.")
    EditIssue.PERMISSION -> tr("Akun SSH ini tidak punya izin untuk file atau foldernya. File asli tidak berubah.",
        "This SSH account has no permission for the file or its folder. The original is unchanged.")
    EditIssue.NOT_APPLIED -> tr("Server menerima permintaan, tetapi izinnya tidak berubah.", "The server accepted the request, but the permissions did not change.")
    EditIssue.FAILED -> tr("Gagal. Periksa koneksi, lalu buka ulang file untuk memastikan isinya.", "Failed. Check the connection, then reopen the file to verify its content.")
}

@Composable
internal fun TextEditorDialog(editor: TextEditor, onText: (String) -> Unit, onSave: () -> Unit, onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var leaving by remember { mutableStateOf(false) }
    // While saving, closing would hide whether it worked.
    val saving = editor.busy && editor.document != null
    fun close() {
        if (saving) return
        if (editor.changed) leaving = true else onClose()
    }
    Dialog(::close, DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize().testTag("text_editor"), color = colors.surface) {
            Column(Modifier.systemBarsPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(::close, enabled = !saving) { Icon(Icons.Default.Close, tr("Tutup", "Close")) }
                    Column(Modifier.weight(1f)) {
                        Text(editor.path.substringAfterLast('/') + if (editor.changed) " •" else "", fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${editor.config.sshUser}@${editor.config.sshHost}:${editor.path}", style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Button(onSave, enabled = editor.changed && !editor.busy, modifier = Modifier.testTag("editor_save")) { Text(tr("Simpan", "Save")) }
                }
                if (editor.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                editor.issue?.let { Text(issueText(it), Modifier.testTag("editor_issue"), color = colors.error, style = MaterialTheme.typography.bodyMedium) }
                if (editor.saved && !editor.changed) Text(tr("Tersimpan di server.", "Saved on the server."), color = colors.primary,
                    style = MaterialTheme.typography.bodyMedium)
                if (editor.document != null) BasicTextField(editor.text, onText, Modifier.weight(1f).fillMaxWidth()
                    .background(colors.surfaceVariant, RoundedCornerShape(12.dp)).padding(12.dp).testTag("editor_text"),
                    readOnly = editor.busy, cursorBrush = SolidColor(colors.primary),
                    textStyle = TextStyle(color = colors.onSurface, fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false))
            }
        }
        if (leaving) AlertDialog(onDismissRequest = { leaving = false },
            title = { Text(tr("Buang perubahan?", "Discard changes?")) },
            text = { Text(tr("Perubahan belum disimpan di server.", "Your changes are not saved on the server.")) },
            confirmButton = { TextButton({ leaving = false; onClose() }, Modifier.testTag("editor_discard")) {
                Text(tr("Buang", "Discard"), color = colors.error) } },
            dismissButton = { TextButton({ leaving = false }) { Text(tr("Lanjut edit", "Keep editing")) } })
    }
}

@Composable
internal fun PermissionDialog(item: RemoteFileItem, onDismiss: () -> Unit, onApply: (Int) -> Unit) {
    val before = remember(item) { accessBits(item.permissions) }
    var mode by remember(item) { mutableIntStateOf(before ?: 0) }
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    val owners = listOf(tr("Pemilik", "Owner"), tr("Grup", "Group"), tr("Lainnya", "Others"))
    val rights = listOf(tr("Baca", "Read"), tr("Tulis", "Write"), if (item.isDirectory) tr("Masuk", "Enter") else tr("Jalankan", "Run"))
    AlertDialog(onDismissRequest = onDismiss, modifier = Modifier.testTag("permission_dialog"),
        title = { Text(tr("Ubah izin", "Change permissions")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(item.path, style = small, color = colors.onSurfaceVariant)
                if (before == null) Text(tr("Server tidak melaporkan izin saat ini.", "The server did not report the current permissions."), color = colors.error)
                else {
                    Row { Spacer(Modifier.weight(1.2f)); rights.forEach { Text(it, Modifier.weight(1f), style = small) } }
                    owners.forEachIndexed { who, owner ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(owner, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium)
                            rights.forEachIndexed { right, _ ->
                                val bit = 1 shl (8 - who * 3 - right)
                                Checkbox(mode and bit != 0, { mode = if (it) mode or bit else mode and bit.inv() },
                                    Modifier.weight(1f).testTag("permission_${who}_$right"))
                            }
                        }
                    }
                    Text("${octal(before)} → ${octal(mode)}", fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold,
                        modifier = Modifier.testTag("permission_mode"))
                    if (mode and 2 != 0) Text(tr("Semua akun di server bisa mengubahnya.", "Every account on the server can change it."), color = colors.error, style = small)
                    if (mode and 0x100 == 0) Text(tr("Pemiliknya sendiri tidak bisa membacanya lagi.", "Its own owner can no longer read it."), color = colors.error, style = small)
                    if (item.isDirectory) Text(tr("Hanya folder ini, bukan isinya.", "Only this folder, not its contents."), style = small, color = colors.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TextButton({ onApply(mode) }, enabled = before != null && mode != before,
            modifier = Modifier.testTag("permission_apply")) { Text(tr("Terapkan", "Apply")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Batal", "Cancel")) } })
}

private fun octal(mode: Int) = mode.toString(8).padStart(3, '0')
