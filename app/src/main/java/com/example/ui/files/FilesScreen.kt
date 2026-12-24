package com.example.ui.files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

import com.example.ui.components.*
import androidx.compose.material3.HorizontalDivider
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.model.ServerConfig
import com.example.data.sftp.RemoteFileItem
import com.example.data.sftp.SftpManager
import com.example.ui.theme.BurntOrange
import com.example.ui.theme.BurntOrangeBadgeBg
import com.example.ui.theme.BurntOrangeBorder
import com.example.ui.theme.NavyDarkBackground
import com.example.ui.theme.NavyDarkBorder
import com.example.ui.theme.NavyDarkCard
import com.example.ui.theme.TerminalCyan
import com.example.ui.theme.TerminalRed
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.worker.SftpUploadWorker
import com.example.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalResources
import com.example.data.transfer.*
import com.example.data.preferences.AppPreferencesStore
import com.example.data.security.EncryptedStorage
import com.example.ui.i18n.tr

@Composable
fun FilesScreen(
    sftpManager: SftpManager,
    serverConfig: ServerConfig,
    viewModel: FilesViewModel = viewModel(factory = FilesViewModel.provideFactory(sftpManager)),
    onAskHermesAboutFile: ((fileName: String, content: String) -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    isTabActive: Boolean = true,
    modifier: Modifier = Modifier,
    preferencesStore: AppPreferencesStore? = null,
    transferDestination: TransferDestination? = null,
    onTransferDestinationHandled: () -> Unit = {},
    onSelectTransferProfile: (String) -> ServerConfig? = { null },
    bottomOverlayInset: androidx.compose.ui.unit.Dp = 0.dp,
    onWorkingFolder: ((String) -> Unit)? = null
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val appearanceStore = remember { preferencesStore ?: AppPreferencesStore(context) }
    val preferences by appearanceStore.state.collectAsState()
    val transferStore = remember { TransferStore(context) }
    val batches by transferStore.state.collectAsState()
    var showTransfers by rememberSaveable { mutableStateOf(false) }
    var selectedTransfer by rememberSaveable { mutableStateOf<String?>(null) }
    val sshTarget = remember(serverConfig) { serverConfig.sftpTarget() }
    var reselectSource by remember { mutableStateOf<UploadBatch?>(null) }
    DisposableEffect(transferStore, appearanceStore) { onDispose { transferStore.close(); if (preferencesStore == null) appearanceStore.close() } }
    val uiState by viewModel.uiState.collectAsState()
    val uploadWorkInfos by remember(context) {
        WorkManager.getInstance(context).getWorkInfosByTagFlow(SftpUploadWorker.TAG)
    }.collectAsState(initial = emptyList())
    val activeProfileId = EncryptedStorage(context).getActiveProfileId()
    val currentBatch = currentUploadBatch(batches, activeProfileId, uiState.currentPath)
    val currentUpload = uploadWorkInfos.firstOrNull { it.id.toString() == currentBatch?.workId }
    val uploadRunning = currentUpload?.state in setOf(WorkInfo.State.RUNNING, WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED)
    // A quick swipe through Files should not compete with a new terminal SSH handshake.
    // Once a listing starts it belongs to the ViewModel, not to the tab's visibility.
    LaunchedEffect(sshTarget, isTabActive) {
        if (isTabActive && !viewModel.isListingFor(sshTarget)) {
            if (serverConfig.isSshConfigured && uiState.filesRevision == 0L) kotlinx.coroutines.delay(150)
            if (!viewModel.isListingFor(sshTarget)) viewModel.loadFiles(config = serverConfig)
        }
    }
    val listState = androidx.compose.runtime.key(activeProfileId, sshTarget, uiState.currentPath, uiState.searchQuery) {
        rememberLazyListState()
    }
    val currentTarget = remember(sshTarget, uiState.filesRevision) { viewModel.isListingFor(sshTarget) }
    val snapshot = uiState.files
    val showHidden = preferences.showHiddenFiles
    val sort = preferences.filesSort
    // Search progress only appends matches. Keep that request's rows visible during the next sort,
    // but invalidate them immediately on refresh, navigation, a new query or a target change.
    var prepared by remember(listState, uiState.listingRequest, showHidden) { mutableStateOf(FileListing.Empty) }
    LaunchedEffect(listState, uiState.filesRevision, sort, showHidden) {
        prepared = if (snapshot.isEmpty() || !currentTarget) FileListing.Empty
            else FileListing.prepare(snapshot, sort, showHidden)
    }
    val listing = if (currentTarget) prepared else FileListing.Empty
    val preparing = !currentTarget || (snapshot.isNotEmpty() && listing === FileListing.Empty)
    var viewedUpload by remember { mutableStateOf<Pair<UploadBatch, String>?>(null) }
    var newPaths by remember(viewedUpload, listState, uiState.listingRequest, isTabActive) { mutableStateOf(emptySet<String>()) }
    var focusedUpload by remember(viewedUpload, listState) { mutableStateOf(false) }
    LaunchedEffect(viewedUpload, listState, listing, isTabActive) {
        val (batch, path) = viewedUpload ?: return@LaunchedEffect
        if (path != uiState.currentPath || uiState.searchQuery.isNotBlank() || !isTabActive || listing.rows.isEmpty()) return@LaunchedEffect
        val (paths, first) = withContext(Dispatchers.Default) {
            val paths = batch.newFilePaths(activeProfileId, serverConfig, path, listing.rows, System.currentTimeMillis())
            paths to if (paths.isEmpty()) -1 else listing.rows.indexOfFirst { it.path in paths }
        }
        newPaths = paths
        if (first >= 0 && !focusedUpload) {
            focusedUpload = true
            listState.scrollToItem(first + if (listing.folderCount == 0) 1 else 2)
        }
    }
    LaunchedEffect(viewedUpload, activeProfileId, sshTarget, uiState.currentPath, uiState.searchQuery, uiState.isLoading, isTabActive) {
        val (batch, path) = viewedUpload ?: return@LaunchedEffect
        if (batch.profileId == activeProfileId && batch.matchesTarget(serverConfig) && path == uiState.currentPath &&
            uiState.searchQuery.isBlank() && isTabActive) {
            if (uiState.isLoading) return@LaunchedEffect
            kotlinx.coroutines.delay(15_000)
        }
        viewedUpload = null
    }
    val observedWork = remember { mutableMapOf<String, WorkInfo.State>() }
    val observingSince = remember { System.currentTimeMillis() }
    LaunchedEffect(uploadWorkInfos) {
        uploadWorkInfos.forEach { work ->
            val id = work.id.toString()
            val previous = observedWork.put(id, work.state)
            if (work.state.isFinished && previous?.isFinished != true) {
                val batch = transferStore.read().firstOrNull { it.workId == id }
                if (batch?.profileId == activeProfileId && batch.matchesTarget(serverConfig) && (previous != null || batch.createdAt >= observingSince) && batch.entries.any { it.destination == uiState.currentPath }) {
                    viewModel.reportBackgroundUploadResult(resources.getString(R.string.upload_summary_short, batch.succeeded, batch.entries.size), batch.failed > 0 || batch.cancelled > 0)
                    viewModel.loadFiles(config = serverConfig)
                }
            }
        }
    }
    fun selectUploadTarget(batch: UploadBatch): ServerConfig? {
        val saved = EncryptedStorage(context).loadProfiles().firstOrNull { it.id == batch.profileId }?.config
        if (saved == null || !batch.matchesTarget(saved)) {
            Toast.makeText(context, resources.getString(if (saved == null) R.string.profile_missing else R.string.upload_target_changed), Toast.LENGTH_LONG).show()
            return null
        }
        val config = onSelectTransferProfile(batch.profileId)
        if (config != null && batch.matchesTarget(config)) return config
        Toast.makeText(context, resources.getString(R.string.upload_target_changed), Toast.LENGTH_LONG).show()
        return null
    }
    fun openTransferFolder(batch: UploadBatch, path: String) {
        val config = selectUploadTarget(batch) ?: return
        viewModel.navigateTo(path, config)
        viewedUpload = batch to path
        showTransfers = false
    }
    LaunchedEffect(transferDestination, isTabActive) {
        if (transferDestination != null && isTabActive) {
            selectedTransfer = transferDestination.batchId
            showTransfers = true
            if (transferDestination.openFolder) transferStore.find(transferDestination.batchId)?.let { batch ->
                batch.entries.firstOrNull()?.let { openTransferFolder(batch, it.destination) }
            }
            onTransferDestinationHandled()
        }
    }
    if (showTransfers) TransferHistorySheet(transferStore, selectedTransfer, { selectedTransfer = it }, ::openTransferFolder, { showTransfers = false }, { reselectSource = it })

    // Dialog states for user input
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    var showNewFileDialog by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }
    var newFileContent by remember { mutableStateOf("") }

    var itemToRename by remember { mutableStateOf<RemoteFileItem?>(null) }
    var renameNewName by remember { mutableStateOf("") }

    var itemToDelete by remember { mutableStateOf<RemoteFileItem?>(null) }
    var itemToPermit by remember { mutableStateOf<RemoteFileItem?>(null) }
    var permissionIssue by remember { mutableStateOf<com.example.data.sftp.EditIssue?>(null) }
    var itemToInspect by remember { mutableStateOf<RemoteFileItem?>(null) }
    var itemsToDelete by remember { mutableStateOf<List<RemoteFileItem>?>(null) }
    var selectedPaths by remember(listState, showHidden) { mutableStateOf<Set<String>>(emptySet()) }
    var askItem by remember(serverConfig, activeProfileId, uiState.currentPath, uiState.searchQuery,
        preferences.showHiddenFiles, isTabActive, selectedPaths, uiState.isLoading, showTransfers) {
        mutableStateOf<RemoteFileItem?>(null)
    }
    val askAbout: ((RemoteFileItem) -> Unit)? = if (onAskHermesAboutFile == null) null else { item ->
        if (isTabActive && viewModel.canAskAbout(item, serverConfig)) {
            askItem = item
        }
    }

    val chooseFolder: ((RemoteFileItem) -> Unit)? = if (onWorkingFolder == null || !serverConfig.isSshConfigured) null else { item ->
        if (isTabActive && item.isDirectory && viewModel.canAskAbout(item, serverConfig) &&
            EncryptedStorage(context).getActiveProfileId() == activeProfileId) onWorkingFolder(item.path)
    }

    LaunchedEffect(listState, showHidden) {
        itemToDelete = null
        itemsToDelete = null
        itemToRename = null
        itemToInspect = null
        itemToPermit = null
    }
    val selectedItems = remember(listing, selectedPaths) { listing.selected(selectedPaths) }
    val selectionReady = selectedItems.isNotEmpty() && selectedItems.size == selectedPaths.size
    val includesFolder = remember(listing, selectedPaths) {
        if (selectedPaths === listing.byPath.keys) listing.folderCount > 0 else selectedItems.any { it.isDirectory }
    }
    LaunchedEffect(listing, preparing, uiState.isLoading, uiState.isSearching) {
        // A refresh first publishes an empty list. Only prune after the replacement is ready.
        if (!preparing && !uiState.isLoading && !uiState.isSearching &&
            (snapshot.isEmpty() || listing.source === snapshot) && selectedItems.size != selectedPaths.size) {
            selectedPaths = selectedItems.mapTo(mutableSetOf()) { it.path }
        }
    }
    fun toggleSelection(item: RemoteFileItem) {
        selectedPaths = if (item.path in selectedPaths) selectedPaths - item.path else selectedPaths + item.path
    }

    // Native Back-Button Navigation:
    // 1. If any dialog is open, dismiss it.
    // 2. If in a sub-directory, navigate up to parent folder.
    // 3. When at root directory ("/") and no dialog is open, BackHandler is disabled, allowing default system back behavior (closing tab/app).
    val canNavigateUp = serverConfig.isSshConfigured && viewModel.canNavigateUp()
    val isAnyOverlayOpen = itemToInspect != null || uiState.searchQuery.isNotBlank() || selectedPaths.isNotEmpty() || showNewFolderDialog || showNewFileDialog || itemToRename != null || itemToDelete != null || itemsToDelete != null

    BackHandler(enabled = isTabActive && (canNavigateUp || isAnyOverlayOpen)) {
        when {
            showNewFolderDialog -> showNewFolderDialog = false
            showNewFileDialog -> showNewFileDialog = false
            itemsToDelete != null -> itemsToDelete = null
            itemToInspect != null -> itemToInspect = null
            selectedPaths.isNotEmpty() -> selectedPaths = emptySet()
            itemToRename != null -> itemToRename = null
            itemToDelete != null -> itemToDelete = null
            uiState.searchQuery.isNotBlank() -> viewModel.updateSearchQuery("")
            canNavigateUp -> viewModel.navigateUp(serverConfig)
        }
    }

    // 1. Storage Access Framework (SAF) Multiple File Picker Contract initialized in root Composable
    var uploadDestinationPath by rememberSaveable { mutableStateOf(uiState.currentPath) }
    var uploadProfileId by rememberSaveable { mutableStateOf(activeProfileId) }
    var uploadHost by rememberSaveable { mutableStateOf(serverConfig.sshHost) }
    var uploadPort by rememberSaveable { mutableStateOf(serverConfig.sshPort) }
    var uploadUser by rememberSaveable { mutableStateOf(serverConfig.sshUser) }
    var failedNames by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var failedTargets by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var pendingUploads by rememberSaveable { mutableStateOf<List<Uri>>(emptyList()) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        pendingUploads = uris.distinct()
        if (uris.isNotEmpty() && android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    if (pendingUploads.isNotEmpty()) {
        val sources = pendingUploads
        val profile = remember(uploadProfileId) { EncryptedStorage(context).loadProfiles().firstOrNull { it.id == uploadProfileId } }
        val config = profile?.config?.takeIf { it.sshHost == uploadHost && it.sshPort == uploadPort && it.sshUser == uploadUser }
        UploadReview(sources.size, "${profile?.name.orEmpty()} · $uploadDestinationPath",
            onDismiss = { pendingUploads = emptyList() }, load = {
                if (config == null || uploadDestinationPath.isBlank()) throw UploadException(UploadIssue.TARGET)
                val picked = sources.map { UploadQueue.describe(context, it, uploadDestinationPath) }
                reviewUploads(matchUploadSources(picked, failedNames, failedTargets), config)
            }) { entries ->
            if (config != null) viewModel.uploadReviewed(context.applicationContext, entries, config, uploadProfileId, failedNames)
            pendingUploads = emptyList()
        }
    }

    val gate = remember(isTabActive, activeProfileId, sshTarget) { DownloadOpenGate() }
    val openDownload = rememberDownloadOpener(gate, uiState.downloadResult, isTabActive)
    var requestOpen by remember(gate) { mutableStateOf(false) }
    var reviewDownloads by remember(gate) { mutableStateOf<List<RemoteFileItem>>(emptyList()) }
    val folderUnavailable = tr("Pemilih folder tidak tersedia.", "Folder picker unavailable.")
    val downloadFolderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val consent = if (uri != null && isTabActive && requestOpen) gate.arm() else null
        requestOpen = false
        viewModel.completeDownload(context.applicationContext, uri, consent)
        if (uri != null) selectedPaths = emptySet()
    }
    fun launchDestinationPicker() {
        try {
            downloadFolderLauncher.launch(null)
        } catch (_: Exception) {
            requestOpen = false
            viewModel.cancelDownloadPicker()
            Toast.makeText(context, folderUnavailable, Toast.LENGTH_LONG).show()
        }
    }
    val downloadPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        // A denial only disables notifications. The download still proceeds through SAF.
        if (viewModel.uiState.value.isChoosingDownloadFolder && isTabActive) launchDestinationPicker()
        else viewModel.cancelDownloadPicker()
    }
    val busy = tr("Tunggu unduhan saat ini selesai.", "Wait for the current download to finish.")
    val chooseDownloadFolder: (List<RemoteFileItem>) -> Unit = { items ->
        if (uiState.isDownloading || uiState.isChoosingDownloadFolder) Toast.makeText(context, busy, Toast.LENGTH_SHORT).show()
        else reviewDownloads = items.distinctBy { it.path }
    }
    fun activate(item: RemoteFileItem) {
        item.activateInBrowser(selectedPaths.isNotEmpty(), ::toggleSelection,
            onFolder = { viewModel.navigateTo(it.path, serverConfig) }, onDownload = chooseDownloadFolder)
    }
    if (reviewDownloads.isNotEmpty()) {
        val downloads = reviewDownloads
        DownloadReview(downloads, onDismiss = { reviewDownloads = emptyList() }) { autoOpen ->
            reviewDownloads = emptyList()
            if (viewModel.prepareDownload(downloads, serverConfig)) {
                requestOpen = autoOpen
                if (android.os.Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    runCatching { downloadPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }.onFailure { launchDestinationPicker() }
                } else launchDestinationPicker()
            }
        }
    }

    val pickerUnavailable = tr("Pemilih file tidak tersedia.", "File picker unavailable.")
    // Safe launch helper for file picker using SAF OpenMultipleDocuments
    val launchFilePicker = {
        try {
            failedNames = null
            failedTargets = null
            uploadDestinationPath = viewModel.currentRemotePath()
            uploadProfileId = activeProfileId
            uploadHost = serverConfig.sshHost; uploadPort = serverConfig.sshPort; uploadUser = serverConfig.sshUser
            filePickerLauncher.launch(arrayOf("*/*"))
        } catch (e: Exception) {
            Toast.makeText(
                context,
                pickerUnavailable,
                Toast.LENGTH_LONG
            ).show()
        }
    }
    LaunchedEffect(reselectSource) {
        reselectSource?.let { batch ->
            val config = selectUploadTarget(batch)
            if (config != null) {
                failedNames = batch.retryable.map { it.sourceName }
                failedTargets = batch.retryable.map { it.name }
                uploadDestinationPath = batch.retryable.first().destination
                uploadProfileId = batch.profileId
                uploadHost = config.sshHost; uploadPort = config.sshPort; uploadUser = config.sshUser
                viewModel.navigateTo(uploadDestinationPath, config)
                showTransfers = false
                runCatching { filePickerLauncher.launch(arrayOf("*/*")) }.onFailure {
                    Toast.makeText(context, pickerUnavailable, Toast.LENGTH_LONG).show()
                }
            }
            reselectSource = null
        }
    }

    // Observe status messages for feedback
    LaunchedEffect(uiState.statusMessage) {
        uiState.statusMessage?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            viewModel.clearStatusMessage()
        }
    }

    LaunchedEffect(uiState.transferStatus) {
        if (uiState.transferStatus != null) {
            kotlinx.coroutines.delay(5000)
            viewModel.clearTransferStatus()
        }
    }


    val filteredList = listing.rows

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(NavyDarkBackground)
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            if (selectedPaths.isEmpty()) FileBrowserBar(
                host = serverConfig.sshHost.takeIf { serverConfig.isSshConfigured },
                path = uiState.currentPath, query = uiState.searchQuery,
                sort = preferences.filesSort, hidden = preferences.showHiddenFiles,
                onHistory = { selectedTransfer = null; showTransfers = true },
                onFolder = { showNewFolderDialog = true }, onFile = { showNewFileDialog = true },
                onReload = { viewModel.loadFiles(config = serverConfig) },
                onNavigate = { viewModel.navigateTo(it, serverConfig) }, onQuery = viewModel::updateSearchQuery,
                onSort = { appearanceStore.update(preferences.copy(filesSort = it)) },
                onHidden = { appearanceStore.update(preferences.copy(showHiddenFiles = !preferences.showHiddenFiles)) }
            )

            if (selectedPaths.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .border(1.dp, BurntOrangeBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { selectedPaths = emptySet() }) {
                        Icon(Icons.Default.Close, "Batal memilih", tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    Text(tr("${selectedPaths.size} dipilih", "${selectedPaths.size} selected"), color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(
                        onClick = { selectedPaths = listing.byPath.keys },
                        enabled = selectionReady && selectedItems.size < filteredList.size,
                        modifier = Modifier.testTag("files_select_all")
                    ) {
                        Icon(Icons.Default.CheckCircle, tr("Pilih semua", "Select all"), tint = if (selectionReady && selectedItems.size < filteredList.size) MaterialTheme.colorScheme.onPrimaryContainer else TextSecondary)
                    }
                    IconButton(
                        onClick = {
                            chooseDownloadFolder(selectedItems)
                        },
                        enabled = selectionReady && !includesFolder &&
                            !uiState.isDownloading && !uiState.isChoosingDownloadFolder
                    ) {
                        Icon(Icons.Default.SaveAlt, tr("Download pilihan", "Download selected files"), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    IconButton(onClick = { itemsToDelete = selectedItems }, enabled = selectionReady && !uiState.isDeleting) {
                        MiniArt(R.drawable.pal_trash, tr("Hapus pilihan", "Delete selected items"), size = 28)
                    }
                }
                if (includesFolder) {
                    Text(tr("Download hanya untuk file. Batalkan pilihan folder untuk mengunduh.", "Downloads support files. Deselect folders to continue."),
                        color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp))
                }
            }

            if (uiState.searchQuery.isNotBlank()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (uiState.isSearching) tr("Mencari… ${filteredList.size} hasil", "Searching… ${filteredList.size} results")
                        else tr("${filteredList.size} hasil di folder dan subfolder", "${filteredList.size} results in folder and subfolders"),
                        color = TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f)
                    )
                    if (uiState.isSearching) TextButton(onClick = viewModel::stopSearch) { Text(tr("Berhenti", "Stop")) }
                }
                uiState.searchNotice?.let {
                    Text(it, color = TerminalRed, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 20.dp))
                }
            }
            if (uiState.isDeleting) {
                Text(tr("Menghapus item terpilih…", "Deleting selected items…"), color = TextSecondary, modifier = Modifier.padding(horizontal = 20.dp))
            }

            // Transfer state: persistent progress while active, concise completion result afterwards.
            if (uploadRunning || uiState.transferStatus != null) {
                TailHarnessCard(
                    backgroundColor = NavyDarkCard,
                    borderColor = NavyDarkBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (uploadRunning) {
                                CompanionArt(Pal.Server, Modifier.size(42.dp))
                            } else if (uiState.transferFailed) {
                                Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = TerminalRed, modifier = Modifier.size(20.dp))
                            } else {
                                CompanionArt(Pal.Gift, Modifier.size(42.dp))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (uploadRunning) {
                                        val fileName = displayUploadName(currentUpload?.progress?.getString(SftpUploadWorker.KEY_NAME)
                                            ?: currentBatch?.entries?.firstOrNull()?.name.orEmpty(), stringResource(R.string.upload_file_fallback))
                                        val index = currentUpload?.progress?.getInt(SftpUploadWorker.KEY_INDEX, 0) ?: 0
                                        val count = currentUpload?.progress?.getInt(SftpUploadWorker.KEY_COUNT, 0) ?: 0
                                        if (currentBatch?.entries?.none { it.state == UploadState.UPLOADING } != false) tr("Menunggu · $fileName", "Waiting · $fileName")
                                        else "$index/$count · $fileName"
                                    } else tr("Unggahan", "Upload") + " · " + uiState.transferStatus,
                                    color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis
                                )
                                (if (uploadRunning) currentUpload?.progress?.takeIf { it.getLong(SftpUploadWorker.KEY_TOTAL_BYTES, -1) > 0 }
                                    ?.let { "${it.getInt(SftpUploadWorker.KEY_PERCENT, 0)}%" } else null)?.let {
                                    Text(it, color = TextSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (uploadRunning) TextButton(onClick = { selectedTransfer = batches.firstOrNull { it.workId == currentUpload?.id.toString() }?.id; showTransfers = true }) { Text(stringResource(R.string.view_results)) }
                            if (!uploadRunning && uiState.transferStatus != null) {
                                IconButton(onClick = viewModel::clearTransferStatus, modifier = Modifier.size(44.dp)) {
                                    Icon(Icons.Default.Close, tr("Tutup status transfer", "Dismiss transfer status"), tint = com.example.ui.components.Coral)
                                }
                            }
                        }
                        if (uploadRunning) {
                            Spacer(Modifier.height(10.dp))
                            val progress = currentUpload?.progress?.getInt(SftpUploadWorker.KEY_PERCENT, 0) ?: 0
                            if (uploadRunning && (currentUpload?.progress?.getLong(SftpUploadWorker.KEY_TOTAL_BYTES, -1L) ?: -1L) > 0) LinearProgressIndicator(
                                progress = { progress / 100f },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
                                color = BurntOrange, trackColor = NavyDarkBorder
                            ) else LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(4.dp)),
                                color = BurntOrange, trackColor = NavyDarkBorder
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))

            val retryItems = viewModel.retryItems(serverConfig)
            DownloadPanel(uiState, viewModel::cancelDownload, viewModel::dismissDownload,
                onRetry = if (retryItems.isEmpty()) null else ({ chooseDownloadFolder(retryItems) }),
                onOpen = openDownload)

            // Content Area
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    !serverConfig.isSshConfigured -> {
                        Column(
                            Modifier.fillMaxSize().padding(bottom = bottomOverlayInset).verticalScroll(rememberScrollState()).padding(28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Box(Modifier.size(72.dp).clip(RoundedCornerShape(24.dp)).background(BurntOrangeBadgeBg), contentAlignment = Alignment.Center) {
                                Icon(Icons.Default.FolderOpen, null, tint = BurntOrange, modifier = Modifier.size(34.dp))
                            }
                            Spacer(Modifier.height(18.dp))
                            Text(tr("Hubungkan ke server", "Connect to a server"), color = TextPrimary, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(6.dp))
                            Text(tr("Atur koneksi SSH untuk membuka folder dan memindahkan berkas lewat SFTP.", "Set up SSH to browse folders and transfer files over SFTP."), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                color = TextSecondary, fontSize = 14.sp, lineHeight = 20.sp)
                            Spacer(Modifier.height(18.dp))
                            Button(onClick = { onOpenSettings?.invoke() }, colors = ButtonDefaults.buttonColors(containerColor = BurntOrange)) {
                                Text(tr("Atur koneksi SSH", "Set up SSH"), color = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                    }
                    uiState.isLoading || preparing -> {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = BurntOrange)
                                Spacer(Modifier.height(12.dp))
                                Text(tr("Memuat file server…", "Loading server files…"), color = TextSecondary, fontSize = 13.sp)
                            }
                        }
                    }
                    uiState.errorMessage != null -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize().padding(bottom = bottomOverlayInset).verticalScroll(rememberScrollState())
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                text = uiState.errorMessage ?: "Error",
                                color = TerminalRed,
                                fontSize = 14.sp,
                                fontFamily = FontFamily.Monospace
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                if (uiState.searchQuery.isNotBlank()) "Pencarian belum selesai. Coba lagi atau hapus pencarian untuk kembali ke folder." else
                                    "Tidak dapat memuat folder. Periksa koneksi lalu coba lagi.",
                                color = TextSecondary, fontSize = 13.sp, lineHeight = 18.sp
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Button(
                                onClick = { viewModel.loadFiles(config = serverConfig) },
                                colors = ButtonDefaults.buttonColors(containerColor = BurntOrange)
                            ) {
                                Text(tr("Coba Lagi", "Try again"), color = MaterialTheme.colorScheme.onPrimary)
                            }
                        }
                    }
                    filteredList.isEmpty() && uiState.isSearching -> {
                        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center) {
                            CircularProgressIndicator(color = BurntOrange)
                            Spacer(Modifier.height(12.dp))
                            Text(tr("Mencari file dan folder…", "Searching files and folders…"), color = TextPrimary)
                            Text(tr("Hasil akan muncul saat ditemukan.", "Results appear as they are found."), color = TextSecondary, fontSize = 13.sp)
                        }
                    }
                    filteredList.isEmpty() -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = Gold,
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(modifier = Modifier.height(12.dp))
                            Text(if (uiState.searchQuery.isNotBlank()) tr("Tidak ada hasil pencarian", "No matching files") else tr("Folder ini masih kosong", "This folder is empty"), color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(if (uiState.searchQuery.isNotBlank()) tr("Coba kata lain atau cari dari folder induk.", "Try another name or search from a parent folder.") else tr("Unggah file atau buat folder untuk mulai mengisi.", "Upload a file or create a folder to begin."), color = TextSecondary, fontSize = 13.sp)
                        }
                    }
                    else -> {
                        FileItemsList(filteredList, selectedPaths, uiState.searchQuery.isNotBlank(), bottomOverlayInset,
                            onOpen = ::activate,
                            onLongClick = ::toggleSelection,
                            onRename = { itemToRename = it; renameNewName = it.name },
                            onDelete = { itemToDelete = it },
                            onDownload = ::activate,
                            onInfo = { itemToInspect = it }, newPaths = newPaths, onAsk = askAbout, onWorkspace = chooseFolder,
                            folderCount = listing.folderCount, listState = listState,
                            onEdit = { item: RemoteFileItem -> viewModel.openEditor(item, serverConfig) }.takeIf { serverConfig.isSshConfigured },
                            onPermissions = { item: RemoteFileItem -> itemToPermit = item }.takeIf { serverConfig.isSshConfigured })
                    }
                }
            }
        }

        // Floating Action Button for quick upload
        if (pendingUploads.isEmpty() && serverConfig.isSshConfigured && uiState.currentPath.isNotBlank() && selectedPaths.isEmpty() &&
            uiState.searchQuery.isBlank() && uiState.errorMessage == null && !uiState.isLoading) UploadButton(bottomOverlayInset, launchFilePicker)
    }

    askItem?.let { item ->
        if (onAskHermesAboutFile != null && viewModel.canAskAbout(item, serverConfig)) {
            FileAskDialog(item, serverConfig, onDismiss = { askItem = null }) { draft ->
                if (askItem === item && viewModel.canAskAbout(item, serverConfig) &&
                    EncryptedStorage(context).getActiveProfileId() == activeProfileId) {
                    askItem = null
                    onAskHermesAboutFile(draft.name, draft.content)
                } else askItem = null
            }
        }
    }

    viewModel.editor?.let { TextEditorDialog(it, viewModel::editText, viewModel::saveEditor, viewModel::closeEditor) }
    itemToPermit?.let { item ->
        PermissionDialog(item, { itemToPermit = null }) { mode ->
            itemToPermit = null
            viewModel.setPermissions(item, mode, serverConfig) { permissionIssue = it }
        }
    }
    permissionIssue?.let { issue ->
        AlertDialog(onDismissRequest = { permissionIssue = null }, title = { Text(tr("Izin tidak diubah", "Permissions not changed")) },
            text = { Text(issueText(issue)) }, confirmButton = { TextButton({ permissionIssue = null }) { Text(tr("Tutup", "Close")) } })
    }

    itemToInspect?.let { item ->
        AlertDialog(
            onDismissRequest = { itemToInspect = null },
            title = { FileTitle(item, if (item.isDirectory) tr("Informasi folder", "Folder details") else tr("Informasi file", "File information")) },
            text = {
                SelectionContainer {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        FileInfoDetail(tr("Nama lengkap", "Full name"), item.name)
                        FileInfoDetail(tr("Lokasi", "Location"), item.path)
                        FileInfoDetail(tr("Jenis", "Type"), when {
                            item.isDirectory -> "Folder"
                            item.permissions.startsWith("l") -> "Symbolic link"
                            item.extension.isBlank() -> tr("File tanpa ekstensi", "File without extension")
                            else -> tr("File ${item.extension.uppercase(java.util.Locale.ROOT)} (berdasarkan ekstensi)", "${item.extension.uppercase(java.util.Locale.ROOT)} file (by extension)")
                        })
                        FileInfoDetail(tr("Ukuran", "Size"), if (item.isDirectory) tr("Ukuran total isi folder belum dihitung", "Folder contents have not been measured") else
                            "${item.formattedSize} · ${java.text.NumberFormat.getIntegerInstance().format(item.sizeBytes)} byte")
                        FileInfoDetail(tr("Terakhir diubah", "Last modified"), item.formattedDate.takeUnless { it == "-" } ?: tr("Tidak tersedia", "Unavailable"))
                        FileInfoDetail("Permission", item.permissions)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { itemToInspect = null }) { Text(tr("Tutup", "Close")) } }
        )
    }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false },
            containerColor = NavyDarkCard,
            titleContentColor = TextPrimary,
            shape = RoundedCornerShape(28.dp),
            title = { PanelTitle(Icons.Default.Description, tr("Buat folder baru", "Create folder"), pal = Pal.MiniFolder) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text(tr("Nama folder", "Folder name")) },
                    placeholder = { Text(tr("contoh: scripts", "for example: scripts")) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BurntOrange,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedLabelColor = BurntOrange
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newFolderName.isNotBlank()) {
                            viewModel.createFolder(newFolderName, serverConfig)
                            showNewFolderDialog = false
                            newFolderName = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BurntOrange)
                ) {
                    Text(tr("Buat", "Create"), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                    TextButton(onClick = { showNewFolderDialog = false }) {
                    Text(tr("Batal", "Cancel"), color = TextSecondary)
                }
            }
        )
    }

    // New File Dialog
    if (showNewFileDialog) {
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            containerColor = NavyDarkCard,
            titleContentColor = TextPrimary,
            shape = RoundedCornerShape(28.dp),
            title = { PanelTitle(Icons.Default.Description, tr("Buat file baru", "Create file"), pal = Pal.Doc) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = newFileName,
                        onValueChange = { newFileName = it },
                        label = { Text(tr("Nama file", "File name")) },
                        placeholder = { Text(tr("contoh: config.json", "for example: config.json")) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BurntOrange,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedLabelColor = BurntOrange
                        )
                    )
                    OutlinedTextField(
                        value = newFileContent,
                        onValueChange = { newFileContent = it },
                        label = { Text(tr("Isi file", "File content")) },
                        placeholder = { Text(tr("Tulis isi file teks…", "Enter text file content…")) },
                        maxLines = 6,
                        modifier = Modifier.height(120.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = BurntOrange,
                            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedLabelColor = BurntOrange
                        )
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newFileName.isNotBlank()) {
                            viewModel.createFile(newFileName, newFileContent, serverConfig)
                            showNewFileDialog = false
                            newFileName = ""
                            newFileContent = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BurntOrange)
                ) {
                    Text(tr("Simpan", "Save"), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                    TextButton(onClick = { showNewFileDialog = false }) {
                    Text(tr("Batal", "Cancel"), color = TextSecondary)
                }
            }
        )
    }

    // Rename Dialog
    val renameItem = itemToRename
    if (renameItem != null) {
        AlertDialog(
            onDismissRequest = { itemToRename = null },
            containerColor = NavyDarkCard,
            titleContentColor = TextPrimary,
            shape = RoundedCornerShape(28.dp),
            title = { FileTitle(renameItem, tr("Ganti nama", "Rename")) },
            text = {
                OutlinedTextField(
                    value = renameNewName,
                    onValueChange = { renameNewName = it },
                    label = { Text(tr("Nama baru", "New name")) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = BurntOrange,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedLabelColor = BurntOrange
                    )
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (renameNewName.isNotBlank() && renameNewName != renameItem.name) {
                            viewModel.rename(renameItem, renameNewName, serverConfig)
                            itemToRename = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BurntOrange)
                ) {
                    Text(tr("Simpan", "Save"), color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                    TextButton(onClick = { itemToRename = null }) {
                    Text(tr("Batal", "Cancel"), color = TextSecondary)
                }
            }
        )
    }

    // Delete Confirmation Dialog
    val deleteItem = itemToDelete
    if (deleteItem != null) {
        AlertDialog(
            onDismissRequest = { itemToDelete = null },
            containerColor = NavyDarkCard,
            titleContentColor = TextPrimary,
            shape = RoundedCornerShape(28.dp),
            title = { Text(if (deleteItem.isDirectory) tr("Hapus folder?", "Delete folder?") else tr("Hapus file?", "Delete file?"), fontWeight = FontWeight.Bold) },
            text = {
                Text(deleteItem.path + tr("\n\nTindakan ini tidak dapat dibatalkan.", "\n\nThis cannot be undone.") +
                    if (deleteItem.isDirectory) tr(" Folder harus kosong agar bisa dihapus.", " The folder must be empty before deletion.") else "", color = TextSecondary)
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteItem(deleteItem, serverConfig)
                        itemToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TerminalRed, contentColor = MaterialTheme.colorScheme.onError)
                ) {
                    Text(tr("Hapus", "Delete"), color = MaterialTheme.colorScheme.onError, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                    TextButton(onClick = { itemToDelete = null }) {
                    Text(tr("Batal", "Cancel"), color = TextSecondary)
                }
            }
        )
    }

    val selectedDeleteItems = itemsToDelete
    if (selectedDeleteItems != null) {
        AlertDialog(
            onDismissRequest = { itemsToDelete = null },
            containerColor = NavyDarkCard,
            titleContentColor = TextPrimary,
            shape = RoundedCornerShape(28.dp),
            title = { Text(tr("Hapus ${selectedDeleteItems.size} item?", "Delete ${selectedDeleteItems.size} items?"), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    selectedDeleteItems.take(5).joinToString("\n") { it.path } +
                        (if (selectedDeleteItems.size > 5) "\n…" else "") +
                        tr("\n\nTindakan ini tidak dapat dibatalkan. Folder harus kosong agar bisa dihapus.", "\n\nThis cannot be undone. Folders must be empty before deletion."),
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteItems(selectedDeleteItems, serverConfig)
                        itemsToDelete = null
                        selectedPaths = emptySet()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = TerminalRed, contentColor = MaterialTheme.colorScheme.onError)
                ) { Text("Hapus", color = MaterialTheme.colorScheme.onError, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { itemsToDelete = null }) { Text("Batal", color = TextSecondary) }
            }
        )
    }
}

@Composable
internal fun FileAskDialog(
    item: RemoteFileItem,
    config: ServerConfig,
    onDismiss: () -> Unit,
    readPreview: suspend (RemoteFileItem, ServerConfig) -> String? = ::readFileAskPreview,
    onContinue: (FileAskDraft) -> Unit
) {
    val english = tr("id", "en") == "en"
    var draft by remember(item, config, english) { mutableStateOf<FileAskDraft?>(null) }
    LaunchedEffect(item, config, english) {
        draft = prepareFileAskDraft(item, english) { readPreview(item, config) }
    }
    val review = draft
    FormDialog(onDismissRequest = onDismiss,
        title = { PanelTitle(Icons.Default.SmartToy, tr("Tanya AI", "Ask AI"), pal = Pal.Hermes) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (review == null) {
                    Text(tr("Menyiapkan pratinjau…", "Preparing preview…"))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Text(review.explanation)
                    Text(tr("Lampiran ini masuk ke draf. Pesan baru dikirim saat kamu menekan Kirim di chat.",
                        "This attachment goes into a draft. Nothing is sent until you tap Send in chat."), color = TextSecondary)
                    SelectionContainer {
                        Text(review.content, Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background, FieldShape)
                            .padding(12.dp).testTag("file_ask_preview"), color = TextPrimary,
                            fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 20.sp)
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { if (review != null) onContinue(review) }, enabled = review != null,
                modifier = Modifier.testTag("file_ask_continue")) {
                Text(tr("Buka draf chat", "Open chat draft"))
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("Batal", "Cancel")) } })
}

