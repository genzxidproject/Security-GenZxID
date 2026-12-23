package com.example.data.transfer

import com.example.data.model.ServerConfig
import com.example.data.sftp.SftpManager

internal fun uploadFolder(path: String): String = "/" + path.trim('/')

internal fun uploadName(raw: String): String = raw.substringAfterLast('/').substringAfterLast('\\')
    .replace("\u0000", "").takeUnless { it.isBlank() || it == "." || it == ".." }
    ?: throw UploadException(UploadIssue.SOURCE)

internal fun UploadEntry.forRetry() = copy(state = UploadState.QUEUED, bytes = 0, error = "", verifiedAt = 0,
    destination = uploadFolder(destination), replaceVersion = null)

internal fun matchUploadSources(picked: List<UploadEntry>, failedNames: List<String>?, failedTargets: List<String>?): List<UploadEntry> {
    if (failedNames == null) return picked
    val remaining = failedNames.indices.toMutableList()
    return picked.map { source ->
        val index = remaining.firstOrNull { failedNames[it] == source.name } ?: throw UploadException(UploadIssue.RESELECT)
        remaining.remove(index)
        source.copy(name = failedTargets?.getOrNull(index) ?: source.name)
    }
}

internal data class UploadChoice(val source: UploadEntry, val keep: UploadEntry, val replace: UploadEntry?)

// A null version in the directory means the name is occupied by a non-regular file.
internal fun planUploads(sources: List<UploadEntry>, directories: Map<String, Map<String, String?>>): List<UploadChoice> {
    val reserved = directories.mapValues { it.value.keys.toMutableSet() }
    val claimed = mutableSetOf<Pair<String, String>>()
    val suffixes = mutableMapOf<Pair<String, String>, Int>()
    // Reserve even the later original names before allocating any numbered copies.
    sources.forEach { reserved.getValue(it.destination).add(it.name) }
    return sources.map { entry ->
        val source = entry.forRetry()
        val key = source.destination to source.name
        val remote = directories.getValue(source.destination)
        val first = claimed.add(key)
        if (first && source.name !in remote) return@map UploadChoice(source, source, null)
        val dot = source.name.lastIndexOf('.').takeIf { it > 0 } ?: source.name.length
        val stem = source.name.take(dot)
        val extension = source.name.drop(dot)
        var number = suffixes[key] ?: 1
        var candidate: String
        do { candidate = "$stem (${number++})$extension" } while (!reserved.getValue(source.destination).add(candidate))
        suffixes[key] = number
        val replace = remote[source.name]?.takeIf { first }?.let { source.copy(replaceVersion = it) }
        UploadChoice(source, source.copy(name = candidate), replace)
    }
}

internal suspend fun reviewUploads(sources: List<UploadEntry>, config: ServerConfig): List<UploadChoice> {
    if (!config.isSshConfigured) throw UploadException(UploadIssue.TARGET)
    val manager = SftpManager()
    return try {
        val entries = sources.map { it.forRetry() }
        val directories = entries.map { it.destination }.distinct().associateWith { manager.uploadTargets(it, config) }
        planUploads(entries, directories)
    } finally {
        manager.close()
    }
}
