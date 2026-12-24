package com.example.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.security.SshKeyCheck
import com.example.data.security.SshKeyInfo
import com.example.data.security.SshKeys
import com.example.data.security.SshTrust
import com.example.ui.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun readKey(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.openInputStream(uri)?.use { input ->
        val bytes = ByteArray(SshKeys.MAX_BYTES + 1)
        var size = 0
        while (size < bytes.size) {
            val count = input.read(bytes, size, bytes.size - size)
            if (count < 0) break
            size += count
        }
        if (size > SshKeys.MAX_BYTES) null else String(bytes, 0, size)
    }
}.getOrNull()

/** Import, create or remove the profile's SSH key. Only its public half is ever shown. */
@Composable
internal fun SshKeyFields(privateKey: String, passphrase: String, onChange: (String, String) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<SshKeyInfo?>(null) }
    var locked by remember { mutableStateOf<String?>(null) }
    var typed by remember { mutableStateOf("") }
    var typedVisible by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<SshKeyCheck?>(null) }

    LaunchedEffect(privateKey, passphrase) {
        info = if (privateKey.isBlank()) null
            else (withContext(Dispatchers.IO) { SshKeys.check(privateKey, passphrase) } as? SshKeyCheck.Ready)?.info
    }
    fun accept(key: String, secret: String) {
        if (busy) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { SshKeys.check(key, secret) }
            busy = false
            problem = result.takeIf { it is SshKeyCheck.Invalid || it is SshKeyCheck.WrongPassphrase }
            when (result) {
                is SshKeyCheck.Ready -> { locked = null; typed = ""; onChange(key, secret) }
                SshKeyCheck.NeedsPassphrase, SshKeyCheck.WrongPassphrase -> locked = key
                SshKeyCheck.Invalid -> locked = null
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val key = withContext(Dispatchers.IO) { readKey(context, uri) }
            if (key == null) problem = SshKeyCheck.Invalid else accept(key, "")
        }
    }

    Text("SSH key", fontWeight = FontWeight.SemiBold)
    if (privateKey.isBlank()) {
        Text(tr("Opsional. Untuk server yang mematikan login kata sandi.", "Optional. For servers that disable password login."),
            style = small, color = colors.onSurfaceVariant, modifier = Modifier.testTag("ssh_key_none"))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ picker.launch(arrayOf("*/*")) }, enabled = !busy, modifier = Modifier.testTag("ssh_key_import")) {
                Text(tr("Pilih file", "Choose file"))
            }
            OutlinedButton({
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                accept(clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty().take(SshKeys.MAX_BYTES), "")
            }, enabled = !busy, modifier = Modifier.testTag("ssh_key_paste")) { Text(tr("Tempel", "Paste")) }
            OutlinedButton({ accept(SshKeys.generate(), "") }, enabled = !busy, modifier = Modifier.testTag("ssh_key_create")) {
                Text(tr("Buat baru", "Create new"))
            }
        }
    } else {
        val current = info
        if (current == null) Text(tr("Membaca key…", "Reading key…"), style = small, color = colors.onSurfaceVariant)
        else SelectionContainer {
            Text("${current.type}\n${current.fingerprint}", style = small, fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("ssh_key_info"))
        }
        Text(tr("Tambahkan kunci publik ke ~/.ssh/authorized_keys di server, lalu tekan Simpan.",
            "Add the public key to ~/.ssh/authorized_keys on the server, then tap Save."), style = small, color = colors.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({
                current?.let { context.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("SSH public key", it.publicKey)) }
            }, enabled = current != null, modifier = Modifier.testTag("ssh_key_copy")) { Text(tr("Salin kunci publik", "Copy public key")) }
            TextButton({ confirmRemove = true }, Modifier.testTag("ssh_key_remove")) { Text(tr("Hapus", "Remove"), color = colors.error) }
        }
    }
    if (problem is SshKeyCheck.Invalid) Text(tr("Bukan private key yang didukung (OpenSSH, PEM, PKCS#8, PuTTY).",
        "Not a supported private key (OpenSSH, PEM, PKCS#8, PuTTY)."), style = small, color = colors.error,
        modifier = Modifier.testTag("ssh_key_invalid"))

    locked?.let { key ->
        AlertDialog(onDismissRequest = { locked = null; typed = ""; problem = null },
            title = { Text(tr("Passphrase key", "Key passphrase")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecretField(typed, { typed = it }, "Passphrase", typedVisible, { typedVisible = !typedVisible }, "ssh_key_passphrase",
                        tr("Tampilkan atau sembunyikan passphrase", "Show or hide passphrase"))
                    if (problem is SshKeyCheck.WrongPassphrase) Text(tr("Passphrase salah.", "Wrong passphrase."), color = colors.error)
                }
            },
            confirmButton = { TextButton({ accept(key, typed) }, enabled = typed.isNotEmpty() && !busy,
                modifier = Modifier.testTag("ssh_key_unlock")) { Text(tr("Buka", "Unlock")) } },
            dismissButton = { TextButton({ locked = null; typed = ""; problem = null }) { Text(tr("Batal", "Cancel")) } })
    }
    if (confirmRemove) AlertDialog(onDismissRequest = { confirmRemove = false },
        title = { Text(tr("Hapus SSH key?", "Remove SSH key?")) },
        text = { Text(tr("Private key ini tidak bisa diambil kembali dari aplikasi. Pastikan ada cara lain untuk masuk ke server.",
            "This private key cannot be recovered from the app. Make sure you have another way into the server.")) },
        confirmButton = { TextButton({ confirmRemove = false; onChange("", "") }, Modifier.testTag("ssh_key_remove_confirm")) {
            Text(tr("Hapus", "Remove"), color = colors.error)
        } },
        dismissButton = { TextButton({ confirmRemove = false }) { Text(tr("Batal", "Cancel")) } })
}

