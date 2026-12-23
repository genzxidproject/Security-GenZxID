package com.example

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.example.data.model.ServerConfig
import com.example.data.sftp.RemoteFileItem
import com.example.ui.files.FileAskDialog
import com.example.ui.files.FileAskDraft
import com.example.ui.files.FileItemsList
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(NavigationTestRunner::class)
@Config(sdk = [28], qualifiers = "w390dp-h844dp")
class FileAskDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bothMenusRequireReviewAndOnlyForwardTheDisplayedDraft() {
        val folder = RemoteFileItem("docs", "/srv/docs", true, 0, "drwxr-xr-x", 0)
        val file = RemoteFileItem("note.txt", "/srv/note.txt", false, 10, "-rw-r--r--", 0)
        val selected = mutableStateOf<RemoteFileItem?>(null)
        val pending = CompletableDeferred<String>()
        var working: String? = null
        val drafts = mutableListOf<FileAskDraft>()
        val unexpected: (RemoteFileItem) -> Unit = { fail("Unexpected file action") }
        compose.setContent {
            MyApplicationTheme {
                FileItemsList(listOf(folder, file), emptySet(), false, 0.dp, unexpected, unexpected, unexpected,
                    unexpected, unexpected, unexpected, onAsk = { selected.value = it }, onWorkspace = { working = it.path })
                selected.value?.let { item ->
                    FileAskDialog(item, ServerConfig(), onDismiss = { selected.value = null },
                        readPreview = { row, _ -> if (row.isDirectory) pending.await() else "reviewed text" }) {
                        drafts += it
                        selected.value = null
                    }
                }
            }
        }
        compose.onNodeWithContentDescription("Tindakan untuk docs").performClick()
        compose.onNodeWithTag("file_workspace").performClick()
        assertEquals(folder.path, working)
        assertNull(selected.value)
        compose.onNodeWithContentDescription("Tindakan untuk docs").performClick()
        compose.onNodeWithText("Buka folder").assertExists()
        compose.onNodeWithText("Informasi file").assertExists()
        compose.onNodeWithText("Tanya AI").performClick()
        compose.onNodeWithTag("file_ask_continue").assertIsNotEnabled()
        compose.onNodeWithText("Batal").performClick()
        pending.complete("discarded.txt")
        compose.onNodeWithContentDescription("Tindakan untuk note.txt").performClick()
        compose.onNodeWithTag("file_workspace").assertDoesNotExist()
        compose.onNodeWithTag("file_ask_ai").performClick()
        compose.onNodeWithTag("file_ask_preview").assertTextContains("reviewed text", substring = true)
        compose.onNodeWithText("discarded.txt", substring = true).assertDoesNotExist()
        assertTrue(drafts.isEmpty())
        compose.onNodeWithTag("file_ask_continue").performClick()
        assertEquals(file.name, drafts.single().name)
        assertTrue(drafts.single().content.endsWith("reviewed text"))
    }
}
