package com.example

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.DocumentsContract
import android.net.Uri
import android.os.Looper
import com.example.data.sftp.DownloadedDocument
import com.example.data.sftp.RemoteFileItem
import com.example.data.sftp.downloadMime
import com.example.data.transfer.DownloadNotifications
import com.example.ui.files.DownloadOpenGate
import com.example.ui.files.DownloadResult
import com.example.ui.files.canAutoOpen
import com.example.ui.files.openFolder
import com.example.ui.files.openWithIntent
import com.example.ui.files.viewIntent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FilesDownloadTest {
    private val document = DownloadedDocument(Uri.parse("content://demo/tree/one/document/two"), "sample.PDF", "application/pdf",
        DocumentsContract.buildDocumentUri("demo", "one"))
    private val context get() = RuntimeEnvironment.getApplication()
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    @Test fun grantsOnlyTemporaryReadAccessForTheExactDocument() {
        val intent = document.viewIntent()
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(document.uri, intent.data)
        assertEquals(downloadMime(document.name), intent.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
        assertTrue(runCatching { document.copy(uri = Uri.parse("file:///sample.pdf")).viewIntent() }.isFailure)
        assertEquals("image/jpeg", downloadMime("Photo.JpG"))
        assertEquals("application/octet-stream", downloadMime("unknown.customunknown"))
    }

    @Test fun manualFileOpeningAlwaysUsesTheChooserWithTheExactReadOnlyFile() {
        val chooser = document.openWithIntent("Open with")
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val view = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
        assertEquals(Intent.ACTION_VIEW, view.action)
        assertEquals(document.uri, view.data)
        assertEquals(document.mime, view.type)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, view.flags)
        assertTrue(runCatching { document.copy(uri = Uri.parse("content://demo/tree/one")).viewIntent() }.isFailure)
    }

    @Test fun folderChooserOffersAllHandlersWithOnlyTheExactDirectoryReadGrant() {
        for (systemPackage in listOf("system.files", null)) {
            val attempts = mutableListOf<Intent>()
            document.openFolder("Open folder", systemPackage) { attempts.add(it) }
            val chooser = attempts.single()
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            assertNull(chooser.`package`)
            assertNull(chooser.component)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, chooser.flags)
            assertEquals(1, chooser.clipData!!.itemCount)
            assertEquals(document.folderUri, chooser.clipData!!.getItemAt(0).uri)
            val view = requireNotNull(chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java))
            assertEquals(Intent.ACTION_VIEW, view.action)
            assertNull(view.`package`)
            assertNull(view.component)
            assertEquals(document.folderUri, view.data)
            assertEquals(DocumentsContract.Document.MIME_TYPE_DIR, view.type)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, view.flags)
            assertNull(view.clipData)
            assertNull(view.extras)
            val picker = requireNotNull(chooser.getParcelableArrayExtra(Intent.EXTRA_INITIAL_INTENTS, Intent::class.java)).single()
            assertPicker(picker, systemPackage)
        }
    }

    @Test fun unavailableChooserOrDeniedReadGrantFallsBackToBrowsingWithoutGrants() {
        for (failure in listOf(ActivityNotFoundException(), SecurityException())) {
            val attempts = mutableListOf<Intent>()
            document.openFolder("Open folder", "system.files") { intent ->
                attempts.add(intent)
                if (intent.action == Intent.ACTION_CHOOSER) throw failure
            }
            assertEquals(2, attempts.size)
            assertPicker(attempts.last(), "system.files")
        }
    }

    private fun assertPicker(picker: Intent, systemPackage: String?) {
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, picker.action)
        assertEquals(systemPackage, picker.`package`)
        assertEquals(document.folderUri, picker.getParcelableExtra(DocumentsContract.EXTRA_INITIAL_URI, Uri::class.java))
        assertEquals(0, picker.flags)
        assertNull(picker.data)
        assertNull(picker.clipData)
    }

    @Test fun neverForwardsTreeOrNonLocalFolderUris() {
        for (value in listOf("content://demo/tree/one", "content://demo/tree/one/document/one",
                "content://demo/document/other", "content://demo/document/one/children", "content://demo/document/one?x=y",
                "file:///storage/Download", "https://demo/document/one", "content://other/document/one")) {
            assertThrows(IllegalArgumentException::class.java) {
                document.copy(folderUri = Uri.parse(value)).openFolder("Open folder", "system.files") { fail("Unexpected launch") }
            }
        }
    }

    @Test fun consentIsOneTimeAndRequiresARegularNonExecutableFile() {
        val source = RemoteFileItem("sample.PDF", "/sample.PDF", false, 2048, "-rw-r--r--", 0)
        assertTrue(source.canAutoOpen())
        for (name in listOf("app.apk", "app.apk.pdf", "app.sh", "index.html", "image.svg", "script.js", "a‮b.pdf", "other")) {
            assertFalse(name, source.copy(name = name).canAutoOpen())
        }
        assertFalse(source.copy(permissions = "-rwxr-xr-x").canAutoOpen())
        assertFalse(source.copy(permissions = "lrwxrwxrwx").canAutoOpen())
        val gate = DownloadOpenGate()
        val result = DownloadResult(listOf(document), 1, autoOpenId = gate.arm())
        assertNull(DownloadOpenGate().take(result))
        assertEquals(document, gate.take(result))
        assertNull(gate.take(result))
        val beforePause = result.copy(autoOpenId = gate.arm())
        gate.clear()
        assertNull(gate.take(beforePause))
        assertNull(gate.take(result.copy(total = 2, autoOpenId = gate.arm())))
        assertNull(gate.take(result.copy(cancelled = true, autoOpenId = gate.arm())))
        assertNull(gate.take(result.copy(saved = emptyList(), autoOpenId = gate.arm())))
        assertNull(gate.take(result.copy(saved = listOf(document.copy(mime = "application/vnd.android.package-archive")), autoOpenId = gate.arm())))
    }

    @Test fun updatesOnePrivateNotificationWithOnlyACancelActionAndCleansUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        var cancelled = false
        val notice = DownloadNotifications(context) { cancelled = true }
        try {
            notice.update(1, 2, null)
            assertTrue(manager.activeNotifications.single().notification.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
            ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
            notice.update(2, 2, 67)
            DownloadNotifications.clearStale(context)
            val item = manager.activeNotifications.single().notification
            assertEquals(67, item.extras.getInt(Notification.EXTRA_PROGRESS))
            assertEquals(Notification.VISIBILITY_PRIVATE, item.visibility)
            assertNull(item.contentIntent)
            assertTrue(item.publicVersion.actions.isNullOrEmpty())
            assertFalse(item.publicVersion.extras.containsKey(Notification.EXTRA_PROGRESS) && item.publicVersion.extras.getInt(Notification.EXTRA_PROGRESS) > 0)
            item.actions.single().actionIntent.send()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(cancelled)
        } finally { notice.close() }
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun deniedNotificationPermissionDoesNotCancelOrPost() {
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notice = DownloadNotifications(context) { fail("Unexpected cancellation") }
        try { notice.update(1, 1, 25) } finally { notice.close() }
        assertTrue(manager.activeNotifications.isEmpty())
    }
}
