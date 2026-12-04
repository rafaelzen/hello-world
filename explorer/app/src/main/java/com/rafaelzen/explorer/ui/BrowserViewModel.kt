package com.rafaelzen.explorer.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.rafaelzen.explorer.R
import com.rafaelzen.explorer.data.ConflictChoice
import com.rafaelzen.explorer.data.FileEntry
import com.rafaelzen.explorer.data.FileOps
import com.rafaelzen.explorer.data.Volume
import com.rafaelzen.explorer.data.listEntries
import com.rafaelzen.explorer.data.loadVolumes
import com.rafaelzen.explorer.ops.OperationRunner
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Conteúdo de uma pasta; [entries] é null quando ela não pôde ser lida. */
data class Listing(val dir: File, val entries: List<FileEntry>?)

/** Itens marcados com Copiar ou Mover, aguardando o "Colar aqui". */
data class Clipboard(val files: List<File>, val move: Boolean)

sealed interface PasteCheck {
    data object Ready : PasteCheck
    data class Conflicts(val count: Int) : PasteCheck
}

class BrowserViewModel(
    app: Application,
    private val saved: SavedStateHandle,
) : AndroidViewModel(app) {

    var volumes by mutableStateOf(loadVolumes(app))
        private set

    var listing by mutableStateOf<Listing?>(null)
        private set

    var clipboard by mutableStateOf<Clipboard?>(null)
        private set

    /** Operação de cópia/movimentação/exclusão em andamento, ou null. */
    val progress = OperationRunner.progress

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** Avisos curtos para mostrar ao usuário. */
    val messages = _messages.asSharedFlow()

    private val scrollPositions = HashMap<String, Pair<Int, Int>>()
    private var loadJob: Job? = null

    init {
        open(saved.get<String>(KEY_PATH)?.let(::File) ?: volumes.first().root)
        viewModelScope.launch {
            OperationRunner.outcomes.collect { outcome ->
                refresh()
                _messages.emit(describe(outcome))
            }
        }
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

    // --- Nova pasta e renomear ---

    /** Id da mensagem de erro para [name] dentro de [dir], ou null se o nome serve. */
    fun nameError(name: String, dir: File, currentName: String? = null): Int? = when {
        name.isBlank() -> R.string.name_empty
        '/' in name || name == "." || name == ".." -> R.string.name_invalid
        // O armazenamento do Android ignora maiúsculas/minúsculas: "a" -> "A" é o mesmo arquivo.
        File(dir, name).exists() && !name.equals(currentName, ignoreCase = true) -> R.string.name_exists
        else -> null
    }

    fun createFolder(name: String) {
        val dir = listing?.dir ?: return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { File(dir, name).mkdir() }
            if (!ok) _messages.emit(string(R.string.create_failed))
            refresh()
        }
    }

    fun rename(entry: FileEntry, newName: String) {
        if (newName == entry.name) return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                entry.file.renameTo(File(entry.file.parentFile, newName))
            }
            if (!ok) _messages.emit(string(R.string.rename_failed))
            forgetInClipboard(listOf(entry.file))
            refresh()
        }
    }

    // --- Copiar, mover e excluir ---

    fun copy(files: List<File>) {
        clipboard = Clipboard(files, move = false)
    }

    fun cut(files: List<File>) {
        clipboard = Clipboard(files, move = true)
    }

    fun clearClipboard() {
        clipboard = null
    }

    /** Confere o destino antes de colar; null (com aviso) se não for possível colar aqui. */
    fun checkPaste(): PasteCheck? {
        val clip = clipboard ?: return null
        val dir = listing?.dir ?: return null
        if (clip.files.any { FileOps.isInside(dir, it) }) {
            _messages.tryEmit(string(R.string.paste_into_itself))
            return null
        }
        val conflicts = FileOps.countConflicts(clip.files, dir)
        return if (conflicts > 0) PasteCheck.Conflicts(conflicts) else PasteCheck.Ready
    }

    fun paste(onConflict: ConflictChoice = ConflictChoice.SKIP) {
        val clip = clipboard ?: return
        val dir = listing?.dir ?: return
        val kind = if (clip.move) OperationRunner.Kind.MOVE else OperationRunner.Kind.COPY
        val started = OperationRunner.start(getApplication(), kind) { report, checkCancelled ->
            FileOps.transfer(clip.files, dir, clip.move, onConflict, report, checkCancelled)
        }
        if (started) clipboard = null
    }

    fun delete(files: List<File>) {
        val started = OperationRunner.start(getApplication(), OperationRunner.Kind.DELETE) { _, checkCancelled ->
            FileOps.delete(files, checkCancelled)
        }
        if (started) forgetInClipboard(files)
    }

    /** Itens renomeados ou excluídos deixam de valer para o "Colar". */
    private fun forgetInClipboard(files: List<File>) {
        val clip = clipboard ?: return
        if (clip.files.any { it in files }) clipboard = null
    }

    private fun describe(outcome: OperationRunner.Outcome): String = when {
        outcome.cancelled -> string(R.string.op_cancelled)
        outcome.failed > 0 -> getApplication<Application>().resources
            .getQuantityString(R.plurals.op_failed, outcome.failed, outcome.failed)
        else -> string(
            when (outcome.kind) {
                OperationRunner.Kind.COPY -> R.string.op_copied
                OperationRunner.Kind.MOVE -> R.string.op_moved
                OperationRunner.Kind.DELETE -> R.string.op_deleted
            }
        )
    }

    private fun string(id: Int): String = getApplication<Application>().getString(id)

    fun scrollFor(dir: File): Pair<Int, Int> = scrollPositions[dir.path] ?: (0 to 0)

    fun saveScroll(dir: File, index: Int, offset: Int) {
        scrollPositions[dir.path] = index to offset
    }

    private companion object {
        const val KEY_PATH = "path"
    }
}
