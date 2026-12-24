package com.example.data.sftp

import com.example.data.model.ServerConfig
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.SftpATTRS
import com.jcraft.jsch.SftpException
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class EditIssue { TOO_LARGE, NOT_TEXT, NOT_REGULAR, MISSING, CHANGED, OWNER, PERMISSION, NOT_APPLIED, FAILED }

internal class EditException(val issue: EditIssue) : IllegalStateException(issue.name)

/** A text file as it was read. Line endings and a byte order mark are put back when saving. */
internal class EditableText private constructor(
    val path: String, val text: String, private val original: ByteArray, private val crlf: Boolean, private val bom: Boolean
) {
    fun matches(bytes: ByteArray) = original.contentEquals(bytes)

    fun encode(edited: String): ByteArray {
        val body = if (crlf) edited.replace("\r\n", "\n").replace("\n", "\r\n") else edited
        return ((if (bom) BOM else "") + body).toByteArray(Charsets.UTF_8)
    }

    companion object {
        /** Small enough to edit comfortably on a phone. */
        const val MAX_BYTES = 128L * 1024
        private const val BOM = "\uFEFF"

        fun decode(path: String, bytes: ByteArray): EditableText {
            val raw = try { FilePreview.decodeText(bytes) } catch (_: IllegalArgumentException) { throw EditException(EditIssue.NOT_TEXT) }
            val text = raw.removePrefix(BOM)
            // Only when every line ends the same way; a mixed file is left exactly as it is.
            val crlf = "\r\n" in text && !Regex("(?<!\r)\n|\r(?!\n)").containsMatchIn(text)
            return EditableText(path, if (crlf) text.replace("\r\n", "\n") else text, bytes, crlf, raw.length != text.length)
        }
    }
}

private inline fun <T> translated(block: () -> T): T = try { block() } catch (error: SftpException) {
    throw EditException(when (error.id) {
        ChannelSftp.SSH_FX_PERMISSION_DENIED -> EditIssue.PERMISSION
        ChannelSftp.SSH_FX_NO_SUCH_FILE -> EditIssue.MISSING
        else -> EditIssue.FAILED
    }).apply { initCause(error) }
}

private fun ChannelSftp.regular(target: String): SftpATTRS {
    // lstat: a link is not followed, so replacing one can never turn it into a file.
    val attrs = lstat(target)
    if (!attrs.isReg || attrs.isLink || attrs.isDir) throw EditException(EditIssue.NOT_REGULAR)
    if (attrs.size > EditableText.MAX_BYTES) throw EditException(EditIssue.TOO_LARGE)
    return attrs
}

private fun ChannelSftp.bytes(target: String): ByteArray {
    val output = ByteArrayOutputStream()
    get(target).use { input ->
        try { FilePreview.copyBounded(input, output, EditableText.MAX_BYTES) } catch (_: IllegalArgumentException) { throw EditException(EditIssue.TOO_LARGE) }
    }
    return output.toByteArray()
}

internal fun ChannelSftp.openText(path: String): EditableText = translated {
    val target = literalPath(path)
    regular(target)
    EditableText.decode(path, bytes(target))
}

/**
 * Writes a private temporary file beside the target, gives it the same owner and access bits, and
 * swaps it in. The original stays untouched on any failure, and also when its content is no longer
 * what was opened.
 */
internal suspend fun ChannelSftp.saveText(document: EditableText, edited: String): EditableText {
    val context = currentCoroutineContext()
    return translated {
        val content = document.encode(edited)
        if (content.size > EditableText.MAX_BYTES) throw EditException(EditIssue.TOO_LARGE)
        val saved = EditableText.decode(document.path, content)
        val target = literalPath(document.path)
        val attrs = regular(target)
        if (!document.matches(bytes(target))) throw EditException(EditIssue.CHANGED)
        val temporary = literalPath("${document.path.substringBeforeLast('/')}/.edit-${UUID.randomUUID()}.part")
        var leftover = true
        try {
            // Empty and private before any content arrives: the file may hold secrets.
            put(ByteArray(0).inputStream(), temporary, ChannelSftp.OVERWRITE)
            chmod(PRIVATE, temporary)
            put(content.inputStream(), temporary, ChannelSftp.OVERWRITE)
            val staged = lstat(temporary)
            if (staged.size != content.size.toLong()) throw EditException(EditIssue.FAILED)
            keepOwner(attrs, staged, temporary)
            chmod(attrs.permissions and ACCESS_BITS, temporary)
            context.ensureActive()
            // Checked again right before the swap. A change in the instant between cannot be excluded.
            if (!document.matches(bytes(target))) throw EditException(EditIssue.CHANGED)
            rename(temporary, target)
            leftover = false
        } finally {
            if (leftover) runCatching { rm(temporary) }
        }
        saved
    }
}

private fun ChannelSftp.keepOwner(wanted: SftpATTRS, staged: SftpATTRS, temporary: String) {
    if (staged.getUId() == wanted.getUId() && staged.getGId() == wanted.getGId()) return
    try {
        if (staged.getGId() != wanted.getGId()) chgrp(wanted.getGId(), temporary)
        if (staged.getUId() != wanted.getUId()) chown(wanted.getUId(), temporary)
    } catch (_: SftpException) {
        throw EditException(EditIssue.OWNER)
    }
    val now = lstat(temporary)
    if (now.getUId() != wanted.getUId() || now.getGId() != wanted.getGId()) throw EditException(EditIssue.OWNER)
}

/** Changes the nine access bits of one file or folder. Links are refused; setuid, setgid and sticky stay. */
internal fun ChannelSftp.changeAccess(path: String, mode: Int) = translated {
    require(mode in 0..ACCESS_BITS)
    val target = literalPath(path)
    val before = lstat(target)
    if (before.isLink) throw EditException(EditIssue.NOT_REGULAR)
    chmod((before.permissions and SPECIAL_BITS) or mode, target)
    // Some filesystems accept the request and ignore it.
    if (lstat(target).permissions and ACCESS_BITS != mode) throw EditException(EditIssue.NOT_APPLIED)
}

/** The access bits in "drwxr-x--t", or null when the server gave none. */
internal fun accessBits(permissions: String): Int? {
    if (permissions.length < 10) return null
    return permissions.substring(1, 10).fold(0) { bits, letter ->
        val set = when (letter) { 'r', 'w', 'x', 's', 't' -> 1; '-', 'S', 'T' -> 0; else -> return null }
        (bits shl 1) or set
    }
}

private const val ACCESS_BITS = 0x1ff
private const val SPECIAL_BITS = 0xe00
private const val PRIVATE = 0x180 // rw-------

/** One short-lived connection per action, so a slow folder listing cannot get in the way. */
internal suspend fun <T> withSftp(config: ServerConfig, block: suspend ChannelSftp.() -> T): T {
    val manager = SftpManager()
    return try { manager.use(config, block) } finally {
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) { manager.close() }
    }
}
