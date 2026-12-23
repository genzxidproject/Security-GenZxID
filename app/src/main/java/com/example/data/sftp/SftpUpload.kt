package com.example.data.sftp

import com.example.data.transfer.UploadException
import com.example.data.transfer.UploadIssue
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.SftpProgressMonitor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.InputStream
import java.util.UUID

// JSch expands wildcards in remote paths, including both arguments of rename.
internal fun literalPath(path: String): String = buildString {
    path.forEach { character ->
        if (character == '\\' || character == '*' || character == '?') append('\\')
        append(character)
    }
}

private fun SftpATTRS.version(): String? = if (isReg && !isLink && !isDir)
    "$size:$mTime:$permissions:${getUId()}:${getGId()}" else null

internal fun ChannelSftp.uploadInventory(directory: String): Map<String, String?> =
    ls(literalPath(directory)).filter { it.filename != "." && it.filename != ".." }
        .associate { it.filename to it.attrs.version() }

private fun ChannelSftp.checkTarget(path: String, version: String?): SftpATTRS? {
    val current = try {
        lstat(path)
    } catch (error: SftpException) {
        if (error.id != ChannelSftp.SSH_FX_NO_SUCH_FILE) throw error
        null
    }
    if (current == null && version == null) return null
    if (version == null || current?.version() != version) throw UploadException(UploadIssue.DUPLICATE)
    return current
}

internal suspend fun ChannelSftp.uploadVerified(targetPath: String, stream: InputStream, totalBytes: Long,
                                                replaceVersion: String?, onProgress: (Long) -> Unit) {
    val target = literalPath(targetPath)
    val original = checkTarget(target, replaceVersion)
    val temporary = literalPath("${targetPath.substringBeforeLast('/')}/.upload-${UUID.randomUUID()}.part")
    checkTarget(temporary, null)
    val context = currentCoroutineContext()
    var removeTemporary = true
    try {
        var uploaded = 0L
        put(stream, temporary, object : SftpProgressMonitor {
            override fun init(op: Int, src: String?, dest: String?, max: Long) = onProgress(0L)
            override fun count(count: Long): Boolean {
                context.ensureActive()
                uploaded += count
                onProgress(uploaded)
                return true
            }
            override fun end() = onProgress(uploaded)
        }, ChannelSftp.OVERWRITE)
        val staged = lstat(temporary)
        if (!staged.isReg || staged.size != uploaded || (totalBytes >= 0 && totalBytes != uploaded)) {
            throw UploadException(UploadIssue.SIZE)
        }
        // Preserve ordinary access bits on replacement, never setuid/setgid.
        if (original != null) chmod(original.permissions and 0x1ff, temporary)
        checkTarget(target, replaceVersion)
        context.ensureActive()
        // JSch silently uses POSIX rename on supporting servers. For a new file use
        // a no-clobber link instead. Standard SFTP v3 rename rejects existing names.
        if (original == null && getExtension("posix-rename@openssh.com") == "1") {
            hardlink(temporary, target)
        } else {
            // Never delete or move the old file first. Servers lacking replacement
            // support can reject this operation and leave the original untouched.
            rename(temporary, target)
            removeTemporary = false
        }
    } finally {
        if (removeTemporary) runCatching { rm(temporary) }
    }
}
