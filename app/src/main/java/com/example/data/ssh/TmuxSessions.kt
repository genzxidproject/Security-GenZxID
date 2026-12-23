package com.example.data.ssh

import android.content.Context
import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.math.BigInteger
import java.security.MessageDigest
import java.util.UUID

private val sessionName = Regex("hh_[0-9a-f]{32}")
private val fingerprint = Regex("[0-9a-f]{64}")

private fun digest(value: String): String = BigInteger(1, MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8))).toString(16).padStart(64, '0')

// Preserve case and field boundaries. Password rotation does not change the SSH account.
private fun endpoint(config: ServerConfig) = with(config) {
    digest("${sshHost.length}:$sshHost:$sshPort:${sshUser.length}:$sshUser")
}

internal class TmuxFailure(message: String, val unavailable: Boolean = false) : Exception(message)

internal fun ServerConfig.sameSshAccount(other: ServerConfig?) = other != null &&
    sshHost == other.sshHost && sshPort == other.sshPort && sshUser == other.sshUser

// A new tab may still be checking tmux and have no saved name yet. Select it on a second tap.
internal fun List<SshTerminalSession>.tmuxTab(config: ServerConfig, target: TmuxTarget?) =
    firstOrNull { it.usesTmux && config.sameSshAccount(it.lastConfig) && it.tmuxTarget == target }

internal data class TmuxTarget(val name: String, val endpointHash: String, val hostKeyHash: String) {
    init {
        require(sessionName.matches(name) && fingerprint.matches(endpointHash) && fingerprint.matches(hostKeyHash))
    }

    fun matches(config: ServerConfig, verifiedHostKey: String) =
        endpointHash == endpoint(config) && hostKeyHash == digest(verifiedHostKey)

    // A reconnect must never create a replacement shell or use tmux's prefix/glob matching.
    fun command(resume: Boolean) = if (resume) "tmux attach-session -t '=$name'" else "tmux new-session -s $name"
}

/** Private, backup-excluded bookmarks. Resetting preferences must not strand a detached session. */
internal class TmuxStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("ssh_tmux_sessions", Context.MODE_PRIVATE)
    val enabled get() = SshBackgroundPolicy.tmuxEnabled(app)

    fun saved(config: ServerConfig): List<TmuxTarget> {
        val host = endpoint(config)
        return prefs.all.mapNotNull { (name, value) ->
            if (!sessionName.matches(name) || value !is String || !value.startsWith("$host:")) return@mapNotNull null
            val key = value.substringAfter(':')
            if (fingerprint.matches(key)) TmuxTarget(name, host, key) else null
        }.sortedBy { it.name }
    }

    // Commit on the SSH IO worker before issuing new-session. If the transport disappears
    // during channel startup, the same name is available for an exact attach on retry.
    fun reserve(config: ServerConfig, verifiedHostKey: String): TmuxTarget? {
        require(verifiedHostKey.isNotBlank())
        val name = "hh_" + UUID.randomUUID().toString().replace("-", "")
        val target = TmuxTarget(name, endpoint(config), digest(verifiedHostKey))
        if (!prefs.edit().putString(name, "${target.endpointHash}:${target.hostKeyHash}").commit()) return null
        return target
    }

    fun forget(target: TmuxTarget) { prefs.edit().remove(target.name).apply() }

    // Only the confirmation dialog calls this. A separate, one-shot transport also works
    // for detached sessions, never sends input to a pane and never retries an uncertain result.
    suspend fun endConfirmed(config: ServerConfig, target: TmuxTarget) = withContext(Dispatchers.IO) {
        check(enabled && config.isSshConfigured && target in saved(config))
        val jsch = JSch()
        SshTrust.configure(jsch, coroutineContext[Job])
        val transport = jsch.getSession(config.sshUser, config.sshHost, config.sshPort)
        try {
            transport.setPassword(config.sshPassword)
            transport.setConfig("StrictHostKeyChecking", "yes") // Never prompt to trust a new key for deletion.
            transport.setConfig("PreferredAuthentications", "password,keyboard-interactive")
            SshConnectionPolicy.configure(transport)
            ensureActive()
            transport.connect(15_000)
            ensureActive()
            check(target.matches(config, transport.hostKey.key))
            val channel = transport.openChannel("exec") as ChannelExec
            try {
                channel.setCommand("tmux kill-session -t '=${target.name}'")
                ensureActive()
                check(enabled && target in saved(config))
                channel.connect(5_000)
                val status = withTimeoutOrNull(8_000) {
                    while (!channel.isClosed) delay(50)
                    channel.exitStatus
                }
                check(status == 0)
            } finally { channel.disconnect() }
        } finally { transport.disconnect() }
        ensureActive()
        forget(target)
    }
}

internal class TmuxTab(val store: TmuxStore, target: TmuxTarget?) {
    @Volatile var target: TmuxTarget? = target
        private set

    fun verify(config: ServerConfig, hostKey: String, text: (String, String) -> String) {
        if (!store.enabled) throw TmuxFailure(text("Aktifkan tmux lagi untuk melanjutkan sesi.",
            "Enable tmux again to resume this session."))
        val saved = target
        if (hostKey.isBlank() || (saved != null && (!saved.matches(config, hostKey) || saved !in store.saved(config)))) {
            throw TmuxFailure(text("Identitas SSH atau kunci host berbeda. Sesi tmux tidak dibuka.",
                "SSH identity or host key mismatch. The tmux session was not opened."))
        }
    }

    fun prepare(config: ServerConfig, hostKey: String, text: (String, String) -> String): String {
        verify(config, hostKey, text)
        target?.let { return it.command(resume = true) }
        val reserved = store.reserve(config, hostKey) ?: throw TmuxFailure(text(
            "ID sesi tmux gagal disimpan. Sesi tidak dibuat.", "Could not save the tmux ID. No session was created."))
        target = reserved
        return reserved.command(resume = false)
    }
}
