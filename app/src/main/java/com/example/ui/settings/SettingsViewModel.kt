package com.example.ui.settings

import com.example.data.security.authenticate
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.hermes.HermesApiClient
import com.example.data.model.ConnectionProfile
import com.example.data.model.HostMascot
import com.example.data.model.ServerConfig
import com.example.data.model.LlmProvider
import com.example.data.model.LlmProviderSettings
import com.example.data.model.isCustomProvider
import com.example.data.security.EncryptedStorage
import com.jcraft.jsch.JSch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsUiState(
    val profiles: List<ConnectionProfile> = emptyList(),
    val activeProfileId: String = ConnectionProfile.PROFILE_HOME_ID,
    val profileName: String = "",
    val profileMascot: HostMascot = HostMascot.HOUSE,
    val host: String = "",
    val portText: String = "22",
    val user: String = "",
    val password: String = "",
    val passwordVisible: Boolean = false,
    val sshKey: String = "",
    val sshKeyPassphrase: String = "",
    val hermesUrl: String = "",
    val hermesKey: String = "",
    val hermesKeyVisible: Boolean = false,
    val hermesModel: String = "",
    val hermesProvider: String = "custom",
    val llmProviders: Map<String, LlmProviderSettings> = emptyMap(),
    val isTestingSsh: Boolean = false,
    val sshTestResult: Pair<Boolean, String>? = null,
    val isCheckingAccess: Boolean = false,
    val accessResult: Pair<Boolean, String>? = null,
    val isTestingHermes: Boolean = false,
    val hermesTestResult: Pair<Boolean, String>? = null,
    val isDetectingModels: Boolean = false,
    val detectedModels: List<String> = emptyList(),
    val isSaving: Boolean = false,
    val statusMessage: String? = null
) {
    val activeProfile: ConnectionProfile
        get() = profiles.find { it.id == activeProfileId }
            ?: profiles.firstOrNull()
            ?: ConnectionProfile.defaultHomeProfile()

    fun buildServerConfig(): ServerConfig {
        val parsedPort = portText.toIntOrNull() ?: 22
        return ServerConfig(
            sshHost = host.trim(),
            sshPort = parsedPort,
            sshUser = user.trim(),
            sshPassword = password,
            hermesBaseUrl = hermesUrl.trim(),
            hermesApiKey = hermesKey.trim(),
            hermesModel = hermesModel.trim(),
            hermesProvider = hermesProvider,
            llmProviders = llmProviders,
            sshPrivateKey = sshKey,
            sshKeyPassphrase = sshKeyPassphrase
        ).withCurrentProviderSaved()
    }
}

