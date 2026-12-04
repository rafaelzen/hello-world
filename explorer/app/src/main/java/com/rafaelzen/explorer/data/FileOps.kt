package com.rafaelzen.explorer.data

import java.io.File
import java.io.IOException

/** O que fazer quando já existe um item com o mesmo nome no destino. */
enum class ConflictChoice { REPLACE, KEEP_BOTH, SKIP }

/**
 * Cópia, movimentação e exclusão. Só usa java.io, então roda em testes de JVM.
 *
 * As funções são bloqueantes; [checkCancelled] é chamado com frequência e deve
 * lançar uma exceção para interromper a operação.
 */
object FileOps {
    private const val BUFFER_SIZE = 256 * 1024
    private const val PART_SUFFIX = ".explorer-part"

    /** Primeiro nome livre no estilo "foto (1).jpg" dentro de [dir]. */
    fun uniqueTarget(dir: File, name: String, isDirectory: Boolean): File {
        val dot = if (isDirectory) -1 else name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        while (true) {
            val candidate = File(dir, "$base ($n)$ext")
            if (!candidate.exists()) return candidate
            n++
        }
    }

    /** true se [file] é [ancestor] ou está dentro dele. */
    fun isInside(file: File, ancestor: File): Boolean {
        val path = file.canonicalPath
        val root = ancestor.canonicalPath
        return path == root || path.startsWith(root + File.separator)
    }

    /** Quantos itens de [sources] já têm um homônimo em [destDir] (vindos de outra pasta). */
    fun countConflicts(sources: List<File>, destDir: File): Int {
        val dest = destDir.canonicalFile
        return sources.count {
            it.canonicalFile.parentFile != dest && File(destDir, it.name).exists()
        }
    }

    /**
     * Copia ou move [sources] para dentro de [destDir]. Retorna os itens que falharam.
     *
     * - Copiar para a própria pasta cria uma duplicata ("nome (1)").
     * - [ConflictChoice.REPLACE] em pastas mescla o conteúdo, substituindo arquivos homônimos.
     *   Um arquivo nunca substitui uma pasta (nem o contrário): nesse caso os dois são mantidos.
     * - Ao mover, a origem só é apagada depois que a cópia inteira deu certo.
     */
    fun transfer(
        sources: List<File>,
        destDir: File,
        move: Boolean,
        onConflict: ConflictChoice,
        onProgress: (done: Long, total: Long) -> Unit = { _, _ -> },
        checkCancelled: () -> Unit = {},
    ): List<File> {
        val failed = ArrayList<File>()
        val pending = ArrayList<Pair<File, File>>()
        val dest = destDir.canonicalFile

        for (src in sources) {
            checkCancelled()
            if (!src.exists() || isInside(dest, src)) {
                failed += src
                continue
            }
            var target = File(destDir, src.name)
            if (src.canonicalFile.parentFile == dest) {
                if (move) continue // já está no lugar
                target = uniqueTarget(destDir, src.name, src.isDirectory)
            } else if (target.exists()) {
                when {
                    onConflict == ConflictChoice.SKIP -> continue
                    onConflict == ConflictChoice.KEEP_BOTH || target.isDirectory != src.isDirectory ->
                        target = uniqueTarget(destDir, src.name, src.isDirectory)
                    else -> Unit // REPLACE: mescla/substitui em copyTree
                }
            }
            // Mover dentro do mesmo volume é instantâneo; entre volumes cai na cópia abaixo.
            if (move && !target.exists() && src.renameTo(target)) continue
            pending += src to target
        }

        val total = pending.sumOf { sizeOf(it.first) }
        var done = 0L
        onProgress(0, total)
        for ((src, target) in pending) {
            val ok = copyTree(src, target, checkCancelled) { bytes ->
                done += bytes
                onProgress(done, total)
            }
            if (!ok || (move && !src.deleteRecursively())) failed += src
        }
        return failed
    }

    /** Exclui definitivamente. Retorna os itens que não puderam ser excluídos. */
    fun delete(files: List<File>, checkCancelled: () -> Unit = {}): List<File> =
        files.filter {
            checkCancelled()
            !it.deleteRecursively()
        }

    private fun sizeOf(file: File): Long =
        file.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun copyTree(
        src: File,
        target: File,
        checkCancelled: () -> Unit,
        onBytes: (Long) -> Unit,
    ): Boolean {
        checkCancelled()
        if (src.isDirectory) {
            if (target.exists() && !target.isDirectory) return false
            if (!target.isDirectory && !target.mkdirs()) return false
            val children = src.listFiles() ?: return false
            var ok = true
            for (child in children) {
                if (!copyTree(child, File(target, child.name), checkCancelled, onBytes)) ok = false
            }
            target.setLastModified(src.lastModified())
            return ok
        }

        if (target.isDirectory) return false
        // Grava em um arquivo temporário e só então troca: uma cópia interrompida
        // nunca deixa o destino pela metade.
        val part = File(target.parentFile, ".${target.name}$PART_SUFFIX")
        var finished = false
        try {
            src.inputStream().use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    while (true) {
                        checkCancelled()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        onBytes(read.toLong())
                    }
                }
            }
            part.setLastModified(src.lastModified())
            finished = part.renameTo(target)
            return finished
        } catch (e: IOException) {
            return false
        } finally {
            if (!finished) part.delete()
        }
    }
}
