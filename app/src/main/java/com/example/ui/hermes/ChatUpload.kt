package com.example.ui.hermes

import com.example.data.hermes.PdfAttachment
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.example.data.sftp.FilePreview
import com.example.data.agent.AGENT_FILE_LIMIT
import com.example.ui.i18n.tr
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import kotlinx.coroutines.*

internal const val MAX_UPLOADS = 4
internal fun List<ChatUpload>.fitsDraft(): Boolean = size <= MAX_UPLOADS &&
    filterIsInstance<ChatUpload.ServerFile>().all { (it.size ?: 0L) in 0..AGENT_FILE_LIMIT } &&
    filterIsInstance<ChatUpload.ServerFile>().sumOf { it.size ?: 0L } <= AGENT_FILE_LIMIT &&
    sumOf { when (it) { is ChatUpload.Photo -> it.jpeg.length; is ChatUpload.Pdf -> it.file.base64.length; else -> 0 } } <= 8 * 1024 * 1024 &&
    sumOf { if (it is ChatUpload.Document) it.byteCount else 0 } <= 1024 * 1024

internal sealed interface ChatUpload {
    val name: String
    class Document(override val name: String, val text: String) : ChatUpload {
        val byteCount by lazy { text.toByteArray().size }
        fun prompt(question: String): String {
            // An outer fence must also contain fenced code examples in Markdown documents.
            var longest = 2
            var run = 0
            for (ch in text) {
                run = if (ch == '`') run + 1 else 0
                longest = maxOf(longest, run)
            }
            val fence = "`".repeat(longest + 1)
            return "File: $name\n\n$fence\n$text\n$fence\n\n$question"
        }
    }
    class Pdf(val file: PdfAttachment) : ChatUpload { override val name get() = file.name }
    class ServerFile(override val name: String, val uri: Uri, val size: Long?, val agentId: String) : ChatUpload
    class Photo(override val name: String, val preview: Bitmap, val jpeg: String) : ChatUpload
}

internal fun readChatDocument(name: String, input: InputStream): ChatUpload.Document {
    val bytes = ByteArrayOutputStream()
    FilePreview.copyBounded(input, bytes, FilePreview.MAX_TEXT_BYTES)
    val text = FilePreview.decodeText(bytes.toByteArray()).removePrefix("\uFEFF")
    require(text.isNotBlank())
    return ChatUpload.Document(name, text)
}

private fun Bitmap.thumbnail(): Bitmap {
    val longest = maxOf(width, height)
    if (longest <= 320) return this
    val small = Bitmap.createScaledBitmap(this, (width * 320 / longest).coerceAtLeast(1),
        (height * 320 / longest).coerceAtLeast(1), true)
    if (small !== this) recycle()
    return small
}

// Re-encode only the oriented pixels. The original file, GPS tags and URI never enter the request.
internal fun readChatPhoto(name: String, input: InputStream, cache: File): ChatUpload.Photo {
    val temp = File.createTempFile("chat-", ".image", cache)
    try {
        temp.outputStream().use { FilePreview.copyBounded(input, it, FilePreview.MAX_IMAGE_BYTES) }
        val source = FilePreview.decodeImage(temp)
        val orientation = runCatching { ExifInterface(temp.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) }.getOrDefault(1)
        val matrix = Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
            }
            val scale = minOf(1f, 1600f / maxOf(source.width, source.height))
            postScale(scale, scale)
        }
        val bitmap = Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
        if (source !== bitmap) source.recycle()
        val bytes = ByteArrayOutputStream()
        require(bitmap.compress(Bitmap.CompressFormat.JPEG, 86, bytes))
        return ChatUpload.Photo(name, bitmap.thumbnail(), Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP))
    } finally { temp.delete() }
}

// Detect a PDF by bytes even if the document provider returns application/octet-stream.
// Do not parse, render or cache untrusted PDF contents in the app.
internal fun readChatFile(name: String, input: InputStream, allowPdf: Boolean): ChatUpload {
    val stream = input.buffered()
    stream.mark(8)
    val pdf = "%PDF-".all { stream.read() == it.code }
    stream.reset()
    if (!pdf) {
        require(!name.endsWith(".pdf", ignoreCase = true))
        return readChatDocument(name, stream)
    }
    require(allowPdf)
    val out = ByteArrayOutputStream()
    FilePreview.copyBounded(stream, out, 2L * 1024 * 1024)
    val bytes = out.toByteArray()
    val length = minOf(1024, bytes.size)
    require(String(bytes, bytes.size - length, length, Charsets.ISO_8859_1).contains("%%EOF"))
    return ChatUpload.Pdf(PdfAttachment(if (name.endsWith(".pdf", true)) name else "document.pdf",
        Base64.encodeToString(bytes, Base64.NO_WRAP)))
}

private fun loadUpload(context: Context, uri: Uri, photo: Boolean, allowPdf: Boolean): ChatUpload {
    require(uri.scheme == "content")
    val resolver = context.contentResolver
    val name = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull()?.substringAfterLast('/')?.substringAfterLast('\\')?.filterNot { it.isISOControl() }?.take(160)?.takeIf { it.isNotBlank() }
        ?: if (photo) "image.jpg" else "document.txt"
    return requireNotNull(resolver.openInputStream(uri)).use {
        if (photo) readChatPhoto(name, it, context.cacheDir) else readChatFile(name, it, allowPdf)
    }
}

