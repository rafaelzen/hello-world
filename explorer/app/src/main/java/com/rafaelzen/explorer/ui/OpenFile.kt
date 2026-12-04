package com.rafaelzen.explorer.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.rafaelzen.explorer.data.FileEntry

/** Abre o arquivo no app padrão. Retorna false se nenhum app consegue abri-lo. */
fun openFile(context: Context, entry: FileEntry): Boolean {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", entry.file)
    val intent = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uri, entry.mimeType ?: "*/*")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    return try {
        context.startActivity(intent)
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}
