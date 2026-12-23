package com.example.data.worker

import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.data.security.EncryptedStorage
import com.example.data.sftp.SftpManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.Locale
import com.example.data.transfer.*
import com.example.data.ssh.SshConnectionPolicy
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock

class SftpUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    private val batchId get() = tags.firstOrNull { it.startsWith("$TAG:") }?.substringAfter(':')
        ?: inputData.getString(KEY_BATCH_ID) ?: id.toString()
    private val journal by lazy { TransferStore(applicationContext) }
    override suspend fun getForegroundInfo(): ForegroundInfo = foreground()

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        com.example.data.security.SshTrust.initialize(applicationContext)
        UploadCoordinator.observe(applicationContext)
        UploadCoordinator.lock.withLock { upload() }
    }

    private suspend fun upload(): Result = withContext(Dispatchers.IO) {
        val queuePath = inputData.getString(KEY_QUEUE)
        val profileId = journal.find(batchId)?.profileId ?: inputData.getString(KEY_PROFILE)
        val remotePath = inputData.getString(KEY_REMOTE_PATH) ?: "/"
        val queueFile = File(queuePath ?: "")
        try {
            if (profileId.isNullOrBlank()) throw UploadException(UploadIssue.PROFILE)
            val savedBatch = journal.find(batchId)
            // The legacy queue file has no reviewed names or target identity. Never
            // reconstruct a modern job from URIs when its protected journal is lost.
            if (savedBatch == null && inputData.getString(KEY_BATCH_ID) != null) throw UploadException(UploadIssue.TARGET)
            val uploads = (if (savedBatch != null) JSONArray().apply {
                savedBatch.entries.forEach { entry -> put(org.json.JSONObject().apply {
                    put("uri", entry.uri); put("destinationPath", entry.destination)
                }) }
            } else if (queueFile.isFile) JSONArray(queueFile.readText()) else JSONArray()).let { json ->
                (0 until json.length()).map { index ->
                    val entry = json.get(index)
                    if (entry is org.json.JSONObject) {
                        UploadItem(
                            uri = Uri.parse(entry.getString("uri")),
                            destinationPath = normalizeRemotePath(entry.optString("destinationPath", remotePath))
                        )
                    } else {
                        UploadItem(Uri.parse(entry.toString()), normalizeRemotePath(remotePath))
                    }
                }
            }
            if (uploads.isEmpty()) return@withContext Result.failure()

            val storage = EncryptedStorage(applicationContext)
            val profile = storage.loadProfiles().firstOrNull { it.id == profileId }
                ?: throw UploadException(UploadIssue.PROFILE)
            val config = profile.config
            if (!config.isSshConfigured || (savedBatch != null && savedBatch.host.isNotBlank() && !savedBatch.matchesTarget(config))) {
                throw UploadException(UploadIssue.TARGET)
            }
            if (savedBatch == null) journal.add(UploadBatch(batchId, id.toString(), profileId, profile.name,
                entries = uploads.map { UploadEntry(it.uri.toString(), displayName(it.uri), it.destinationPath) },
                host = config.sshHost, port = config.sshPort, user = config.sshUser))
            val manager = SftpManager()
            val workerJob = currentCoroutineContext().job
            val cancellationWatcher = CoroutineScope(currentCoroutineContext()).launch(Dispatchers.IO) {
                try { awaitCancellation() } finally { manager.close() }
            }
            var complete = 0L
            var failed = 0
            var queueTotalBytes = 0L
            var lastFileName = ""
            var lastFileBytes = 0L
            var lastFileSize = -1L
            try {
                setForeground(foreground())
                setProgress(Data.Builder()
                    .putString(KEY_REMOTE_PATH, uploads.first().destinationPath)
                    .putString(KEY_BATCH_ID, batchId)
                    .putInt(KEY_COUNT, uploads.size)
                    .putInt(KEY_INDEX, 0)
                    .putInt(KEY_PERCENT, 0)
                    .build())
                val sizes = uploads.map { upload ->
                    runCatching { applicationContext.contentResolver.openAssetFileDescriptor(upload.uri, "r")?.use { it.length } ?: -1L }.getOrDefault(-1L)
                }
                queueTotalBytes = sizes.filter { it > 0 }.sum()
                val totalKnown = queueTotalBytes > 0 && sizes.all { it >= 0 }
                fun percent(bytes: Long) = if (totalKnown) (bytes.toDouble() * 100 / queueTotalBytes).toInt().coerceIn(0, 100) else 0
                for ((index, upload) in uploads.withIndex()) {
                    workerJob.ensureActive()
                    val previous = journal.find(batchId)?.entries?.getOrNull(index)
                    if (previous?.state == UploadState.SUCCEEDED) { complete += previous.bytes; continue }
                    val uri = upload.uri
                    val itemRemotePath = upload.destinationPath
                    val name = previous?.name ?: displayName(uri)
                    lastFileName = name
                    lastFileBytes = 0L
                    val size = sizes[index].takeIf { it >= 0 } ?: previous?.size ?: -1L
                    // A replacement approval is for one attempt only. An interrupted
                    // worker or a later retry must not replay it against another file.
                    val replaceVersion = previous?.takeIf { it.state == UploadState.QUEUED }?.replaceVersion
                    journal.item(batchId, index) { it.copy(state = UploadState.UPLOADING, size = size, bytes = 0,
                        error = "", replaceVersion = null) }
                    lastFileSize = size
                    var fileUploadedBytes = 0L
                    setProgress(Data.Builder().putString(KEY_NAME, name).putString(KEY_REMOTE_PATH, itemRemotePath)
                        .putString(KEY_BATCH_ID, batchId).putInt(KEY_INDEX, index + 1).putInt(KEY_COUNT, uploads.size)
                        .putInt(KEY_PERCENT, percent(complete)).putLong(KEY_TOTAL_BYTES, if (totalKnown) queueTotalBytes else -1L)
                        .putLong(KEY_FILE_SIZE, size).putLong(KEY_FILE_BYTES, 0L).build())
                    setForeground(foreground(name, index + 1, uploads.size, percent(complete), totalKnown))
                    var result: kotlin.Result<Unit> = kotlin.Result.failure(UploadException(UploadIssue.SOURCE))
                    for (attempt in 1..3) {
                        val attemptStream = runCatching { applicationContext.contentResolver.openInputStream(uri) }.getOrNull()
                        if (attemptStream == null) {
                            result = kotlin.Result.failure(UploadException(UploadIssue.SOURCE))
                            break
                        }
                        var lastReported = 0L
                        var lastReportAt = android.os.SystemClock.elapsedRealtime()
                        result = attemptStream.use {
                            manager.uploadFile(itemRemotePath, name, it, config, totalBytes = size, replaceVersion = replaceVersion) { fileBytes ->
                                workerJob.ensureActive()
                                fileUploadedBytes = fileBytes
                                lastFileBytes = fileBytes
                                val now = android.os.SystemClock.elapsedRealtime()
                                val shouldReport = now - lastReportAt >= 500 || (size > 0 && fileBytes >= size && fileBytes != lastReported)
                                if (!shouldReport) return@uploadFile
                                lastReported = fileBytes
                                lastReportAt = now
                                lastFileBytes = fileBytes
                                fileUploadedBytes = fileBytes
                                val progress = Data.Builder()
                                    .putString(KEY_NAME, name)
                                    .putLong(KEY_FILE_BYTES, fileBytes)
                                    .putLong(KEY_FILE_SIZE, size)
                                    .putString(KEY_REMOTE_PATH, itemRemotePath)
                                    .putString(KEY_BATCH_ID, batchId)
                                    .putInt(KEY_INDEX, index + 1)
                                    .putInt(KEY_COUNT, uploads.size)
                                    .putInt(KEY_PERCENT, percent(complete + fileBytes))
                                    .putLong(KEY_DONE_BYTES, complete + fileBytes)
                                    .putLong(KEY_TOTAL_BYTES, if (totalKnown) queueTotalBytes else -1L)
                                    .build()
                                runBlocking(workerJob) {
                                    setProgress(progress)
                                    journal.item(batchId, index) { entry -> entry.copy(bytes = fileBytes) }
                                    setForeground(foreground(name, index + 1, uploads.size, progress.getInt(KEY_PERCENT, 0), totalKnown))
                                }
                            }
                        }
                        workerJob.ensureActive()
                        if (result.isSuccess) break
                        if (result.exceptionOrNull() is CancellationException) throw result.exceptionOrNull()!!
                        manager.close()
                        if (replaceVersion != null || result.exceptionOrNull() is UploadException ||
                            result.exceptionOrNull()?.let { !SshConnectionPolicy.canRetry(it) } == true) break
                        if (attempt < 3) kotlinx.coroutines.delay(1_000L * attempt)
                    }
                    if (result.isSuccess) {
                        journal.item(batchId, index) { it.copy(state = UploadState.SUCCEEDED, bytes = fileUploadedBytes, size = fileUploadedBytes, error = "", verifiedAt = System.currentTimeMillis()) }
                        complete += fileUploadedBytes
                        val percent = percent(complete)
                        setProgress(Data.Builder().putString(KEY_NAME, name).putLong(KEY_FILE_BYTES, fileUploadedBytes)
                            .putString(KEY_REMOTE_PATH, itemRemotePath)
                            .putString(KEY_BATCH_ID, batchId)
                            .putLong(KEY_FILE_SIZE, size).putInt(KEY_INDEX, index + 1).putInt(KEY_COUNT, uploads.size)
                            .putInt(KEY_PERCENT, percent).putLong(KEY_DONE_BYTES, complete).putLong(KEY_TOTAL_BYTES, if (totalKnown) queueTotalBytes else -1L).build())
                    } else {
                        failed++
                        journal.item(batchId, index) { it.copy(state = UploadState.FAILED, bytes = fileUploadedBytes,
                            error = UploadIssue.from(result.exceptionOrNull()?.message.orEmpty()).name) }
                    }
                }
            } finally {
                cancellationWatcher.cancel()
                manager.close()
            }
            val summary = Data.Builder()
                .putInt(KEY_COUNT, uploads.size)
                .putInt(KEY_FAILED, failed)
                .putString(KEY_BATCH_ID, batchId)
                .putLong(KEY_DONE_BYTES, complete)
                .putLong(KEY_TOTAL_BYTES, queueTotalBytes)
                .putString(KEY_NAME, lastFileName)
                .putLong(KEY_FILE_BYTES, lastFileBytes)
                .putLong(KEY_FILE_SIZE, lastFileSize)
                .putString(KEY_REMOTE_PATH, uploads.last().destinationPath)
                .build()
            Result.success(summary)
        } catch (e: CancellationException) {
            journal.cancelRemaining(batchId)
            throw e
        } catch (e: Exception) {
            journal.update(batchId) { batch -> batch.copy(entries = batch.entries.map {
                if (it.state in listOf(UploadState.QUEUED, UploadState.UPLOADING)) it.copy(state = UploadState.FAILED, error = UploadIssue.from(e.message.orEmpty()).name) else it
            }) }
            Result.failure(Data.Builder()
                .putString("error", UploadIssue.from(e.message.orEmpty()).name)
                .putString(KEY_BATCH_ID, batchId)
                .putString(KEY_REMOTE_PATH, remotePath)
                .putInt(KEY_FAILED, 1)
                .build())
        } finally {
            queueFile.delete()
            journal.close()
        }
    }

    private data class UploadItem(val uri: Uri, val destinationPath: String)

    private fun normalizeRemotePath(path: String): String = uploadFolder(path)

    private fun displayName(uri: Uri): String {
        applicationContext.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.takeIf(String::isNotBlank)?.let { return it }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf(String::isNotBlank) ?: "upload-${System.currentTimeMillis()}"
    }

    private fun foreground(name: String = "", index: Int = 0, count: Int = 0, percent: Int = 0, known: Boolean = false): ForegroundInfo {
        val notification = TransferNotifications.progress(applicationContext, batchId, id, name, index, count, percent, known)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(id.hashCode() and Int.MAX_VALUE, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else ForegroundInfo(id.hashCode() and Int.MAX_VALUE, notification)
    }

    companion object {
        const val TAG = "sftp_upload"
        const val KEY_QUEUE = "queue_file"
        const val KEY_PROFILE = "profile_id"
        const val KEY_REMOTE_PATH = "remote_path"
        const val KEY_BATCH_ID = "batch_id"
        const val KEY_NAME = "file_name"
        const val KEY_FILE_BYTES = "file_bytes"
        const val KEY_FILE_SIZE = "file_size"
        const val KEY_INDEX = "file_index"
        const val KEY_COUNT = "file_count"
        const val KEY_PERCENT = "percent"
        const val KEY_DONE_BYTES = "done_bytes"
        const val KEY_TOTAL_BYTES = "total_bytes"
        const val KEY_FAILED = "failed_count"
        fun formatBytes(bytes: Long): String = when {
            bytes < 1024 * 1024 -> String.format(Locale.getDefault(), "%.0f KB", bytes / 1024.0)
            else -> String.format(Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
