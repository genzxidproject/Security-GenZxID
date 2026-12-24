package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.ServerConfig
import com.example.data.security.*
import com.example.data.sftp.SftpManager
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import kotlinx.coroutines.*
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.digest.BuiltinDigests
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

@RunWith(SshAwareRobolectricTestRunner::class)
@Config(sdk = [34])
class SshKeyLoginTest {
    @get:Rule val temp = TemporaryFolder()
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    private fun protectedRsa(): String = ByteArrayOutputStream().also {
        KeyPair.genKeyPair(JSch(), KeyPair.RSA, 2048).writePrivateKey(it, "phrase".toByteArray())
    }.toString("UTF-8")

    private fun info(key: String, passphrase: String = "") = (SshKeys.check(key, passphrase) as SshKeyCheck.Ready).info

    @Test fun keysAreRecognizedWithoutRevealingThem() {
        val created = SshKeys.generate()
        assertEquals("ssh-ed25519", info(created).type)
        assertTrue(info(created).publicKey.startsWith("ssh-ed25519 AAAA"))
        assertNotEquals(info(created).fingerprint, info(SshKeys.generate()).fingerprint)
        val rsa = protectedRsa()
        assertEquals(SshKeyCheck.NeedsPassphrase, SshKeys.check(rsa, ""))
        assertEquals(SshKeyCheck.WrongPassphrase, SshKeys.check(rsa, "other"))
        assertEquals("ssh-rsa", info(rsa, "phrase").type)
        assertEquals(SshKeyCheck.Invalid, SshKeys.check("hello", ""))
        assertEquals(SshKeyCheck.Invalid, SshKeys.check("", ""))
    }

    @Test fun aCreatedKeySignsWithTheBundledProvider() {
        val jsch = JSch()
        SshKeys.addTo(jsch, ServerConfig("192.0.2.1", 22, "test", sshPrivateKey = SshKeys.generate()))
        val identity = jsch.identityRepository.identities.single()
        val data = "challenge".toByteArray()
        val signature = Class.forName(JSch.getConfig("ssh-ed25519")).getDeclaredConstructor().newInstance() as com.jcraft.jsch.SignatureEdDSA
        signature.init() // The check JSch makes before it offers such a key; its own failure is silent.
        // Public key blob: length, "ssh-ed25519", length, 32 key bytes.
        signature.setPubKey(identity.publicKeyBlob.takeLast(32).toByteArray())
        signature.update(data)
        assertTrue(signature.verify(identity.getSignature(data)))
    }

    @Test fun aServerWithoutPasswordLoginAcceptsTheProfileKeyOnly() = runBlocking {
        val root = temp.newFolder("server")
        File(root, "hello.txt").writeText("hi")
        SshTrust.initialize(context)
        val created = SshKeys.generate()
        val rsa = protectedRsa()
        val allowed = setOf(info(created).fingerprint, info(rsa, "phrase").fingerprint)
        val offered = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = SshServer.setUpDefaultServer().apply {
            host = "127.0.0.1"
            port = 0
            keyPairProvider = SimpleGeneratorHostKeyProvider(temp.newFile("host-key").toPath()).apply { algorithm = "RSA"; keySize = 2048 }
            fileSystemFactory = VirtualFileSystemFactory(root.toPath())
            subsystemFactories = listOf(SftpSubsystemFactory.Builder().build())
            passwordAuthenticator = null
            setPublickeyAuthenticator { user, key, _ ->
                val print = KeyUtils.getFingerPrint(BuiltinDigests.sha256, key)
                offered += "${KeyUtils.getKeyType(key)} $print"
                user == "test" && print in allowed
            }
            start()
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val trust = scope.launch { SshTrust.pending.collect { it?.answer?.complete(true) } }
        suspend fun names(config: ServerConfig): Result<List<String>> {
            val manager = SftpManager()
            return try { manager.listFiles("/", config).map { files -> files.map { it.name } } } finally { manager.close() }
        }
        try {
            val base = ServerConfig("127.0.0.1", server.port, "test")
            assertFalse(base.isSshConfigured)
            val logins = mapOf("created" to names(base.copy(sshPrivateKey = created)),
                "rsa" to names(base.copy(sshPrivateKey = rsa, sshKeyPassphrase = "phrase")))
            for ((kind, result) in logins) assertEquals("$kind: ${result.exceptionOrNull()} allowed=$allowed offered=$offered",
                listOf("hello.txt"), result.getOrNull())
            assertTrue(names(base.copy(sshPrivateKey = SshKeys.generate())).isFailure)
            assertTrue(names(base.copy(sshPassword = "password")).isFailure)

            assertEquals(1, SshTrust.trusted("127.0.0.1", server.port).size)
            assertTrue(SshTrust.trusted("127.0.0.1", 22).isEmpty())
            SshTrust.forget("127.0.0.1", server.port)
            assertTrue(SshTrust.trusted("127.0.0.1", server.port).isEmpty())
        } finally {
            trust.cancel()
            scope.cancel()
            server.stop(true)
        }
    }

    @Test fun credentialsWithoutAProfileAreRemoved() {
        val prefs = context.getSharedPreferences("homeserver_encrypted_vault", Context.MODE_PRIVATE)
        prefs.edit().clear().putString("enc_ssh_password", "x").putString("profile_profile_old_ssh_password", "x").commit()
        val vault = EncryptedStorage(context)
        vault.purgeOrphanedCredentials()
        // Without a profile list the single-server copy is still the only one.
        assertTrue(prefs.contains("enc_ssh_password"))

        prefs.edit().putString("saved_profile_ids", "profile_a,profile_b").putString("active_profile_id", "profile_a")
            .putString("profile_profile_a_name", "A").putString("profile_profile_b_name", "B")
            .putString("profile_profile_b_ssh_private_key", "x").putString("agent_profile_b_active", "HERMES")
            .putString("custom_terminal_snippets", "x").commit()
        vault.purgeOrphanedCredentials()
        assertFalse(prefs.contains("enc_ssh_password"))
        assertFalse(prefs.contains("profile_profile_old_ssh_password"))
        assertTrue(prefs.contains("profile_profile_b_ssh_private_key"))

        vault.deleteProfile("profile_b")
        assertTrue(prefs.all.keys.none { it.startsWith("profile_profile_b_") })
        assertTrue(prefs.contains("profile_profile_a_name"))
        assertTrue(prefs.contains("custom_terminal_snippets"))
    }
}
