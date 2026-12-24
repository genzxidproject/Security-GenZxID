package com.example.ui.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.model.ServerConfig
import com.example.data.sftp.RemoteFileItem
import com.example.data.sftp.SftpManager
import com.example.data.sftp.changeAccess
import com.example.data.sftp.openText
import com.example.data.sftp.saveText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.example.data.sftp.DownloadDestination
import com.example.data.sftp.DownloadedDocument
import com.example.data.transfer.DownloadNotifications
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import androidx.work.Data
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import androidx.work.ExistingWorkPolicy
import com.example.data.security.EncryptedStorage
import com.example.R
import com.example.data.transfer.UploadEntry
import com.example.data.transfer.UploadException
import com.example.data.transfer.UploadQueue
import com.example.ui.i18n.AppLanguage
import com.example.data.worker.SftpUploadWorker
import org.json.JSONArray

data class FilesUiState(
    val currentPath: String = "",
    // Compare the revision before files so publishing a long search prefix stays constant-time.
    val listingRequest: Int = 0,
    val filesRevision: Long = 0,
    val files: List<RemoteFileItem> = emptyList(),
    val isLoading: Boolean = false,
    val isSearching: Boolean = false,
    val isUploading: Boolean = false,
    val uploadingFileName: String? = null,
    val isDownloading: Boolean = false,
    val isChoosingDownloadFolder: Boolean = false,
    val isDeleting: Boolean = false,
    val downloadingFileName: String? = null,
    val downloadPercent: Int? = null,
    val downloadResult: DownloadResult? = null,
    val transferStatus: String? = null,
    val transferFailed: Boolean = false,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val searchQuery: String = "",
    val searchNotice: String? = null
)

// A model or provider change must not switch the SFTP working directory.
internal fun ServerConfig.sftpTarget() = ServerConfig(sshHost = sshHost, sshPort = sshPort,
    sshUser = sshUser, sshPassword = sshPassword, sshPrivateKey = sshPrivateKey, sshKeyPassphrase = sshKeyPassphrase)

