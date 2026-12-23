package com.example.data.sftp

import android.content.ContentResolver
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import java.io.OutputStream

data class DownloadedDocument(val uri: Uri, val name: String, val mime: String, val folderUri: Uri)

internal fun downloadMime(name: String): String {
    val extension = name.substringAfterLast('.', "").lowercase()
    return when (extension) {
        "txt", "log", "ini", "conf" -> "text/plain"
        "md", "markdown" -> "text/markdown"
        "json" -> "application/json"
        "pdf" -> "application/pdf"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "apk" -> "application/vnd.android.package-archive"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }
}

/** Writes only newly created documents; a failed transfer removes its partial document. */
class DownloadDestination(private val resolver: ContentResolver, private val tree: Uri) {
    suspend fun save(name: String, transfer: suspend (OutputStream) -> Unit): DownloadedDocument {
        require(tree.scheme == ContentResolver.SCHEME_CONTENT && !tree.authority.isNullOrBlank())
        val folderId = DocumentsContract.getTreeDocumentId(tree)
        // Keep the tree grant private. The file manager only needs the chosen directory's document URI.
        val folderUri = DocumentsContract.buildDocumentUri(requireNotNull(tree.authority), folderId)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, folderId)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
        val names = mutableSetOf<String>()
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val cursor = (if (Build.VERSION.SDK_INT >= 26) {
            resolver.query(children, projection, Bundle.EMPTY, null)
        } else {
            resolver.query(children, projection, null, null, null)
        }) ?: error("Tidak dapat membaca folder tujuan")
        cursor.use {
            while (it.moveToNext()) names += it.getString(0).orEmpty()
        }
        val safeName = name.substringAfterLast('/').substringAfterLast('\\').filterNot { it == '\u0000' }
        require(safeName.isNotBlank() && safeName != "." && safeName != "..") { "Nama file tidak valid" }
        val requestedName = availableName(safeName, names)
        val mime = downloadMime(requestedName)
        val document = DocumentsContract.createDocument(resolver, parent, mime, requestedName)
            ?: error("Tidak dapat membuat file di folder tujuan")
        try {
            val output = resolver.openOutputStream(document, "w") ?: error("Tidak dapat membuka file tujuan")
            output.use { transfer(it) }
            // A provider can rename the document. Never guess its URI from the requested name.
            val actualName = runCatching {
                resolver.query(document, projection, null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0)?.takeIf(String::isNotBlank) else null
                }
            }.getOrNull() ?: requestedName
            val providerType = runCatching { resolver.getType(document) }.getOrNull()
                ?.takeIf { it.contains('/') && it != "application/octet-stream" && '*' !in it }
            return DownloadedDocument(document, actualName, providerType ?: mime, folderUri)
        } catch (failure: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, document) }
            throw failure
        }
    }

    companion object {
        fun availableName(name: String, existing: Set<String>): String {
            if (existing.none { it.equals(name, ignoreCase = true) }) return name
            val extensionIndex = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
            val stem = name.substring(0, extensionIndex)
            val extension = name.substring(extensionIndex)
            var index = 1
            while (existing.any { it.equals("$stem ($index)$extension", ignoreCase = true) }) index++
            return "$stem ($index)$extension"
        }
    }
}
