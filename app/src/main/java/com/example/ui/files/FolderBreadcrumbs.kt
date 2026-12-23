package com.example.ui.files

import com.example.ui.components.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.i18n.tr

@Composable
fun FolderBreadcrumbs(path: String, onNavigate: (String) -> Unit) {
    var edit by remember(path) { mutableStateOf(false) }
    var draft by remember(path) { mutableStateOf(path) }
    val parts = remember(path) { path.split('/').filter(String::isNotEmpty) }
    val scroll = rememberScrollState()
    LaunchedEffect(path, scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(scroll), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onNavigate("/") }, modifier = Modifier.testTag("files_root"), contentPadding = PaddingValues(8.dp)) {
                MiniArt(R.drawable.pal_folder_mini, tr("Folder akar", "Root folder"), 23)
                Text(" /", fontWeight = FontWeight.Bold)
            }
            parts.forEachIndexed { index, part ->
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(16.dp), tint = com.example.ui.components.Lilac)
                TextButton(onClick = { onNavigate("/" + parts.take(index + 1).joinToString("/")) },
                    modifier = Modifier.widthIn(max = 185.dp).testTag("files_crumb_$index"), contentPadding = PaddingValues(8.dp)) {
                    Text(part, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (index == parts.lastIndex) colors.onSurface else colors.primary,
                        fontWeight = if (index == parts.lastIndex) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
        IconButton(onClick = { draft = path; edit = true }, modifier = Modifier.springPress().testTag("files_edit_path")) {
            androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(R.drawable.pal_pencil),
                stringResource(R.string.go_to_folder), Modifier.size(30.dp))
        }
    }
    if (edit) FormDialog(onDismissRequest = { edit = false },
        title = { PanelTitle(Icons.Default.Folder, stringResource(R.string.go_to_folder), pal = Pal.Folder) },
        text = { OutlinedTextField(draft, { draft = it }, label = { Text(stringResource(R.string.folder_path)) }, singleLine = true, shape = FieldShape, modifier = Modifier.fillMaxWidth().testTag("files_path_input")) },
        confirmButton = { Button(modifier = Modifier.springPress(), shape = FieldShape, enabled = draft.startsWith("/") && '\u0000' !in draft, onClick = { onNavigate(draft.trimEnd('/').ifBlank { "/" }); edit = false }) { Text(stringResource(R.string.open)) } },
        dismissButton = { TextButton(onClick = { edit = false }) { Text(stringResource(R.string.cancel)) } })
}
