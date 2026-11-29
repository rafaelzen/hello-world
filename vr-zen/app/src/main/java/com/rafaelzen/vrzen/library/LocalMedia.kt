package com.rafaelzen.vrzen.library

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

data class MediaEntry(
    val uri: Uri?,
    val name: String,
    val isVideo: Boolean,
    val durationMs: Long,
    val dateAdded: Long,
    val folderId: String,
    val folderName: String,
)

/** A device folder with its videos and images, newest first. */
data class MediaFolder(val id: String, val name: String, val items: List<MediaEntry>) {
    val videoCount: Int get() = items.count { it.isVideo }
    val imageCount: Int get() = items.size - videoCount
}

object LocalMedia {
    /** Blocking. Every video and image the media library knows about, grouped by folder. */
    fun folders(context: Context): List<MediaFolder> =
        group(query(context, video = true) + query(context, video = false))

    /** Folders sorted by name; inside each one the newest item comes first. */
    fun group(items: List<MediaEntry>): List<MediaFolder> =
        items.groupBy { it.folderId }
            .map { (id, list) ->
                MediaFolder(id, list.first().folderName, list.sortedWith(compareByDescending<MediaEntry> { it.dateAdded }.thenBy { it.name }))
            }
            .sortedBy { it.name.lowercase() }

    private fun query(context: Context, video: Boolean): List<MediaEntry> {
        val collection =
            if (video) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            "bucket_id",
            "bucket_display_name",
        ) + if (video) arrayOf("duration") else emptyArray()
        val out = ArrayList<MediaEntry>()
        context.contentResolver.query(collection, columns, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out += MediaEntry(
                    uri = ContentUris.withAppendedId(collection, c.getLong(0)),
                    name = c.getString(1) ?: "?",
                    isVideo = video,
                    durationMs = if (video) c.getLong(5) else 0,
                    dateAdded = c.getLong(2),
                    folderId = c.getString(3) ?: "",
                    // Files in the root of the storage have no bucket name.
                    folderName = c.getString(4) ?: "/",
                )
            }
        }
        return out
    }
}