@Composable
internal fun rememberUploadPicker(session: String, binding: String, uploads: List<ChatUpload>, tooMany: String,
    onReady: (List<ChatUpload>) -> Unit, onLoading: (Boolean) -> Unit, allowPdf: Boolean = false): (Boolean) -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val photoError = tr("Foto tidak dapat dibuka. Pilih gambar hingga 25 MB.", "Choose a readable photo up to 25 MB.")
    val textError = if (allowPdf) tr("Pilih PDF hingga 2 MB atau teks UTF-8 hingga 512 KB per file.",
        "Choose PDFs up to 2 MB or UTF-8 text up to 512 KB per file.") else tr("Pilih file teks UTF-8 berisi hingga 512 KB, misalnya .md atau .txt.", "Choose a nonempty UTF-8 file up to 512 KB, such as .md or .txt.")
    val remaining = MAX_UPLOADS - uploads.size
    val current by rememberUpdatedState(session to binding)
    val accept by rememberUpdatedState(onReady)
    var destination by remember { mutableStateOf<Pair<String, String>?>(null) }
    fun finish(uris: List<Uri>, photo: Boolean) {
        val target = destination
        destination = null
        if (target != current || uris.isEmpty()) { onLoading(false); return }
        // A fallback picker may ignore maxItems or return the same URI twice.
        val unique = uris.asSequence().distinct().take(remaining.coerceAtLeast(0) + 1).toList()
        if (unique.size > remaining) {
            onLoading(false)
            Toast.makeText(context, tooMany, Toast.LENGTH_LONG).show()
            return
        }
        scope.launch {
            try {
                val batch = withContext(Dispatchers.IO) {
                    val loaded = mutableListOf<ChatUpload>()
                    for (uri in unique) {
                        ensureActive()
                        loaded += loadUpload(context, uri, photo, allowPdf)
                        if (!(uploads + loaded).fitsDraft()) return@withContext null
                    }
                    loaded
                }
                if (target == current) {
                    if (batch == null) Toast.makeText(context, tooMany, Toast.LENGTH_LONG).show()
                    else accept(batch)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { Toast.makeText(context, if (photo) photoError else textError, Toast.LENGTH_LONG).show() }
            finally { onLoading(false) }
        }
    }
    val multi = remember(remaining) { ActivityResultContracts.PickMultipleVisualMedia(remaining.coerceAtLeast(2)) }
    val photos = rememberLauncherForActivityResult(multi) { finish(it, true) }
    val single = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { finish(listOfNotNull(it), true) }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { finish(it, false) }
    return pick@{ photo ->
        if (remaining <= 0 || destination != null) return@pick
        destination = current
        onLoading(true)
        try {
            if (photo) {
                val images = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                if (remaining == 1) single.launch(images) else photos.launch(images)
            } else files.launch(arrayOf("*/*"))
        } catch (_: RuntimeException) {
            destination = null
            onLoading(false)
            Toast.makeText(context, if (photo) photoError else textError, Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
internal fun rememberServerFilePicker(agentId: String?, onReady: (ChatUpload.ServerFile) -> Unit,
    onLoading: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(agentId)
    var destination by remember { mutableStateOf<String?>(null) }
    val error = tr("File tidak dapat dibuka. Pilih ulang berkas.", "Unable to open the file. Select it again.")
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val target = destination
        destination = null
        if (uri?.scheme != "content" || target == null || target != current) onLoading(false)
        else scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val columns = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
                    val info = context.contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
                        if (!cursor.moveToFirst()) return@use null
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        val size = if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) cursor.getLong(sizeIndex).takeIf { it >= 0 } else null
                        cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)) to size
                    }
                    val name = info?.first.orEmpty().substringAfterLast('/').substringAfterLast('\\')
                        .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }.take(160).ifBlank { "file" }
                    ChatUpload.ServerFile(name, uri, info?.second, target)
                }
                if (current == target) onReady(file)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { Toast.makeText(context, error, Toast.LENGTH_LONG).show() }
            finally { onLoading(false) }
        }
    }
    return {
        destination = current
        onLoading(true)
        try { picker.launch(arrayOf("*/*")) }
        catch (_: android.content.ActivityNotFoundException) { onLoading(false); Toast.makeText(context, error, Toast.LENGTH_LONG).show() }
    }
}

// Queue entries keep compressed data only. Decode previews off the UI thread on edit.
internal fun com.example.data.hermes.FollowUp.restoreUploads(): List<ChatUpload>? = runCatching {
    pdfs.map { ChatUpload.Pdf(it) } + documents.map { ChatUpload.Document(it.first, it.second) } + photos.mapIndexed { index, jpeg ->
        val bytes = Base64.decode(jpeg, Base64.NO_WRAP)
        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
        val preview = requireNotNull(android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options))
        ChatUpload.Photo(photoNames.getOrNull(index) ?: "${index + 1}.jpg", preview.thumbnail(), jpeg)
    }
}.getOrNull()
