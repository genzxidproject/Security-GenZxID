package com.example

import androidx.compose.ui.test.*
import com.github.takahirom.roborazzi.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.example.data.transfer.*
import com.example.ui.files.UploadReview
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(SshAwareRobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h760dp-mdpi")
@OptIn(ExperimentalTestApi::class)
class UploadConflictDialogTest {
    @get:Rule val compose = createComposeRule(kotlinx.coroutines.test.StandardTestDispatcher())
    private val source = UploadEntry("content://source/1", "index.html", "/site", 32)
    private var submitted: UploadEntry? = null
    private var dismissed = false

    private fun review() {
        compose.setContent { MyApplicationTheme(darkTheme = false) {
            UploadReview(1, "Studio · /site", { dismissed = true }, load = {
                planUploads(listOf(source), mapOf("/site" to mapOf("index.html" to "v1", "index (1).html" to "v2")))
            }) { submitted = it.single() }
        } }
        compose.waitUntil(5000) { compose.onAllNodesWithTag("upload_keep_0").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Studio · /site").assertIsDisplayed()
        compose.onNodeWithText("index (2).html").assertIsDisplayed()
        compose.onNodeWithTag("upload_keep_0").assertIsSelected()
        compose.onNodeWithTag("upload_replace_0").assertIsNotSelected()
    }

    @Test fun journalRestoresOnlyApprovedTargetsAndDefaultsLegacyEntriesToCreateOnly() {
        val replace = source.copy(replaceVersion = "v1")
        val copy = source.copy(name = "index (2).html")
        val batch = UploadBatch("batch", "work", "profile", "Studio", entries = listOf(replace, copy, source))
        val decoded = TransferCodec.decode(TransferCodec.encode(listOf(batch))).single()
        assertEquals(batch, decoded)
        assertNull(decoded.entries.first().forRetry().replaceVersion)
        assertNull(decoded.entries.last().replaceVersion)
    }

    @Test fun replacementNeedsSelectionAndExplicitConfirmation() {
        review()
        compose.onNodeWithTag("upload_replace_0").performClick().assertIsSelected()
        assertNull(submitted)
        compose.onNodeWithTag("transfer_review").captureRoboImage("build/outputs/chat-files/upload-conflict.png",
            roborazziOptions = RoborazziOptions(taskType = RoborazziTaskType.Record))
        compose.onNodeWithText("Timpa dan unggah").performClick()
        assertEquals(source.copy(replaceVersion = "v1"), submitted)
    }

    @Test fun defaultKeepsBoth() {
        review()
        compose.onNodeWithTag("transfer_confirm").performClick()
        assertEquals(source.copy(name = "index (2).html"), submitted)
    }

    @Test fun cancelAfterChoosingReplaceDoesNotEnqueue() {
        review()
        compose.onNodeWithTag("upload_replace_0").performClick()
        compose.onNodeWithText("Batal").performClick()
        assertTrue(dismissed)
        assertNull(submitted)
    }
}