class FilesViewModel(
    private val sftpManager: SftpManager
) : ViewModel() {

    private val _uiState = MutableStateFlow(FilesUiState())
    val uiState: StateFlow<FilesUiState> = _uiState.asStateFlow()
    private var listingJob: Job? = null
    @Volatile private var listingGeneration = 0
    private data class DirectorySnapshot(val path: String, val config: ServerConfig, val files: List<RemoteFileItem>)
    private var directorySnapshot: DirectorySnapshot? = null

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
        val config = lastConfig ?: return
        val snapshot = directorySnapshot
        if (query.isBlank() && snapshot != null && snapshot.path == _uiState.value.currentPath && snapshot.config == config) {
            listingGeneration++
            listingJob?.cancel()
            _uiState.update {
                it.copy(listingRequest = listingGeneration, filesRevision = it.filesRevision + 1,
                    files = snapshot.files, isLoading = false,
                    isSearching = false, errorMessage = null, searchNotice = null)
            }
        } else {
            loadFiles(config = config)
        }
    }

    private var lastConfig: ServerConfig? = null

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun clearTransferStatus() {
        _uiState.update { it.copy(transferStatus = null, transferFailed = false) }
    }

    fun reportBackgroundUploadResult(message: String, failed: Boolean) {
        _uiState.update { it.copy(transferStatus = message, transferFailed = failed) }
    }

    internal fun isListingFor(target: ServerConfig) = lastConfig?.sftpTarget() == target

    internal fun canAskAbout(item: RemoteFileItem, config: ServerConfig): Boolean {
        val state = _uiState.value
        // Only the actual row from this listing may open a draft, even when a refresh
        // or a different server produces an identical path and metadata.
        return !state.isLoading && lastConfig?.sftpTarget() == config.sftpTarget() && state.files.any { it === item }
    }

    fun navigateTo(path: String, config: ServerConfig) {
        _uiState.update { it.copy(currentPath = path, searchQuery = "") }
        loadFiles(path, config, explicitNavigation = true)
    }

    fun canNavigateUp(): Boolean {
        val current = _uiState.value.currentPath.trim()
        return current != "/" && current.isNotBlank()
    }

    fun navigateUp(config: ServerConfig) {
        val current = _uiState.value.currentPath.trimEnd('/')
        if (current.isNotBlank() && current != "/") {
            val parent = current.substringBeforeLast("/")
            val newPath = if (parent.isBlank()) "/" else parent
            navigateTo(newPath, config)
        }
    }

    fun currentRemotePath(): String = _uiState.value.currentPath

    fun loadFiles(path: String = _uiState.value.currentPath, config: ServerConfig, explicitNavigation: Boolean = false) {
        if (path != _uiState.value.currentPath) return
        val profileChanged = lastConfig != null && lastConfig?.sftpTarget() != config.sftpTarget()
        lastConfig = config
        if (profileChanged) {
            directorySnapshot = null
            _uiState.update { it.copy(currentPath = if (explicitNavigation) path else "", searchQuery = "") }
        }
        listingJob?.cancel()
        val generation = ++listingGeneration
        val effectivePath = _uiState.value.currentPath
        val query = if (profileChanged) "" else _uiState.value.searchQuery
        _uiState.update {
            it.copy(isLoading = query.isBlank(), isSearching = query.isNotBlank(), errorMessage = null,
                searchNotice = null, listingRequest = generation, filesRevision = it.filesRevision + 1,
                files = emptyList(), searchQuery = query)
        }
        listingJob = viewModelScope.launch {
            // Each request owns its channel, so an old blocking SFTP call cannot corrupt a new search.
            val manager = if (config.isSshConfigured) SftpManager() else sftpManager
            try {
                // Resolve server home directory when path is blank (initial load or profile change).
                val resolvedPath = if (effectivePath.isBlank()) {
                    val home = manager.resolveHome(config, !config.isSshConfigured)
                    if (generation == listingGeneration) {
                        _uiState.update { it.copy(currentPath = home) }
                    }
                    home
                } else effectivePath
                if (query.isNotBlank()) kotlinx.coroutines.delay(300)
                val (files, notice) = withContext(Dispatchers.IO) {
                    if (query.isBlank()) manager.listFiles(resolvedPath, config).getOrThrow() to null else {
                        val result = manager.searchFiles(resolvedPath, query, config, onProgress = { partial ->
                            _uiState.update {
                                if (generation == listingGeneration && partial.files.size > it.files.size)
                                    it.copy(filesRevision = it.filesRevision + 1, files = partial.files)
                                else it
                            }
                        }).getOrThrow()
                        val warnings = buildList {
                            if (result.skippedFolders > 0) add("${result.skippedFolders} folder tidak dapat dibaca")
                            if (result.limited) add("Hasil sebagian: batas waktu atau pencarian tercapai. Cari dari folder yang lebih spesifik.")
                        }
                        result.files to warnings.takeIf { it.isNotEmpty() }?.joinToString(" · ")
                    }
                }
                ensureActive()
                if (query.isBlank() && generation == listingGeneration) directorySnapshot = DirectorySnapshot(resolvedPath, config, files)
                if (generation == listingGeneration) _uiState.update {
                    it.copy(filesRevision = it.filesRevision + 1, files = files, isLoading = false,
                        isSearching = false, searchNotice = notice)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == listingGeneration) _uiState.update {
                    it.copy(isLoading = false, isSearching = false, errorMessage = e.localizedMessage ?: "Gagal memuat file")
                }
            } finally {
                if (manager !== sftpManager) withContext(NonCancellable + Dispatchers.IO) { manager.close() }
            }
        }
    }

    fun stopSearch() {
        listingGeneration++
        listingJob?.cancel()
        _uiState.update {
            it.copy(isSearching = false, searchNotice = "Pencarian dihentikan. Hasil yang ditampilkan belum lengkap.")
        }
    }

    private fun refreshAfterMutation(path: String, config: ServerConfig) {
        if (lastConfig?.sftpTarget() == config.sftpTarget()) {
            directorySnapshot = null
            if (_uiState.value.currentPath == path) loadFiles(path, config)
        }
    }

    fun uploadFile(
        context: Context,
        uri: Uri,
        config: ServerConfig
    ) {
        uploadMultipleFiles(context, listOf(uri), config)
    }

    fun uploadMultipleFiles(
        context: Context,
        uris: List<Uri>,
        config: ServerConfig,
        destinationPath: String = _uiState.value.currentPath,
        uploadProfileId: String? = null,
        failedNames: List<String>? = null
    ) {
        if (uris.isEmpty()) return
        val profileId = uploadProfileId ?: EncryptedStorage(context).getActiveProfileId()
        enqueueUploads(context, uris.size) {
            UploadQueue.enqueue(context.applicationContext, uris, profileId, destinationPath, config, failedNames)
        }
    }

    internal fun uploadReviewed(context: Context, entries: List<UploadEntry>, config: ServerConfig,
                                profileId: String, failedNames: List<String>?) {
        enqueueUploads(context, entries.size) {
            UploadQueue.enqueueReviewed(context.applicationContext, entries, profileId, config, failedNames)
        }
    }

    private fun enqueueUploads(context: Context, count: Int, enqueue: () -> String) {
        viewModelScope.launch(Dispatchers.IO) {
            val strings = AppLanguage.context(context)
            runCatching { enqueue() }
                .onSuccess { _uiState.update { it.copy(transferStatus = null, transferFailed = false, statusMessage = strings.getString(R.string.upload_enqueued, count)) } }
                .onFailure { error ->
                    val message = strings.getString((error as? UploadException)?.issue?.label ?: R.string.upload_unknown_error)
                    _uiState.update { it.copy(statusMessage = message, transferFailed = true) }
                }
        }
    }

    fun createFolder(name: String, config: ServerConfig) {
        if (name.isBlank()) return
        val currentPath = _uiState.value.currentPath
        viewModelScope.launch(Dispatchers.IO) {
            val result = sftpManager.createDirectory(
                parentPath = currentPath,
                folderName = name.trim(),
                config = config,
                useSandbox = !config.isSshConfigured
            )
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    _uiState.update { it.copy(statusMessage = "Folder '$name' dibuat") }
                    refreshAfterMutation(currentPath, config)
                } else {
                    val err = result.exceptionOrNull()
                    _uiState.update { it.copy(statusMessage = "Gagal membuat folder: ${err?.localizedMessage ?: err?.message}") }
                }
            }
        }
    }

    fun createFile(name: String, content: String, config: ServerConfig) {
        if (name.isBlank()) return
        val currentPath = _uiState.value.currentPath
        viewModelScope.launch(Dispatchers.IO) {
            val result = sftpManager.createTextFile(
                parentPath = currentPath,
                fileName = name.trim(),
                content = content,
                config = config,
                useSandbox = !config.isSshConfigured
            )
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    _uiState.update { it.copy(statusMessage = "File '$name' dibuat") }
                    refreshAfterMutation(currentPath, config)
                } else {
                    val err = result.exceptionOrNull()
                    _uiState.update { it.copy(statusMessage = "Gagal membuat file: ${err?.localizedMessage ?: err?.message}") }
                }
            }
        }
    }

    fun rename(item: RemoteFileItem, newName: String, config: ServerConfig) {
        if (newName.isBlank() || newName == item.name) return
        val currentPath = _uiState.value.currentPath
        viewModelScope.launch(Dispatchers.IO) {
            val result = sftpManager.rename(
                oldPath = item.path,
                newName = newName.trim(),
                config = config,
                useSandbox = !config.isSshConfigured
            )
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    _uiState.update { it.copy(statusMessage = "Nama diubah menjadi '$newName'") }
                    refreshAfterMutation(currentPath, config)
                } else {
                    val err = result.exceptionOrNull()
                    _uiState.update { it.copy(statusMessage = "Gagal mengubah nama: ${err?.localizedMessage ?: err?.message}") }
                }
            }
        }
    }

    /** In the view model so rotating the phone or locking the app does not lose what was typed. */
    internal var editor by androidx.compose.runtime.mutableStateOf<TextEditor?>(null)
        private set

    internal fun openEditor(item: RemoteFileItem, config: ServerConfig) {
        if (editor != null || !config.isSshConfigured || !item.canEditText()) return
        val opened = TextEditor(item.path, config)
        editor = opened
        viewModelScope.launch {
            val result = attempt { com.example.data.sftp.withSftp(config) { openText(item.path) } }
            if (editor !== opened) return@launch // Closed in the meantime.
            editor = result.fold({ opened.copy(document = it, text = it.text, busy = false) },
                { opened.copy(busy = false, issue = it.editIssue()) })
        }
    }

    internal fun editText(text: String) {
        val current = editor ?: return
        if (current.document != null && !current.busy) editor = current.copy(text = text, saved = false)
    }

    internal fun saveEditor() {
        val current = editor ?: return
        val document = current.document ?: return
        if (current.busy || !current.changed) return
        val saving = current.copy(busy = true, issue = null)
        editor = saving
        viewModelScope.launch {
            val result = attempt { com.example.data.sftp.withSftp(current.config) { saveText(document, current.text) } }
            editor = result.fold({ saving.copy(document = it, text = it.text, busy = false, saved = true) },
                { saving.copy(busy = false, issue = it.editIssue()) })
            if (result.isSuccess) refreshAfterMutation(_uiState.value.currentPath, current.config)
        }
    }

    internal fun closeEditor() { editor = null }

    internal fun setPermissions(item: RemoteFileItem, mode: Int, config: ServerConfig, onIssue: (com.example.data.sftp.EditIssue) -> Unit) {
        if (!config.isSshConfigured) return
        viewModelScope.launch {
            val result = attempt { com.example.data.sftp.withSftp(config) { changeAccess(item.path, mode) } }
            result.onFailure { onIssue(it.editIssue()) }
            refreshAfterMutation(_uiState.value.currentPath, config)
        }
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try { Result.success(block()) }
        catch (cancel: CancellationException) { throw cancel } catch (error: Exception) { Result.failure(error) }

    private fun Throwable.editIssue() = (this as? com.example.data.sftp.EditException)?.issue ?: com.example.data.sftp.EditIssue.FAILED

    fun deleteItem(item: RemoteFileItem, config: ServerConfig) {
        deleteItems(listOf(item), config)
    }

    private data class PendingDownload(val files: List<RemoteFileItem>, val config: ServerConfig)
    private var pendingDownload: PendingDownload? = null

    fun prepareDownload(items: List<RemoteFileItem>, config: ServerConfig): Boolean {
        if (_uiState.value.isDownloading || pendingDownload != null) return false
        if (items.isEmpty() || items.any { it.isDirectory }) return false
        val files = items.distinctBy { it.path }
        pendingDownload = PendingDownload(files.toList(), config)
        _uiState.update { it.copy(isChoosingDownloadFolder = true) }
        return true
    }

    fun cancelDownloadPicker() {
        pendingDownload = null
        _uiState.update { it.copy(isChoosingDownloadFolder = false) }
    }

    private var downloadJob: Job? = null
    private var retryDownload: PendingDownload? = null
    internal fun retryItems(config: ServerConfig): List<RemoteFileItem> =
        retryDownload?.takeIf { it.config.sftpTarget() == config.sftpTarget() }?.files.orEmpty()

    fun cancelDownload() { downloadJob?.cancel() }
    fun dismissDownload() {
        retryDownload = null
        _uiState.update { it.copy(downloadResult = null) }
    }

    fun completeDownload(context: Context, destination: Uri?, autoOpenId: String? = null) {
        val batch = pendingDownload ?: return
        cancelDownloadPicker()
        if (destination == null) return
        val app = context.applicationContext
        val count = batch.files.size
        val source = batch.files.singleOrNull()?.takeIf { it.canAutoOpen() }
        retryDownload = null
        _uiState.update { it.copy(isDownloading = true, downloadResult = null, downloadPercent = null) }
        downloadJob = viewModelScope.launch {
            val job = coroutineContext[Job]!!
            val notifications = DownloadNotifications(app) { job.cancel() }
            val manager = if (batch.config.isSshConfigured) SftpManager() else sftpManager
            val target = DownloadDestination(app.contentResolver, destination)
            val saved = linkedMapOf<String, DownloadedDocument>()
            val failures = mutableListOf<String>()
            try {
                withContext(Dispatchers.IO) {
                    try {
                        batch.files.forEachIndexed { index, item ->
                            ensureActive()
                            val position = index + 1
                            _uiState.update { it.copy(downloadingFileName = "$position/$count · ${item.name}", downloadPercent = null) }
                            notifications.update(position, count, null)
                            try {
                                saved[item.path] = target.save(item.name) { output ->
                                    var previous: Int? = null
                                    manager.downloadToStream(item.path, output, batch.config) { bytes ->
                                        val percent = if (item.sizeBytes > 0) (bytes * 100.0 / item.sizeBytes).toInt().coerceIn(0, 99) else null
                                        if (percent != previous) {
                                            previous = percent
                                            _uiState.update { it.copy(downloadPercent = percent) }
                                        }
                                        notifications.update(position, count, percent)
                                    }.getOrThrow()
                                    ensureActive()
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                failures += item.name
                                manager.close()
                            }
                        }
                    } finally {
                        notifications.close()
                        if (manager !== sftpManager) manager.close()
                    }
                }
            } finally {
                // Same-named files in separate search results must be retried by path, never by display name.
                val remaining = batch.files.filterNot { it.path in saved }
                retryDownload = if (remaining.isEmpty()) null else batch.copy(files = remaining)
                val consent = autoOpenId?.takeIf { job.isActive && source != null &&
                    saved[source.path]?.mime == com.example.data.sftp.downloadMime(source.name) }
                val result = DownloadResult(saved.values.toList(), count, !job.isActive, consent, failures.toList())
                _uiState.update { it.copy(isDownloading = false, downloadingFileName = null,
                    downloadPercent = null, downloadResult = result) }
            }
        }
    }

    fun deleteItems(items: List<RemoteFileItem>, config: ServerConfig) {
        if (items.isEmpty() || _uiState.value.isDeleting) return
        val currentPath = _uiState.value.currentPath
        _uiState.update { it.copy(isDeleting = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val manager = if (config.isSshConfigured) SftpManager() else sftpManager
            var completed = 0
            val failures = mutableListOf<String>()
            try {
                // Children first when search results include a folder and a file within it.
                items.distinctBy { it.path }.sortedByDescending { it.path.count { c -> c == '/' } }.forEach { item ->
                    ensureActive()
                    val result = manager.delete(
                        path = item.path,
                        isDirectory = item.isDirectory,
                        config = config,
                        useSandbox = !config.isSshConfigured
                    )
                    if (result.isSuccess) completed++ else failures += item.path
                }
            } finally {
                if (manager !== sftpManager) manager.close()
                _uiState.update { it.copy(isDeleting = false) }
            }
            withContext(Dispatchers.Main) {
                _uiState.update {
                    it.copy(
                        statusMessage = if (failures.isEmpty()) {
                            "$completed item dihapus"
                        } else {
                            "$completed berhasil dihapus, ${failures.size} gagal: ${failures.joinToString(", ")}"
                        }
                    )
                }
                if (completed > 0) refreshAfterMutation(currentPath, config)
            }
        }
    }

    companion object {
        fun provideFactory(sftpManager: SftpManager): ViewModelProvider.Factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return FilesViewModel(sftpManager) as T
                }
            }

        fun resolveFileName(context: Context, uri: Uri): String {
            var resolvedName: String? = null
            try {
                if (uri.scheme == "content") {
                    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val displayNameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            if (displayNameIndex >= 0) {
                                resolvedName = cursor.getString(displayNameIndex)
                            }
                        }
                    }
                } else if (uri.scheme == "file") {
                    resolvedName = uri.lastPathSegment
                }
            } catch (_: Exception) {
                // Ignore cursor / security query failures
            }

            if (resolvedName.isNullOrBlank()) {
                resolvedName = uri.lastPathSegment
            }

            val clean = resolvedName?.substringAfterLast('/')?.trim()
            return if (!clean.isNullOrBlank()) {
                clean
            } else {
                "uploaded_file_${System.currentTimeMillis()}"
            }
        }
    }
}
