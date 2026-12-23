package com.example.data.agent

import com.example.data.model.ServerConfig
import com.jcraft.jsch.ChannelSftp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.util.UUID

internal const val AGENT_FILE_LIMIT = 50L * 1024 * 1024
internal class AgentFile(val name: String, val size: Long?, val open: () -> InputStream)
internal class AgentFileTooLarge : Exception()

// Only the files selected in the Android picker. No shell, archive extraction or execution.
internal suspend fun uploadAgentFiles(config: ServerConfig, files: List<AgentFile>, progress: (Long) -> Unit) =
    AgentUpload(config, files).send(progress)

// Bound to one reviewed selection. Retry writes only the unfinished suffix, always into a fresh folder.
internal class AgentUpload(private val config: ServerConfig, private val files: List<AgentFile>) {
    private class Saved(val path: String, val bytes: Long)
    private val saved = mutableListOf<Saved>()
    private var verifiedKey: String? = null
    val completed get() = saved.size
    suspend fun send(progress: (Long) -> Unit): List<String> {
        require(files.size in 1..4)
        var sent = saved.sumOf { it.bytes }
        progress(sent)
        var limitExceeded = false
        val paths = try {
            viaAgentSsh(config) { session ->
                val channel = session.openChannel("sftp") as ChannelSftp
                val directory = "Hermes-Chat-${UUID.randomUUID()}"
                var unfinished: String? = null
                val previous = completed
                var ownsDirectory = false
                try {
                    channel.connect(12_000)
                    val home = channel.pwd().trimEnd('/')
                    require(home.none { it.isISOControl() || it in "*?\\" })
                    val key = session.hostKey.key
                    check(key.isNotBlank() && (verifiedKey == null || verifiedKey == key))
                    verifiedKey = key
                    saved.forEach { file ->
                        check(file.path.substringBeforeLast('/').substringBeforeLast('/') == home)
                        val parent = channel.lstat(file.path.substringBeforeLast('/'))
                        check(parent.isDir && !parent.isLink && (parent.permissions and 511) == 448)
                        val attrs = channel.lstat(file.path)
                        check(!attrs.isLink && !attrs.isDir && attrs.size == file.bytes)
                    }
                    if (previous == files.size) return@viaAgentSsh saved.map { it.path }
                    channel.mkdir(directory)
                    ownsDirectory = true
                    channel.chmod(448, directory) // 0700, fail closed on servers without private permissions
                    val attrs = channel.lstat(directory)
                    check(attrs.isDir && !attrs.isLink && (attrs.permissions and 511) == 448)
                    val buffer = ByteArray(64 * 1024)
                    files.drop(previous).forEachIndexed { index, file ->
                        currentCoroutineContext().ensureActive()
                        val safe = file.name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^a-zA-Z0-9._-]"), "_")
                            .takeLast(110).ifBlank { "file" }
                        val path = "$directory/${previous + index + 1}-$safe"
                        var bytes = 0L
                        file.open().use { input ->
                            channel.put(path).use { out ->
                                unfinished = path
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    if (n == 0) continue
                                    if (sent + n > AGENT_FILE_LIMIT) { limitExceeded = true; throw AgentFileTooLarge() }
                                    out.write(buffer, 0, n)
                                    bytes += n
                                    sent += n
                                    progress(sent)
                                }
                            }
                        }
                        val remote = channel.lstat(path)
                        check(!remote.isLink && !remote.isDir && remote.size == bytes && (file.size == null || bytes == file.size))
                        saved.add(Saved("$home/$path", bytes))
                        unfinished = null
                    }
                    currentCoroutineContext().ensureActive()
                    saved.map { it.path }
                } catch (failure: Exception) {
                    if (ownsDirectory) {
                        unfinished?.let { file -> runCatching { channel.rm(file) } }
                        if (completed == previous) runCatching { channel.rmdir(directory) }
                    }
                    throw failure
                } finally { channel.disconnect() }
            }
        } catch (e: AgentError) {
            if (limitExceeded) throw AgentFileTooLarge()
            throw e
        }
        return paths
    }
}
