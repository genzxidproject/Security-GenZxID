package com.example.data.security

import com.example.data.fleet.serverId
import com.example.data.agent.*
import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.data.hermes.ChatMessage
import com.example.data.hermes.ChatHistoryItem
import com.example.data.hermes.belongsTo
import com.example.data.hermes.historyAgent
import com.example.data.hermes.historyItem
import com.example.data.hermes.HermesChatSession
import com.example.data.model.ConnectionProfile
import com.example.data.model.HostMascot
import com.example.data.model.ServerConfig
import com.example.data.model.CustomSnippet
import com.example.data.model.ServiceLink
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import kotlinx.coroutines.ensureActive
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class EncryptedStorage(context: Context) {

    private val appContext = context.applicationContext

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private val chatLock = Any()
        private const val PREFS_NAME = "homeserver_encrypted_vault"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "homeserver_aes_master_key"
        private const val CIPHER_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH = 128
        private const val GCM_IV_LENGTH = 12

        private const val KEY_SSH_HOST = "enc_ssh_host"
        private const val KEY_SSH_PORT = "enc_ssh_port"
        private const val KEY_SSH_USER = "enc_ssh_user"
        private const val KEY_SSH_PASSWORD = "enc_ssh_password"
        private const val KEY_HERMES_BASE_URL = "enc_hermes_base_url"
        private const val KEY_HERMES_API_KEY = "enc_hermes_api_key"
        private const val KEY_HERMES_MODEL = "enc_hermes_model"
        private const val KEY_HERMES_PROVIDER = "hermes_provider"
        private const val KEY_LLM_PROVIDERS = "enc_llm_providers"

        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
        private const val KEY_PROFILE_IDS = "saved_profile_ids"
        private const val PREFIX_PROFILE = "profile_"
        private val PROFILE_KEY = Regex("profile_(.+)_(?:name|mascot|ssh_host|ssh_port|ssh_user|ssh_password|" +
            "ssh_private_key|ssh_key_passphrase|hermes_base_url|hermes_api_key|hermes_model|hermes_provider|llm_providers)")
        private val LEGACY_KEYS = setOf(KEY_SSH_HOST, KEY_SSH_PORT, KEY_SSH_USER, KEY_SSH_PASSWORD, KEY_HERMES_BASE_URL,
            KEY_HERMES_API_KEY, KEY_HERMES_MODEL, KEY_HERMES_PROVIDER, KEY_LLM_PROVIDERS)

        private const val KEY_CUSTOM_SNIPPETS = "custom_terminal_snippets"
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(KEY_ALIAS)) {
            val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            if (entry != null) {
                return entry.secretKey
            }
        }

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val keyGenSpec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()

        keyGenerator.init(keyGenSpec)
        return keyGenerator.generateKey()
    }

    fun encrypt(plainText: String): String {
        if (plainText.isEmpty()) return ""
        return try {
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val cipherText = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

            val byteBuffer = ByteBuffer.allocate(iv.size + cipherText.size)
            byteBuffer.put(iv)
            byteBuffer.put(cipherText)
            Base64.encodeToString(byteBuffer.array(), Base64.NO_WRAP)
        } catch (e: Exception) {
            android.util.Log.e("EncryptedStorage", "Enkripsi gagal pada AndroidKeyStore AES-GCM", e)
            throw IllegalStateException("Gagal mengenkripsi kredensial; data tidak disimpan", e)
        }
    }

    fun decrypt(encryptedBase64: String): String {
        if (encryptedBase64.isEmpty()) return ""
        return try {
            val combined = Base64.decode(encryptedBase64, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH) {
                return ""
            }
            val secretKey = getOrCreateSecretKey()
            val iv = ByteArray(GCM_IV_LENGTH)
            System.arraycopy(combined, 0, iv, 0, GCM_IV_LENGTH)
            val cipherTextSize = combined.size - GCM_IV_LENGTH
            val cipherText = ByteArray(cipherTextSize)
            System.arraycopy(combined, GCM_IV_LENGTH, cipherText, 0, cipherTextSize)

            val cipher = Cipher.getInstance(CIPHER_TRANSFORMATION)
            val spec = GCMParameterSpec(GCM_TAG_LENGTH, iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            val decryptedBytes = cipher.doFinal(cipherText)
            String(decryptedBytes, Charsets.UTF_8)
        } catch (e: Exception) {
            android.util.Log.e("EncryptedStorage", "Dekripsi gagal pada ciphertext", e)
            ""
        }
    }

    fun getActiveProfileId(): String {
        return prefs.getString(KEY_ACTIVE_PROFILE_ID, ConnectionProfile.PROFILE_HOME_ID)
            ?: ConnectionProfile.PROFILE_HOME_ID
    }

    fun setActiveProfileId(profileId: String) {
        prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, profileId).apply()
    }

    fun loadProfiles(): List<ConnectionProfile> {
        val savedIds = prefs.getString(KEY_PROFILE_IDS, null)
        val profileIds = if (!savedIds.isNullOrBlank()) {
            savedIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            // First run or migration from single config
            val legacyConfig = loadLegacyConfig()
            val hasLegacyData = legacyConfig.sshHost.isNotBlank() || legacyConfig.hermesApiKey.isNotBlank()

            val homeProfile = ConnectionProfile.defaultHomeProfile()
            val tailscaleProfile = if (hasLegacyData) {
                ConnectionProfile(
                    id = ConnectionProfile.PROFILE_TAILSCALE_ID,
                    name = "🌐 Di Luar (Tailscale)",
                    config = legacyConfig
                )
            } else {
                ConnectionProfile.defaultTailscaleProfile()
            }

            saveProfile(homeProfile)
            saveProfile(tailscaleProfile)
            val defaultList = listOf(homeProfile, tailscaleProfile)
            val initialActive = if (hasLegacyData) ConnectionProfile.PROFILE_TAILSCALE_ID else ConnectionProfile.PROFILE_HOME_ID
            prefs.edit()
                .putString(KEY_PROFILE_IDS, defaultList.joinToString(",") { it.id })
                .putString(KEY_ACTIVE_PROFILE_ID, initialActive)
                .apply()
            return defaultList
        }

        val result = mutableListOf<ConnectionProfile>()
        for (id in profileIds) {
            val rawName = prefs.getString("${PREFIX_PROFILE}${id}_name", null)
            if (rawName != null) {
                val name = rawName.removeEmojis().ifBlank { rawName }
                val encHost = prefs.getString("${PREFIX_PROFILE}${id}_ssh_host", "") ?: ""
                val port = prefs.getInt("${PREFIX_PROFILE}${id}_ssh_port", 22)
                val encUser = prefs.getString("${PREFIX_PROFILE}${id}_ssh_user", "") ?: ""
                val encPass = prefs.getString("${PREFIX_PROFILE}${id}_ssh_password", "") ?: ""
                val encHermesUrl = prefs.getString("${PREFIX_PROFILE}${id}_hermes_base_url", "") ?: ""
                val encHermesKey = prefs.getString("${PREFIX_PROFILE}${id}_hermes_api_key", "") ?: ""
                val encHermesModel = prefs.getString("${PREFIX_PROFILE}${id}_hermes_model", "") ?: ""

                val config = ServerConfig(
                    sshHost = decrypt(encHost),
                    sshPort = if (port in 1..65535) port else 22,
                    sshUser = decrypt(encUser),
                    sshPassword = decrypt(encPass),
                    hermesBaseUrl = decrypt(encHermesUrl).ifBlank { "http://100.x.y.z:11434" },
                    hermesApiKey = decrypt(encHermesKey),
                    hermesModel = if (prefs.contains("${PREFIX_PROFILE}${id}_hermes_model")) decrypt(encHermesModel) else "hermes-3-llama-3.1-8b",
                    hermesProvider = prefs.getString("${PREFIX_PROFILE}${id}_hermes_provider", "custom") ?: "custom",
                    llmProviders = decodeProviders(decrypt(prefs.getString("${PREFIX_PROFILE}${id}_llm_providers", "") ?: "")),
                    sshPrivateKey = decrypt(prefs.getString("${PREFIX_PROFILE}${id}_ssh_private_key", "") ?: ""),
                    sshKeyPassphrase = decrypt(prefs.getString("${PREFIX_PROFILE}${id}_ssh_key_passphrase", "") ?: "")
                )
                val mascot = HostMascot.resolve(prefs.getString("${PREFIX_PROFILE}${id}_mascot", null), name, config.sshHost)
                result.add(ConnectionProfile(id = id, name = name, config = config, mascot = mascot))
            }
        }

        if (result.isEmpty()) {
            val home = ConnectionProfile.defaultHomeProfile()
            val tailscale = ConnectionProfile.defaultTailscaleProfile()
            saveProfile(home)
            saveProfile(tailscale)
            saveProfileIds(listOf(home.id, tailscale.id))
            return listOf(home, tailscale)
        }
        return result
    }

    fun saveProfile(profile: ConnectionProfile) {
        if (!profile.config.isSshConfigured) AgentKind.entries.forEach { clearAgent(profile.id, it) }
        prefs.edit()
            .putString("${PREFIX_PROFILE}${profile.id}_name", profile.name)
            .putString("${PREFIX_PROFILE}${profile.id}_mascot", profile.mascot.id)
            .putString("${PREFIX_PROFILE}${profile.id}_ssh_host", encrypt(profile.config.sshHost))
            .putInt("${PREFIX_PROFILE}${profile.id}_ssh_port", profile.config.sshPort)
            .putString("${PREFIX_PROFILE}${profile.id}_ssh_user", encrypt(profile.config.sshUser))
            .putString("${PREFIX_PROFILE}${profile.id}_ssh_password", encrypt(profile.config.sshPassword))
            .putString("${PREFIX_PROFILE}${profile.id}_ssh_private_key", encrypt(profile.config.sshPrivateKey))
            .putString("${PREFIX_PROFILE}${profile.id}_ssh_key_passphrase", encrypt(profile.config.sshKeyPassphrase))
            .putString("${PREFIX_PROFILE}${profile.id}_hermes_base_url", encrypt(profile.config.hermesBaseUrl))
            .putString("${PREFIX_PROFILE}${profile.id}_hermes_api_key", encrypt(profile.config.hermesApiKey))
            .putString("${PREFIX_PROFILE}${profile.id}_hermes_model", encrypt(profile.config.hermesModel))
            .putString("${PREFIX_PROFILE}${profile.id}_hermes_provider", profile.config.hermesProvider)
            .putString("${PREFIX_PROFILE}${profile.id}_llm_providers", encrypt(encodeProviders(profile.config.withCurrentProviderSaved().llmProviders).toString()))
            .apply()
    }

    fun saveProfileIds(ids: List<String>) {
        prefs.edit().putString(KEY_PROFILE_IDS, ids.joinToString(",")).apply()
    }

    // Separate encrypted record per service. Never exported as part of the profile backup.
    internal fun saveAgent(profile: String, config: ServerConfig, agent: AgentConnection) {
        check(profile == getActiveProfileId())
        val kind = agent.target.kind.name
        val payload = JSONObject().put("identity", agentIdentity(profile, config)).put("kind", kind)
            .put("id", agent.id).put("port", agent.target.port).put("secret", agent.secret).put("model", agent.model)
            .put("chosen_model", agent.selection?.id).put("chosen_provider", agent.selection?.provider)
            .put("skills", JSONArray().apply { agent.skills.forEach { put(JSONObject().put("name", it.name).put("description", it.description)) } })
        prefs.edit().putString("agent_${profile}_$kind", encrypt(payload.toString()))
            .putString("agent_${profile}_active", kind).apply()
    }

    internal fun loadAgent(profile: String, config: ServerConfig, kind: AgentKind? = null): AgentConnection? {
        if (profile != getActiveProfileId() || !config.isSshConfigured) return null
        val name = kind?.name ?: prefs.getString("agent_${profile}_active", null) ?: return null
        if (name == AgentKind.CODE.name) return null // Dormant preview integration. Keep encrypted records for profile cleanup.
        val raw = prefs.getString("agent_${profile}_$name", null) ?: return null
        return runCatching {
            val payload = JSONObject(decrypt(raw))
            if (payload.getString("identity") != agentIdentity(profile, config) || payload.getString("kind") != name) return null
            AgentConnection(AgentTarget(AgentKind.valueOf(name), payload.getInt("port")), payload.getString("secret"),
                payload.getString("model"), parseSkills(payload.getJSONArray("skills").toString()), payload.getString("id"),
                payload.optString("chosen_model").takeIf { name == AgentKind.HERMES.name && it.isNotBlank() }?.let {
                    com.example.data.agent.AgentModel(it, payload.optString("chosen_provider"))
                })
        }.getOrNull()
    }

    internal fun hasAgentRecord(profile: String, kind: AgentKind) =
        profile == getActiveProfileId() && kind != AgentKind.CODE && prefs.contains("agent_${profile}_${kind.name}")

    internal fun activateSavedAgent(profile: String, saved: AgentConnection): Boolean {
        val kind = saved.target.kind
        if (!hasAgentRecord(profile, kind)) return false
        prefs.edit().putString("agent_${profile}_active", kind.name).apply()
        return true
    }

    internal fun clearAgent(profile: String, forget: AgentKind? = null) {
        val edit = prefs.edit()
        if (forget != null) {
            val key = "agent_${profile}_${forget.name}"
            prefs.getString(key, null)?.let { raw ->
                runCatching { JSONObject(decrypt(raw)).getString("id") }.getOrNull()?.let { edit.remove("draft_folder_$it") }
            }
            edit.remove(key)
        }
        if (forget == null || prefs.getString("agent_${profile}_active", null) == forget.name) edit.remove("agent_${profile}_active")
        edit.apply()
    }

    fun deleteProfile(profileId: String) {
        com.example.data.codex.CodexAuthStore(appContext, this).clearProfile(profileId)
        AgentKind.entries.forEach { clearAgent(profileId, it) }
        com.example.data.fleet.ServerLabels(appContext).remove(profileId)
        com.example.data.monitor.MonitorStore(appContext).removeProfile(profileId)
        val (removed, currentProfiles) = loadProfiles().partition { it.id == profileId }
        // Problems of a server no profile points at any more could never recover.
        removed.map { it.config.serverId }.filter { server -> currentProfiles.none { it.config.serverId == server } }
            .forEach {
                val alerts = com.example.data.alerts.ServerAlerts(appContext)
                alerts.forget(it, *com.example.data.alerts.AlertKind.entries.toTypedArray())
                alerts.unmute(it)
                com.example.data.guard.GuardStore(appContext).remove(it)
                com.example.data.web.WebWatchStore(appContext).clear(it, alerts)
                com.example.data.monitor.ServiceWatchStore(appContext).clear(it, alerts)
            }
        saveProfileIds(currentProfiles.map { it.id })
        purgeOrphanedCredentials()
        if (getActiveProfileId() == profileId && currentProfiles.isNotEmpty()) {
            setActiveProfileId(currentProfiles.first().id)
        }
    }

    fun saveConfig(config: ServerConfig) {
        val activeId = getActiveProfileId()
        val profiles = loadProfiles().toMutableList()
        val index = profiles.indexOfFirst { it.id == activeId }
        if (index >= 0) {
            val updated = profiles[index].copy(config = config)
            profiles[index] = updated
            saveProfile(updated)
        } else {
            val newProfile = ConnectionProfile(id = activeId, name = "Profil $activeId", config = config)
            saveProfile(newProfile)
            saveProfileIds(profiles.map { it.id } + activeId)
        }
    }

    /**
     * Removes credentials no saved profile owns: those of deleted or replaced profiles, and the
     * single-server copy written by earlier versions, which profiles have replaced.
     */
    fun purgeOrphanedCredentials() {
        val saved = prefs.getString(KEY_PROFILE_IDS, null)?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
        if (saved.isNullOrEmpty()) return // Still on the single-server format: that copy is the only one.
        val stale = prefs.all.keys.filter { key ->
            key in LEGACY_KEYS || PROFILE_KEY.matchEntire(key)?.let { it.groupValues[1] !in saved } == true
        }
        if (stale.isNotEmpty()) prefs.edit().apply { stale.forEach { remove(it) } }.apply()
    }

    fun loadConfig(): ServerConfig {
        val activeId = getActiveProfileId()
        val profiles = loadProfiles()
        val activeProfile = profiles.find { it.id == activeId } ?: profiles.firstOrNull()
        return activeProfile?.config ?: loadLegacyConfig()
    }

    fun loadLegacyConfig(): ServerConfig {
        val encHost = prefs.getString(KEY_SSH_HOST, "") ?: ""
        val port = prefs.getInt(KEY_SSH_PORT, 22)
        val encUser = prefs.getString(KEY_SSH_USER, "") ?: ""
        val encPass = prefs.getString(KEY_SSH_PASSWORD, "") ?: ""
        val encHermesUrl = prefs.getString(KEY_HERMES_BASE_URL, "") ?: ""
        val encHermesKey = prefs.getString(KEY_HERMES_API_KEY, "") ?: ""
        val encHermesModel = prefs.getString(KEY_HERMES_MODEL, "") ?: ""

        val defaultModel = "hermes-3-llama-3.1-8b"
        val defaultUrl = "http://100.x.y.z:11434"

        val host = decrypt(encHost)
        val user = decrypt(encUser)
        val pass = decrypt(encPass)
        val hermesUrl = decrypt(encHermesUrl).ifBlank { defaultUrl }
        val hermesKey = decrypt(encHermesKey)
        val hermesModel = decrypt(encHermesModel).ifBlank { defaultModel }

        return ServerConfig(
            sshHost = host,
            sshPort = if (port in 1..65535) port else 22,
            sshUser = user,
            sshPassword = pass,
            hermesBaseUrl = hermesUrl,
            hermesApiKey = hermesKey,
            hermesModel = hermesModel,
            hermesProvider = prefs.getString(KEY_HERMES_PROVIDER, "custom") ?: "custom",
            llmProviders = decodeProviders(decrypt(prefs.getString(KEY_LLM_PROVIDERS, "") ?: ""))
        )
    }

    fun isKeystoreActive(): Boolean {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            getOrCreateSecretKey()
            keyStore.containsAlias(KEY_ALIAS)
        } catch (e: Exception) {
            false
        }
    }

    // ==========================================
    // HERMES CHAT HISTORY & SESSIONS PERSISTENCE
    // ==========================================
    private val KEY_HERMES_SESSION_IDS = "hermes_chat_session_ids"
    private val KEY_ACTIVE_CHAT_SESSION_ID = "active_chat_session_id"
    private val PREFIX_HERMES_SESSION = "hermes_session_"

    fun getActiveChatSessionId(): String? {
        return prefs.getString(KEY_ACTIVE_CHAT_SESSION_ID, null)
    }

    private fun selectionKey(agentId: String?) = if (agentId == null) "chat_direct_selection" else
        "chat_agent_selection_" + UUID.nameUUIDFromBytes(agentId.toByteArray())

    fun setActiveChatSessionId(sessionId: String, agentId: String? = null) {
        prefs.edit().putString(KEY_ACTIVE_CHAT_SESSION_ID, sessionId)
            .putString(selectionKey(agentId), sessionId).apply()
    }

    fun getChatSessionIds(): List<String> {
        val raw = prefs.getString(KEY_HERMES_SESSION_IDS, null) ?: return emptyList()
        return raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    }

    // A blank conversation has no history entry. Retain only its optional encrypted folder.
    internal fun draftWorkspace(agentId: String): ChatWorkspace? = runCatching {
        val raw = prefs.getString("draft_folder_$agentId", null) ?: return null
        ChatWorkspace.parse(JSONObject(decrypt(raw)))?.takeIf { it.agentId == agentId }
    }.getOrNull()

    internal fun setDraftWorkspace(agentId: String, folder: ChatWorkspace?) {
        require(folder == null || folder.agentId == agentId)
        prefs.edit().putString("draft_folder_$agentId", folder?.let { encrypt(it.json().toString()) }).apply()
    }

    fun saveChatSession(session: HermesChatSession) = synchronized(chatLock) { writeSession(session, select = true) }

    internal fun checkpointRun(id: String, prompt: ChatMessage, key: String): Boolean = synchronized(chatLock) {
        val session = loadChatSession(id) ?: return@synchronized false
        val last = session.messages.lastOrNull() ?: return@synchronized false
        if (session.id != id || last.id != prompt.id || last.agentId == null || last.agentId != prompt.agentId ||
            last.role != "user" || !runSegment.matches(key) || last.remoteId != null) return@synchronized false
        writeSession(session.copy(messages = session.messages.dropLast(1) + last.copy(remoteId = key)), select = false)
    }

    // Append a queued turn only after its predecessor was saved in this exact conversation.
    internal fun appendFollowUp(id: String, previous: ChatMessage, next: ChatMessage, folder: String?): Boolean = synchronized(chatLock) {
        val session = loadChatSession(id) ?: return@synchronized false
        val last = session.messages.lastOrNull() ?: return@synchronized false
        if (session.id != id || last.id != previous.id || last.isError || last.role != "assistant" ||
            last.agentId != next.agentId || next.role != "user" || session.workspace?.path != folder ||
            session.messages.any { it.id == next.id }) return@synchronized false
        writeSession(session.copy(updatedAt = System.currentTimeMillis(), messages = session.messages + next), select = false)
    }

    // Only the pending tail can accept a result. Never recreate deleted chats or steal selection.
    internal fun finishReply(id: String, prompt: ChatMessage, answer: ChatMessage) = synchronized(chatLock) {
        val session = loadChatSession(id) ?: return@synchronized false
        if (session.id != id || session.messages.lastOrNull()?.id != prompt.id ||
            session.messages.last().agentId != prompt.agentId || answer.agentId != prompt.agentId) return@synchronized false
        writeSession(session.copy(updatedAt = System.currentTimeMillis(), messages = session.messages + answer), select = false)
    }

    private fun writeSession(session: HermesChatSession, select: Boolean): Boolean {
        if (session.conversationMessages().isEmpty()) return false
        try {
            val root = JSONObject().apply {
                put("id", session.id)
                put("title", session.title)
                put("createdAt", session.createdAt)
                put("updatedAt", session.updatedAt)
                session.workspace?.let { put("workspace", it.json()) }
                val msgArray = JSONArray()
                session.messages.forEach { msg ->
                    val msgObj = JSONObject().apply {
                        put("id", msg.id)
                        put("role", msg.role)
                        put("content", msg.content)
                        put("timestamp", msg.timestamp)
                        put("isError", msg.isError)
                        put("isServerOutput", msg.isServerOutput)
                        msg.replyToId?.let { put("replyToId", it) }
                        if (msg.hasPdf) put("hasPdf", true)
                        if (msg.hasPhoto) put("hasPhoto", true)
                        msg.agentId?.let { put("agentId", it) }
                        msg.remoteId?.let { put("remoteId", it) }
                        if (msg.activityCodes.isNotEmpty()) put("activities", JSONArray(msg.activityCodes.takeLast(32)))
                        if (msg.questionAnswered) put("questionAnswered", true)
                        put("actionType", msg.actionType ?: "")
                        val actionsArr = JSONArray()
                        msg.interactiveActions.forEach { actionsArr.put(it) }
                        put("interactiveActions", actionsArr)
                    }
                    msgArray.put(msgObj)
                }
                put("messages", msgArray)
            }

            val jsonStr = root.toString()
            val currentIds = getChatSessionIds().toMutableList()
            if (!currentIds.contains(session.id)) {
                currentIds.add(0, session.id) // Most recent first
            } else {
                // Move to front
                currentIds.remove(session.id)
                currentIds.add(0, session.id)
            }

            prefs.edit()
                .putString("$PREFIX_HERMES_SESSION${session.id}", encrypt(jsonStr))
                .putString(KEY_HERMES_SESSION_IDS, currentIds.joinToString(","))
                .apply {
                    if (select) {
                        putString(KEY_ACTIVE_CHAT_SESSION_ID, session.id)
                        putString(selectionKey(session.historyAgent), session.id)
                    }
                }
                .apply()
            return true
        } catch (_: Exception) {
            android.util.Log.e("EncryptedStorage", "Gagal menyimpan sesi Hermes")
            return false
        }
    }

    fun loadChatSession(sessionId: String): HermesChatSession? {
        val stored = prefs.getString("$PREFIX_HERMES_SESSION$sessionId", null) ?: return null
        return try {
            val raw = if (stored.trimStart().startsWith("{")) stored else decrypt(stored)
            if (raw.isBlank()) return null
            val root = JSONObject(raw)
            val id = root.optString("id", sessionId)
            val title = root.optString("title", "Obrolan")
            val createdAt = root.optLong("createdAt", System.currentTimeMillis())
            val updatedAt = root.optLong("updatedAt", System.currentTimeMillis())
            val msgArray = root.optJSONArray("messages") ?: JSONArray()
            val messages = mutableListOf<ChatMessage>()
            for (i in 0 until msgArray.length()) {
                val m = msgArray.getJSONObject(i)
                val actArr = m.optJSONArray("interactiveActions")
                val actList = mutableListOf<String>()
                if (actArr != null) {
                    for (j in 0 until actArr.length()) {
                        actList.add(actArr.getString(j))
                    }
                }
                val actionType = m.optString("actionType", "").ifBlank { null }
                messages.add(
                    ChatMessage(
                        id = m.optString("id").ifBlank { UUID.randomUUID().toString() },
                        role = m.optString("role", "user"),
                        content = m.optString("content", ""),
                        timestamp = m.optLong("timestamp", System.currentTimeMillis()),
                        isError = m.optBoolean("isError", false),
                        interactiveActions = actList,
                        actionType = actionType,
                        isServerOutput = m.optBoolean("isServerOutput", false),
                        replyToId = m.optString("replyToId", "").ifBlank { null },
                        hasPdf = m.optBoolean("hasPdf", false),
                        hasPhoto = m.optBoolean("hasPhoto", false),
                        agentId = m.optString("agentId").ifEmpty { null },
                        remoteId = m.optString("remoteId").ifEmpty { null },
                        activityCodes = m.optJSONArray("activities")?.let { steps ->
                            (0 until minOf(32, steps.length())).mapNotNull { RunStep.restore(steps.optString(it))?.archive() }
                        }.orEmpty(),
                        questionAnswered = m.optBoolean("questionAnswered")
                    )
                )
            }
            val session = HermesChatSession(
                id = id,
                title = title,
                createdAt = createdAt,
                updatedAt = updatedAt,
                messages = messages,
                workspace = ChatWorkspace.parse(root.optJSONObject("workspace"))
            )
            // Migrating a record while browsing history must not select it or reorder the index.
            if (stored.trimStart().startsWith("{")) {
                val key = "$PREFIX_HERMES_SESSION$sessionId"
                runCatching {
                    val ciphertext = encrypt(raw)
                    if (prefs.getString(key, null) == stored) prefs.edit().putString(key, ciphertext).apply()
                }
            }
            session
        } catch (e: Exception) {
            null
        }
    }

    internal fun chatFor(id: String, agentId: String?): HermesChatSession? = loadChatSession(id)?.takeIf {
        it.id == id && it.belongsTo(agentId) && it.conversationMessages().isNotEmpty()
    }

    // The index already keeps the most recently updated ID first. Legacy selections
    // are hints only: verify ownership from the encrypted transcript before use.
    internal fun currentChat(agentId: String?): HermesChatSession {
        val scoped = prefs.getString(selectionKey(agentId), null)
        val preferred = scoped ?: getActiveChatSessionId()
        if (preferred == "" && (scoped != null || agentId == null)) return HermesChatSession()
        if (!preferred.isNullOrEmpty()) chatFor(preferred, agentId)?.let { return it }
        for (id in getChatSessionIds()) {
            if (id != preferred) chatFor(id, agentId)?.let { return it }
        }
        return HermesChatSession()
    }

    internal suspend fun historyFor(agentId: String?): List<ChatHistoryItem> {
        val entries = mutableListOf<ChatHistoryItem>()
        val context = kotlinx.coroutines.currentCoroutineContext()
        for (id in getChatSessionIds()) {
            context.ensureActive()
            chatFor(id, agentId)?.let { entries.add(it.historyItem()) }
        }
        return entries
    }

    fun loadChatSessions(): List<HermesChatSession> {
        val ids = getChatSessionIds()
        val list = mutableListOf<HermesChatSession>()
        for (id in ids) {
            loadChatSession(id)?.takeIf { it.conversationMessages().isNotEmpty() }?.let { list.add(it) }
        }
        return list.sortedByDescending { it.updatedAt }
    }

    fun deleteChatSession(sessionId: String) = synchronized(chatLock) {
        val currentIds = getChatSessionIds().toMutableList()
        currentIds.remove(sessionId)
        val editor = prefs.edit()
        editor.remove("$PREFIX_HERMES_SESSION$sessionId")
        editor.putString(KEY_HERMES_SESSION_IDS, currentIds.joinToString(","))
        if (getActiveChatSessionId() == sessionId) {
            editor.putString(KEY_ACTIVE_CHAT_SESSION_ID, currentIds.firstOrNull() ?: "")
        }
        editor.apply()
    }

    fun getActiveOrLatestChatSession(): HermesChatSession {
        val activeId = getActiveChatSessionId()
        // An empty selection means the user explicitly opened a draft. No draft ID is indexed.
        if (activeId == "") return HermesChatSession()
        if (activeId != null) {
            val session = loadChatSession(activeId)
            if (session != null) return if (session.conversationMessages().isEmpty()) HermesChatSession() else session
        }
        return loadChatSessions().firstOrNull() ?: HermesChatSession()
    }

    // Scope shortcuts to an SSH destination, including when a terminal is on a non-default host.
    private fun serviceKey(config: ServerConfig): String {
        val identity = JSONArray(listOf(config.sshUser, config.sshHost, config.sshPort)).toString()
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
        return "services_" + Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    internal fun loadServices(config: ServerConfig): List<ServiceLink> {
        val stored = prefs.getString(serviceKey(config), null) ?: return emptyList()
        val items = JSONArray(decrypt(stored))
        return List(items.length()) { index ->
            val item = items.getJSONObject(index)
            ServiceLink(item.getString("name"), item.getInt("port"), item.getBoolean("https"))
        }
    }

    internal fun saveServices(config: ServerConfig, links: List<ServiceLink>) {
        val items = JSONArray()
        for (link in links) items.put(JSONObject().put("name", link.name).put("port", link.port).put("https", link.https))
        prefs.edit().putString(serviceKey(config), encrypt(items.toString())).apply()
    }

    // --- Custom Terminal Snippets Storage ---

    fun loadCustomSnippets(): List<CustomSnippet> {
        val stored = prefs.getString(KEY_CUSTOM_SNIPPETS, null)
        if (stored.isNullOrBlank()) {
            val defaults = CustomSnippet.getDefaultSnippets()
            saveAllSnippets(defaults)
            return defaults
        }
        return try {
            val raw = if (stored.trimStart().startsWith("[")) stored else decrypt(stored)
            if (raw.isBlank()) return CustomSnippet.getDefaultSnippets()
            val array = JSONArray(raw)
            val list = mutableListOf<CustomSnippet>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                list.add(
                    CustomSnippet(
                        id = obj.optString("id", UUID.randomUUID().toString()),
                        name = obj.optString("name", "Snippet"),
                        command = obj.optString("command", ""),
                        description = obj.optString("description", ""),
                        category = obj.optString("category", "Umum"),
                        isDefault = obj.optBoolean("isDefault", false)
                    )
                )
            }
            if (list.isEmpty()) {
                val defaults = CustomSnippet.getDefaultSnippets()
                saveAllSnippets(defaults)
                defaults
            } else {
                if (stored.trimStart().startsWith("[")) saveAllSnippets(list)
                list
            }
        } catch (e: Exception) {
            val defaults = CustomSnippet.getDefaultSnippets()
            saveAllSnippets(defaults)
            defaults
        }
    }

    fun saveAllSnippets(snippets: List<CustomSnippet>) {
        try {
            val array = JSONArray()
            for (snip in snippets) {
                val obj = JSONObject().apply {
                    put("id", snip.id)
                    put("name", snip.name)
                    put("command", snip.command)
                    put("description", snip.description)
                    put("category", snip.category)
                    put("isDefault", snip.isDefault)
                }
                array.put(obj)
            }
            prefs.edit().putString(KEY_CUSTOM_SNIPPETS, encrypt(array.toString())).apply()
        } catch (_: Exception) {
            android.util.Log.e("EncryptedStorage", "Gagal menyimpan snippet terminal")
        }
    }

    fun addCustomSnippet(snippet: CustomSnippet) {
        val current = loadCustomSnippets().toMutableList()
        current.removeAll { it.id == snippet.id }
        current.add(snippet)
        saveAllSnippets(current)
    }

    fun deleteCustomSnippet(id: String) {
        val current = loadCustomSnippets().toMutableList()
        current.removeAll { it.id == id }
        saveAllSnippets(current)
    }

    fun resetDefaultSnippets(): List<CustomSnippet> {
        val defaults = CustomSnippet.getDefaultSnippets()
        saveAllSnippets(defaults)
        return defaults
    }

    // ==========================================
    // BACKUP & RESTORE CONNECTION PROFILES
    // ==========================================
    fun exportProfilesPayload(password: String): String {
        val profiles = loadProfiles()
        val root = JSONObject().apply {
            put("format", "HERMES_PROFILES_BACKUP")
            put("version", 1)
            put("exported_at", System.currentTimeMillis())
            val arr = JSONArray()
            for (p in profiles) {
                val obj = JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name.removeEmojis().trim().ifBlank { p.name })
                    put("mascot", p.mascot.id)
                    put("sshHost", p.config.sshHost)
                    put("sshPort", p.config.sshPort)
                    put("sshUser", p.config.sshUser)
                    put("sshPassword", p.config.sshPassword)
                    put("sshPrivateKey", p.config.sshPrivateKey)
                    put("sshKeyPassphrase", p.config.sshKeyPassphrase)
                    put("hermesBaseUrl", p.config.hermesBaseUrl)
                    put("hermesApiKey", p.config.hermesApiKey)
                    put("hermesModel", p.config.hermesModel)
                    put("hermesProvider", p.config.hermesProvider)
                    put("llmProviders", encodeProviders(p.config.withCurrentProviderSaved().llmProviders))
                }
                arr.put(obj)
            }
            put("profiles", arr)
        }
        val jsonStr = root.toString(2)
        return BackupCipher.encrypt(jsonStr, password)
    }

    fun importProfilesPayload(rawInput: String, password: String = ""): Result<List<ConnectionProfile>> {
        return try {
            val cleanInput = rawInput.trim()
            val jsonStr = when {
                cleanInput.startsWith("HERMES_BACKUP_V2:") -> BackupCipher.decrypt(cleanInput, password)
                cleanInput.startsWith("HERMES_BACKUP_V1:") -> {
                    val b64 = cleanInput.removePrefix("HERMES_BACKUP_V1:").trim()
                    String(Base64.decode(b64, Base64.NO_WRAP), Charsets.UTF_8)
                }
                cleanInput.startsWith("{") -> {
                    cleanInput
                }
                else -> {
                    try {
                        String(Base64.decode(cleanInput, Base64.NO_WRAP), Charsets.UTF_8)
                    } catch (_: Exception) {
                        cleanInput
                    }
                }
            }

            val root = JSONObject(jsonStr)
            val arr = root.optJSONArray("profiles") ?: JSONArray()
            if (arr.length() == 0) {
                return Result.failure(IllegalArgumentException("Backup kosong atau tidak memiliki profil valid"))
            }

            val importedProfiles = mutableListOf<ConnectionProfile>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optString("id", "profile_${System.currentTimeMillis()}_$i")
                val name = obj.optString("name", "Profil ${i + 1}").removeEmojis().trim().ifBlank { "Profil ${i + 1}" }
                val host = obj.optString("sshHost", "")
                val port = obj.optInt("sshPort", 22)
                val user = obj.optString("sshUser", "admin")
                val pass = obj.optString("sshPassword", "")
                val hermesUrl = obj.optString("hermesBaseUrl", "https://100.x.y.z:11434")
                val hermesKey = obj.optString("hermesApiKey", "")
                val hermesModel = obj.optString("hermesModel", "hermes-3-llama-3.1-8b")

                val config = ServerConfig(
                    sshHost = host,
                    sshPort = if (port in 1..65535) port else 22,
                    sshUser = user,
                    sshPassword = pass,
                    hermesBaseUrl = hermesUrl,
                    hermesApiKey = hermesKey,
                    hermesModel = hermesModel,
                    hermesProvider = obj.optString("hermesProvider", "custom"),
                    llmProviders = decodeProviders(obj.optJSONObject("llmProviders")?.toString().orEmpty()),
                    sshPrivateKey = obj.optString("sshPrivateKey", ""),
                    sshKeyPassphrase = obj.optString("sshKeyPassphrase", "")
                )
                val mascot = HostMascot.resolve(obj.optString("mascot"), name, config.sshHost)
                importedProfiles.add(ConnectionProfile(id = id, name = name, config = config, mascot = mascot))
            }

            if (importedProfiles.isEmpty()) {
                return Result.failure(IllegalArgumentException("Format backup tidak valid: profil kosong"))
            }

            // Imported profile IDs must never inherit local account sessions, even when the IDs match.
            com.example.data.codex.CodexAuthStore(appContext, this).clearAll()
            // An imported profile must never inherit a prior service authorization, even with the same ID.
            val agentKeys = prefs.all.keys.filter { it.startsWith("agent_") || it.startsWith("draft_folder_") }
            prefs.edit().apply { agentKeys.forEach { remove(it) } }.apply()
            // Save to Encrypted Keystore
            for (p in importedProfiles) {
                saveProfile(p)
            }
            saveProfileIds(importedProfiles.map { it.id })
            setActiveProfileId(importedProfiles.first().id)
            saveConfig(importedProfiles.first().config)
            purgeOrphanedCredentials()

            Result.success(importedProfiles)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}

private fun String.removeEmojis(): String {
    return this.replace(Regex("[\\p{So}\\p{Sk}\\p{Sm}\\p{Sc}\\p{Cs}\\uD83C-\\uDBFF\\uDC00-\\uDFFF\\u2600-\\u26FF\\u2700-\\u27BF]"), "").trim()
}
