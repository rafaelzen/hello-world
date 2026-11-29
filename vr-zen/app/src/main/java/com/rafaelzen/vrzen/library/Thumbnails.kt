package com.rafaelzen.vrzen.library

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.widget.ImageView
import java.util.concurrent.Executors

/** Loads media-library thumbnails off the UI thread, with a small memory cache. */
class Thumbnails(context: Context) {
    private val resolver = context.applicationContext.contentResolver
    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val cache = object : LruCache<Uri, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: Uri, value: Bitmap) = value.byteCount
    }

    fun load(uri: Uri?, isVideo: Boolean, into: ImageView) {
        into.tag = uri
        val cached = uri?.let { cache.get(it) }
        into.setImageBitmap(cached)
        if (uri == null || cached != null) return
        pool.execute {
            val bitmap = runCatching { fetch(uri, isVideo) }.getOrNull() ?: return@execute
            cache.put(uri, bitmap)
            // The view may have been recycled for another item in the meantime.
            main.post { if (into.tag == uri) into.setImageBitmap(bitmap) }
        }
    }

    fun shutdown() {
        pool.shutdownNow()
    }

    private fun fetch(uri: Uri, isVideo: Boolean): Bitmap? {
        if (Build.VERSION.SDK_INT >= 29) return resolver.loadThumbnail(uri, Size(SIZE, SIZE), null)
        val id = ContentUris.parseId(uri)
        @Suppress("DEPRECATION")
        return if (isVideo) {
            MediaStore.Video.Thumbnails.getThumbnail(resolver, id, MediaStore.Video.Thumbnails.MINI_KIND, null)
        } else {
            MediaStore.Images.Thumbnails.getThumbnail(resolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
        }
    }

    private companion object {
        const val SIZE = 384
    }
}
