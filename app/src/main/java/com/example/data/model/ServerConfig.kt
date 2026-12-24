package com.example.data.model

import java.util.UUID

data class ServerConfig(
    val sshHost: String = "",
    val sshPort: Int = 22,
    val sshUser: String = "",
    val sshPassword: String = "",
    val hermesBaseUrl: String = "http://100.100.100.100:11434",
    val hermesApiKey: String = "",
    val hermesModel: String = "hermes-3-llama-3.1-8b",
    val hermesProvider: String = "custom",
    val llmProviders: Map<String, LlmProviderSettings> = emptyMap(),
    val sshPrivateKey: String = "",
    val sshKeyPassphrase: String = ""
) {
    val isSshConfigured: Boolean
        get() = sshHost.isNotBlank() && sshUser.isNotBlank() &&
            (sshPassword.isNotBlank() || sshPrivateKey.isNotBlank())

    val isHermesConfigured: Boolean
        get() = hermesBaseUrl.isNotBlank() && hermesModel.isNotBlank() &&
            (!LlmProvider.fromId(hermesProvider).requiresKey || hermesApiKey.isNotBlank())

    fun withCurrentProviderSaved(): ServerConfig = copy(llmProviders = llmProviders +
        (hermesProvider to LlmProviderSettings(hermesBaseUrl, hermesApiKey, hermesModel, llmProviders[hermesProvider]?.name.orEmpty())))

    fun selectProviderId(id: String): ServerConfig {
        val saved = withCurrentProviderSaved()
        val fallback = if (id == LlmProvider.NINE_ROUTER.id) nineRouterDefaultUrl(sshHost) else LlmProvider.fromId(id).baseUrl
        val stored = saved.llmProviders[id]
        val next = if (stored == null) LlmProviderSettings(baseUrl = fallback)
            else if (stored.baseUrl.isBlank() && fallback.isNotBlank()) stored.copy(baseUrl = fallback) else stored
        return saved.copy(hermesProvider = id, hermesBaseUrl = next.baseUrl,
            hermesApiKey = next.apiKey, hermesModel = next.model)
    }

    fun selectProvider(provider: LlmProvider): ServerConfig = selectProviderId(provider.id)

    // Name chosen by the user for a custom server, or "" when none was set.
    fun customName(id: String = hermesProvider): String = if (isCustomProvider(id)) llmProviders[id]?.name.orEmpty() else ""

    // Ids of all custom servers: the original slot first, then the added ones by name.
    val customServerIds: List<String>
        get() = listOf(LlmProvider.CUSTOM.id) + llmProviders.keys.filter { it.startsWith(CUSTOM_SERVER_PREFIX) }
            .sortedWith(compareBy({ customName(it).lowercase() }, { it }))

    // Plain-text name for logs, toasts and notifications. Screens localize the unnamed default themselves.
    fun providerLabel(id: String = hermesProvider): String =
        customName(id).ifBlank { LlmProvider.fromId(id).label }

    // A new custom server starts blank and becomes the active provider. Nothing is shared with other servers.
    fun addCustomServer(name: String, id: String = CUSTOM_SERVER_PREFIX + UUID.randomUUID().toString().take(8)): ServerConfig {
        val saved = withCurrentProviderSaved()
        return saved.copy(llmProviders = saved.llmProviders + (id to LlmProviderSettings(name = name.trim().take(40))),
            hermesProvider = id, hermesBaseUrl = "", hermesApiKey = "", hermesModel = "")
    }

    fun renameCustomServer(id: String, name: String): ServerConfig {
        if (!isCustomProvider(id)) return this
        val current = llmProviders[id] ?: LlmProviderSettings()
        return copy(llmProviders = llmProviders + (id to current.copy(name = name.take(40))))
    }

    // The original slot stays. Removing the active server falls back to it with its own settings.
    fun removeCustomServer(id: String): ServerConfig {
        if (!id.startsWith(CUSTOM_SERVER_PREFIX)) return this
        val saved = withCurrentProviderSaved()
        val rest = saved.copy(llmProviders = saved.llmProviders - id)
        if (hermesProvider != id) return rest
        val fallback = rest.llmProviders[LlmProvider.CUSTOM.id] ?: LlmProviderSettings()
        return rest.copy(hermesProvider = LlmProvider.CUSTOM.id, hermesBaseUrl = fallback.baseUrl,
            hermesApiKey = fallback.apiKey, hermesModel = fallback.model)
    }
}
