package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.ServerConfig
import com.example.data.security.SshTrust
import com.example.data.sftp.*
import kotlinx.coroutines.*
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class SftpFilesIntegrationTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun recursiveSearchDownloadFailureAndPartialDeleteUseRealPaths() = runBlocking {
        val root = temp.newFolder("server")
        File(root, "Media/foto").mkdirs()
        File(root, "Downloads").mkdirs()
        File(root, "Media/foto/same.txt").writeText("photo folder")
        File(root, "Downloads/same.txt").writeText("download folder")
        File(root, "literal*.txt").writeText("wildcard name")
        File(root, "literal-other.txt").writeText("must survive")
        val context = ApplicationProvider.getApplicationContext<Context>()
        SshTrust.initialize(context)
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(temp.newFile("host-key").toPath()).apply {
                algorithm = "RSA"; keySize = 2048
            }
            fileSystemFactory = VirtualFileSystemFactory(root.toPath())
            subsystemFactories = listOf(SftpSubsystemFactory.Builder().build())
            setPasswordAuthenticator { user, password, _ -> user == "test" && password == "test-password" }
            start()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val manager = SftpManager()
        val config = ServerConfig("127.0.0.1", server.port, "test", "test-password")
        try {
            val photo = ByteArray(192 * 1024) { (it % 251).toByte() }
            var uploaded = 0L
            manager.uploadFile("/Media/foto", "foto 界*.jpg", photo.inputStream(), config, totalBytes = photo.size.toLong()) { uploaded = it }.getOrThrow()
            assertArrayEquals(photo, File(root, "Media/foto/foto 界*.jpg").readBytes())
            assertEquals(photo.size.toLong(), uploaded)
            manager.uploadFile("/Downloads", "empty.txt", byteArrayOf().inputStream(), config, totalBytes = 0).getOrThrow()
            assertEquals(0L, File(root, "Downloads/empty.txt").length())
            assertTrue(manager.uploadFile("/missing", "photo.jpg", photo.inputStream(), config).isFailure)
            val results = manager.searchFiles("/", "SAME", config).getOrThrow()
            assertEquals(setOf("/Media/foto/same.txt", "/Downloads/same.txt"), results.files.map { it.path }.toSet())
            val scoped = manager.searchFiles("/Media", "same", config).getOrThrow()
            assertEquals(listOf("/Media/foto/same.txt"), scoped.files.map { it.path })
            assertTrue(manager.searchFiles("/missing", "same", config).isFailure)
            val output = ByteArrayOutputStream()
            manager.downloadToStream("/Media/foto/same.txt", output, config).getOrThrow()
            assertEquals("photo folder", output.toString("UTF-8"))
            val literalOutput = ByteArrayOutputStream()
            manager.downloadToStream("/literal*.txt", literalOutput, config).getOrThrow()
            assertEquals("wildcard name", literalOutput.toString("UTF-8"))
            assertTrue(manager.delete("/literal*.txt", false, config).isSuccess)
            assertTrue(File(root, "literal-other.txt").exists())
            assertTrue(manager.downloadToStream("/Downloads/same.txt", object : OutputStream() {
                override fun write(value: Int) { throw IOException("storage unavailable") }
            }, config).isFailure)
            assertTrue(manager.delete("/Media", true, config).isFailure)
            assertTrue(manager.delete("/Downloads/same.txt", false, config).isSuccess)
            assertTrue(File(root, "Media/foto/same.txt").exists())
            assertFalse(File(root, "Downloads/same.txt").exists())
            assertEquals(listOf("/Media/foto/same.txt"), manager.searchFiles("/", "same", config).getOrThrow().files.map { it.path })
        } finally {
            manager.close()
            trust.cancel()
            scope.cancel()
            server.stop(true)
        }
    }

    @Test fun resolveHomeAndBlankPathListingUseServerHome() = runBlocking {
        val root = temp.newFolder("home-test")
        File(root, "docs").mkdirs()
        File(root, "docs/readme.md").writeText("hello")
        val context = ApplicationProvider.getApplicationContext<Context>()
        SshTrust.initialize(context)
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(temp.newFile("host-key2").toPath()).apply {
                algorithm = "RSA"; keySize = 2048
            }
            fileSystemFactory = VirtualFileSystemFactory(root.toPath())
            subsystemFactories = listOf(SftpSubsystemFactory.Builder().build())
            setPasswordAuthenticator { user, password, _ -> user == "test" && password == "pass" }
            start()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val manager = SftpManager()
        val config = ServerConfig("127.0.0.1", server.port, "test", "pass")
        try {
            val home = manager.resolveHome(config)
            assertTrue("Home should be a non-blank absolute path", home.startsWith("/"))
            val listing = manager.listFiles("", config).getOrThrow()
            assertTrue(listing.any { it.name == "docs" })
            val explicitListing = manager.listFiles(home, config).getOrThrow()
            assertEquals(listing.map { it.path }.toSet(), explicitListing.map { it.path }.toSet())
        } finally {
            manager.close()
            trust.cancel()
            scope.cancel()
            server.stop(true)
        }
    }

    @Test fun editingKeepsAccessBitsAndNeverOverwritesSomeoneElsesChange() = runBlocking {
        val root = temp.newFolder("edit-test")
        fun file(name: String) = File(root, name)
        fun access(name: String) = java.nio.file.attribute.PosixFilePermissions.toString(java.nio.file.Files.getPosixFilePermissions(file(name).toPath()))
        file("app*.conf").writeText("port=1\r\nhost=a\r\n")
        file("app-other.conf").writeText("must survive")
        java.nio.file.Files.setPosixFilePermissions(file("app*.conf").toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-r-----"))
        file("image.bin").writeBytes(byteArrayOf(0, 1, 2))
        file("big.txt").writeBytes(ByteArray(EditableText.MAX_BYTES.toInt() + 1) { 'a'.code.toByte() })
        java.nio.file.Files.createSymbolicLink(file("link.conf").toPath(), java.nio.file.Paths.get("app-other.conf"))
        SshTrust.initialize(ApplicationProvider.getApplicationContext<Context>())
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(temp.newFile("host-key3").toPath()).apply { algorithm = "RSA"; keySize = 2048 }
            fileSystemFactory = VirtualFileSystemFactory(root.toPath())
            subsystemFactories = listOf(SftpSubsystemFactory.Builder().build())
            setPasswordAuthenticator { user, password, _ -> user == "test" && password == "pass" }
            start()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        val config = ServerConfig("127.0.0.1", server.port, "test", "pass")
        val manager = SftpManager()
        suspend fun issue(block: suspend com.jcraft.jsch.ChannelSftp.() -> Unit) =
            (runCatching { manager.use(config, block) }.exceptionOrNull() as? EditException)?.issue
        try {
            val opened = manager.use(config) { openText("/app*.conf") }
            assertEquals("port=1\nhost=a\n", opened.text)
            val saved = manager.use(config) { saveText(opened, "port=2\nhost=a\n") }
            assertEquals("port=2\r\nhost=a\r\n", file("app*.conf").readText())
            assertEquals("rw-r-----", access("app*.conf"))
            assertEquals("must survive", file("app-other.conf").readText())
            // The returned document can be saved again; the first one is out of date.
            manager.use(config) { saveText(saved, "port=3\n") }
            assertEquals(EditIssue.CHANGED, issue { saveText(saved, "port=4\n") })
            assertEquals("port=3\r\n", file("app*.conf").readText())
            file("app*.conf").delete()
            assertEquals(EditIssue.MISSING, issue { saveText(saved, "port=5\n") })

            assertEquals(EditIssue.NOT_TEXT, issue { openText("/image.bin") })
            assertEquals(EditIssue.TOO_LARGE, issue { openText("/big.txt") })
            assertEquals(EditIssue.NOT_REGULAR, issue { openText("/link.conf") })
            assertEquals(EditIssue.NOT_REGULAR, issue { changeAccess("/link.conf", 0) })
            manager.use(config) { changeAccess("/app-other.conf", 0x180) }
            assertEquals("rw-------", access("app-other.conf"))
            assertFalse("no temporary file is left", root.listFiles()!!.any { it.name.endsWith(".part") })

            // Creating and renaming never replace an existing file.
            assertTrue(manager.createTextFile("/", "app-other.conf", "", config).isFailure)
            assertTrue(manager.rename("/image.bin", "app-other.conf", config).isFailure)
            assertEquals("must survive", file("app-other.conf").readText())
            assertTrue(manager.rename("/image.bin", "new.bin", config).isSuccess)
            assertTrue(manager.createTextFile("/", "new.txt", "hi", config).isSuccess)
            assertEquals("hi", file("new.txt").readText())
        } finally {
            manager.close()
            trust.cancel()
            scope.cancel()
            server.stop(true)
        }
    }
}
