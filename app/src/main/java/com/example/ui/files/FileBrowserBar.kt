package com.example.ui.files

import com.example.ui.components.*
import androidx.compose.ui.semantics.selected
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.ui.i18n.tr

@Composable
internal fun FileBrowserBar(host: String?, path: String, query: String, sort: String, hidden: Boolean,
    onHistory: () -> Unit, onFolder: () -> Unit, onFile: () -> Unit, onReload: () -> Unit,
    onNavigate: (String) -> Unit, onQuery: (String) -> Unit, onSort: (String) -> Unit, onHidden: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var actions by remember { mutableStateOf(false) }
    var sorting by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 5.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        CompanionArt(Pal.Folder, Modifier.padding(end = 10.dp).size(60.dp), path)
        Column(Modifier.weight(1f)) {
            Text(tr("Berkas", "Files"), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = colors.onBackground)
            if (host != null) Text("SFTP  ·  $host", color = colors.onSurfaceVariant, fontSize = 12.sp,
                lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onHistory, Modifier.springPress().testTag("transfer_history_button")) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.pal_history),
                stringResource(R.string.transfer_history), Modifier.size(34.dp))
        }
        if (host != null) Box {
            IconButton({ actions = true }, Modifier.springPress().testTag("files_actions")) {
                Box(Modifier.size(36.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                    MiniArt(R.drawable.pal_plus, stringResource(R.string.files_actions), 29)
                }
            }
            AppMenu(actions, { actions = false }) {
                Row(Modifier.width(272.dp).padding(10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ArtChoice(Pal.MiniFolder, stringResource(R.string.new_folder), Modifier.testTag("new_folder_button"),
                        enabled = path.isNotBlank()) { actions = false; onFolder() }
                    ArtChoice(Pal.Doc, stringResource(R.string.new_file), Modifier.testTag("new_file_button"),
                        enabled = path.isNotBlank()) { actions = false; onFile() }
                }
                HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                DropdownMenuItem(text = { Text(tr("Muat ulang", "Refresh")) }, leadingIcon = { MiniArt(R.drawable.pal_refresh, size = 23) },
                    onClick = { actions = false; onReload() })
            }
        }
    }
    if (host == null) return
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val hint = tr("Cari di folder dan subfolder", "Search folder and subfolders")
        BasicTextField(query, onQuery, Modifier.weight(1f).testTag("files_search").semantics { contentDescription = hint },
            singleLine = true, textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.onSurface),
            cursorBrush = SolidColor(colors.primary), decorationBox = { field ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).background(colors.surface, RoundedCornerShape(18.dp))
                    .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    MiniArt(R.drawable.pal_search, size = 25)
                    Box(Modifier.weight(1f).padding(horizontal = 9.dp)) {
                        if (query.isEmpty()) Text(hint, color = colors.onSurfaceVariant, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        field()
                    }
                    if (query.isNotEmpty()) IconButton({ onQuery("") }) {
                        Icon(Icons.Default.Close, tr("Hapus pencarian", "Clear search"), tint = com.example.ui.components.Coral)
                    }
                }
            })
        Box {
            IconButton({ sorting = true }, Modifier.testTag("files_sort")) {
                MiniArt(R.drawable.pal_sort, stringResource(R.string.files_sort))
            }
            AppMenu(sorting, { sorting = false }) {
                Text(tr("Urutkan berdasarkan", "Sort by"), modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
                listOf("name" to R.string.sort_name, "modified" to R.string.sort_modified, "size" to R.string.sort_size).forEach { (value, label) ->
                    val (icon, tint) = when (value) {
                        "name" -> Icons.Default.SortByAlpha to colors.primary
                        "size" -> Icons.Default.Storage to Lilac
                        else -> Icons.Default.Schedule to Gold
                    }
                    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { onSort(value); sorting = false },
                        modifier = Modifier.semantics { selected = sort == value },
                        leadingIcon = { Icon(icon, null, tint = tint) },
                        trailingIcon = { if (sort == value) Icon(Icons.Default.CheckCircle, null, tint = colors.primary) })
                }
                HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                Row(Modifier.fillMaxWidth().toggleable(hidden, role = Role.Switch, onValueChange = { onHidden(); sorting = false })
                    .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MiniArt(R.drawable.pal_peek, size = 23)
                    Text(stringResource(R.string.hidden_files), Modifier.weight(1f))
                    FaceSwitch(hidden)
                }
            }
        }
    }
    FolderBreadcrumbs(path, onNavigate)
}
