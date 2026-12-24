package com.example.ui.files

import com.example.data.agent.viaAgentSsh
import com.example.data.model.ServerConfig
import com.example.data.sftp.FilePreview
import com.example.data.sftp.RemoteFileItem
import com.jcraft.jsch.ChannelSftp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.InputStream

private const val MAX_NAMES = 50
private const val MAX_SCANNED = 500
private const val MAX_CHARS = 8_000
private val privateName = Regex(
    "secret|passw(?:or)?d|credential|token|private|api[_.-]?key|authorized_keys|known_hosts|" +
        "id_(rsa|dsa|ecdsa|ed25519)|(^|[._-])(env|shadow|gshadow|key|pem|p12|pfx|jks|keystore|kdbx)([._-]|$)",
    RegexOption.IGNORE_CASE
)
private val secretInText = Regex(
    "-----BEGIN [^\\r\\n]{0,50}PRIVATE KEY-----|(?:passw(?:or)?d|secret|token|api[_.-]?key|authorization)[\"']?\\s*[:=]|bearer\\s+\\S+",
    RegexOption.IGNORE_CASE
)
// Skip known binary formats before opening a stream. Unknown extensions still need strict UTF-8 validation.
internal val binaryExtensions = (
    "bin exe so dll class o wasm ico tif tiff raw dng mp4 mkv m4v mov avi webm flv wmv 3gp mpg mpeg m2ts " +
        "mp3 m4a wav flac ogg opus aac wma mid midi aiff pdf doc docx odt pages epub xls xlsx xlsm ods numbers " +
        "ppt pptx odp keynote zip rar tar gz tgz bz2 tbz2 xz txz zst 7z lz4 lz iso deb rpm jar war bak " +
        "apk apks xapk aab db sqlite sqlite3 db3 mdb dump"
    ).split(' ').toSet()
private val unsafeCharacters = Regex("[\\p{Cc}\\p{Cf}\\u2028\\u2029]")
private fun String.singleLine(limit: Int) = unsafeCharacters.replace(take(limit).trimEnd { it.isHighSurrogate() }, "�")
private fun safeName(name: String) = name.isNotBlank() && name.length <= 255 && !name.startsWith('.') &&
    '/' !in name && !unsafeCharacters.containsMatchIn(name) && !privateName.containsMatchIn(name)

internal fun RemoteFileItem.canPreviewForChat(): Boolean {
    if (!safeName(name) || path.substringAfterLast('/') != name || !path.startsWith('/') || path.length > 4096 ||
        !path.drop(1).split('/').all(::safeName)) return false
    if (isDirectory) return permissions.startsWith('d')
    return permissions.startsWith('-') && sizeBytes in 1L..FilePreview.MAX_TEXT_BYTES &&
        !FilePreview.isImage(name) && name.substringAfterLast('.', "").lowercase() !in binaryExtensions
}

/** Accumulate only direct names. Stop even if a directory contains mostly excluded entries. */
internal class FolderNames {
    private var scanned = 0
    val names = mutableListOf<String>()
    fun add(name: String, directory: Boolean, link: Boolean): Boolean {
        if (scanned >= MAX_SCANNED || names.size >= MAX_NAMES) return false
        scanned++
        if (!link && safeName(name)) names += if (directory) "$name/" else name
        return scanned < MAX_SCANNED && names.size < MAX_NAMES
    }
}

internal fun readAskText(input: InputStream): String? {
    val output = ByteArrayOutputStream()
    return try {
        FilePreview.copyBounded(input, output, FilePreview.MAX_TEXT_BYTES)
        val text = FilePreview.decodeText(output.toByteArray()).removePrefix("\uFEFF")
        if (text.isBlank() || secretInText.containsMatchIn(text)) null
        else if (text.length <= MAX_CHARS) text else text.take(MAX_CHARS).trimEnd { it.isHighSurrogate() } + "…"
    } catch (_: IllegalArgumentException) { null }
}

internal data class FileAskDraft(val name: String, val content: String, val explanation: String)

internal suspend fun prepareFileAskDraft(item: RemoteFileItem, english: Boolean, read: suspend () -> String?): FileAskDraft {
    fun label(id: String, en: String) = if (english) en else id
    var failed = false
    val preview = if (!item.canPreviewForChat()) null else try {
        read()
    } catch (cancel: CancellationException) { throw cancel }
    catch (_: Exception) { failed = true; null }
    val explanation = when {
        failed -> label("Pratinjau gagal dimuat. Hanya lokasi dan metadata.", "Preview unavailable. Only the path and metadata are included.")
        preview == null -> label("Hanya lokasi dan metadata, tanpa isi file atau daftar folder.", "Only the path and metadata, without file contents or a folder listing.")
        item.isDirectory -> label("Lokasi dan maksimal 50 nama langsung di folder ini. Isi file dan subfolder tidak dibaca.",
            "Path and up to 50 direct entries. Files and subfolders are not opened.")
        else -> label("Lokasi, metadata, dan hingga 8.000 karakter teks. Periksa informasi pribadi sebelum melanjutkan.",
            "Path, metadata and up to 8,000 characters of text. Check for private information before continuing.")
    }
    val type = when {
        item.permissions.startsWith('l') -> label("Tautan simbolis", "Symbolic link")
        item.isDirectory -> "Folder"
        else -> "File"
    }
    val content = buildString {
        append("$type · ${item.path.singleLine(4096)}")
        if (!item.isDirectory) append("\n${item.formattedSize}")
        append("\n${item.permissions.singleLine(12)} · ${item.formattedDate}")
        if (preview == null) append("\n" + label("Metadata saja", "Metadata only"))
        else if (item.isDirectory) {
            append("\n\n" + label("Nama yang disertakan (satu tingkat, maks. 50)", "Included names (one level, up to 50)"))
            append("\n" + preview.ifEmpty { label("Tidak ada nama yang disertakan.", "No names included.") })
        } else append("\n\n" + label("Cuplikan teks UTF-8", "UTF-8 text preview") + "\n" + preview)
    }
    return FileAskDraft(item.name.singleLine(255), content, explanation)
}

// The browser's listFiles collects the entire directory. Use a short-lived, read-only channel
// with a selector instead, so a large folder never becomes an unbounded list in memory.
internal suspend fun readFileAskPreview(item: RemoteFileItem, config: ServerConfig): String? {
    if (!config.isSshConfigured || !item.canPreviewForChat()) return null
    return viaAgentSsh(config) { session ->
        val channel = session.openChannel("sftp") as ChannelSftp
        try {
            channel.connect(10_000)
            val path = buildString {
                for (c in item.path) {
                    if (c in "*?\\") append('\\')
                    append(c)
                }
            }
            val attr = channel.lstat(path)
            check(!attr.isLink && attr.isDir == item.isDirectory && attr.mTime.toLong() == item.modifiedTime)
            val context = currentCoroutineContext()
            context.ensureActive()
            if (item.isDirectory) {
                val folder = FolderNames()
                channel.ls(path) { entry ->
                    context.ensureActive()
                    if (folder.add(entry.filename, entry.attrs.isDir, entry.attrs.isLink)) ChannelSftp.LsEntrySelector.CONTINUE
                    else ChannelSftp.LsEntrySelector.BREAK
                }
                folder.names.joinToString("\n")
            } else {
                check(attr.isReg && attr.size == item.sizeBytes)
                channel.get(path).use(::readAskText)
            }
        } finally { channel.disconnect() }
    }
}
