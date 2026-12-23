package com.example.ui.files

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import com.example.R
import com.example.data.sftp.RemoteFileItem
import com.example.ui.i18n.tr

// Visual classification only. Preview and download permissions still use the original file checks.
internal enum class FileCategory(@param:DrawableRes val art: Int, val idLabel: String, val enLabel: String, val suffixes: String = "") {
    FOLDER(R.drawable.pal_folder_mini, "Folder", "Folder"),
    LINK(R.drawable.file_link, "Tautan simbolis", "Symbolic link"),
    PHOTO(R.drawable.pal_photo, "Gambar", "Image", "jpg jpeg png gif webp avif bmp ico svg tif tiff heic heif raw dng"),
    VIDEO(R.drawable.file_video, "Video", "Video", "mp4 mkv m4v mov avi webm flv wmv 3gp mpg mpeg m2ts"),
    AUDIO(R.drawable.file_audio, "Audio", "Audio", "mp3 m4a wav flac ogg opus aac wma mid midi aiff"),
    PDF(R.drawable.file_pdf, "PDF", "PDF", "pdf"),
    DOCUMENT(R.drawable.pal_doc, "Dokumen", "Document", "md mdx markdown txt doc docx odt rtf pages rst tex epub"),
    SHEET(R.drawable.file_sheet, "Lembar kerja", "Spreadsheet", "xls xlsx xlsm csv tsv ods numbers"),
    SLIDES(R.drawable.file_slides, "Presentasi", "Presentation", "ppt pptx odp keynote"),
    ARCHIVE(R.drawable.file_archive, "Arsip", "Archive", "zip rar tar gz tgz bz2 tbz2 xz txz zst 7z lz4 lz iso deb rpm jar war bak"),
    ANDROID(R.drawable.file_android, "Paket Android", "Android package", "apk apks xapk aab"),
    DATABASE(R.drawable.file_database, "Basis data", "Database", "sql db sqlite sqlite3 db3 mdb dump"),
    LOG(R.drawable.file_log, "Log", "Log", "log out err journal"),
    SCRIPT(R.drawable.file_script, "Skrip shell", "Shell script", "sh bash zsh fish ps1 cmd bat"),
    CONFIG(R.drawable.file_config, "Konfigurasi", "Configuration", "yaml yml toml ini env conf config cfg properties xml json jsonc json5 service timer plist gitignore dockerignore editorconfig"),
    CODE(R.drawable.file_code, "Kode sumber", "Source code", "py js jsx ts tsx mjs cjs kt kts java php dart go rs c cpp cs h hpp rb lua swift vue svelte css scss html htm gradle ex exs r pl scala"),
    OTHER(R.drawable.file_other, "File lain", "Other file");

    companion object {
        private val configNames = setOf("caddyfile", "nginx.conf", "crontab", "config")
        private val scriptNames = setOf(".bashrc", ".zshrc", ".profile")
        private val documentNames = setOf("readme", "license", "changelog", "authors")
        private val extensions = entries.filter { it.suffixes.isNotEmpty() }
            .flatMap { category -> category.suffixes.split(' ').map { it to category } }.toMap()

        fun of(item: RemoteFileItem): FileCategory {
            if (item.permissions.startsWith('l')) return LINK
            if (item.isDirectory) return FOLDER
            return forName(item.name, item.extension)
        }

        fun forName(fileName: String, extension: String = fileName.substringAfterLast('.', "")): FileCategory {
            val name = fileName.lowercase()
            return when {
                name == "dockerfile" || name.startsWith("dockerfile.") || name == "makefile" -> CODE
                name in configNames || name.startsWith(".env.") -> CONFIG
                name in scriptNames -> SCRIPT
                name in documentNames -> DOCUMENT
                else -> extensions[extension.lowercase()] ?: OTHER
            }
        }
    }
}

@Composable
internal fun FileArt(category: FileCategory, modifier: Modifier) {
    Image(painterResource(category.art), tr(category.idLabel, category.enLabel), modifier)
}
