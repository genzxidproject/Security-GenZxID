package com.example.data.transfer

import androidx.annotation.StringRes
import com.example.R
import com.example.data.model.ServerConfig

internal fun UploadBatch.matchesTarget(config: ServerConfig): Boolean =
    config.isSshConfigured && host == config.sshHost && port == config.sshPort && user == config.sshUser

// Never render arbitrary provider paths, control characters or bidi overrides as notification text.
internal fun displayUploadName(raw: String, fallback: String): String {
    val name = raw.substringAfterLast('/').substringAfterLast('\\')
        .substringBefore('?').substringBefore('#')
        .filterNot { it.isISOControl() || it.category == CharCategory.FORMAT ||
            it.category == CharCategory.LINE_SEPARATOR || it.category == CharCategory.PARAGRAPH_SEPARATOR }
        .trim()
    if (name.isBlank() || name == "." || name == ".." || '@' in name || ':' in name) return fallback
    if (name.length <= 72) return name
    return name.take(54).trimEnd { it.isHighSurrogate() } + "…" + name.takeLast(16).trimStart { it.isLowSurrogate() }
}

// Store a stable reason rather than a provider/SSH exception containing credentials or paths.
internal enum class UploadIssue(@param:StringRes val label: Int) {
    DUPLICATE(R.string.upload_duplicate_names), RESELECT(R.string.upload_reselect_failed),
    SOURCE(R.string.upload_source_error), PROFILE(R.string.profile_missing), TARGET(R.string.upload_target_changed),
    PERMISSION(R.string.upload_access_error), FOLDER(R.string.upload_location_error), SPACE(R.string.upload_space_error),
    CONNECTION(R.string.upload_connection_error), AUTH(R.string.upload_auth_error), SIZE(R.string.upload_size_error),
    UNKNOWN(R.string.upload_unknown_error);

    companion object {
        fun from(message: String): UploadIssue {
            entries.firstOrNull { it.name == message }?.let { return it }
            val text = message.lowercase()
            return when {
                "sumber" in text || "source file" in text -> SOURCE
                "username" in text && ("berubah" in text || "changed" in text) -> TARGET
                "profil server" in text || "server profile" in text -> PROFILE
                "auth fail" in text || "host key" in text || "hostkey" in text || "kunci host" in text -> AUTH
                "permission denied" in text || "read-only" in text || "izin" in text -> PERMISSION
                "no such file" in text || "not a directory" in text -> FOLDER
                "no space" in text || "quota" in text -> SPACE
                "tidak lengkap" in text -> SIZE
                "connect" in text || "timeout" in text || "timed out" in text || "socket" in text || "koneksi" in text -> CONNECTION
                else -> UNKNOWN
            }
        }
    }
}

internal class UploadException(val issue: UploadIssue) : IllegalStateException(issue.name)
