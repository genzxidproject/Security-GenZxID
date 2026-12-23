package com.example

import com.example.data.sftp.uploadInventory
import com.example.data.sftp.uploadVerified
import com.example.data.transfer.UploadException
import com.example.data.transfer.UploadIssue
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import kotlinx.coroutines.runBlocking
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider
import org.apache.sshd.sftp.server.SftpSubsystemFactory
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files

class SftpUploadConflictTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun verifiedReplacementProtectsOriginalAndRejectsChangedTargets() = runBlocking {
        val root = temp.newFolder("server")
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(temp.newFile("host-key").toPath()).apply {
                algorithm = "RSA"; keySize = 2048
            }
            fileSystemFactory = VirtualFileSystemFactory(root.toPath())
            subsystemFactories = listOf(SftpSubsystemFactory.Builder().build())
            setPasswordAuthenticator { user, password, _ -> user == "test" && password == "local" }
            start()
        }
        val session = JSch().getSession("test", "127.0.0.1", server.port)
        try {
            session.setPassword("local")
            session.setConfig("StrictHostKeyChecking", "no") // In-process loopback fixture only.
            session.connect(5000)
            val sftp = (session.openChannel("sftp") as ChannelSftp).apply { connect(5000) }
            val original = root.resolve("index.html").apply { writeText("old") }
            val folder = root.resolve("folder").apply { mkdir() }
            val link = Files.createSymbolicLink(root.resolve("link").toPath(), original.toPath().fileName)
            val inventory = sftp.uploadInventory("/")
            assertNull(inventory[folder.name])
            assertNull(inventory["link"])
            val version = requireNotNull(inventory[original.name])
            suspend fun send(name: String, expected: String? = null, size: Long = 6, progress: (Long) -> Unit = {}) =
                runCatching { sftp.uploadVerified("/$name", "update".byteInputStream(), size, expected, progress) }
            fun issue(result: Result<Unit>) = (result.exceptionOrNull() as? UploadException)?.issue
            assertEquals(UploadIssue.DUPLICATE, issue(send(original.name)))
            assertEquals(UploadIssue.DUPLICATE, issue(send(folder.name, version)))
            assertEquals(UploadIssue.DUPLICATE, issue(send("link", version)))
            assertTrue(folder.isDirectory && Files.isSymbolicLink(link))
            assertEquals(UploadIssue.SIZE, issue(send(original.name, version, 7)))
            assertEquals("old", original.readText())
            assertEquals(UploadIssue.DUPLICATE, issue(send(original.name, version) {
                if (it > 0) original.writeText("external edit")
            }))
            assertEquals("external edit", original.readText())
            assertEquals(UploadIssue.DUPLICATE, issue(send("copy.html") {
                if (it > 0) root.resolve("copy.html").writeText("raced")
            }))
            assertEquals("raced", root.resolve("copy.html").readText())
            send(original.name, requireNotNull(sftp.uploadInventory("/")[original.name])).getOrThrow()
            assertEquals("update", original.readText())
            send("index (2)*.html").getOrThrow()
            assertEquals("update", root.resolve("index (2)*.html").readText())
            assertFalse(root.listFiles()!!.any { it.name.endsWith(".part") })
        } finally {
            session.disconnect()
            server.stop(true)
        }
    }
}
