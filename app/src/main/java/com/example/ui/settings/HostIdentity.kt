package com.example.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.HostMascot
import com.example.ui.components.*
import com.example.ui.i18n.tr

@Composable
private fun HostMascot.label() = when (this) {
    HostMascot.SERVER -> tr("Server Kedip", "Blinky")
    HostMascot.HOUSE -> tr("Rumah", "Home")
    HostMascot.CLOUD -> tr("Awan", "Cloud")
    HostMascot.TERMINAL -> "Terminal"
    HostMascot.FOLDER -> "Folder"
    HostMascot.HERMES -> "Hermes"
    HostMascot.GUARD -> tr("Penjaga", "Guard")
    HostMascot.GIFT -> tr("Hadiah", "Gift")
    HostMascot.BOOK -> tr("Buku", "Book")
}

@Composable
internal fun HostIdentity(name: String, onName: (String) -> Unit, mascot: HostMascot, onMascot: (HostMascot) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Surface(onClick = { open = true }, modifier = Modifier.size(68.dp).springPress().testTag("choose_host_mascot"),
            shape = FieldShape, color = colors.primaryContainer) {
            Box(contentAlignment = Alignment.Center) {
                CompanionArt(mascot.art, Modifier.size(56.dp).testTag("host_art_${mascot.id}"))
                Surface(Modifier.align(Alignment.BottomEnd), shape = FieldShape, color = colors.primary) {
                    Icon(Icons.Default.Edit, tr("Pilih maskot", "Choose mascot") + ", " + mascot.label(), Modifier.padding(4.dp).size(14.dp))
                }
            }
        }
        FormField(name, onName, tr("Nama profil", "Profile name"), Modifier.weight(1f).testTag("profile_name"))
    }
    if (open) FormDialog(onDismissRequest = { open = false }, modifier = Modifier.testTag("host_mascot_picker"),
        title = { Text(tr("Pilih maskot", "Choose mascot"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) },
        text = {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val columns = if (maxWidth < 246.dp || LocalDensity.current.fontScale > 1.2f) 2 else 3
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HostMascot.entries.chunked(columns).forEach { row ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { option ->
                                val chosen = option == mascot
                                Surface(onClick = { onMascot(option); open = false }, shape = FieldShape,
                                    color = if (chosen) colors.primaryContainer else colors.background,
                                    border = if (chosen) BorderStroke(2.dp, colors.primary) else null,
                                    modifier = Modifier.weight(1f).fillMaxHeight().springPress().semantics { selected = chosen }
                                        .testTag("mascot_${option.id}")) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            CompanionArt(option.art, Modifier.size(58.dp), greet = chosen)
                                            Text(option.label(), style = MaterialTheme.typography.labelMedium, color = colors.onSurface,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                                        }
                                        if (chosen) Icon(Icons.Default.CheckCircle, null, Modifier.align(Alignment.TopEnd).padding(5.dp).size(16.dp), tint = colors.primary)
                                    }
                                }
                            }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
        }, confirmButton = { TextButton({ open = false }) { Text(tr("Batal", "Cancel")) } }, dismissButton = {})
}
