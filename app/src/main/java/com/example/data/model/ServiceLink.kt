package com.example.data.model

import java.net.URI

/** A browser shortcut uses the selected SSH host, never SSH credentials. */
internal data class ServiceLink(val name: String, val port: Int, val https: Boolean) {
    fun address(host: String): String? {
        if (port !in 1..65535 || host.isBlank() || host.any { it in "/\\?#@%" || it.isWhitespace() }) return null
        return runCatching {
            val uri = URI(if (https) "https" else "http", null, host, port, "/", null, null)
            require(uri.host?.removeSurrounding("[", "]") == host.removeSurrounding("[", "]") && uri.port == port)
            uri.toASCIIString()
        }.getOrNull()
    }
}