@Composable
internal fun BoxScope.UploadButton(bottomOverlayInset: androidx.compose.ui.unit.Dp, onUpload: () -> Unit) {
    FloatingActionButton(
        onClick = onUpload,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 20.dp + bottomOverlayInset)
            .testTag("upload_file_fab"),
        containerColor = BurntOrange,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shape = RoundedCornerShape(16.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CompanionArt(Pal.Cloud, Modifier.size(36.dp))
            Icon(
                Icons.Default.FileUpload,
                contentDescription = tr("Unggah file", "Upload files"),
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                tr("Unggah", "Upload"),
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp
            )
        }
    }
}

/** Row taps and menu actions use listing metadata only. A file always goes to download review. */
internal fun RemoteFileItem.activateInBrowser(
    selecting: Boolean, onSelect: (RemoteFileItem) -> Unit,
    onFolder: (RemoteFileItem) -> Unit, onDownload: (List<RemoteFileItem>) -> Unit
) {
    when {
        selecting -> onSelect(this)
        isDirectory -> onFolder(this)
        else -> onDownload(listOf(this))
    }
}

@Composable
internal fun FileItemsList(
    items: List<RemoteFileItem>, selectedPaths: Set<String>, showPath: Boolean,
    bottomOverlayInset: androidx.compose.ui.unit.Dp,
    onOpen: (RemoteFileItem) -> Unit, onLongClick: (RemoteFileItem) -> Unit,
    onRename: (RemoteFileItem) -> Unit, onDelete: (RemoteFileItem) -> Unit,
    onDownload: (RemoteFileItem) -> Unit, onInfo: (RemoteFileItem) -> Unit,
    newPaths: Set<String> = emptySet(), onAsk: ((RemoteFileItem) -> Unit)? = null,
    onWorkspace: ((RemoteFileItem) -> Unit)? = null,
    folderCount: Int = remember(items) { items.indexOfFirst { !it.isDirectory }.let { if (it < 0) items.size else it } },
    listState: LazyListState = rememberLazyListState(),
    onEdit: ((RemoteFileItem) -> Unit)? = null, onPermissions: ((RemoteFileItem) -> Unit)? = null
) {
    // The prepared list is already grouped. Both sublists are views, not copies of the directory.
    val folders = items.subList(0, folderCount)
    val files = items.subList(folderCount, items.size)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val zone = java.util.TimeZone.getDefault()
    val formatter = remember(locale, zone.id) { FileRowFormatter(locale, zone) }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().testTag("files_list"),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 96.dp + bottomOverlayInset),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        if (folders.isNotEmpty()) {
            item(key = "folders_header", contentType = "header") {
                FileGroup(tr("Folder", "Folders"), folders.size)
            }
        }
        items(folders, key = { it.path }, contentType = { "file_row" }) { item ->
            FileItemCard(item, formatter, { onOpen(item) }, { onLongClick(item) }, { onRename(item) },
                { onDelete(item) }, { onDownload(item) }, { onInfo(item) },
                item.path in selectedPaths, selectedPaths.isNotEmpty(), showPath, onAsk = onAsk, onWorkspace = onWorkspace, onPermissions = onPermissions)
        }
        if (files.isNotEmpty()) {
            item(key = "files_header", contentType = "header") {
                FileGroup(tr("File", "Files"), files.size)
            }
        }
        items(files, key = { it.path }, contentType = { "file_row" }) { item ->
            FileItemCard(item, formatter, { onOpen(item) }, { onLongClick(item) }, { onRename(item) },
                { onDelete(item) }, { onDownload(item) }, { onInfo(item) },
                item.path in selectedPaths, selectedPaths.isNotEmpty(), showPath, isNew = item.path in newPaths, onAsk = onAsk, onEdit = onEdit, onPermissions = onPermissions)
        }
    }
}

