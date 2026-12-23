package com.example.data.model

enum class LlmProvider(val id: String, val label: String, val baseUrl: String) {
    CUSTOM("custom", "Server kustom", ""),
    NINE_ROUTER("9router", "9Router", ""),
    GOOGLE("google", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai"),
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1"),
    CHATGPT("chatgpt", "ChatGPT · Codex", "https://chatgpt.com/backend-api/codex"),
    CLAUDE("claude", "Claude (Anthropic)", "https://api.anthropic.com/v1"),
    OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1");

    val requiresKey: Boolean get() = this != CUSTOM && this != NINE_ROUTER

    companion object {
        // Every saved custom server shares the CUSTOM behavior. "custom" is the original slot;
        // servers added later use "custom_<suffix>".
        fun fromId(id: String): LlmProvider = entries.firstOrNull { it.id == id } ?: CUSTOM

        // ChatGPT sign-in replaces the OpenAI API-key entry in pickers. A profile that already
        // uses OpenAI keeps seeing it so the saved connection stays reachable.
        fun pickable(selected: String = ""): List<LlmProvider> =
            entries.filter { it != CUSTOM && (it != OPENAI || selected == OPENAI.id) }
    }
}

internal const val CUSTOM_SERVER_PREFIX = "custom_"

fun isCustomProvider(id: String) = id == LlmProvider.CUSTOM.id || id == LlmProvider.NINE_ROUTER.id || id.startsWith(CUSTOM_SERVER_PREFIX)

// The provider family used for API behavior. All custom servers speak the OpenAI-compatible protocol.
fun providerKind(id: String) = if (isCustomProvider(id)) LlmProvider.CUSTOM.id else id

data class LlmProviderSettings(val baseUrl: String = "", val apiKey: String = "", val model: String = "", val name: String = "")

internal const val NINE_ROUTER_PORT = 20128

// 9Router usually runs on the same machine as the SSH server, so reuse that host with its default port.
// Without an SSH host, a neutral placeholder keeps the port visible for editing.
fun nineRouterDefaultUrl(sshHost: String = ""): String {
    val host = sshHost.trim()
    val usable = host.isNotEmpty() && host.none { it.isWhitespace() || it == '/' || it == '@' || it == '?' || it == '#' }
    val authority = when {
        !usable -> "100.100.100.100"
        host.contains(':') && !host.startsWith("[") -> "[$host]"
        else -> host
    }
    return "http://$authority:$NINE_ROUTER_PORT/v1"
}
