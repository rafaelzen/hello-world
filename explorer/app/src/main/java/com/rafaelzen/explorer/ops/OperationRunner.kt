package com.rafaelzen.explorer.ops

import android.content.Context
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Executa uma operação de arquivos por vez, fora do ciclo de vida das telas:
 * ela continua se o usuário sair do app ([OperationService] mantém o processo vivo).
 */
object OperationRunner {
    enum class Kind { COPY, MOVE, DELETE }

    /** [total] == 0 significa progresso indeterminado. */
    data class Progress(val kind: Kind, val done: Long = 0, val total: Long = 0)

    data class Outcome(val kind: Kind, val failed: Int, val cancelled: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _progress = MutableStateFlow<Progress?>(null)
    private val _outcomes = MutableSharedFlow<Outcome>(extraBufferCapacity = 8)
    private var job: Job? = null

    /** null quando não há operação em andamento. */
    val progress = _progress.asStateFlow()
    val outcomes = _outcomes.asSharedFlow()

    /**
     * Inicia [work], que devolve os itens que falharam. Chamar só da thread principal.
     * Retorna false se já houver outra operação em andamento.
     */
    fun start(
        context: Context,
        kind: Kind,
        work: (report: (done: Long, total: Long) -> Unit, checkCancelled: () -> Unit) -> List<File>,
    ): Boolean {
        if (_progress.value != null) return false
        _progress.value = Progress(kind)
        OperationService.start(context)
        job = scope.launch {
            var failed = 0
            var cancelled = false
            try {
                failed = work(
                    { done, total -> _progress.value = Progress(kind, done, total) },
                    { ensureActive() },
                ).size
            } catch (e: CancellationException) {
                cancelled = true
            } catch (e: Exception) {
                failed = 1
            } finally {
                _progress.value = null
                _outcomes.tryEmit(Outcome(kind, failed, cancelled))
            }
        }
        return true
    }

    fun cancel() {
        job?.cancel()
    }
}