@Composable
private fun FileGroup(label: String, count: Int) {
    Text("$label  ·  $count", Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
        style = MaterialTheme.typography.labelLarge, color = TextSecondary, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun FileTitle(item: RemoteFileItem, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FileArt(FileCategory.of(item), Modifier.size(48.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FileInfoDetail(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(label, color = TextSecondary, fontSize = 12.sp)
        Text(value, color = TextPrimary, fontSize = 14.sp)
    }
}

@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun FileItemCard(
    item: RemoteFileItem,
    formatter: FileRowFormatter,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    onDownload: () -> Unit,
    onInfo: () -> Unit,
    isSelected: Boolean = false,
    selectionMode: Boolean = false,
    showPath: Boolean = false,
    isNew: Boolean = false,
    onAsk: ((RemoteFileItem) -> Unit)? = null,
    onWorkspace: ((RemoteFileItem) -> Unit)? = null,
    onEdit: ((RemoteFileItem) -> Unit)? = null, onPermissions: ((RemoteFileItem) -> Unit)? = null
) {
    var menuExpanded by remember(item, selectionMode) { mutableStateOf(false) }
    val detail = remember(item, formatter) { formatter.detail(item) }
    val category = remember(item) { FileCategory.of(item) }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(18.dp)
    Row(Modifier.fillMaxWidth().clip(shape).background(if (isSelected) colors.primaryContainer else colors.surface)
        .combinedClickable(onClick = onOpen, onLongClick = onLongClick).testTag("file_item_${item.name}")
        .heightIn(min = 64.dp).padding(start = 12.dp, end = 2.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically) {
        FileArt(category, Modifier.size(42.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, color = colors.onSurface, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                lineHeight = 20.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) Text(detail, color = colors.onSurfaceVariant, fontSize = 12.sp,
                lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (showPath) {
                Text(
                    text = item.path,
                    color = TextSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }

        if (isNew) Text(stringResource(R.string.upload_new), style = MaterialTheme.typography.labelSmall,
            color = colors.onPrimaryContainer, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 6.dp).background(colors.primaryContainer, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp).testTag("new_upload_${item.name}"))

        // 3-dots Action Menu
        if (selectionMode) {
            Checkbox(checked = isSelected, onCheckedChange = { onOpen() })
        } else Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    Icons.Default.MoreVert,
                    contentDescription = tr("Tindakan untuk ${item.name}", "Actions for ${item.name}"),
                    tint = com.example.ui.components.Lilac,
                    modifier = Modifier.size(20.dp)
                )
            }

            if (menuExpanded) com.example.ui.components.AppMenu(
                expanded = true,
                onDismissRequest = { menuExpanded = false }
            ) {
                Row(Modifier.width(254.dp).padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    FileArt(category, Modifier.size(42.dp))
                    Column(Modifier.weight(1f)) {
                        Text(item.name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.path, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                if (item.isDirectory) DropdownMenuItem(
                    text = { Text(tr("Buka folder", "Open folder"), color = TextPrimary) },
                    leadingIcon = { MiniArt(R.drawable.pal_folder_mini, size = 26) },
                    onClick = { menuExpanded = false; onOpen() }
                ) else DropdownMenuItem(
                    text = { Text(tr("Download ke HP", "Download to device"), color = TextPrimary) },
                    leadingIcon = { MiniArt(R.drawable.pal_pocket, size = 26) },
                    onClick = { menuExpanded = false; onDownload() }
                )
                if (onEdit != null && item.canEditText()) DropdownMenuItem(
                    text = { Text(tr("Edit teks", "Edit text"), color = TextPrimary) },
                    leadingIcon = { MiniArt(R.drawable.pal_braces, size = 26) },
                    modifier = Modifier.testTag("file_edit"),
                    onClick = { menuExpanded = false; onEdit(item) }
                )
                DropdownMenuItem(
                    text = { Text(tr("Informasi file", "File information"), color = TextPrimary) },
                    leadingIcon = { MiniArt(R.drawable.pal_info, size = 26) },
                    onClick = { menuExpanded = false; onInfo() }
                )
                if (onWorkspace != null && item.isDirectory && com.example.data.agent.validWorkspace(item.path)) DropdownMenuItem(
                    text = { Text(tr("Jadikan folder kerja", "Set working folder"), color = TextPrimary) },
                    leadingIcon = { MiniArt(R.drawable.pal_house, size = 26) },
                    modifier = Modifier.testTag("file_workspace"),
                    onClick = { menuExpanded = false; onWorkspace(item) }
                )
                if (onAsk != null) DropdownMenuItem(
                    text = { Text(tr("Tanya AI", "Ask AI"), color = TextPrimary) },
                    leadingIcon = { MiniArt(R.drawable.pal_headset, size = 26) },
                    modifier = Modifier.testTag("file_ask_ai"),
                    onClick = { menuExpanded = false; onAsk(item) }
                )
                DropdownMenuItem(
                    text = { Text(tr("Ganti nama", "Rename"), color = TextPrimary) },
                    leadingIcon = {
                        MiniArt(R.drawable.pal_pencil, size = 26)
                    },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    }
                )
                if (onPermissions != null && !item.permissions.startsWith('l')) DropdownMenuItem(
                    text = { Text(tr("Ubah izin", "Change permissions"), color = TextPrimary) },
                    leadingIcon = { MiniArt(R.drawable.pal_lock, size = 26) },
                    modifier = Modifier.testTag("file_permissions"),
                    onClick = { menuExpanded = false; onPermissions(item) }
                )
                HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                DropdownMenuItem(
                    text = { Text(tr("Hapus", "Delete"), color = colors.error) },
                    leadingIcon = {
                        MiniArt(R.drawable.pal_trash, size = 26)
                    },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    }
                )
            }
        }
    }
}