class SettingsViewModel(
    private val encryptedStorage: EncryptedStorage,
    private val hermesClient: HermesApiClient
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    private var hermesTestGeneration = 0
    private var providerBeforeSetup: ServerConfig? = null
    private var pendingCheck: kotlinx.coroutines.Job? = null

    private fun stopChecks() {
        hermesTestGeneration++
        pendingCheck?.cancel()
        pendingCheck = null
        _uiState.update { it.copy(isCheckingAccess = false, isTestingHermes = false,
            accessResult = null, hermesTestResult = null, hermesKeyVisible = false) }
    }

    // Opening an unconfigured provider from Chat is temporary until the user taps Save.
    fun beginProviderSetup(provider: LlmProvider) {
        if (providerBeforeSetup == null) providerBeforeSetup = _uiState.value.buildServerConfig()
        selectProvider(provider)
    }

    fun leaveProviderPage() {
        stopChecks()
        val previous = providerBeforeSetup ?: return
        providerBeforeSetup = null
        _uiState.update { it.withProviderFields(previous) }
    }

    private fun SettingsUiState.withProviderFields(config: ServerConfig) = copy(
        hermesProvider = config.hermesProvider, llmProviders = config.llmProviders,
        hermesUrl = config.hermesBaseUrl, hermesKey = config.hermesApiKey, hermesModel = config.hermesModel,
        hermesKeyVisible = false, detectedModels = emptyList(), isDetectingModels = false,
        isTestingHermes = false, isCheckingAccess = false, hermesTestResult = null, accessResult = null)

    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        loadData()
    }

    fun loadData() {
        providerBeforeSetup = null
        stopChecks()
        val loadedProfiles = encryptedStorage.loadProfiles()
        val activeId = encryptedStorage.getActiveProfileId()
        val active = loadedProfiles.find { it.id == activeId } ?: loadedProfiles.firstOrNull() ?: ConnectionProfile.defaultHomeProfile()

        _uiState.update { current ->
            current.copy(
                profiles = loadedProfiles,
                activeProfileId = active.id,
                profileName = active.name,
                profileMascot = active.mascot,
                host = active.config.sshHost,
                portText = active.config.sshPort.toString(),
                user = active.config.sshUser,
                password = active.config.sshPassword,
                sshKey = active.config.sshPrivateKey,
                sshKeyPassphrase = active.config.sshKeyPassphrase,
                hermesUrl = active.config.hermesBaseUrl,
                hermesKey = active.config.hermesApiKey,
                hermesModel = active.config.hermesModel,
                hermesProvider = active.config.hermesProvider,
                llmProviders = active.config.llmProviders
            )
        }
    }

    fun updateProfileMascot(mascot: HostMascot) {
        _uiState.update { it.copy(profileMascot = mascot) }
    }

    fun updateProfileName(name: String) {
        _uiState.update { it.copy(profileName = name) }
    }

    fun syncExternalSelection() {
        val activeId = encryptedStorage.getActiveProfileId()
        if (activeId != _uiState.value.activeProfileId) {
            loadData()
            _uiState.update { it.copy(sshTestResult = null, hermesTestResult = null, detectedModels = emptyList()) }
            return
        }
        val profiles = encryptedStorage.loadProfiles()
        val selected = profiles.find { it.id == activeId } ?: return
        val previous = _uiState.value.activeProfile.config
        if (previous == selected.config) {
            _uiState.update { it.copy(profiles = profiles) }
            return
        }
        leaveProviderPage()
        _uiState.update { current ->
            // Keep edits to other providers if Chat just changed the active model.
            val prior = previous.withCurrentProviderSaved().llmProviders
            val drafts = current.buildServerConfig().llmProviders.filter { (id, entry) ->
                id != selected.config.hermesProvider && entry != prior[id]
            }
            val updated = selected.config.copy(llmProviders = selected.config.llmProviders + drafts)
            current.withProviderFields(updated).copy(profiles = profiles)
        }
    }

    fun updateHost(host: String) {
        _uiState.update { it.copy(host = host) }
    }

    fun updatePort(port: String) {
        _uiState.update { it.copy(portText = port) }
    }

    fun updateUser(user: String) {
        _uiState.update { it.copy(user = user) }
    }

    fun updatePassword(password: String) {
        _uiState.update { it.copy(password = password) }
    }

    fun updateSshKey(privateKey: String, passphrase: String) {
        _uiState.update { it.copy(sshKey = privateKey, sshKeyPassphrase = passphrase, sshTestResult = null) }
    }

    fun togglePasswordVisibility() {
        _uiState.update { it.copy(passwordVisible = !it.passwordVisible) }
    }

    fun updateHermesUrl(url: String) {
        if (pendingCheck != null || _uiState.value.accessResult != null) stopChecks()
        _uiState.update { it.copy(hermesUrl = url, hermesTestResult = null, detectedModels = emptyList()) }
    }

    fun updateHermesKey(key: String) {
        if (pendingCheck != null || _uiState.value.accessResult != null) stopChecks()
        _uiState.update { it.copy(hermesKey = key, hermesTestResult = null, detectedModels = emptyList()) }
    }

    fun hideHermesKey() {
        _uiState.update { it.copy(hermesKeyVisible = false) }
    }

    fun toggleHermesKeyVisibility() {
        _uiState.update { it.copy(hermesKeyVisible = !it.hermesKeyVisible) }
    }

    fun useChatGptSession(reference: String) {
        val state = _uiState.value
        if (state.hermesProvider != LlmProvider.CHATGPT.id) return
        stopChecks()
        _uiState.update { it.copy(hermesKey = reference, hermesUrl = LlmProvider.CHATGPT.baseUrl,
            hermesKeyVisible = false, hermesTestResult = null, detectedModels = emptyList()) }
    }

    internal fun useChatGptModels(profile: String, reference: String, models: List<String>) {
        _uiState.update { current ->
            if (current.activeProfileId != profile || current.hermesProvider != LlmProvider.CHATGPT.id ||
                current.hermesKey != reference) current
            // The model chooser already lists the catalog; only fill an empty selection.
            else current.copy(hermesModel = current.hermesModel.ifBlank { models.firstOrNull().orEmpty() })
        }
    }

    fun updateHermesModel(model: String) {
        if (pendingCheck != null || _uiState.value.accessResult != null) stopChecks()
        _uiState.update { it.copy(hermesModel = model, hermesTestResult = null) }
    }

    fun selectProvider(provider: LlmProvider) = selectProviderId(provider.id)

    fun selectProviderId(id: String) {
        stopChecks()
        _uiState.update { current -> current.withProviderFields(current.buildServerConfig().selectProviderId(id)) }
    }

    fun addCustomServer(name: String) {
        stopChecks()
        _uiState.update { current -> current.withProviderFields(current.buildServerConfig().addCustomServer(name)) }
    }

    fun renameCustomServer(name: String) {
        _uiState.update { current ->
            val id = current.hermesProvider
            if (!isCustomProvider(id)) current
            else current.copy(llmProviders = current.llmProviders + (id to (current.llmProviders[id] ?: LlmProviderSettings()).copy(name = name.take(40))))
        }
    }

    fun removeCustomServer() {
        stopChecks()
        _uiState.update { current -> current.withProviderFields(current.buildServerConfig().removeCustomServer(current.hermesProvider)) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun selectProfile(newId: String, onConfigUpdated: (ServerConfig) -> Unit) {
        val state = _uiState.value
        if (newId == state.activeProfileId) return

        // Auto-save current draft before switching
        val currentDraft = state.activeProfile.copy(
            mascot = state.profileMascot,
            name = state.profileName.ifBlank { "Profil ${state.activeProfileId}" },
            config = state.buildServerConfig()
        )
        encryptedStorage.saveProfile(currentDraft)

        encryptedStorage.setActiveProfileId(newId)
        val reloaded = encryptedStorage.loadProfiles()
        val switched = reloaded.find { it.id == newId } ?: reloaded.first()

        _uiState.update {
            it.copy(
                profiles = reloaded,
                activeProfileId = newId,
                profileName = switched.name,
                profileMascot = switched.mascot,
                host = switched.config.sshHost,
                portText = switched.config.sshPort.toString(),
                user = switched.config.sshUser,
                password = switched.config.sshPassword,
                sshKey = switched.config.sshPrivateKey,
                sshKeyPassphrase = switched.config.sshKeyPassphrase,
                hermesUrl = switched.config.hermesBaseUrl,
                hermesKey = switched.config.hermesApiKey,
                hermesModel = switched.config.hermesModel,
                hermesProvider = switched.config.hermesProvider,
                llmProviders = switched.config.llmProviders,
                sshTestResult = null,
                hermesTestResult = null,
                detectedModels = emptyList(),
                statusMessage = "Beralih ke profil: ${switched.name}"
            )
        }
        onConfigUpdated(switched.config)
    }

    fun saveNewProfile(
        name: String,
        mascot: HostMascot,
        host: String,
        portText: String,
        user: String,
        password: String,
        sshKey: String,
        sshKeyPassphrase: String,
        onConfigUpdated: (ServerConfig) -> Unit
    ): Boolean {
        val state = _uiState.value
        val cleanName = name.trim()
        val cleanHost = host.trim()
        val cleanUser = user.trim()
        val port = portText.toIntOrNull()?.takeIf { it in 1..65535 }
        if (cleanName.isBlank() || cleanHost.isBlank() || cleanUser.isBlank() || port == null) {
            _uiState.update { it.copy(statusMessage = "Isi nama, host, username, dan port yang valid") }
            return false
        }
        val currentDraft = state.activeProfile.copy(
            mascot = state.profileMascot,
            name = state.profileName.ifBlank { "Profil ${state.activeProfileId}" },
            config = state.buildServerConfig()
        )
        encryptedStorage.saveProfile(currentDraft)

        val newId = "profile_${java.util.UUID.randomUUID()}"
        val newProfile = ConnectionProfile(
            id = newId,
            name = cleanName,
            mascot = mascot,
            config = state.buildServerConfig().copy(
                sshHost = cleanHost,
                sshPort = port,
                sshUser = cleanUser,
                sshPassword = password,
                sshPrivateKey = sshKey,
                sshKeyPassphrase = sshKeyPassphrase,
                hermesBaseUrl = state.hermesUrl.trim(),
                hermesApiKey = state.hermesKey.trim(),
                hermesModel = state.hermesModel.trim()
            )
        )
        encryptedStorage.saveProfile(newProfile)
        encryptedStorage.saveProfileIds(state.profiles.map { it.id } + newId)
        encryptedStorage.setActiveProfileId(newId)
        val reloaded = encryptedStorage.loadProfiles()
        _uiState.update {
            it.copy(
                profiles = reloaded,
                activeProfileId = newId,
                profileName = newProfile.name,
                profileMascot = newProfile.mascot,
                host = newProfile.config.sshHost,
                portText = newProfile.config.sshPort.toString(),
                user = newProfile.config.sshUser,
                password = newProfile.config.sshPassword,
                sshKey = newProfile.config.sshPrivateKey,
                sshKeyPassphrase = newProfile.config.sshKeyPassphrase,
                sshTestResult = null,
                statusMessage = "Profil '$cleanName' ditambahkan"
            )
        }
        onConfigUpdated(newProfile.config)
        return true
    }

    fun deleteCurrentProfile(onConfigUpdated: (ServerConfig) -> Unit) {
        val state = _uiState.value
        if (state.profiles.size <= 1) {
            _uiState.update { it.copy(statusMessage = "Minimal harus ada satu profil tersisa") }
            return
        }
        val toDelete = state.activeProfileId
        val remaining = state.profiles.filter { it.id != toDelete }
        encryptedStorage.deleteProfile(toDelete)
        val nextId = remaining.first().id
        encryptedStorage.setActiveProfileId(nextId)
        val next = remaining.first()

        _uiState.update {
            it.copy(
                profiles = remaining,
                activeProfileId = nextId,
                profileName = next.name,
                profileMascot = next.mascot,
                host = next.config.sshHost,
                portText = next.config.sshPort.toString(),
                user = next.config.sshUser,
                password = next.config.sshPassword,
                sshKey = next.config.sshPrivateKey,
                sshKeyPassphrase = next.config.sshKeyPassphrase,
                hermesUrl = next.config.hermesBaseUrl,
                hermesKey = next.config.hermesApiKey,
                hermesModel = next.config.hermesModel,
                hermesProvider = next.config.hermesProvider,
                llmProviders = next.config.llmProviders,
                sshTestResult = null,
                hermesTestResult = null,
                statusMessage = "Profil dihapus"
            )
        }
        onConfigUpdated(next.config)
    }

    fun saveSettings(onConfigUpdated: (ServerConfig) -> Unit) {
        val state = _uiState.value
        val config = state.buildServerConfig()
        val updatedProfile = state.activeProfile.copy(
            mascot = state.profileMascot,
            name = state.profileName.ifBlank { "Profil ${state.activeProfileId}" },
            config = config
        )
        encryptedStorage.saveProfile(updatedProfile)
        encryptedStorage.saveConfig(config)
        providerBeforeSetup = null
        val reloaded = encryptedStorage.loadProfiles()

        _uiState.update {
            it.copy(
                profiles = reloaded,
                hermesKeyVisible = false,
                statusMessage = "Kredensial '${updatedProfile.name}' berhasil disimpan ke Keystore!"
            )
        }
        onConfigUpdated(config)
    }

    fun exportProfiles(password: String): String {
        // Auto-save current form into active profile before exporting
        val state = _uiState.value
        val config = state.buildServerConfig()
        val currentDraft = state.activeProfile.copy(
            mascot = state.profileMascot,
            name = state.profileName.ifBlank { "Profil ${state.activeProfileId}" },
            config = config
        )
        encryptedStorage.saveProfile(currentDraft)
        return encryptedStorage.exportProfilesPayload(password)
    }

    fun importProfiles(payload: String, onConfigUpdated: (ServerConfig) -> Unit, password: String = ""): Result<Int> {
        val result = encryptedStorage.importProfilesPayload(payload, password)
        return result.mapCatching { importedList ->
            val first = importedList.first()
            _uiState.update {
                it.copy(
                    profiles = importedList,
                    activeProfileId = first.id,
                    profileName = first.name,
                    profileMascot = first.mascot,
                    host = first.config.sshHost,
                    portText = first.config.sshPort.toString(),
                    user = first.config.sshUser,
                    password = first.config.sshPassword,
                    sshKey = first.config.sshPrivateKey,
                    sshKeyPassphrase = first.config.sshKeyPassphrase,
                    hermesUrl = first.config.hermesBaseUrl,
                    hermesKey = first.config.hermesApiKey,
                    hermesModel = first.config.hermesModel,
                    hermesProvider = first.config.hermesProvider,
                    llmProviders = first.config.llmProviders,
                    sshTestResult = null,
                    hermesTestResult = null,
                    statusMessage = "${importedList.size} Profil berhasil dipulihkan!"
                )
            }
            onConfigUpdated(first.config)
            importedList.size
        }
    }

    fun testSshConnection() {
        val state = _uiState.value
        val cfg = state.buildServerConfig()
        if (!cfg.isSshConfigured) {
            _uiState.update { it.copy(statusMessage = "Isi Host, User, dan Password atau SSH key dulu") }
            return
        }

        _uiState.update { it.copy(isTestingSsh = true, sshTestResult = null) }

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val jsch = JSch()
                val trust = com.example.data.security.SshTrust.configure(jsch)
                val session = jsch.getSession(cfg.sshUser, cfg.sshHost, cfg.sshPort)
                session.authenticate(jsch, cfg)
                session.userInfo = trust
                session.setConfig("StrictHostKeyChecking", "ask")
                session.connect(10000)
                session.disconnect()
                withContext(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(isTestingSsh = false, sshTestResult = Pair(true, "Koneksi SSH Homeserver Berhasil!"))
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _uiState.update {
                        it.copy(isTestingSsh = false, sshTestResult = Pair(false, "Gagal: ${e.localizedMessage}"))
                    }
                }
            }
        }
    }

    fun testHermesEndpoint() = checkProvider(accessOnly = false)
    fun checkModelAccess() = checkProvider(accessOnly = true)

    private fun checkProvider(accessOnly: Boolean) {
        val state = _uiState.value
        if (state.isTestingHermes || state.isCheckingAccess) return
        val cfg = state.buildServerConfig()
        val generation = ++hermesTestGeneration
        _uiState.update { it.copy(isCheckingAccess = accessOnly, isTestingHermes = !accessOnly,
            hermesKeyVisible = false, accessResult = if (accessOnly) null else it.accessResult, hermesTestResult = null) }
        pendingCheck = viewModelScope.launch {
            val result = if (accessOnly) hermesClient.checkModelAccess(cfg) else hermesClient.testConnection(cfg)
            if (generation != hermesTestGeneration) return@launch
            pendingCheck = null
            val status = result.fold({ true to it }, { false to (it.localizedMessage ?: "Koneksi gagal") })
            _uiState.update { current ->
                val valid = current.activeProfileId == state.activeProfileId && current.buildServerConfig() == cfg
                current.copy(isCheckingAccess = false, isTestingHermes = false,
                    accessResult = if (accessOnly) status.takeIf { valid } else current.accessResult,
                    hermesTestResult = status.takeIf { valid && !accessOnly })
            }
        }
    }

    fun autoDetectModels() {
        val state = _uiState.value
        if (state.isDetectingModels) return
        val cfg = state.buildServerConfig()
        val url = state.hermesUrl
        if (url.isBlank()) {
            _uiState.update { it.copy(statusMessage = "Isi Base URL API terlebih dahulu") }
            return
        }

        _uiState.update { it.copy(isDetectingModels = true) }

        viewModelScope.launch {
            val res = hermesClient.fetchAvailableModels(cfg)
            if (_uiState.value.buildServerConfig() != cfg) {
                _uiState.update { it.copy(isDetectingModels = false) }
                return@launch
            }
            _uiState.update { current ->
                current.copy(isDetectingModels = false)
            }
            res.onSuccess { models ->
                _uiState.update { current ->
                    val chosen = if (current.hermesModel.isBlank() || current.hermesModel !in models) {
                        models.firstOrNull() ?: current.hermesModel
                    } else {
                        current.hermesModel
                    }
                    current.copy(
                        detectedModels = models,
                        hermesModel = chosen,
                        statusMessage = if (models.isNotEmpty()) "Terdeteksi ${models.size} model: ${models.first()}" else "Tidak ada model ditemukan"
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(statusMessage = "Gagal deteksi: ${err.localizedMessage}") }
            }
        }
    }

    fun applyPresetTailscale(onConfigUpdated: (ServerConfig) -> Unit) {
        _uiState.update {
            it.copy(
                host = "",
                portText = "22",
                user = "",
                password = "",
                sshKey = "",
                sshKeyPassphrase = "",
                hermesUrl = "",
                hermesKey = "",
                hermesModel = "hermes-3-llama-3.1-8b",
                hermesProvider = "custom",
                llmProviders = emptyMap()
            )
        }
    }

    companion object {
        fun provideFactory(
            encryptedStorage: EncryptedStorage,
            hermesClient: HermesApiClient
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return SettingsViewModel(encryptedStorage, hermesClient) as T
            }
        }
    }
}
