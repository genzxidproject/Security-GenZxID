package com.example.ui.settings

import androidx.compose.foundation.layout.Box
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Warning
import com.example.ui.components.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.BuildConfig
import com.example.data.hermes.HermesApiClient
import com.example.data.model.HostMascot
import com.example.data.model.ServerConfig
import com.example.ui.hermes.ModelPickerSheet
import com.example.ui.i18n.tr
import com.example.data.security.EncryptedStorage
import com.example.ui.theme.BurntOrange
import com.example.ui.theme.NavyDarkBackground
import com.example.ui.theme.NavyDarkBorder
import com.example.ui.theme.NavyDarkSurface
import com.example.ui.theme.TerminalRed
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import androidx.compose.material3.MaterialTheme

@Composable
fun SettingsScreen(
    encryptedStorage: EncryptedStorage,
    hermesClient: HermesApiClient,
    onConfigUpdated: (ServerConfig) -> Unit,
    modifier: Modifier = Modifier,
    preferencesStore: com.example.data.preferences.AppPreferencesStore? = null,
    section: String = "app",
    isTabActive: Boolean = true,
    onSectionChange: ((String) -> Unit)? = null,
    sectionEntry: String? = null,
    onExitDetail: (() -> Unit)? = null,
    externalConfig: ServerConfig? = null,
    requestedProvider: com.example.data.model.LlmProvider? = null,
    onProviderHandled: () -> Unit = {},
    bottomOverlayInset: androidx.compose.ui.unit.Dp = 0.dp,
    viewModel: SettingsViewModel = viewModel(
        factory = SettingsViewModel.provideFactory(encryptedStorage, hermesClient)
    )
) {
    val context = LocalContext.current
    val appearanceStore = remember(preferencesStore) { preferencesStore ?: com.example.data.preferences.AppPreferencesStore(context) }
    val appearance by appearanceStore.state.collectAsState()
    DisposableEffect(appearanceStore) { onDispose { if (preferencesStore == null) appearanceStore.close() } }
    val profileScroll = rememberLazyListState()
    val indexScroll = rememberLazyListState()
    var localSection by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(section) }
    val activeSection = if (onSectionChange == null) localSection else section
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun openSection(destination: String) {
        focus.clearFocus()
        localSection = destination
        onSectionChange?.invoke(destination)
    }
    val scrollState = when (activeSection) {
        "app" -> indexScroll
        "connection" -> profileScroll
        else -> androidx.compose.runtime.key(activeSection) { rememberLazyListState() }
    }
    fun navigateUp() {
        focus.clearFocus()
        when {
            onExitDetail != null && activeSection == sectionEntry -> onExitDetail()
            activeSection in listOf("ssh", "provider", "add_host") -> openSection("connection")
            else -> openSection("app")
        }
    }
    androidx.activity.compose.BackHandler(enabled = isTabActive && activeSection != "app") { navigateUp() }
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(externalConfig, requestedProvider) {
        if (externalConfig != null) viewModel.syncExternalSelection()
        if (requestedProvider != null) {
            viewModel.beginProviderSetup(requestedProvider)
            onProviderHandled()
        }
    }
    LaunchedEffect(isTabActive, activeSection) {
        if (!isTabActive || activeSection != "provider") viewModel.leaveProviderPage()
    }

    var confirmDelete by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showBackupPasswordDialog by remember { mutableStateOf(false) }
    var backupPassword by remember { mutableStateOf("") }
    var backupBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var legalDocument by remember { mutableStateOf<AppDocument?>(null) }
    var showSettingsModelPicker by remember { mutableStateOf(false) }
    var showModelTest by remember { mutableStateOf(false) }
    if (isTabActive && activeSection == "provider" && showModelTest) ModelTestDialog(hermesClient, uiState.buildServerConfig(), onUse = { viewModel.updateHermesModel(it) }, onDismiss = { showModelTest = false })
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text(tr("Hapus profil?", "Delete profile?")) },
        text = { Text(tr("Hapus ${uiState.activeProfile.name} dari perangkat ini?", "Remove ${uiState.activeProfile.name} from this device?")) },
        confirmButton = { TextButton(onClick = { confirmDelete = false; viewModel.deleteCurrentProfile(onConfigUpdated) }) {
            Text(tr("Hapus", "Delete"), color = TerminalRed)
        } }, dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(tr("Batal", "Cancel")) } })
    if (isTabActive && activeSection == "provider" && showSettingsModelPicker) ModelPickerSheet(hermesClient, uiState.buildServerConfig(),
        onSelect = { viewModel.updateHermesModel(it); showSettingsModelPicker = false },
        profile = uiState.activeProfileId, onDismiss = { showSettingsModelPicker = false }, onOpenSettings = { showSettingsModelPicker = false })
    var legalText by remember { mutableStateOf<String?>(null) }
    var exportPayloadText by remember { mutableStateOf("") }
    var showImportDialog by remember { mutableStateOf(false) }
    var importInputText by remember { mutableStateOf("") }
    var showImportConfirmDialog by remember { mutableStateOf(false) }
    LaunchedEffect(legalDocument) {
        legalText = null
        legalDocument?.let { doc ->
            legalText = withContext(Dispatchers.IO) {
                runCatching { context.assets.open(doc.asset).bufferedReader().use { it.readText() } }
                    .getOrElse { "Dokumen belum tersedia di build ini." }
            }
        }
    }
    legalDocument?.let { doc -> DocumentReader(doc, legalText) { legalDocument = null; legalText = null } }

    LaunchedEffect(uiState.statusMessage) {
        uiState.statusMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearStatusMessage()
        }
    }

    if (activeSection == "add_host") {
        AddHostScreen(modifier, bottomOverlayInset, onCancel = { navigateUp() }) { name, mascot, host, port, user, secret, key, passphrase ->
            if (viewModel.saveNewProfile(name, mascot, host, port, user, secret, key, passphrase, onConfigUpdated)) navigateUp()
        }
        return
    }

    if (showBackupPasswordDialog) {
        FormDialog(
            onDismissRequest = { if (!backupBusy) { showBackupPasswordDialog = false; backupPassword = "" } },
            modifier = Modifier.testTag("backup_dialog"),
            title = { PanelTitle(Icons.Default.Lock, tr("Enkripsi backup", "Encrypt backup"), pal = Pal.Lock) },
            dismissButton = { TextButton(enabled = !backupBusy, onClick = { showBackupPasswordDialog = false; backupPassword = "" }) {
                Text(tr("Batal", "Cancel"))
            } },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(tr("Gunakan password minimal 12 karakter. Password ini diperlukan untuk memulihkan backup di perangkat lain.", "Use at least 12 characters. You need this password to restore the backup on another device."))
                    OutlinedTextField(modifier = Modifier.fillMaxWidth(), shape = FieldShape, singleLine = true, value = backupPassword, onValueChange = { backupPassword = it },
                        label = { Text(tr("Password backup", "Backup password")) }, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Password))
                    val filled = backupPassword.length.coerceAtMost(12)
                    val ink = if (filled == 12) Mint else MaterialTheme.colorScheme.primary
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        repeat(12) { i ->
                            Box(Modifier.weight(1f).height(6.dp).background(if (i < filled) ink else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(50)))
                        }
                        Text("$filled / 12", color = ink, style = MaterialTheme.typography.labelMedium)
                    }
                }
            },
            confirmButton = {
                Button(modifier = Modifier.springPress(), shape = FieldShape, enabled = backupPassword.length >= 12 && !backupBusy, onClick = {
                    backupBusy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { viewModel.exportProfiles(backupPassword) } }
                        backupBusy = false
                        result.onSuccess { exportPayloadText = it; showBackupPasswordDialog = false; showExportDialog = true; backupPassword = "" }
                            .onFailure { Toast.makeText(context, "Backup gagal: ${it.localizedMessage}", Toast.LENGTH_LONG).show() }
                    }
                }) { Text(if (backupBusy) "Mengenkripsi…" else "Buat backup") }
            }
        )
    }
    // Export Dialog
    if (showExportDialog) {
        FormDialog(
            onDismissRequest = { showExportDialog = false },
            title = { PanelTitle(Icons.Default.FileDownload, tr("Ekspor profil koneksi", "Export connection profiles"), pal = Pal.Doc) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = tr("Backup dilindungi AES-GCM dengan password kamu. Simpan password terpisah dari backup.", "The backup uses AES-GCM with your password. Store the password separately."),
                        color = TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    OutlinedTextField(
                        shape = FieldShape,
                        value = exportPayloadText,
                        onValueChange = {},
                        readOnly = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp),
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = TextPrimary
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BurntOrange,
                            unfocusedBorderColor = NavyDarkBorder,
                            focusedContainerColor = NavyDarkSurface,
                            unfocusedContainerColor = NavyDarkSurface
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        val clip = ClipData.newPlainText("Hermes Backup", exportPayloadText)
                        clipboard.setPrimaryClip(clip)
                        Toast.makeText(context, "Backup Copied!", Toast.LENGTH_SHORT).show()
                        showExportDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BurntOrange, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(tr("Salin ke clipboard", "Copy to clipboard"), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            },
            dismissButton = {
                Row {
                    OutlinedButton(
                        onClick = {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "Hermes Connection Profiles Backup")
                                putExtra(Intent.EXTRA_TEXT, exportPayloadText)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share Backup"))
                        },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextSecondary),
                        border = BorderStroke(1.dp, NavyDarkBorder)
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp), tint = com.example.ui.components.Mint)
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(tr("Bagikan", "Share"), fontSize = 12.sp)
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    TextButton(onClick = { showExportDialog = false }) {
                        Text(tr("Tutup", "Close"), color = TextSecondary, fontSize = 12.sp)
                    }
                }
            }
        )
    }

    // Import Dialog
    if (showImportDialog) {
        FormDialog(
            modifier = Modifier.testTag("import_dialog"),
            onDismissRequest = { if (!backupBusy) { showImportDialog = false; backupPassword = ""; importInputText = "" } },
            title = { PanelTitle(Icons.Default.FileUpload, tr("Impor profil koneksi", "Import connection profiles"), pal = Pal.MiniFolder) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(modifier = Modifier.fillMaxWidth(), shape = FieldShape, singleLine = true, value = backupPassword, onValueChange = { backupPassword = it },
                        label = { Text(tr("Password backup V2", "V2 backup password")) }, visualTransformation = PasswordVisualTransformation())
                    Text(
                        text = tr("Tempel backup V2 dan masukkan passwordnya. Backup V1 lama juga masih dapat diimpor tanpa password.", "Paste your V2 backup and enter its password. Older V1 backups can still be imported without a password."),
                        color = TextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )

                    OutlinedTextField(
                        shape = FieldShape,
                        value = importInputText,
                        onValueChange = { importInputText = it },
                        placeholder = { Text("HERMES_BACKUP_V2:...", color = TextSecondary.copy(alpha = 0.5f), fontSize = 12.sp) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp),
                        textStyle = androidx.compose.ui.text.TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = TextPrimary
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BurntOrange,
                            unfocusedBorderColor = NavyDarkBorder,
                            focusedContainerColor = NavyDarkSurface,
                            unfocusedContainerColor = NavyDarkSurface
                        )
                    )

                    // Quick Paste button
                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clipItem = clipboard.primaryClip?.getItemAt(0)
                            val text = clipItem?.text?.toString() ?: ""
                            if (text.isNotBlank()) {
                                importInputText = text.trim()
                                Toast.makeText(context, "Teks ditempel dari clipboard", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Clipboard kosong", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = FieldShape,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = BurntOrange),
                        border = BorderStroke(1.dp, BurntOrange.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(14.dp), tint = BurntOrange)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(tr("Tempel dari clipboard", "Paste from clipboard"), fontSize = 12.sp, color = BurntOrange)
                    }
                }
            },
            confirmButton = {
                Button(shape = FieldShape, enabled = importInputText.isNotBlank() && !backupBusy,
                    onClick = {
                        if (importInputText.isBlank()) {
                            Toast.makeText(context, "Masukkan string backup terlebih dahulu", Toast.LENGTH_SHORT).show()
                        } else {
                            showImportConfirmDialog = true
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BurntOrange, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text(tr("Lanjutkan impor", "Continue import"), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            },
            dismissButton = {
                TextButton(enabled = !backupBusy, onClick = { showImportDialog = false; backupPassword = ""; importInputText = "" }) {
                    Text("Batal", color = TextSecondary, fontSize = 12.sp)
                }
            }
        )
    }

    // Import Confirmation Dialog
    if (showImportConfirmDialog) {
        FormDialog(
            onDismissRequest = { showImportConfirmDialog = false },
            title = { PanelTitle(Icons.Default.Warning, tr("Konfirmasi pemulihan profil", "Confirm profile restore")) },
            text = {
                Text(
                    text = tr("Impor akan mengganti profil saat ini. Lanjutkan?", "Importing will replace your current profiles. Continue?"),
                    color = TextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showImportConfirmDialog = false
                        backupBusy = true
                        scope.launch {
                        val res = withContext(Dispatchers.IO) { viewModel.importProfiles(importInputText, {}, backupPassword) }
                        backupBusy = false
                        res.onSuccess { count ->
                            onConfigUpdated(encryptedStorage.loadConfig())
                            Toast.makeText(context, "Profiles Restored! ($count profil)", Toast.LENGTH_SHORT).show()
                            showImportDialog = false
                            importInputText = ""
                            backupPassword = ""
                        }.onFailure { err ->
                            Toast.makeText(context, "Gagal import: ${err.localizedMessage}", Toast.LENGTH_LONG).show()
                        }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BurntOrange, contentColor = MaterialTheme.colorScheme.onPrimary)
                ) {
                    Text(tr("Ganti dan pulihkan", "Replace and restore"), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            },
            dismissButton = {
                TextButton(onClick = { showImportConfirmDialog = false }) {
                    Text("Batal", color = TextSecondary, fontSize = 12.sp)
                }
            }
        )
    }

    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) AlertDialog(onDismissRequest = { confirmClear = false },
        title = { Text(tr("Kosongkan isian koneksi?", "Clear connection fields?")) },
        text = { Text(tr("Alamat, akun SSH, dan pengaturan semua provider di profil ini akan dikosongkan. Perubahan ikut disimpan saat ganti profil.",
            "This clears the SSH login and all provider settings for this profile. Switching profiles also saves these changes.")) },
        confirmButton = { TextButton(onClick = { confirmClear = false; viewModel.applyPresetTailscale(onConfigUpdated) }) {
            Text(tr("Kosongkan", "Clear"), color = TerminalRed)
        } }, dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(tr("Batal", "Cancel")) } })

    Column(modifier.fillMaxSize().background(NavyDarkBackground).padding(bottom = bottomOverlayInset)) {
        val usageFilter = remember(activeSection) { UsageFilter() }
        SettingsBar(activeSection, uiState.profileName,
            onBack = { navigateUp() },
            canSave = activeSection != "ssh" || uiState.portText.toIntOrNull()?.let { it in 1..65535 } == true,
            onSave = { focus.clearFocus(); viewModel.saveSettings(onConfigUpdated) },
            action = { if (activeSection == "usage") UsageFilterButton(usageFilter) })
        LazyColumn(state = scrollState, modifier = Modifier.weight(1f).fillMaxWidth().testTag("settings_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            when (activeSection) {
                "terminal" -> item("terminal_preferences") { TerminalPreferences(appearance, appearanceStore::update) }
                "usage" -> item("usage") { ChatUsagePanel(usageFilter) }
                "chat" -> item("chat_preferences") { ChatPreferences(appearance, appearanceStore::update) }
                "connection" -> {
                    item("profiles") {
                        ProfileOptions(uiState, { viewModel.selectProfile(it, onConfigUpdated) }, { openSection("add_host") })
                    }
                    item("profile_edit") {
                        Column {
                            Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(tr("Profil aktif", "Active profile"), Modifier.weight(1f), color = TextSecondary, style = MaterialTheme.typography.labelLarge)
                                ProfileMenu(uiState.profiles.size > 1, { confirmClear = true }, { confirmDelete = true })
                            }
                            SettingsGroup {
                                HostIdentity(uiState.profileName, viewModel::updateProfileName, uiState.profileMascot,
                                    viewModel::updateProfileMascot)
                                SettingsDivider(false)
                                SettingsRow(Icons.Default.Dns, tr("Koneksi SSH", "SSH connection"), "edit_profile_ssh") { openSection("ssh") }
                                SettingsDivider()
                                SettingsRow(Icons.Default.SmartToy, "Provider & model", "edit_profile_provider") { openSection("provider") }
                            }
                        }
                    }
                    item("backups") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(tr("Cadangan", "Backup"), Modifier.padding(start = 4.dp), color = TextSecondary, style = MaterialTheme.typography.labelLarge)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                for (exporting in listOf(true, false)) {
                                    androidx.compose.material3.FilledTonalButton(onClick = {
                                        if (exporting) {
                                            backupPassword = ""
                                            showBackupPasswordDialog = true
                                        } else {
                                            importInputText = ""
                                            showImportDialog = true
                                        }
                                    }, modifier = Modifier.weight(1f).springPress().testTag(if (exporting) "profile_export" else "profile_import"),
                                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surface,
                                            contentColor = MaterialTheme.colorScheme.primary), shape = FieldShape,
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 16.dp)) {
                                        Icon(if (exporting) Icons.Default.FileDownload else Icons.Default.FileUpload, null, Modifier.size(20.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(if (exporting) tr("Ekspor profil", "Export profiles") else tr("Impor profil", "Import profiles"))
                                    }
                                }
                            }
                        }
                    }
                }
                "ssh" -> {
                    if (!uiState.activeProfile.config.isSshConfigured) item("first_host_identity") {
                        SettingsGroup {
                            HostIdentity(uiState.profileName, viewModel::updateProfileName, uiState.profileMascot,
                                viewModel::updateProfileMascot)
                        }
                    }
                    item("ssh") {
                        FormGroup(tr("Alamat dan akun", "Address and account")) {
                            AddressFields(uiState.host, uiState.portText, uiState.user, viewModel::updateHost, viewModel::updatePort, viewModel::updateUser)
                            SecretField(uiState.password, viewModel::updatePassword, tr("Password SSH", "SSH password"),
                                uiState.passwordVisible, viewModel::togglePasswordVisibility, "settings_password_input",
                                tr("Tampilkan atau sembunyikan kata sandi", "Show or hide password"))
                            SshKeyFields(uiState.sshKey, uiState.sshKeyPassphrase, viewModel::updateSshKey)
                        }
                    }
                    item("ssh_test") { TestConnection(false, uiState.isTestingSsh, uiState.sshTestResult, viewModel::testSshConnection) }
                    item("host_keys") { TrustedHostKeys(uiState.host.trim(), uiState.portText.toIntOrNull() ?: 22) }
                }
                "provider" -> {
                    item("provider_fields") {
                        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            ProviderFields(uiState, viewModel, testModels = { focus.clearFocus(); showModelTest = true }) { focus.clearFocus(); showSettingsModelPicker = true }
                        }
                    }
                    item("provider_test") { TestConnection(true, uiState.isTestingHermes || uiState.isCheckingAccess, uiState.hermesTestResult,
                        viewModel::testHermesEndpoint, accountSession = uiState.hermesProvider == "chatgpt") }
                }
                "updates" -> item("updates") { UpdatePanel(isTabActive) }
                "alerts" -> item("alerts") { AlertsPanel(isTabActive) }
                "monitoring" -> item("monitoring") { MonitoringPanel(isTabActive) }
                "services" -> item("services") { ServicesPanel(isTabActive) }
                "audit" -> item("audit") { AuditPanel() }
                "guard" -> item("guard") { GuardPanel() }
                "web" -> item("web") { WebPanel() }
                "about" -> {
                    item("security") {
                        SettingsGroup("Security GenZxID · ${BuildConfig.VERSION_NAME}") {
                            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                androidx.compose.foundation.Image(androidx.compose.ui.res.painterResource(com.example.R.drawable.brand_logo_small), null, Modifier.size(60.dp))
                                Text(tr("Kredensial disimpan terenkripsi menggunakan Android Keystore.", "Credentials are encrypted using Android Keystore."),
                                    color = TextPrimary, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    item("screenshots") {
                        SettingsGroup {
                            PreferenceSwitch(tr("Blokir tangkapan layar", "Block screenshots"),
                                tr("Juga mencegah rekaman layar dan menyembunyikan isi aplikasi di daftar aplikasi terakhir.",
                                    "Also prevents screen recording and hides the app's content in recent apps."),
                                appearance.blockScreenshots, "block_screenshots") {
                                appearanceStore.update(appearance.copy(blockScreenshots = it))
                            }
                        }
                    }
                    item("about") {
                        DocumentLinks { legalDocument = it }
                    }
                    item("license_info") {
                        Column(Modifier.padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Berbasis Hermes Home · © 2026 knxxy205 dan kontributor Hermes Home · GPL-3.0-only", color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                            Text(tr("Tanpa jaminan. Boleh dimodifikasi dan didistribusikan sesuai GPL versi 3.",
                                "No warranty. Modification and distribution are permitted under GPL version 3."), color = TextSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    item("reset") { ResetPreferences(appearanceStore::update) }
                }
                else -> settingsIndex(uiState, appearance, appearanceStore::update, ::openSection)
            }
        }
    }
}

