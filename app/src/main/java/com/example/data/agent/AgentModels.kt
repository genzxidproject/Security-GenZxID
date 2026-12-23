package com.example.data.agent

import com.example.data.model.ServerConfig
import org.json.JSONArray
import org.json.JSONObject

internal data class AgentModel(val id: String, val provider: String = "") {
    init {
        require(id.length in 1..200 && id.isNotBlank() && id.none { it.isISOControl() || it.isWhitespace() } && !id.contains("://"))
        require(provider.length <= 120 && provider.all { it.isLetterOrDigit() || it in "_.:-" })
    }
}
internal data class AgentCatalog(val models: List<AgentModel>, val current: AgentModel?, val limited: Boolean)

internal fun agentCatalog(default: String, aliases: String?, inventory: String?): AgentCatalog {
    val models = linkedSetOf(AgentModel(default))
    fun candidate(value: Any?, provider: String = ""): AgentModel? {
        if (value !is String || models.size >= 1500) return null
        return runCatching { AgentModel(value, provider) }.getOrNull()
    }
    val list = aliases?.let { runCatching { JSONObject(it).optJSONArray("data") }.getOrNull() } ?: JSONArray()
    for (i in 0 until list.length()) {
        val row = list.optJSONObject(i) ?: continue
        if (row.optString("owned_by") == "hermes") candidate(row.opt("id"))?.let(models::add)
    }
    val routes = models.mapTo(hashSetOf()) { it.id }
    val options = inventory?.let { runCatching { JSONObject(it) }.getOrNull() }
    val providers = options?.optJSONArray("providers")
    val current = options?.optString("provider")?.takeIf(String::isNotBlank)?.let { candidate(options.opt("model"), it) }
    if (current != null && current.id !in routes) models.add(current)
    for (index in 0 until (providers?.length() ?: 0)) {
        val row = providers?.optJSONObject(index) ?: continue
        if (row.opt("authenticated") == false && !row.optBoolean("is_current")) continue
        val provider = (row.opt("slug") as? String)?.takeIf(String::isNotBlank) ?: continue
        val ids = row.optJSONArray("models") ?: continue
        for (i in 0 until ids.length()) {
            val option = candidate(ids.opt(i), provider) ?: continue
            if (option.id !in routes) models.add(option)
        }
    }
    return AgentCatalog(models.toList(), current, providers == null)
}

internal suspend fun loadAgentModels(config: ServerConfig, agent: AgentConnection): AgentCatalog {
    require(agent.target.kind == AgentKind.HERMES)
    return viaAgentSsh(config) { session ->
        val http = AgentHttp(session, agent.target, agent.secret)
        val aliases = http.request("/v1/models")
        val inventory = try { http.request("/api/model/options") } catch (e: AgentError) {
            if (e.reason == AgentError.Reason.AUTH) throw e
            null // Older servers may expose only the configured route aliases.
        }
        agentCatalog(agent.model, aliases, inventory)
    }
}
