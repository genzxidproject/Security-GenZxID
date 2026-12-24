package com.example.data.security

import android.content.Context
import com.jcraft.jsch.JSch
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.EmptyCoroutineContext

/** One known-hosts store for terminal, SFTP, and agent commands. */
object SshTrust {
    data class Request(val message: String, val answer: CompletableDeferred<Boolean>)
    val pending = MutableStateFlow<Request?>(null)
    private lateinit var knownHosts: File
    private val promptLock = java.util.concurrent.locks.ReentrantLock()

    fun initialize(context: Context) {
        knownHosts = File(context.noBackupFilesDir, "known_hosts")
        if (!knownHosts.exists()) knownHosts.createNewFile()
    }

    data class TrustedKey(val type: String, val fingerprint: String)

    private fun entry(host: String, port: Int) = if (port == 22) host else "[$host]:$port"

    private fun repository() = JSch().apply { setKnownHosts(knownHosts.absolutePath) }.hostKeyRepository

    /** Keys accepted earlier for exactly this address and port. */
    fun trusted(host: String, port: Int): List<TrustedKey> {
        if (host.isBlank() || !::knownHosts.isInitialized) return emptyList()
        val name = entry(host, port)
        return repository().getHostKey(name, null).orEmpty().filter { it.host.equals(name, ignoreCase = true) }
            .map { TrustedKey(it.type, sshFingerprint(android.util.Base64.decode(it.key, android.util.Base64.DEFAULT))) }
    }

    /** The next connection asks the user to verify whatever key the server then presents. */
    fun forget(host: String, port: Int) {
        if (host.isNotBlank() && ::knownHosts.isInitialized) repository().remove(entry(host, port), null)
    }

    fun configure(jsch: JSch, cancellationJob: Job? = null): UserInfo {
        jsch.setKnownHosts(knownHosts.absolutePath)
        return object : UserInfo {
            override fun getPassphrase(): String? = null
            override fun getPassword(): String? = null
            override fun promptPassword(message: String?) = false
            override fun promptPassphrase(message: String?) = false
            override fun showMessage(message: String?) { }
            override fun promptYesNo(message: String?): Boolean {
                // A previously trusted key changing is never accepted automatically.
                if (message.orEmpty().contains("IDENTIFICATION HAS CHANGED", ignoreCase = true) ||
                    message.orEmpty().contains("replace the key", ignoreCase = true)) return false
                while (!promptLock.tryLock(200, java.util.concurrent.TimeUnit.MILLISECONDS)) cancellationJob?.ensureActive()
                return try {
                    cancellationJob?.ensureActive()
                    val request = Request(message.orEmpty(), CompletableDeferred())
                    pending.value = request
                    runBlocking(cancellationJob ?: EmptyCoroutineContext) { kotlinx.coroutines.withTimeoutOrNull(120_000) { request.answer.await() } ?: false }
                } finally { pending.value = null; promptLock.unlock() }
            }
        }
    }
}
