package com.example.ui.files

import com.example.data.sftp.RemoteFileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** One immutable projection of a directory or search snapshot. Keep the original rows for identity checks. */
internal class FileListing private constructor(
    val source: List<RemoteFileItem>,
    val rows: List<RemoteFileItem>,
    val folderCount: Int,
    val byPath: Map<String, RemoteFileItem>
) {
    fun selected(paths: Set<String>): List<RemoteFileItem> = when {
        paths.isEmpty() -> emptyList()
        paths === byPath.keys -> rows
        else -> paths.mapNotNull(byPath::get)
    }

    companion object {
        val Empty = FileListing(emptyList(), emptyList(), 0, emptyMap())

        suspend fun prepare(source: List<RemoteFileItem>, sort: String, showHidden: Boolean): FileListing =
            withContext(Dispatchers.Default) {
                val rows = ArrayList<RemoteFileItem>(source.size)
                val byPath = HashMap<String, RemoteFileItem>(source.size)
                var folders = 0
                for (item in source) {
                    if (!showHidden && item.name.startsWith('.')) continue
                    rows.add(item)
                    byPath[item.path] = item
                    if (item.isDirectory) folders++
                }
                ensureActive()
                rows.sortWith { a, b ->
                    val priority = when {
                        a.isDirectory != b.isDirectory -> if (a.isDirectory) -1 else 1
                        sort == "modified" -> b.modifiedTime.compareTo(a.modifiedTime)
                        sort == "size" -> b.sizeBytes.compareTo(a.sizeBytes)
                        else -> 0
                    }
                    if (priority != 0) priority else String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name)
                }
                FileListing(source, rows, folders, byPath)
            }
    }
}

/** Confined to one list's composition. Formatting work is lazy, including for very large directories. */
internal class FileRowFormatter(locale: Locale, zone: TimeZone) {
    private val date = SimpleDateFormat("yyyy-MM-dd HH:mm", locale).apply { timeZone = zone }

    fun detail(item: RemoteFileItem): String {
        val size = when {
            item.isDirectory -> ""
            item.sizeBytes < 1024 * 1024 -> item.formattedSize
            item.sizeBytes < 1024 * 1024 * 1024 -> scaled(item.sizeBytes, 1024 * 1024, 10) + " MB"
            else -> scaled(item.sizeBytes, 1024 * 1024 * 1024, 100) + " GB"
        }
        if (item.modifiedTime <= 0) return size
        val modified = date.format(Date(item.modifiedTime * 1000))
        return if (size.isEmpty()) modified else "$size  ·  $modified"
    }

    // Match the file details panel's decimal precision without creating a Formatter for each row.
    private fun scaled(bytes: Long, unit: Int, scale: Int): String {
        val value = bytes / unit * scale + (bytes % unit * scale + unit / 2) / unit
        val fraction = value % scale
        val padding = if (scale == 100 && fraction < 10) "0" else ""
        return "${value / scale}.$padding$fraction"
    }
}
