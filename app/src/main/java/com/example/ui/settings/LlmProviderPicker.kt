package com.example.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.example.data.model.LlmProvider
import com.example.data.model.ServerConfig
import com.example.data.model.isCustomProvider
import com.example.ui.i18n.tr

private const val ADD_SERVER = "add"

// Built-in providers plus every custom server the user saved. "Tambah server kustom" opens a naming dialog.
@Composable
fun LlmProviderPicker(selected: String, config: ServerConfig, onSelect: (String) -> Unit, onAdd: (String) -> Unit) {
    val unnamed = tr("Server kustom", "Custom server")
    var naming by rememberSaveable { mutableStateOf(false) }
    val servers = config.customServerIds.map { id -> id to config.customName(id).ifBlank { unnamed } }
    val builtIn = LlmProvider.pickable(selected).map { it.id to it.label }
    ChoiceRow(tr("Provider AI", "AI provider"), selected, servers + builtIn + (ADD_SERVER to tr("+ Tambah server kustom", "+ Add custom server")),
        "llm_provider", hint = tr("Pilih 9Router untuk koneksi langsung ke instance kamu. Tambah server kustom untuk instance lain, Magpie, atau server OpenAI-compatible. Tiap koneksi menyimpan URL, API key, dan model sendiri.",
            "Choose 9Router to connect to your instance. Add custom servers for other instances, Magpie or OpenAI-compatible endpoints. Each connection keeps its own URL, API key and model.")) {
        if (it == ADD_SERVER) naming = true else onSelect(it)
    }
    if (naming) NameServerDialog(onDismiss = { naming = false }, onConfirm = { naming = false; onAdd(it) })
}

@Composable
private fun NameServerDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, modifier = Modifier.testTag("add_custom_server_dialog"),
        title = { Text(tr("Tambah server kustom", "Add custom server")) },
        text = {
            OutlinedTextField(name, { name = it.take(40) }, singleLine = true, modifier = Modifier.testTag("custom_server_name_input"),
                label = { Text(tr("Nama server", "Server name")) },
                placeholder = { Text("9Router, Magpie…") })
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank(), modifier = Modifier.testTag("add_custom_server_confirm")) {
                Text(tr("Tambah", "Add"))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Batal", "Cancel")) } })
}

internal fun ServerConfig.isCustom() = isCustomProvider(hermesProvider)