/** The host keys accepted earlier for this address. Forgetting one makes the next connection ask again. */
@Composable
internal fun TrustedHostKeys(host: String, port: Int) {
    val colors = MaterialTheme.colorScheme
    val small = MaterialTheme.typography.bodySmall
    val scope = rememberCoroutineScope()
    var revision by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf(false) }
    val keys by produceState(emptyList<SshTrust.TrustedKey>(), host, port, revision) {
        value = withContext(Dispatchers.IO) { SshTrust.trusted(host, port) }
    }
    FormGroup(tr("Kunci host tepercaya", "Trusted host keys")) {
        if (keys.isEmpty()) Text(tr("Belum ada kunci tersimpan untuk alamat ini.", "No key saved for this address."),
            style = small, color = colors.onSurfaceVariant, modifier = Modifier.testTag("host_keys_empty"))
        for (key in keys) Text("${key.type}\n${key.fingerprint}", style = small, fontFamily = FontFamily.Monospace)
        if (keys.isNotEmpty()) {
            Text(tr("Jika kunci server berubah, koneksi ditolak. Lupakan kunci hanya bila Anda tahu sebabnya, misalnya VPS diinstal ulang.",
                "If the server's key changes, connections are refused. Forget it only if you know why, such as a reinstalled server."),
                style = small, color = colors.onSurfaceVariant)
            TextButton({ confirm = true }, Modifier.testTag("host_keys_forget")) { Text(tr("Lupakan kunci", "Forget key"), color = colors.error) }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(tr("Lupakan kunci host?", "Forget host key?")) },
        text = { Text(tr("Kunci yang berubah tanpa alasan bisa berarti koneksi Anda disadap. Pada koneksi berikutnya, cocokkan sidik jari baru dengan konsol penyedia VPS.",
            "A key that changed for no reason can mean your connection is intercepted. On the next connection, compare the new fingerprint with your provider's console.")) },
        confirmButton = { TextButton({
            confirm = false
            scope.launch { withContext(Dispatchers.IO) { SshTrust.forget(host, port) }; revision++ }
        }, Modifier.testTag("host_keys_forget_confirm")) { Text(tr("Lupakan", "Forget"), color = colors.error) } },
        dismissButton = { TextButton({ confirm = false }) { Text(tr("Batal", "Cancel")) } })
}
