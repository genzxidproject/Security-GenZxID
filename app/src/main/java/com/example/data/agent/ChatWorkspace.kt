package com.example.data.agent

import com.example.data.model.ServerConfig
import com.jcraft.jsch.ChannelSftp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

internal fun validWorkspace(path: String): Boolean = path == "/" || (
    path.length in 2..4096 && path.startsWith('/') &&
        path.none { it.isISOControl() || it in ' '..'‮' || it in '⁦'..'⁩' } &&
        path.drop(1).split('/').none { it.isBlank() || it == "." || it == ".." })

// This object is stored only inside an encrypted record. Never put it in navigation arguments.
class ChatWorkspace internal constructor(val path: String, private val identity: String, internal val agentId: String) {
    init { require(validWorkspace(path) && identity.isNotBlank() && agentId.isNotBlank()) }

    internal fun matches(owner: String, agent: AgentConnection?) = owner == identity &&
        agent?.target?.kind == AgentKind.HERMES && agent.id == agentId

    internal fun json(): JSONObject = JSONObject().put("path", path).put("owner", identity).put("agent", agentId)

    internal companion object {
        fun parse(value: JSONObject?): ChatWorkspace? = value?.let {
            runCatching { ChatWorkspace(it.getString("path"), it.getString("owner"), it.getString("agent")) }.getOrNull()
        }
    }
}

internal class WorkspaceDirectory(val path: String, val folders: List<String>, val truncated: Boolean = false)

// Browse one level on explicit navigation. No exec channel, file reads or recursive walks.
internal suspend fun browseWorkspace(config: ServerConfig, requested: String?): WorkspaceDirectory {
    require(config.isSshConfigured && (requested == null || validWorkspace(requested)))
    return viaAgentSsh(config) { session ->
        val sftp = session.openChannel("sftp") as ChannelSftp
        try {
            sftp.connect(10_000)
            val path = requested ?: sftp.home
            require(validWorkspace(path) && sftp.realpath(path) == path)
            // lstat and ls expand patterns, realpath receives the raw path.
            val literal = buildString { for (c in path) { if (c in "*?\\") append('\\'); append(c) } }
            val attrs = sftp.lstat(literal)
            require(attrs.isDir && !attrs.isLink)
            val folders = mutableSetOf<String>()
            val context = currentCoroutineContext()
            var seen = 0
            sftp.ls(literal) { entry ->
                context.ensureActive()
                if (++seen > 4096) ChannelSftp.LsEntrySelector.BREAK else {
                    val name = entry.filename
                    if (entry.attrs.isDir && !entry.attrs.isLink && !name.startsWith('.') && '/' !in name &&
                        validWorkspace("${path.removeSuffix("/")}/$name")) folders.add(name)
                    ChannelSftp.LsEntrySelector.CONTINUE
                }
            }
            WorkspaceDirectory(path, folders.sortedWith(String.CASE_INSENSITIVE_ORDER), seen > 4096)
        } finally { sftp.disconnect() }
    }
}
