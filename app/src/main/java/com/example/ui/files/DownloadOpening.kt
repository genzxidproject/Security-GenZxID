package com.example.ui.files

import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.sftp.DownloadedDocument
import com.example.data.sftp.RemoteFileItem
import com.example.data.sftp.downloadMime
import com.example.ui.i18n.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private val safeExtensions = setOf("pdf", "txt", "jpg", "jpeg", "png", "gif", "webp", "mp3", "wav", "mp4")
private fun safeName(name: String) = name.substringAfterLast('.', "").lowercase() in safeExtensions &&
    name.none { it.isISOControl() || it.category == CharCategory.FORMAT || it == '/' || it == '\\' } &&
    name.split('.').dropLast(1).none { it.lowercase() in setOf("apk", "exe", "sh", "bat", "cmd", "js", "jar", "msi") }

internal fun RemoteFileItem.canAutoOpen() = !isDirectory && permissions.matches(Regex("-[r-][w-]-[r-][w-]-[r-][w-]-")) && safeName(name)

internal fun DownloadedDocument.viewIntent(): Intent {
    require(uri.scheme == "content" && !uri.authority.isNullOrEmpty())
    require(DocumentsContract.getDocumentId(uri).isNotEmpty() && mime != DocumentsContract.Document.MIME_TYPE_DIR)
    return Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

internal fun DownloadedDocument.openWithIntent(label: String): Intent = Intent.createChooser(viewIntent(), label)

internal enum class DownloadAction { OPEN_FOLDER, OPEN_WITH }

internal fun DownloadedDocument.folderPickerIntent(): Intent {
    val authority = requireNotNull(folderUri.authority)
    require(folderUri.scheme == "content" && uri.scheme == "content" && authority.isNotBlank() && authority == uri.authority)
    require(!DocumentsContract.isTreeUri(folderUri))
    val folderId = DocumentsContract.getDocumentId(folderUri)
    require(folderId.isNotEmpty() && folderUri == DocumentsContract.buildDocumentUri(authority, folderId))
    if (DocumentsContract.isTreeUri(uri)) require(folderId == DocumentsContract.getTreeDocumentId(uri))
    // Browsing only. This picker has no download callback and never requests a new tree grant.
    return Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").apply {
        if (Build.VERSION.SDK_INT >= 26) putExtra(DocumentsContract.EXTRA_INITIAL_URI, folderUri)
    }
}

internal fun DownloadedDocument.openFolder(label: String, systemPackage: String?, launch: (Intent) -> Unit) {
    val picker = folderPickerIntent().setPackage(systemPackage)
    val view = Intent(Intent.ACTION_VIEW)
        .setDataAndType(folderUri, DocumentsContract.Document.MIME_TYPE_DIR)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    // A chooser can launch even with no directory handlers. Offer the picker there too,
    // without filtering out file managers hidden by Android's package visibility rules.
    val chooser = Intent.createChooser(view, label).putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(picker))
    try {
        launch(chooser)
    } catch (_: android.content.ActivityNotFoundException) {
        launch(picker)
    } catch (_: SecurityException) {
        // The provider may honor the tree grant only inside the picker.
        launch(picker)
    }
}

data class DownloadResult(val saved: List<DownloadedDocument>, val total: Int, val cancelled: Boolean = false,
                          val autoOpenId: String? = null, val failedNames: List<String> = emptyList())

/** Never saved or replayed. Leaving the tab, locking, rotating or pausing invalidates consent. */
internal class DownloadOpenGate {
    private var pending: String? = null
    fun arm(): String = UUID.randomUUID().toString().also { pending = it }
    var generation = 0
        private set
    fun clear() { pending = null; generation++ }
    fun take(result: DownloadResult): DownloadedDocument? {
        if (pending == null || pending != result.autoOpenId) return null
        clear()
        if (result.cancelled || result.total != 1 || result.failedNames.isNotEmpty()) return null
        return result.saved.singleOrNull()?.takeIf {
            safeName(it.name) && it.mime != "application/octet-stream" && it.mime == downloadMime(it.name)
        }
    }
}

@Composable
internal fun rememberDownloadOpener(gate: DownloadOpenGate, result: DownloadResult?, active: Boolean): (DownloadedDocument, DownloadAction) -> Unit {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val currentGate by rememberUpdatedState(gate)
    val enabled by rememberUpdatedState(active)
    val latest by rememberUpdatedState(result)
    val choose = tr("Buka dengan", "Open with")
    val chooseFolder = tr("Buka folder", "Open folder")
    val missing = tr("File sudah dipindahkan atau izin baca berakhir. Unduh lagi untuk membukanya.",
        "The file moved or read access expired. Download it again to open it.")
    val unavailable = tr("Tidak ada aplikasi yang bisa membuka file ini.", "No app can open this file.")
    fun foreground() = enabled && gate === currentGate && lifecycle.currentState == Lifecycle.State.RESUMED &&
        view.hasWindowFocus() && !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    DisposableEffect(lifecycle, gate) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) gate.clear() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); gate.clear() }
    }
    val folderUnavailable = tr("Folder tidak bisa dibuka di perangkat ini.", "This device couldn't open the folder.")
    fun open(file: DownloadedDocument, action: DownloadAction?) {
        val generation = gate.generation
        fun current() = foreground() && latest === result && gate.generation == generation
        scope.launch {
            if (!current()) return@launch
            if (action == DownloadAction.OPEN_FOLDER) {
                // Do not probe the file. The folder is still useful after a file has moved.
                val systemPackage = withContext(Dispatchers.IO) {
                    runCatching {
                        context.packageManager.resolveActivity(file.folderPickerIntent(),
                            PackageManager.MATCH_SYSTEM_ONLY or PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
                            ?.takeUnless { it == "android" } // The platform resolver is not itself a file manager.
                    }.getOrNull()
                }
                if (!current()) return@launch
                try {
                    file.openFolder(chooseFolder, systemPackage) { if (current()) context.startActivity(it) }
                } catch (_: Exception) {
                    Toast.makeText(context, folderUnavailable, Toast.LENGTH_LONG).show()
                }
                return@launch
            }
            val readable = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openAssetFileDescriptor(file.uri, "r")?.use { true } == true }.getOrDefault(false)
            }
            if (!current()) return@launch
            if (!readable) Toast.makeText(context, missing, Toast.LENGTH_LONG).show()
            else try {
                context.startActivity(if (action == DownloadAction.OPEN_WITH) file.openWithIntent(choose) else file.viewIntent())
            } catch (_: Exception) {
                Toast.makeText(context, unavailable, Toast.LENGTH_LONG).show()
            }
        }
    }
    // The only direct launch comes from one-time consent for a safe file.
    LaunchedEffect(result, gate) { result?.let(gate::take)?.let { open(it, null) } }
    return { file, action -> open(file, action) }
}
