package com.example.ui.files

import com.example.data.model.ServerConfig
import com.example.data.sftp.RemoteFileItem
import com.example.data.transfer.UploadBatch
import com.example.data.transfer.UploadState
import com.example.data.transfer.matchesTarget

// A fresh directory listing must agree with the worker's successful SFTP size check.
internal fun UploadBatch.newFilePaths(profile: String, config: ServerConfig, path: String,
                                     files: List<RemoteFileItem>, now: Long): Set<String> {
    if (profile != profileId || !matchesTarget(config)) return emptySet()
    val verified = entries.filter {
        it.state == UploadState.SUCCEEDED && it.destination == path && it.verifiedAt > 0 &&
            now - it.verifiedAt in 0L..300_000L && it.bytes == it.size
    }.associate { it.name to it.bytes }
    return files.filter {
        !it.isDirectory && !it.permissions.startsWith('l') && it.path == "${path.trimEnd('/')}/${it.name}" &&
            verified[it.name] == it.sizeBytes
    }.mapTo(mutableSetOf()) { it.path }
}
