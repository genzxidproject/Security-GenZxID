package com.example.data.transfer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.work.*
import com.example.data.model.ServerConfig
import com.example.data.security.EncryptedStorage
import com.example.data.worker.SftpUploadWorker
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

object UploadQueue {
    internal fun describe(context: Context, uri: Uri, destination: String): UploadEntry {
        var name = uri.lastPathSegment?.substringAfterLast('/') ?: "upload"
        var size = -1L
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeColumn = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameColumn >= 0) name = cursor.getString(nameColumn)?.takeIf { it.isNotBlank() } ?: name
                    if (sizeColumn >= 0 && !cursor.isNull(sizeColumn)) size = cursor.getLong(sizeColumn)
                }
            }
        }
        return UploadEntry(uri.toString(), uploadName(name), uploadFolder(destination), size)
    }

    fun enqueue(context: Context, uris: List<Uri>, profileId: String, destination: String, expected: ServerConfig? = null,
                failedNames: List<String>? = null): String {
        val entries = uris.map { describe(context, it, destination) }
        return enqueueReviewed(context, entries, profileId, expected, failedNames)
    }

    internal fun enqueueReviewed(context: Context, reviewed: List<UploadEntry>, profileId: String,
                                 expected: ServerConfig?, failedNames: List<String>?): String {
        if (failedNames != null) {
            val allowed = failedNames.toMutableList()
            if (reviewed.any { !allowed.remove(it.sourceName) }) throw UploadException(UploadIssue.RESELECT)
        }
        val profile = EncryptedStorage(context).loadProfiles().firstOrNull { it.id == profileId }
            ?: throw UploadException(UploadIssue.PROFILE)
        if (!profile.config.isSshConfigured) throw UploadException(UploadIssue.TARGET)
        val target = expected ?: profile.config
        val entries = mutableListOf<UploadEntry>()
        try {
            reviewed.forEach { source ->
                val uri = Uri.parse(source.uri)
                var size = source.size
                val readableUri = try {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    uri
                } catch (_: Exception) {
                    val folder = File(context.filesDir, "upload_sources").apply { mkdirs() }
                    val staged = File(folder, UUID.randomUUID().toString())
                    try {
                        val input = context.contentResolver.openInputStream(uri) ?: throw UploadException(UploadIssue.SOURCE)
                        input.use { source -> staged.outputStream().use { target -> source.copyTo(target) } }
                        size = staged.length()
                        Uri.fromFile(staged)
                    } catch (error: Exception) {
                        staged.delete()
                        throw error
                    }
                }
                entries += source.copy(uri = readableUri.toString(), size = size)
            }
        } catch (error: Exception) {
            deleteStagedSources(context, entries)
            throw UploadException(UploadIssue.SOURCE)
        }
        return try {
            enqueueEntries(context, entries, profileId, target)
        }
        catch (error: Exception) {
            deleteStagedSources(context, entries)
            throw error
        }
    }

    fun retry(context: Context, id: String, reviewed: List<UploadEntry>? = null): String {
        val batch = TransferStore(context).use { it.find(id) } ?: throw UploadException(UploadIssue.UNKNOWN)
        if (batch.active || batch.retryable.isEmpty()) throw UploadException(UploadIssue.UNKNOWN)
        val profile = EncryptedStorage(context).loadProfiles().firstOrNull { it.id == batch.profileId }
            ?: throw UploadException(UploadIssue.PROFILE)
        if (!batch.matchesTarget(profile.config)) throw UploadException(UploadIssue.TARGET)
        val failed = batch.retryable.map { it.forRetry() }
        val entries = reviewed ?: failed
        if (entries.size != failed.size || entries.indices.any { index ->
                val original = failed[index]
                val choice = entries[index]
                choice != original.copy(name = choice.name, replaceVersion = choice.replaceVersion) ||
                    (choice.replaceVersion != null && choice.name != original.name)
            }) throw UploadException(UploadIssue.RESELECT)
        return enqueueEntries(context, entries.map { entry ->
            val readable = runCatching { context.contentResolver.openInputStream(Uri.parse(entry.uri))?.use { true } }.getOrNull()
            if (readable != true) throw UploadException(UploadIssue.SOURCE)
            entry
        }, batch.profileId, profile.config)
    }

    private fun enqueueEntries(context: Context, entries: List<UploadEntry>, profileId: String, target: ServerConfig): String {
        require(entries.isNotEmpty())
        if (entries.any { uploadName(it.name) != it.name }) throw UploadException(UploadIssue.SOURCE)
        if (entries.distinctBy { uploadFolder(it.destination) to it.name }.size != entries.size) throw UploadException(UploadIssue.DUPLICATE)
        // Re-check after staging or probing sources, which may take time.
        val profile = EncryptedStorage(context).loadProfiles().firstOrNull { it.id == profileId }
            ?: throw UploadException(UploadIssue.PROFILE)
        if (!profile.config.isSshConfigured || profile.config.sshHost != target.sshHost ||
            profile.config.sshPort != target.sshPort || profile.config.sshUser != target.sshUser) {
            throw UploadException(UploadIssue.TARGET)
        }
        val batchId = UUID.randomUUID().toString()
        val queueFile = File(context.filesDir, "sftp-$batchId.json")
        queueFile.writeText(JSONArray().apply { entries.forEach { entry -> put(JSONObject().apply {
            put("uri", entry.uri); put("destinationPath", entry.destination)
        }) } }.toString())
        val request = OneTimeWorkRequestBuilder<SftpUploadWorker>().setInputData(workDataOf(
            SftpUploadWorker.KEY_QUEUE to queueFile.absolutePath, SftpUploadWorker.KEY_PROFILE to profileId,
            SftpUploadWorker.KEY_REMOTE_PATH to entries.first().destination, SftpUploadWorker.KEY_BATCH_ID to batchId))
            .addTag(SftpUploadWorker.TAG).addTag("${SftpUploadWorker.TAG}:$batchId").build()
        TransferStore(context).use { it.add(UploadBatch(batchId, request.id.toString(), profileId, profile.name, entries = entries,
            host = profile.config.sshHost, port = profile.config.sshPort, user = profile.config.sshUser)) }
        try {
            WorkManager.getInstance(context).enqueueUniqueWork("sftp_upload_$batchId", ExistingWorkPolicy.KEEP, request).result.get()
        } catch (error: Exception) {
            TransferStore(context).use { it.remove(batchId) }
            queueFile.delete()
            throw error
        }
        return batchId
    }

    private fun deleteStagedSources(context: Context, entries: List<UploadEntry>) {
        val root = File(context.filesDir, "upload_sources").canonicalFile
        entries.forEach { entry ->
            val uri = Uri.parse(entry.uri)
            if (uri.scheme == "file") runCatching {
                File(uri.path.orEmpty()).canonicalFile.takeIf { it.parentFile == root }?.delete()
            }
        }
    }
}
