package com.example.ui.hermes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.hermes.HermesApiClient
import com.example.data.model.LlmProvider
import com.example.data.model.isCustomProvider
import com.example.data.model.ServerConfig
import com.example.ui.components.AppMenu
import com.example.ui.i18n.tr
import com.example.ui.settings.ProviderSymbol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive

// The chat draft stays with the conversation. Only an explicit model choice changes its destination.
@Composable
internal fun ChatModelPicker(
    active: ServerConfig,
    initialQuery: String,
    onApply: (ServerConfig) -> Unit,
    onDismiss: () -> Unit,
    onConfigure: (LlmProvider) -> Unit,
    fromAgent: Boolean = false,
    profile: String = "",
    options: (@Composable (ServerConfig) -> Unit)? = null,
    loadModels: suspend (ServerConfig) -> Result<List<String>>
) {
    var providerId by remember(active) { mutableStateOf(active.hermesProvider) }
    val provider = LlmProvider.fromId(providerId)
    val selected = remember(active, providerId) { active.selectProviderId(providerId) }
    val switching = providerId != active.hermesProvider
    fun ready(id: String): Boolean {
        val candidate = active.selectProviderId(id)
        return candidate.hermesBaseUrl.isNotBlank() && (!LlmProvider.fromId(id).requiresKey || candidate.hermesApiKey.isNotBlank())
    }
    fun chooseId(id: String) {
        if (ready(id)) providerId = id else onConfigure(LlmProvider.fromId(id))
    }
    // The rail has one entry for all custom servers. Open the first one that is ready.
    fun choose(option: LlmProvider) {
        if (option != LlmProvider.CUSTOM) return chooseId(option.id)
        chooseId(active.customServerIds.firstOrNull(::ready) ?: option.id)
    }
    ModelPickerDialog(selected, onSelect = { model ->
        onApply(selected.copy(hermesModel = model).withCurrentProviderSaved())
    }, onDismiss = onDismiss, onOpenSettings = { onConfigure(provider) },
        initialQuery = if (switching) "" else initialQuery, switching = switching || fromAgent, fromAgent = fromAgent,
        profile = profile, options = options?.let { render -> @Composable { render(selected) } }, changeProvider = ::choose, providerControl = {
            var expanded by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth()
                    .clickable { expanded = true }.testTag("chat_provider").heightIn(min = 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    ProviderSymbol(provider.id)
                    Text(serverName(providerId, selected.customName(providerId)), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Default.ExpandMore, tr("Ganti provider", "Switch provider"), tint = com.example.ui.components.Lilac)
                }
                AppMenu(expanded, { expanded = false }) {
                    // Built-in providers, then every saved custom server under its own name.
                    val entries = LlmProvider.pickable(providerId).map { it.id } + active.customServerIds
                    entries.forEach { id ->
                        val ready = ready(id)
                        DropdownMenuItem(text = { Text(serverName(id, active.customName(id)), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { ProviderSymbol(id) },
                            trailingIcon = {
                                if (!ready) Icon(Icons.Default.Settings, tr("Atur provider", "Set up provider"), tint = com.example.ui.components.Lilac)
                                else if (id == providerId) Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                            }, modifier = Modifier.testTag("chat_provider_$id"), onClick = {
                                expanded = false
                                chooseId(id)
                            })
                    }
                }
            }
        }, loadModels = loadModels)
}

@Composable
private fun LlmProvider.displayName() = if (this == LlmProvider.CUSTOM) tr("Server kustom", "Custom server") else label

// A custom server shows the name the user gave it. The unnamed original slot keeps the localized default.
@Composable
private fun serverName(id: String, name: String): String =
    if (id == LlmProvider.NINE_ROUTER.id) LlmProvider.NINE_ROUTER.label
    else if (isCustomProvider(id)) name.ifBlank { tr("Server kustom", "Custom server") } else LlmProvider.fromId(id).label

@Composable
fun ModelPickerSheet(
    client: HermesApiClient,
    config: ServerConfig,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
    initialQuery: String = "",
    profile: String = ""
) {
    ModelPickerDialog(config, onSelect, onDismiss, onOpenSettings, initialQuery,
        profile = profile, loadModels = client::fetchAvailableModels)
}

@Composable
internal fun ModelPickerDialog(
    config: ServerConfig,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
    onOpenSettings: () -> Unit,
    initialQuery: String = "",
    switching: Boolean = false,
    fromAgent: Boolean = false,
    providerControl: (@Composable () -> Unit)? = null,
    profile: String = "",
    options: (@Composable () -> Unit)? = null,
    changeProvider: ((LlmProvider) -> Unit)? = null,
    loadModels: suspend (ServerConfig) -> Result<List<String>>
) {
    val catalog = remember(config) { config.catalogKey() }
    val searchState = rememberSaveableStateHolder()
    var loading by remember(catalog) { mutableStateOf(true) }
    var models by remember(catalog) { mutableStateOf(modelCatalogs.lookup(catalog).models) }
    var error by remember(catalog) { mutableStateOf<String?>(null) }
    var refresh by remember(catalog) { mutableIntStateOf(0) }
    val failure = tr("Daftar model gagal dimuat", "Unable to load models")
    // Revalidate on every open or provider change. The client does discovery on IO and
    // cancels the previous call when this effect leaves composition or is restarted.
    LaunchedEffect(catalog, refresh) {
        loading = true
        error = null
        try {
            val fetched = loadModels(config).getOrThrow()
            ensureActive()
            models = fetched.filter(String::isNotBlank).distinct().sorted()
            modelCatalogs.store(catalog, models)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // An endpoint error can contain the request URL or credentials.
            ensureActive()
            error = failure
        }
        loading = false
    }

    ModelWindow(onDismiss) {
        searchState.SaveableStateProvider(config.hermesProvider) {
            var query by rememberSaveable(initialQuery) { mutableStateOf(initialQuery) }
            val recent = remember(catalog, models, loading) { modelCatalogs.lookup(catalog).recent }
            val recentlyUsed = tr("Baru dipakai", "Recently used")
            val entries = remember(models, recent, query, config.hermesModel, recentlyUsed) {
                modelOptions(models, config.hermesModel, recent, query).map { id ->
                    ModelEntry(id, id.removePrefix("models/"), id == config.hermesModel,
                        if (id in recent && id != config.hermesModel) recentlyUsed else "")
                }
            }
            val colors = MaterialTheme.colorScheme
            val provider = LlmProvider.fromId(config.hermesProvider)
            fun apply(choice: String) {
                modelCatalogs.selected(catalog, config.hermesModel, choice)
                onSelect(choice)
            }
            ModelBrowser("direct:$profile:${provider.id}:${config.hermesBaseUrl}", entries, query, { query = it },
                onDismiss, { refresh++ }, loading, false, ::apply, shortcuts = { favorites, showAll ->
                    val providers = if (changeProvider == null) listOf(provider) else LlmProvider.entries.filter { it != LlmProvider.OPENAI || it == provider }
                    providers.forEach { option ->
                        ProviderShortcut(option.id, option.displayName(), !favorites && option == provider) {
                            showAll()
                            if (option != provider) changeProvider?.invoke(option)
                        }
                    }
                }, header = {
                    if (providerControl != null) providerControl()
                    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ProviderSymbol(provider.id)
                        Text(serverName(config.hermesProvider, config.customName()), fontWeight = FontWeight.Bold)
                    }
                }, status = {
                    Column(Modifier.padding(horizontal = 6.dp)) {
                        if (switching) Text(if (fromAgent) tr("Buka riwayat Provider, tanpa pesan atau file agent.",
                            "Opens Provider history without agent messages or files.") else tr("Pesan berikutnya menyertakan riwayat chat ke provider ini.",
                            "Your next message will include chat history for this provider."),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        val saved = config.hermesModel
                        if (saved.isNotBlank() && (switching || (saved !in models && saved !in recent))) {
                            Row(Modifier.fillMaxWidth().then(if (switching) Modifier.clickable(role = Role.Button) { apply(saved) }
                                .testTag("use_saved_model").heightIn(min = 48.dp) else Modifier.padding(vertical = 6.dp)),
                                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                val label = if (switching) tr("Pakai model tersimpan", "Use saved model") else tr("Model aktif", "Current model")
                                if (switching) Icon(Icons.Default.BookmarkBorder, null, Modifier.size(17.dp), tint = colors.primary)
                                Text("$label · ${saved.removePrefix("models/")}", style = MaterialTheme.typography.labelLarge,
                                    color = if (switching) colors.primary else colors.onSurfaceVariant,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (error != null) {
                            Text(failure, color = colors.error, style = MaterialTheme.typography.titleSmall)
                            if (models.isNotEmpty() || recent.isNotEmpty()) Text(tr("Menampilkan daftar terakhir.", "Showing the last saved list."),
                                style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                            Row {
                                TextButton(onClick = { refresh++ }) { Text(tr("Coba lagi", "Try again")) }
                                TextButton(onClick = onOpenSettings) { Text(tr("Atur koneksi", "Connection settings")) }
                            }
                        }
                    }
                }, empty = {
                    when {
                        loading -> Text(tr("Memuat daftar model…", "Loading models…"))
                        error != null -> Text(tr("Periksa koneksi provider dan akses API key.", "Check the provider connection and API key access."))
                        models.isEmpty() && recent.isEmpty() -> {
                            Text(tr("Server belum menyediakan model.", "The provider has no models available."))
                            TextButton(onClick = onOpenSettings) { Text(tr("Periksa koneksi di Settings", "Check connection settings")) }
                        }
                        else -> {
                            Text(tr("Tidak ada nama model yang cocok. Coba kata lain.", "No matching models. Try a different name."))
                            TextButton(onClick = { query = "" }) { Text(tr("Hapus pencarian", "Clear search")) }
                        }
                    }
                }, options = options)
        }
    }
}
