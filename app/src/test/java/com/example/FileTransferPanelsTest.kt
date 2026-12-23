package com.example

import android.net.Uri
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.sftp.DownloadedDocument
import com.example.data.sftp.RemoteFileItem
import com.example.ui.files.*
import com.example.ui.theme.MyApplicationTheme
import com.github.takahirom.roborazzi.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(NavigationTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h760dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(ExperimentalTestApi::class, ExperimentalRoborazziApi::class)
class FileTransferPanelsTest {
    @get:Rule val compose = createComposeRule(kotlinx.coroutines.test.StandardTestDispatcher())

    private fun capture(tag: String, name: String) = compose.onNodeWithTag(tag).captureRoboImage(
        filePath = "build/outputs/file-transfers/$name.png", roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))

    @Test fun uploadReviewShowsTheDestinationAndReplacementBeforeConfirmation() {
        var confirmed = false
        compose.setContent { MyApplicationTheme(darkTheme = false) {
            TransferReview(listOf(TransferChoice("Sunset.jpg", 245920), TransferChoice("Notes.txt", 510, true)),
                2, "Studio · /albums", false, {}) { confirmed = true }
        } }
        compose.onNodeWithText("Studio · /albums").assertIsDisplayed()
        compose.onNodeWithText("Notes.txt").assertIsDisplayed()
        compose.onNodeWithTag("download_auto_open").assertDoesNotExist()
        capture("transfer_review", "upload")
        assertFalse(confirmed)
        compose.onNodeWithTag("transfer_confirm").performClick()
        assertTrue(confirmed)
    }

    private val pdf = RemoteFileItem("Trip.pdf", "/albums/Trip.pdf", false, 560000, "-rw-r--r--", 0)
    private val saved = DownloadedDocument(Uri.parse("content://demo/document/1"), pdf.name, "application/pdf",
        Uri.parse("content://demo/document/albums"))

    @Test fun fileTapReviewsOnlyMetadataAndMenuHasOneDownloadAction() {
        val files = listOf("index.html", "photo.jpg", "notes.txt", "archive.zip", "unknown").map {
            RemoteFileItem(it, "/albums/$it", false, 325000, "-rw-r--r--", 0)
        }
        val selected = mutableStateOf<RemoteFileItem?>(null)
        val unexpected: (RemoteFileItem) -> Unit = { fail("Unexpected file action") }
        val review: (RemoteFileItem) -> Unit = { item ->
            item.activateInBrowser(false, unexpected, unexpected) { selected.value = it.single() }
        }
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            FileItemsList(files, emptySet(), false, 0.dp, review, unexpected, unexpected, unexpected,
                review, unexpected, onAsk = unexpected)
            selected.value?.let { item ->
                DownloadReview(listOf(item), { selected.value = null }) { fail("Unexpected confirmation") }
            }
        } }
        for (item in files) {
            compose.onNodeWithTag("file_item_${item.name}").performClick()
            compose.onNodeWithTag("transfer_review").assertIsDisplayed()
            compose.onNodeWithTag("transfer_confirm").assertIsEnabled()
            assertSame(item, selected.value)
            if (item.name == "index.html") {
                compose.onNodeWithTag("download_auto_open").assertDoesNotExist()
                capture("transfer_review", "file-tap")
            }
            compose.onNodeWithText("Batal").performClick()
        }
        compose.onNodeWithContentDescription("Tindakan untuk index.html").performClick()
        compose.onNodeWithText("Lihat isi file").assertDoesNotExist()
        compose.onAllNodesWithText("Download ke HP").assertCountEquals(1)
        compose.onNodeWithTag("file_ask_ai").assertExists()
        compose.onNodeWithText("Download ke HP").performClick()
        compose.onNodeWithTag("transfer_review").assertIsDisplayed()
        assertSame(files.first(), selected.value)
    }

    @Test fun safeFileRequiresOptInAndOffersFolderAndChooserAfterSaving() {
        val confirmed = mutableStateOf(false)
        val actions = mutableListOf<DownloadAction>()
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            if (!confirmed.value) DownloadReview(listOf(pdf), {}) { confirmed.value = it }
            else DownloadPanel(FilesUiState(downloadResult = DownloadResult(listOf(saved), 1)), {}, {}) { doc, action ->
                assertEquals(saved, doc)
                actions.add(action)
            }
        } }
        compose.onNodeWithTag("download_auto_open").assertIsOff().performClick().assertIsOn()
        capture("transfer_review", "download")
        compose.onNodeWithTag("transfer_confirm").performClick()
        compose.onNodeWithText("Buka folder").assertIsDisplayed().performClick()
        compose.onNodeWithText("Buka dengan").assertIsDisplayed().performClick()
        assertEquals(listOf(DownloadAction.OPEN_FOLDER, DownloadAction.OPEN_WITH), actions)
        capture("download_panel", "saved")
    }

    @Test fun partialBatchKeepsFolderAccessAndOpensOnlyTheSelectedDocument() {
        val second = saved.copy(uri = Uri.parse("content://demo/document/2"), name = "Trip (1).pdf")
        val state = FilesUiState(downloadResult = DownloadResult(listOf(saved, second), 3, failedNames = listOf("Missing.txt")))
        val actions = mutableListOf<Pair<DownloadedDocument, DownloadAction>>()
        var retried = false
        compose.setContent { MyApplicationTheme(darkTheme = true) {
            DownloadPanel(state, {}, {}, onRetry = { retried = true }) { doc, action -> actions.add(doc to action) }
        } }
        compose.onNodeWithTag("download_open_folder").performClick()
        compose.onNodeWithContentDescription("Berikutnya").performClick()
        compose.onNodeWithTag("download_open_folder").performClick()
        compose.onNodeWithTag("download_open_with").performClick()
        assertEquals(listOf(saved to DownloadAction.OPEN_FOLDER, second to DownloadAction.OPEN_FOLDER,
            second to DownloadAction.OPEN_WITH), actions)
        compose.onNodeWithTag("download_retry").performClick()
        assertTrue(retried)
    }
}
