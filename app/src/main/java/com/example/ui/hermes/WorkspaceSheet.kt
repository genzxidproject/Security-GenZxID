package com.example.ui.hermes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.agent.WorkspaceDirectory
import com.example.data.agent.validWorkspace
import com.example.ui.components.CompanionArt
import com.example.ui.components.Pal
import com.example.ui.i18n.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

@Composable
internal fun WorkspaceButton(path: String?, enabled: Boolean, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 44.dp)
        .clickable(enabled = enabled, onClick = open).testTag("chat_workspace").padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CompanionArt(Pal.MiniFolder, Modifier.size(26.dp))
        Text(path?.let { if (it.length > 32) "…/" + it.substringAfterLast('/') else it } ?: tr("Pilih folder kerja", "Choose working folder"), Modifier.weight(1f, fill = false),
            style = MaterialTheme.typography.labelLarge, color = if (path == null) colors.onSurfaceVariant else colors.primary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WorkspaceSheet(initial: String?, selected: String?, load: suspend (String?) -> WorkspaceDirectory,
    dismiss: () -> Unit, apply: (String?) -> Unit) {
    var destination by remember { mutableStateOf(initial) }
    var path by remember { mutableStateOf(initial.orEmpty()) }
    var page by remember { mutableStateOf<WorkspaceDirectory?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    fun open(next: String?) {
        destination = next
        path = next.orEmpty()
        page = null
        failed = false
        attempt++
    }
    LaunchedEffect(attempt) {
        try {
            val result = load(destination)
            ensureActive()
            path = result.path
            page = result
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { ensureActive(); failed = true }
    }
    val loading = page == null && !failed
    val here = page?.takeIf { it.path == path }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surface) {
        Column(Modifier.fillMaxWidth().testTag("workspace_sheet").imePadding().padding(horizontal = 18.dp).padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CompanionArt(Pal.Folder, Modifier.size(44.dp), loading)
                Column(Modifier.weight(1f)) {
                    Text(tr("Folder kerja", "Working folder"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(tr("Hermes Agent · Obrolan ini", "Hermes Agent · This chat"), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                }
                IconButton(dismiss) { Icon(Icons.Default.Close, tr("Tutup", "Close"), tint = com.example.ui.components.Coral) }
            }
            OutlinedTextField(path, { path = it }, Modifier.fillMaxWidth().testTag("workspace_path"),
                shape = RoundedCornerShape(18.dp), readOnly = loading, maxLines = 3,
                label = { Text(tr("Lokasi di server", "Server path")) },
                leadingIcon = { IconButton({ open(null) }, enabled = !loading) { Icon(Icons.Default.Home, tr("Folder awal", "Home folder"), tint = com.example.ui.components.Gold) } },
                trailingIcon = { IconButton({ open(path) }, Modifier.testTag("workspace_go"), enabled = !loading && validWorkspace(path)) {
                    Icon(if (here == null) Icons.AutoMirrored.Filled.ArrowForward else Icons.Default.Refresh, tr("Buka lokasi", "Open location"))
                } })
            Text(tr("Lokasi ini ikut dikirim bersama pesan berikutnya. Hermes membaca file sesuai izin server.",
                "This path is sent with future messages. Hermes reads files using its server permissions."),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (here == null) {
                Text(when {
                    !validWorkspace(path) && path.isNotEmpty() -> tr("Masukkan lokasi lengkap mulai dari /.", "Enter an absolute path starting with /.")
                    failed && path == destination.orEmpty() -> tr("Folder tidak bisa dibuka. Cek lokasi, izin, dan koneksi SSH.", "Cannot open folder. Check the path, permissions and SSH connection.")
                    else -> tr("Buka lokasi untuk memeriksanya dulu.", "Open this path to check it first.")
                }, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 320.dp)) {
                if (!loading && validWorkspace(path) && path != "/") item {
                    TextButton({ open(path.substringBeforeLast('/').ifEmpty { "/" }) }, Modifier.testTag("workspace_up")) {
                        Icon(Icons.Default.ArrowUpward, null, Modifier.size(18.dp), tint = com.example.ui.components.Mint)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Naik satu folder", "Up one folder"))
                    }
                }
                if (here != null) {
                    items(here.folders, key = { it }) { name ->
                        Row(Modifier.fillMaxWidth().clickable { open("${here.path.removeSuffix("/")}/$name") }
                            .heightIn(min = 54.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CompanionArt(Pal.MiniFolder, Modifier.size(30.dp))
                            Text(name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Icon(Icons.Default.ChevronRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                        }
                    }
                    if (here.truncated) item { Text(tr("Daftar dibatasi. Ketik lokasi lengkap untuk folder lain.", "Listing limited. Type the full path for other folders.")) }
                    else if (here.folders.isEmpty()) item {
                        Text(tr("Tidak ada subfolder yang terlihat.", "No visible subfolders."), Modifier.padding(12.dp), color = colors.onSurfaceVariant)
                    }
                }
            }
            Button({ here?.let { apply(it.path) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("workspace_apply"), enabled = here != null) {
                Text(tr("Pakai folder ini", "Use this folder"))
            }
            if (selected != null) TextButton({ apply(null) }, Modifier.fillMaxWidth().testTag("workspace_remove")) {
                Text(tr("Lepas folder dari chat", "Remove folder from chat"))
            }
        }
    }
}
