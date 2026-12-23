package com.example.ui.settings

import com.example.R
import com.example.ui.components.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.LlmProvider
import com.example.data.model.isCustomProvider
import com.example.ui.i18n.tr
import com.example.ui.theme.TerminalGreen

@Composable
internal fun ProfileOptions(state: SettingsUiState, onSelect: (String) -> Unit, onAdd: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Pilih profil", "Choose profile"), Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            TextButton(onAdd, Modifier.springPress().testTag("add_host")) {
                MiniArt(R.drawable.pal_plus, size = 24)
                Text(tr("Tambah host", "Add host"))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = if (maxWidth < 300.dp || androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f) 1 else 2
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                state.profiles.chunked(columns).forEach { profiles ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        profiles.forEach { profile ->
                            val active = profile.id == state.activeProfileId
                            val config = profile.config
                            val mascot = if (active) state.profileMascot else profile.mascot
                            Surface(Modifier.weight(1f).springPress(), shape = RoundedCornerShape(20.dp),
                                color = if (active) colors.primaryContainer else colors.surface,
                                border = if (active) BorderStroke(2.dp, colors.primary) else null) {
                                Column(Modifier.selectable(active, role = Role.RadioButton, onClick = { onSelect(profile.id) }).padding(14.dp)) {
                                    Box(Modifier.fillMaxWidth()) {
                                        CompanionArt(mascot.art, Modifier.size(74.dp, 60.dp).testTag("profile_art_${profile.id}_${mascot.id}"), active)
                                        if (active) Icon(Icons.Default.CheckCircle, tr("Profil aktif", "Active profile"),
                                            Modifier.align(Alignment.TopEnd).size(21.dp), tint = colors.primary)
                                    }
                                    Text(if (active) state.profileName.ifBlank { profile.name } else profile.name, fontWeight = FontWeight.Bold,
                                        fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(if (config.isSshConfigured) "${config.sshUser}@${config.sshHost}" else tr("SSH belum diatur", "SSH not set up"),
                                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ProfileMenu(canDelete: Boolean, onClear: () -> Unit, onDelete: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton({ expanded = true }, Modifier.testTag("profile_options")) {
            Icon(Icons.Default.MoreVert, tr("Kelola profil", "Manage profile"), tint = com.example.ui.components.Lilac)
        }
        AppMenu(expanded, { expanded = false }) {
            DropdownMenuItem({ Text(tr("Kosongkan isian koneksi", "Clear connection fields")) },
                { expanded = false; onClear() }, Modifier.testTag("clear_profile_fields"), leadingIcon = { MiniArt(R.drawable.pal_keys, size = 26) })
            if (canDelete) DropdownMenuItem({ Text(tr("Hapus profil aktif", "Delete active profile"), color = MaterialTheme.colorScheme.error) },
                { expanded = false; onDelete() }, Modifier.testTag("delete_profile"), leadingIcon = { MiniArt(R.drawable.pal_trash, size = 26) })
        }
    }
}

@Composable
internal fun FormField(value: String, change: (String) -> Unit, label: String, modifier: Modifier = Modifier,
                       type: KeyboardType = KeyboardType.Text, readOnly: Boolean = false, hidden: Boolean = false,
                       error: Boolean = false, trailing: (@Composable () -> Unit)? = null) {
    val fill = MaterialTheme.colorScheme.surfaceContainer
    TextField(value = value, onValueChange = change, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        modifier = modifier.fillMaxWidth(), readOnly = readOnly, singleLine = true, isError = error,
        keyboardOptions = KeyboardOptions(keyboardType = type), trailingIcon = trailing,
        visualTransformation = if (hidden) PasswordVisualTransformation() else VisualTransformation.None,
        colors = TextFieldDefaults.colors(unfocusedContainerColor = fill, focusedContainerColor = fill,
            unfocusedIndicatorColor = Color.Transparent, focusedIndicatorColor = MaterialTheme.colorScheme.primary),
        shape = RoundedCornerShape(12.dp))
}

@Composable
internal fun SecretField(value: String, change: (String) -> Unit, label: String, visible: Boolean, toggle: () -> Unit,
                         tag: String, description: String) {
    FormField(value, change, label, Modifier.testTag(tag), type = KeyboardType.Password, hidden = !visible) {
        IconButton(onClick = toggle) {
            MiniArt(if (visible) R.drawable.pal_peek else R.drawable.pal_sleep, description)
        }
    }
}

@Composable
internal fun FormGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    SettingsGroup(title) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun AddressFields(host: String, port: String, user: String, onHost: (String) -> Unit, onPort: (String) -> Unit, onUser: (String) -> Unit) {
    FormField(host, onHost, tr("Host atau alamat IP", "Host or IP address"), Modifier.testTag("settings_host_input"), KeyboardType.Uri)
    val invalidPort = port.toIntOrNull()?.let { it !in 1..65535 } ?: true
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FormField(user, onUser, tr("Username SSH", "SSH username"), Modifier.weight(1f).testTag("settings_user_input"))
        FormField(port, { onPort(it.filter(Char::isDigit).take(5)) }, "Port", Modifier.width(90.dp).testTag("settings_port_input"),
            KeyboardType.Number, error = invalidPort)
    }
    if (invalidPort) Text(tr("Gunakan port 1–65535.", "Use a port from 1 to 65535."), color = MaterialTheme.colorScheme.error)
}

@Composable
internal fun TestConnection(ai: Boolean, busy: Boolean, result: Pair<Boolean, String>?, onTest: () -> Unit,
    accountSession: Boolean = false) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            CompanionArt(if (ai) Pal.Chat else Pal.Terminal, Modifier.size(64.dp), busy)
            val ink = when {
                busy -> MaterialTheme.colorScheme.primary
                result == null -> MaterialTheme.colorScheme.outline
                result.first -> Mint
                else -> MaterialTheme.colorScheme.error
            }
            repeat(4) { Spacer(Modifier.size(5.dp).background(ink, RoundedCornerShape(50))) }
            CompanionArt(Pal.Server, Modifier.size(64.dp), result?.first)
        }
        FilledTonalButton(onClick = onTest, enabled = !busy, shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().springPress().heightIn(min = 48.dp).testTag(if (ai) "settings_test_ai" else "settings_test_ssh")) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Icon(Icons.Default.NetworkCheck, null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(when {
                busy -> tr("Memeriksa…", "Testing…")
                ai -> tr("Tes kirim pesan", "Test chat reply")
                else -> tr("Cek koneksi SSH", "Test SSH connection")
            }, fontWeight = FontWeight.SemiBold)
        }
        if (ai) Text(if (accountSession) tr("Tes mengirim satu pesan dan memakai batas pemakaian Codex akun ChatGPT.",
            "Testing sends one message and uses your ChatGPT account's Codex allowance.")
            else tr("Tes mengirim satu pesan dan memakai kuota API.", "Testing sends one message and uses API quota."),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
        if (!busy && result != null) {
            val (success, message) = result
            Text(if (success) tr("Berhasil", "Success") else tr("Gagal", "Failed"), fontWeight = FontWeight.Bold,
                color = if (success) TerminalGreen else MaterialTheme.colorScheme.error)
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ProviderFields(state: SettingsUiState, viewModel: SettingsViewModel, testModels: (() -> Unit)? = null, chooseModel: () -> Unit) {
    DisposableEffect(viewModel) { onDispose { viewModel.hideHermesKey() } }
    LaunchedEffect(state.hermesKeyVisible) {
        if (state.hermesKeyVisible) {
            kotlinx.coroutines.delay(10_000)
            viewModel.hideHermesKey()
        }
    }
    // A 9Router profile saved before the default existed has no address. Offer the usual one once.
    LaunchedEffect(state.hermesProvider, state.hermesUrl.isBlank()) {
        if (state.hermesProvider == LlmProvider.NINE_ROUTER.id && state.hermesUrl.isBlank()) {
            viewModel.updateHermesUrl(com.example.data.model.nineRouterDefaultUrl(state.host))
        }
    }
    SettingsGroup {
        LlmProviderPicker(state.hermesProvider, state.buildServerConfig(), viewModel::selectProviderId, viewModel::addCustomServer)
        SettingsDivider(false)
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (isCustomProvider(state.hermesProvider) && state.hermesProvider != LlmProvider.NINE_ROUTER.id) {
                FormField(state.llmProviders[state.hermesProvider]?.name.orEmpty(), viewModel::renameCustomServer,
                    tr("Nama server", "Server name"), Modifier.testTag("settings_custom_name_input"))
            }
            if (state.hermesProvider == LlmProvider.CHATGPT.id) {
                ChatGptSignInPanel(state, viewModel)
            } else {
                FormField(state.hermesUrl, viewModel::updateHermesUrl, "Base URL API", Modifier.testTag("settings_hermes_url_input"),
                    type = KeyboardType.Uri, readOnly = !isCustomProvider(state.hermesProvider))
                SecretField(state.hermesKey, viewModel::updateHermesKey, if (LlmProvider.fromId(state.hermesProvider).requiresKey) "API key"
                    else tr("API key (opsional)", "API key (optional)"), state.hermesKeyVisible, viewModel::toggleHermesKeyVisibility,
                    "settings_hermes_key_input", if (state.hermesKeyVisible) tr("Sembunyikan API key", "Hide API key") else tr("Tampilkan API key", "Show API key"))
            }
            if (state.hermesProvider.startsWith("custom_")) {
                var confirmRemove by remember { mutableStateOf(false) }
                TextButton(onClick = { confirmRemove = true }, modifier = Modifier.testTag("remove_custom_server")) {
                    Text(tr("Hapus server ini", "Remove this server"), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
                if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false },
                    title = { Text(tr("Hapus server ini?", "Remove this server?")) },
                    text = { Text(tr("URL, API key, dan model server ini dihapus dari profil. Server kustom lain tidak berubah.",
                        "This server's URL, API key and model are removed from the profile. Other custom servers are not changed.")) },
                    confirmButton = { TextButton(onClick = { confirmRemove = false; viewModel.removeCustomServer() },
                        modifier = Modifier.testTag("remove_custom_server_confirm")) { Text(tr("Hapus", "Remove"), color = MaterialTheme.colorScheme.error) } },
                    dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(tr("Batal", "Cancel")) } })
            }
            if (state.hermesProvider == LlmProvider.NINE_ROUTER.id) {
                Text(tr("Isi Base URL API dari instance 9Router kamu. API key opsional sesuai pengaturan server. Untuk beberapa instance, tambahkan server kustom bernama 9Router.",
                    "Enter the API base URL of your 9Router instance. The API key is optional depending on its settings. For multiple instances, add named custom servers."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.hermesProvider == "claude") {
                Text(tr("Gunakan API key dari Anthropic Console. Tagihan API terpisah dari langganan Claude.",
                    "Use an API key from Anthropic Console. API billing is separate from Claude subscriptions."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.hermesProvider == "openai") {
                Text(tr("Gunakan key dari platform OpenAI. Tagihan API terpisah dari langganan ChatGPT. Untuk 9Router, pilih entri 9Router.",
                    "Use an OpenAI Platform key. API billing is separate from ChatGPT subscriptions. For 9Router, choose the 9Router entry."),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    FormGroup(tr("Model chat", "Chat model")) {
        FormField(state.hermesModel, viewModel::updateHermesModel, "ID model", Modifier.testTag("settings_hermes_model_input"))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Isi ID atau pilih dari daftar.", "Enter an ID or use the list."), Modifier.weight(1f),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = chooseModel, enabled = !state.isDetectingModels, modifier = Modifier.testTag("settings_choose_model")) {
                Text(tr("Pilih model", "Choose model"), fontWeight = FontWeight.Bold)
                Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(18.dp))
            }
        }
        if (state.hermesProvider == LlmProvider.OPENAI.id) {
            OutlinedButton(onClick = viewModel::checkModelAccess, enabled = !state.isCheckingAccess && !state.isTestingHermes,
                modifier = Modifier.fillMaxWidth().springPress().testTag("check_openai_access"), shape = RoundedCornerShape(14.dp)) {
                Text(if (state.isCheckingAccess) tr("Memeriksa akses…", "Checking access…")
                    else tr("Cek akses API & model", "Check API and model access"))
            }
            val result = state.accessResult
            Text(result?.second ?: tr("Hanya membaca daftar model. Tidak mengirim pesan.", "Only reads the model list. No message is sent."),
                modifier = Modifier.testTag("openai_access_result"), style = MaterialTheme.typography.bodySmall,
                color = if (result?.first == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (testModels != null) OutlinedButton(onClick = testModels, enabled = state.buildServerConfig().isHermesConfigured && !state.isTestingHermes,
            modifier = Modifier.fillMaxWidth().springPress().testTag("settings_test_models"), shape = RoundedCornerShape(14.dp)) {
            Text(tr("Tes & bandingkan model", "Test & compare models"))
        }
        if (state.detectedModels.isNotEmpty()) ChoiceRow(tr("Model terdeteksi", "Detected models"), state.hermesModel,
            state.detectedModels.map { it to it }, "detected_model", onSelect = viewModel::updateHermesModel)
    }
}
