package com.example.data.security

import com.example.data.model.CUSTOM_SERVER_PREFIX
import com.example.data.model.LlmProvider
import com.example.data.model.LlmProviderSettings
import org.json.JSONObject

internal fun encodeProviders(providers: Map<String, LlmProviderSettings>): JSONObject = JSONObject().apply {
    providers.forEach { (id, value) ->
        put(id, JSONObject().apply {
            put("baseUrl", value.baseUrl)
            put("apiKey", value.apiKey)
            put("model", value.model)
            if (value.name.isNotBlank()) put("name", value.name)
        })
    }
}

internal fun decodeProviders(raw: String): Map<String, LlmProviderSettings> {
    if (raw.isBlank()) return emptyMap()
    return runCatching {
        val root = JSONObject(raw)
        val known = LlmProvider.entries.map { it.id }.toSet()
        // Built-in providers keep their fixed order. Custom servers follow, in a stable order.
        val ids = LlmProvider.entries.map { it.id } +
            root.keys().asSequence().filter { it.startsWith(CUSTOM_SERVER_PREFIX) && it !in known }.sorted().toList()
        ids.mapNotNull { id ->
            root.optJSONObject(id)?.let { value ->
                id to LlmProviderSettings(value.optString("baseUrl"), value.optString("apiKey"), value.optString("model"), value.optString("name"))
            }
        }.toMap()
    }.getOrDefault(emptyMap())
}
