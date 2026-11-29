package com.rafaelzen.vrplayer.library

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore

data class LocalVideo(val uri: Uri, val name: String, val durationMs: Long, val sizeBytes: Long, val folder: String)

object LocalVideos {
    /** Blocking. Every video the media library knows about, newest first. */
    fun query(context: Context): List<LocalVideo> {
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val columns = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DURATION,
            MediaStore.Video.Media.SIZE,
            MediaStore.Video.Media.BUCKET_DISPLAY_NAME,
        )
        val out = ArrayList<LocalVideo>()
        context.contentResolver.query(collection, columns, null, null, MediaStore.Video.Media.DATE_ADDED + " DESC")?.use { c ->
            while (c.moveToNext()) {
                out += LocalVideo(
                    ContentUris.withAppendedId(collection, c.getLong(0)),
                    c.getString(1) ?: "?",
                    c.getLong(2),
                    c.getLong(3),
                    c.getString(4).orEmpty(),
                )
            }
        }
        return out
    }
}
