package com.rafaelzen.explorer.data

import android.content.Context
import android.os.Environment
import android.os.storage.StorageManager
import com.rafaelzen.explorer.R
import java.io.File

data class Volume(val root: File, val label: String, val isPrimary: Boolean)

/** Armazenamento interno e cartões SD / pendrives montados no momento. */
fun loadVolumes(context: Context): List<Volume> {
    val internalLabel = context.getString(R.string.internal_storage)
    val manager = context.getSystemService(StorageManager::class.java)
    val mounted = setOf(Environment.MEDIA_MOUNTED, Environment.MEDIA_MOUNTED_READ_ONLY)
    val volumes = manager.storageVolumes
        .filter { it.state in mounted }
        .mapNotNull { v ->
            val root = v.directory ?: return@mapNotNull null
            Volume(root, if (v.isPrimary) internalLabel else v.getDescription(context), v.isPrimary)
        }
        .sortedByDescending { it.isPrimary }
    return volumes.ifEmpty {
        listOf(Volume(Environment.getExternalStorageDirectory(), internalLabel, true))
    }
}
