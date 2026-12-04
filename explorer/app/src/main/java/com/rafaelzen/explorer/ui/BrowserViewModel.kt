package com.rafaelzen.explorer.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.rafaelzen.explorer.data.FileEntry
import com.rafaelzen.explorer.data.Volume
import com.rafaelzen.explorer.data.listEntries
import com.rafaelzen.explorer.data.loadVolumes
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Conteúdo de uma pasta; [entries] é null quando ela não pôde ser lida. */
data class Listing(val dir: File, val entries: List<FileEntry>?)

class BrowserViewModel(
    app: Application,
    private val saved: SavedStateHandle,
) : AndroidViewModel(app) {

    var volumes by mutableStateOf(loadVolumes(app))
        private set

    var listing by mutableStateOf<Listing?>(null)
        private set

    private val scrollPositions = HashMap<String, Pair<Int, Int>>()
    private var loadJob: Job? = null

    init {
        open(saved.get<String>(KEY_PATH)?.let(::File) ?: volumes.first().root)
    }

    fun open(dir: File) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val entries = withContext(Dispatchers.IO) { listEntries(dir) }
            saved[KEY_PATH] = dir.path
            listing = Listing(dir, entries)
        }
    }

    /** Recarrega a pasta atual e os volumes (arquivos podem ter mudado fora do app). */
    fun refresh() {
        volumes = loadVolumes(getApplication())
        listing?.let { open(it.dir) }
    }

    fun volumeOf(dir: File): Volume =
        volumes
            .filter { dir.path == it.root.path || dir.path.startsWith(it.root.path + "/") }
            .maxByOrNull { it.root.path.length }
            ?: volumes.first()

    /** Pasta acima de [dir], ou null se [dir] já é a raiz do volume. */
    fun parentOf(dir: File): File? =
        if (dir == volumeOf(dir).root) null else dir.parentFile

    /** Caminho da raiz do volume até [dir], como (rótulo, pasta). */
    fun crumbs(dir: File): List<Pair<String, File>> {
        val volume = volumeOf(dir)
        val result = ArrayList<Pair<String, File>>()
        var current: File? = dir
        while (current != null && current != volume.root) {
            result.add(current.name to current)
            current = current.parentFile
        }
        result.add(volume.label to volume.root)
        return result.asReversed()
    }

    fun scrollFor(dir: File): Pair<Int, Int> = scrollPositions[dir.path] ?: (0 to 0)

    fun saveScroll(dir: File, index: Int, offset: Int) {
        scrollPositions[dir.path] = index to offset
    }

    private companion object {
        const val KEY_PATH = "path"
    }
}
