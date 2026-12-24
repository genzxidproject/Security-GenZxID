package com.example.data.security

import android.util.Base64
import com.example.data.model.ServerConfig
import com.jcraft.jsch.JSch
import com.jcraft.jsch.KeyPair
import com.jcraft.jsch.Session
import java.security.MessageDigest
import java.security.SecureRandom

/** What may be shown about a private key. The key itself is never displayed or copied. */
internal data class SshKeyInfo(val type: String, val fingerprint: String, val publicKey: String)

internal sealed interface SshKeyCheck {
    data class Ready(val info: SshKeyInfo) : SshKeyCheck
    data object NeedsPassphrase : SshKeyCheck
    data object WrongPassphrase : SshKeyCheck
    data object Invalid : SshKeyCheck
}

internal fun sshFingerprint(blob: ByteArray): String = "SHA256:" +
    Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(blob), Base64.NO_WRAP or Base64.NO_PADDING)

internal object SshKeys {
    const val MAX_BYTES = 32 * 1024
    private const val COMMENT = "security-genzxid"
    private val PKCS8_ED25519 = byteArrayOf(0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x04, 0x22, 0x04, 0x20)

    init {
        // JSch picks these by Java version. Android gets Bouncy Castle; name it so every runtime does the same.
        JSch.setConfig("ssh-ed25519", "com.jcraft.jsch.bc.SignatureEd25519")
        JSch.setConfig("ssh-ed448", "com.jcraft.jsch.bc.SignatureEd448")
    }

    fun addTo(jsch: JSch, config: ServerConfig) = jsch.addIdentity("profile", config.sshPrivateKey.toByteArray(), null,
        config.sshKeyPassphrase.takeIf { it.isNotEmpty() }?.toByteArray())

    /** Slow for protected keys (that is their purpose), so call it off the main thread. */
    fun check(privateKey: String, passphrase: String): SshKeyCheck {
        val pair = try {
            KeyPair.load(JSch(), privateKey.toByteArray(), null)
        } catch (_: Exception) {
            return SshKeyCheck.Invalid
        }
        try {
            if (pair.isEncrypted) {
                if (passphrase.isEmpty()) return SshKeyCheck.NeedsPassphrase
                val opened = try { pair.decrypt(passphrase.toByteArray()) } catch (_: Exception) { false }
                if (!opened) return SshKeyCheck.WrongPassphrase
            }
            val blob = pair.publicKeyBlob ?: return SshKeyCheck.Invalid
            return SshKeyCheck.Ready(SshKeyInfo(pair.keyTypeString, sshFingerprint(blob),
                "${pair.keyTypeString} ${Base64.encodeToString(blob, Base64.NO_WRAP)} $COMMENT"))
        } catch (_: Exception) {
            return SshKeyCheck.Invalid
        } finally {
            pair.dispose()
        }
    }

    /** A new Ed25519 key as PKCS#8 PEM. It is stored only in the encrypted profile. */
    fun generate(): String {
        val seed = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val encoded = PKCS8_ED25519 + seed
        val body = Base64.encodeToString(encoded, Base64.NO_WRAP)
        seed.fill(0)
        encoded.fill(0)
        return "-----BEGIN PRIVATE KEY-----\n$body\n-----END PRIVATE KEY-----\n"
    }
}

/** The one place that hands a profile's credentials to JSch. A key is tried before the password. */
internal fun Session.authenticate(jsch: JSch, config: ServerConfig) {
    val methods = mutableListOf<String>()
    if (config.sshPrivateKey.isNotBlank()) {
        SshKeys.addTo(jsch, config)
        methods += "publickey"
    }
    if (config.sshPassword.isNotBlank()) {
        setPassword(config.sshPassword)
        methods += listOf("password", "keyboard-interactive")
    }
    setConfig("PreferredAuthentications", methods.joinToString(","))
}
