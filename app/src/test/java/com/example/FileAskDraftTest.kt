package com.example

import com.example.data.sftp.FilePreview
import com.example.data.sftp.RemoteFileItem
import com.example.ui.files.FolderNames
import com.example.ui.files.prepareFileAskDraft
import com.example.ui.files.readAskText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FileAskDraftTest {
    private fun file(name: String) = RemoteFileItem(name, "/srv/$name", false, 123, "-rw-r--r--", 0)

    @Test fun folderIncludesOnlyOneLevelAndStopsAtFiftyNames() = runBlocking {
        val folder = FolderNames()
        listOf(".", "..", ".notes", ".env", "id_ed25519", "private.pem", "credentials.json", "prod.ENV",
            "backup.key", "a/b", "line\nbreak", "api-key.txt", "auth-token", "secrets").forEach {
            assertTrue(folder.add(it, false, false))
        }
        assertTrue(folder.add("link", true, true))
        assertTrue(folder.add("docs", true, false))
        repeat(48) { assertTrue(folder.add("file$it", false, false)) }
        assertFalse(folder.add("last", false, false))
        assertFalse(folder.add("extra", false, false))
        assertEquals(listOf("docs/") + List(48) { "file$it" } + "last", folder.names)
        val item = file("project").copy(isDirectory = true, permissions = "drwxr-xr-x")
        val draft = prepareFileAskDraft(item, false) { folder.names.joinToString("\n") }
        assertTrue(draft.content.contains("/srv/project"))
        assertTrue(draft.content.endsWith("\nlast"))
        assertTrue(draft.explanation.contains("50"))
        assertTrue(prepareFileAskDraft(item, true) { "" }.content.contains("No names included"))
        val hiddenOnly = FolderNames()
        repeat(499) { assertTrue(hiddenOnly.add(".hidden", false, false)) }
        assertFalse(hiddenOnly.add(".hidden", false, false))
        assertTrue(hiddenOnly.names.isEmpty())
    }

    @Test fun restrictedSelectionsNeverInvokeAReader() = runBlocking {
        val plain = file("notes.txt")
        val restricted = listOf(file(".env"), file("id_rsa"), file("client.PEM"), file("secrets.yml"),
            file("img.png"), file("video.mp4"), file("archive.zip"), file("app.bin"), file("app.apk"),
            plain.copy(path = "/srv/.ssh/notes.txt"), plain.copy(sizeBytes = FilePreview.MAX_TEXT_BYTES + 1),
            plain.copy(permissions = "lrwxrwxrwx"), plain.copy(permissions = "prw-------"),
            plain.copy(isDirectory = true, permissions = "lrwxrwxrwx"),
            file(".config").copy(isDirectory = true, permissions = "drwx------"))
        for (item in restricted) {
            val draft = prepareFileAskDraft(item, true) { throw AssertionError("Unexpected read of ${item.path}") }
            assertTrue(draft.content.contains(item.path))
            assertTrue(draft.content.endsWith("Metadata only"))
        }
    }

    @Test fun textPreviewUsesStrictBoundedUtf8AndSkipsLikelySecrets() {
        assertNull(readAskText(byteArrayOf(0, 1, 2).inputStream()))
        assertNull(readAskText(byteArrayOf(0xC3.toByte(), 0x28).inputStream()))
        assertNull(readAskText("X".repeat(FilePreview.MAX_TEXT_BYTES.toInt() + 1).byteInputStream()))
        assertNull(readAskText("API_KEY=fixture".byteInputStream()))
        assertNull(readAskText("-----BEGIN OPENSSH PRIVATE KEY-----".byteInputStream()))
        assertEquals("Café", readAskText("\uFEFFCafé".byteInputStream()))
        val prefix = "a".repeat(7_999)
        assertEquals("$prefix…", readAskText("$prefix🍊tail".byteInputStream()))
    }

    @Test fun readErrorsDoNotLeakAndCancellationDoesNotBecomeADraft() = runBlocking {
        val draft = prepareFileAskDraft(file("note.txt"), true) { error("private exception details") }
        assertFalse(draft.content.contains("private exception details"))
        assertTrue(draft.explanation.contains("unavailable"))
        try {
            prepareFileAskDraft(file("note.txt"), false) { throw CancellationException() }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
    }
}
