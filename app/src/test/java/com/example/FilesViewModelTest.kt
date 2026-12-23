package com.example

import com.example.data.model.ServerConfig
import com.example.data.sftp.RemoteFileItem
import com.example.data.sftp.SftpManager
import com.example.ui.files.FileListing
import com.example.ui.files.FileRowFormatter
import com.example.ui.files.FilesViewModel
import java.util.Locale
import java.util.TimeZone
import com.example.ui.files.activateInBrowser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FilesViewModelTest {
    @Test fun preparedRowsGroupFoldersSortByPreferenceAndKeepOriginalObjects() = runBlocking {
        val folder = RemoteFileItem("docs", "/docs", true, 0, "drwxr-xr-x", 1)
        val a = RemoteFileItem("alpha", "/alpha", false, 20, "-rw-r--r--", 1)
        val b = a.copy(name = "Beta", path = "/Beta", sizeBytes = 30)
        val c = a.copy(name = "cat", path = "/cat", modifiedTime = 5)
        val hidden = a.copy(name = ".env", path = "/.env")
        val source = listOf(c, hidden, b, folder, a)
        val names = FileListing.prepare(source, "name", false)
        assertEquals(listOf(folder, a, b, c), names.rows)
        assertEquals(1, names.folderCount)
        assertSame(a, names.byPath[a.path])
        assertSame(names.rows, names.selected(names.byPath.keys))
        assertEquals(listOf(folder, b, a, c), FileListing.prepare(source, "size", false).rows)
        assertEquals(listOf(folder, c, a, b), FileListing.prepare(source, "modified", false).rows)
        assertEquals(listOf(folder, hidden, a, b, c), FileListing.prepare(source, "name", true).rows)
        assertSame(c, source.first())
    }

    @Test fun selectionResolvesByExactPathAgainstOnlyTheLatestLargeListing() = runBlocking {
        val source = List(5000) { i -> RemoteFileItem("note.txt", "/$i/note.txt", false, i.toLong(), "", 0) }
        val paths = setOf(source.first().path, source.last().path)
        val first = FileListing.prepare(source, "size", true)
        assertEquals(listOf(source.first(), source.last()), first.selected(paths))
        val refreshed = source.last().copy()
        val second = FileListing.prepare(listOf(refreshed), "name", false)
        assertSame(refreshed, second.selected(paths).single())
        assertTrue(second.selected(emptySet()).isEmpty())
    }

    @Test fun rowMetadataUsesListZoneAndMatchesExistingFileSizePrecision() {
        val formatter = FileRowFormatter(Locale.US, TimeZone.getTimeZone("GMT+07:00"))
        val file = RemoteFileItem("note", "/note", false, 0, "", 1735689600L)
        for (size in listOf(0L, 1024L, 1048576L, 1572864L, 1073741824L, 1342177280L, 1099511627776L)) {
            val row = file.copy(sizeBytes = size)
            assertEquals("${row.formattedSize}  ·  2025-01-01 07:00", formatter.detail(row))
        }
        assertEquals("2025-01-01 07:00", formatter.detail(file.copy(isDirectory = true)))
        assertEquals("", formatter.detail(file.copy(isDirectory = true, modifiedTime = 0)))
        assertEquals("0 B", formatter.detail(file.copy(modifiedTime = 0)))
    }

    @Test fun foldersNavigateAndSelectionModeNeverStartsADownload() {
        val folder = RemoteFileItem("docs", "/docs", true, 0, "drwxr-xr-x", 0)
        val file = RemoteFileItem("index.html", "/docs/index.html", false, 450000, "-rw-r--r--", 0)
        val selected = mutableListOf<RemoteFileItem>()
        val opened = mutableListOf<RemoteFileItem>()
        fun tap(item: RemoteFileItem, selecting: Boolean) {
            item.activateInBrowser(selecting, { selected += it }, { opened += it }) { fail("Unexpected download") }
        }
        tap(folder, false)
        tap(file, true)
        tap(folder, true)
        assertEquals(listOf(folder), opened)
        assertEquals(listOf(file, folder), selected)
    }

    @Test fun initialLoadResolvesHomeDirInsteadOfRoot() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val manager = SftpManager()
        val vm = FilesViewModel(manager)
        val config = ServerConfig()
        try {
            assertEquals("", vm.uiState.value.currentPath)
            vm.loadFiles(config = config)
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            assertEquals("/home/admin", vm.uiState.value.currentPath)
            assertNull(vm.uiState.value.errorMessage)
            assertTrue(vm.uiState.value.files.any { it.name == "docker-compose.yml" })
            assertTrue(vm.canNavigateUp())
            vm.navigateUp(config)
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            assertEquals("/home", vm.uiState.value.currentPath)
            assertTrue(vm.uiState.value.files.any { it.name == "admin" })
        } finally {
            manager.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun askRejectsStaleRowsAndChangedSftpTargets() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val manager = SftpManager()
        val vm = FilesViewModel(manager)
        val config = ServerConfig()
        try {
            vm.loadFiles(config = config)
            val listing = withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            val item = listing.files.first()
            assertTrue(vm.canAskAbout(item, config))
            assertFalse(vm.canAskAbout(item.copy(), config))
            assertFalse(vm.canAskAbout(item, config.copy(sshHost = "another")))
            vm.navigateUp(config)
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            assertFalse(vm.canAskAbout(item, config))
        } finally {
            manager.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun profileChangeResetsToNewHome() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val manager = SftpManager()
        val vm = FilesViewModel(manager)
        val configA = ServerConfig()
        val configB = ServerConfig(sshHost = "other-server")
        try {
            vm.loadFiles(config = configA)
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            assertEquals("/home/admin", vm.uiState.value.currentPath)
            vm.navigateTo("/home/admin/docker", configA)
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            assertEquals("/home/admin/docker", vm.uiState.value.currentPath)
            vm.loadFiles(config = configA.copy(hermesModel = "other-model"))
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            assertEquals("/home/admin/docker", vm.uiState.value.currentPath)
            // Switching profile resets to home
            vm.loadFiles(config = configB)
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            assertEquals("/home/admin", vm.uiState.value.currentPath)
            assertNull(vm.uiState.value.errorMessage)
            // A validated transfer destination is explicit, even if it switches profiles.
            vm.navigateTo("/home/admin/docker", configA)
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            assertEquals("/home/admin/docker", vm.uiState.value.currentPath)
            assertTrue(vm.uiState.value.files.any { it.name == "Caddyfile" })
        } finally {
            manager.close()
            Dispatchers.resetMain()
        }
    }

    @Test fun latestQueryRefreshAndNavigationKeepTheRightListing() = runBlocking {
        Dispatchers.setMain(Dispatchers.Unconfined)
        val manager = SftpManager()
        val vm = FilesViewModel(manager)
        val config = ServerConfig()
        try {
            vm.navigateTo("/home/admin", config)
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            vm.updateSearchQuery("compose")
            vm.updateSearchQuery("")
            assertFalse(vm.uiState.value.isLoading)
            assertFalse(vm.uiState.value.isSearching)
            assertNull(vm.uiState.value.errorMessage)
            assertTrue(vm.uiState.value.files.any { it.name == "docker-compose.yml" })
            vm.updateSearchQuery("compose")
            vm.updateSearchQuery("Caddyfile")
            val found = withTimeout(5_000) { vm.uiState.first { !it.isSearching } }
            assertEquals(listOf("/home/admin/docker/Caddyfile"), found.files.map { it.path })
            vm.reportBackgroundUploadResult("Upload complete", false)
            assertEquals(found.filesRevision, vm.uiState.value.filesRevision)
            vm.loadFiles(config = config)
            val refreshed = withTimeout(5_000) { vm.uiState.first { !it.isSearching } }
            assertEquals(found.files, refreshed.files)
            assertNotEquals(found.listingRequest, refreshed.listingRequest)
            assertTrue(refreshed.filesRevision > found.filesRevision)
            assertEquals("Upload complete", refreshed.transferStatus)
            vm.updateSearchQuery("compose")
            vm.navigateTo("/home/admin/docker", config)
            val navigated = withTimeout(5_000) { vm.uiState.first { !it.isLoading && !it.isSearching } }
            assertEquals("", navigated.searchQuery)
            assertTrue(navigated.files.any { it.path == "/home/admin/docker/Caddyfile" })
            vm.updateSearchQuery("Caddyfile")
            vm.stopSearch()
            delay(400)
            assertFalse(vm.uiState.value.isSearching)
            assertTrue(vm.uiState.value.searchNotice!!.contains("dihentikan"))
            vm.updateSearchQuery("")
            withTimeout(5_000) { vm.uiState.first { !it.isLoading } }
            assertTrue(vm.uiState.value.files.any { it.name == "hermes" })
        } finally {
            manager.close()
            Dispatchers.resetMain()
        }
    }
}
