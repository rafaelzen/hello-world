package com.rafaelzen.explorer.data

import android.webkit.MimeTypeMap
import java.io.File

enum class FileKind { FOLDER, IMAGE, VIDEO, AUDIO, TEXT, PDF, ARCHIVE, APK, OTHER }

data class FileEntry(
    val file: File,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
) {
    val extension: String get() = name.substringAfterLast('.', "").lowercase()

    val mimeType: String?
        get() = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension)

    val kind: FileKind
        get() {
            if (isDirectory) return FileKind.FOLDER
            when (extension) {
                "pdf" -> return FileKind.PDF
                "apk" -> return FileKind.APK
                in ARCHIVE_EXTENSIONS -> return FileKind.ARCHIVE
            }
            val mime = mimeType ?: return FileKind.OTHER
            return when {
                mime.startsWith("image/") -> FileKind.IMAGE
                mime.startsWith("video/") -> FileKind.VIDEO
                mime.startsWith("audio/") -> FileKind.AUDIO
                mime.startsWith("text/") -> FileKind.TEXT
                else -> FileKind.OTHER
            }
        }

    private companion object {
        val ARCHIVE_EXTENSIONS = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz")
    }
}

/**
 * Lista o conteúdo de [dir]: pastas primeiro, depois por nome.
 * Retorna null quando a pasta não pode ser lida (sem permissão, removida, etc.).
 */
fun listEntries(dir: File, showHidden: Boolean = false): List<FileEntry>? {
    val children = dir.listFiles() ?: return null
    return children
        .asSequence()
        .filter { showHidden || !it.name.startsWith(".") }
        .map { FileEntry(it, it.name, it.isDirectory, it.length(), it.lastModified()) }
        .sortedWith(
            compareBy<FileEntry> { !it.isDirectory }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        )
        .toList()
}
