package com.example

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import com.example.data.model.ServerConfig
import com.example.data.sftp.RemoteFileItem
import com.example.data.transfer.*
import com.example.ui.files.FileCategory
import com.example.ui.files.newFilePaths
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class UploadResultsTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val config = ServerConfig("private.host", 2200, "private-login", "example")
    private val done = UploadEntry("content://source/path", "catatan 界.pdf", "/private-folder", 12,
        UploadState.SUCCEEDED, 12, verifiedAt = 1_000_000)
    private val failed = done.copy(name = "failed.txt", state = UploadState.FAILED, error = "permission denied /private-folder")
    private val batch = UploadBatch("one", UUID.randomUUID().toString(), "profile", "private-profile",
        entries = listOf(done, failed), host = config.sshHost, user = config.sshUser, port = config.sshPort)

    @Test fun tappingProgressNeverConsumesTheFinalResultAndDismissalIsScoped() {
        if (runCatching { WorkManager.getInstance(context) }.isFailure) {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val progress = TransferNotifications.progress(context, batch.id, UUID.fromString(batch.workId),
            "/secret/ab\ncd.pdf", 1, 2, 34, true)
        assertEquals("abcd.pdf", progress.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals(34, progress.extras.getInt(Notification.EXTRA_PROGRESS))
        assertEquals(Notification.VISIBILITY_PRIVATE, progress.visibility)
        assertFalse(progress.publicVersion.extras.toString().contains("abcd.pdf"))
        val progressTap = shadowOf(progress.contentIntent).savedIntent
        try {
            TransferNavigation.accept(Intent(progressTap), context)
            assertEquals(TransferDestination(batch.id), TransferNavigation.destination.value)
            TransferNotifications.finished(context, batch)
            TransferNotifications.finished(context, batch.copy(id = "two", workId = UUID.randomUUID().toString()))
            TransferNotifications.clearStale(context, setOf(UUID.randomUUID()))
            TransferNavigation.accept(Intent(progressTap), context)
            val result = manager.activeNotifications.single { it.tag == batch.id }.notification
            assertNotEquals(result.contentIntent, progress.contentIntent)
            assertEquals(2, result.actions.size)
            assertEquals(result.contentIntent, result.actions.first().actionIntent)
            assertTrue(shadowOf(result.actions.last().actionIntent).savedIntent.getBooleanExtra(TransferNavigation.EXTRA_FOLDER, false))
            assertEquals(Notification.VISIBILITY_PRIVATE, result.visibility)
            val text = result.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
            assertTrue(text.contains(done.name) && text.contains(failed.name))
            assertFalse(text.contains("private") || text.contains("content://"))
            assertFalse(result.publicVersion.extras.toString().contains(done.name))
            assertFalse(result.publicVersion.extras.toString().contains(failed.name))
            TransferNavigation.accept(Intent(shadowOf(result.contentIntent).savedIntent), context)
            TransferNotifications.finished(context, batch)
            assertEquals(listOf("two"), manager.activeNotifications.map { it.tag })
        } finally {
            TransferNavigation.consumed()
            manager.cancelAll()
        }
    }

    @Test fun displayNamesStripUntrustedMetadataAndSummariesAreBounded() {
        assertEquals("report.pdf", displayUploadName("sftp://login@host/private/report\u202e.pdf?token=secret", "File"))
        assertEquals("File", displayUploadName("login@host", "File"))
        assertEquals("doc.txt", displayUploadName("C:\\private\\doc\u0000.txt", "File"))
        assertTrue(displayUploadName("x".repeat(250) + ".jpg", "File").endsWith(".jpg"))
        val lines = TransferNotifications.resultLines(context, batch.copy(entries = List(10) { done } + failed))
        assertEquals(2, lines.size)
        assertTrue(lines.first().contains(failed.name))
        assertTrue(lines.last().contains("+8"))
        assertEquals(UploadIssue.PERMISSION, UploadIssue.from(failed.error))
        assertEquals(UploadIssue.UNKNOWN, UploadIssue.from("private-login@private.host"))
        assertEquals(FileCategory.PDF, FileCategory.forName(done.name))
    }

    @Test fun onlyRecentVerifiedFilesOnTheOriginalTargetGetBadges() {
        val file = RemoteFileItem(done.name, "${done.destination}/${done.name}", false, 12, "-rw-r--r--", 1000)
        fun paths(profile: String = batch.profileId, target: ServerConfig = config, path: String = done.destination,
                  item: RemoteFileItem = file, now: Long = done.verifiedAt) = batch.newFilePaths(profile, target, path, listOf(item), now)
        assertEquals(setOf(file.path), paths())
        assertTrue(paths(profile = "other").isEmpty())
        assertTrue(paths(target = config.copy(sshUser = "other")).isEmpty())
        assertTrue(paths(target = config.copy(sshHost = "other")).isEmpty())
        assertTrue(paths(target = config.copy(sshPort = 22)).isEmpty())
        assertTrue(paths(path = "/elsewhere").isEmpty())
        assertTrue(paths(item = file.copy(path = "/elsewhere/${done.name}")).isEmpty())
        assertTrue(paths(item = file.copy(name = failed.name, path = "${failed.destination}/${failed.name}")).isEmpty())
        assertTrue(paths(item = file.copy(sizeBytes = 11)).isEmpty())
        assertTrue(paths(item = file.copy(isDirectory = true)).isEmpty())
        assertTrue(paths(item = file.copy(permissions = "lrwxrwxrwx")).isEmpty())
        assertTrue(paths(now = done.verifiedAt + 300_001).isEmpty())
        assertTrue(paths(now = done.verifiedAt - 1).isEmpty())
    }

    @Test fun aFastCompletionSurvivesRestartWithoutReplayingLegacyHistory() {
        val queued = UploadBatch("a", "b", "c", "home", entries = listOf(done.copy(state = UploadState.QUEUED)))
        val completed = queued.copy(entries = listOf(done))
        val encoded = TransferCodec.encode(listOf(completed, queued))
        assertTrue(TransferCodec.decode(encoded).first().resultPending)
        assertEquals(done.verifiedAt, TransferCodec.decode(encoded).first().entries.single().verifiedAt)
        val legacy = JSONArray(encoded)
        repeat(2) { legacy.getJSONObject(it).remove("resultPending") }
        val restored = TransferCodec.decode(legacy.toString())
        assertFalse(restored.first().resultPending)
        assertTrue(restored.last().resultPending)
    }
}