@Composable
private fun AddHostScreen(
    modifier: Modifier,
    bottomInset: androidx.compose.ui.unit.Dp,
    onCancel: () -> Unit,
    onSave: (String, HostMascot, String, String, String, String, String, String) -> Unit
) {
    var mascot by remember { mutableStateOf(HostMascot.SERVER) }
    var newProfileName by remember { mutableStateOf("") }
    var newProfileHost by remember { mutableStateOf("") }
    var newProfilePort by remember { mutableStateOf("22") }
    var newProfileUser by remember { mutableStateOf("") }
    var newProfilePassword by remember { mutableStateOf("") }
    var newKey by remember { mutableStateOf("") }
    var newPassphrase by remember { mutableStateOf("") }
    var newProfilePasswordVisible by remember { mutableStateOf(false) }

    val validPort = newProfilePort.toIntOrNull()?.let { it in 1..65535 } == true
    val valid = newProfileName.isNotBlank() && newProfileHost.isNotBlank() && newProfileUser.isNotBlank() && validPort
    val submit = { onSave(newProfileName, mascot, newProfileHost, newProfilePort, newProfileUser, newProfilePassword, newKey, newPassphrase) }
    Column(modifier.fillMaxSize().background(NavyDarkBackground).padding(bottom = bottomInset)) {
        SettingsBar("add_host", "", onBack = onCancel, onSave = submit, canSave = valid)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsGroup {
                HostIdentity(newProfileName, { newProfileName = it }, mascot, { mascot = it })
            }
            FormGroup(tr("Koneksi SSH", "SSH connection")) {
                AddressFields(newProfileHost, newProfilePort, newProfileUser, { newProfileHost = it }, { newProfilePort = it }, { newProfileUser = it })
                SecretField(newProfilePassword, { newProfilePassword = it }, tr("Password SSH", "SSH password"),
                    newProfilePasswordVisible, { newProfilePasswordVisible = !newProfilePasswordVisible }, "new_host_secret",
                    tr("Tampilkan atau sembunyikan kata sandi", "Show or hide password"))
                SshKeyFields(newKey, newPassphrase) { key, passphrase -> newKey = key; newPassphrase = passphrase }
                Text(tr("Host muncul di Terminal setelah kata sandi atau SSH key diisi.", "Add a password or SSH key to show this host in Terminal."),
                    color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            }
            Text(tr("Profil baru langsung aktif setelah disimpan.", "Saving makes the new profile active."),
                color = TextSecondary, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text(tr("Batal", "Cancel")) }
        }
    }
}
