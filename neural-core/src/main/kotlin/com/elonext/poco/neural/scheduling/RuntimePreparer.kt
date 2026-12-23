package com.elonext.poco.neural.scheduling

import com.elonext.poco.core.contracts.EngineClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Carrega a biblioteca de cada motor uma única vez, fora das vagas de inferência: o carregamento não pode ser
 * interrompido, e dentro de uma vaga prenderia a única que um aparelho simples tem.
 *
 * O custo é limitado: uma só thread, um carregamento por vez e um por motor. Em troca, um motor cuja
 * biblioteca trava adia o preparo dos outros; a CPU de referência não tem biblioteca e continua atendendo.
 */
internal class RuntimePreparer(
    private val clock: EngineClock,
    private val start: (Runnable) -> Thread = { Thread(it, "poco-neural-runtime").apply { isDaemon = true; start() } },
) : AutoCloseable {
    sealed interface Outcome {
        data object Ready : Outcome
        /** Continua carregando; quem chamou segue por outro motor. */
        data object Loading : Outcome
        class Failed(val cause: Throwable) : Outcome {
            private val told = AtomicBoolean()
            /** true só para o primeiro que perguntar: um carregamento que falhou é um defeito, não um por pedido. */
            fun firstNotice(): Boolean = told.compareAndSet(false, true)
        }
    }

    private class Task(val block: () -> Unit, val startedNs: Long) { val result = CompletableDeferred<Outcome>() }

    private val tasks = HashMap<String, Task>()
    private val queue = ArrayDeque<Pair<String, Task>>()
    private var worker: Thread? = null
    private var closed = false

    /** Carregamento em curso ou na fila; usado no diagnóstico e nos testes. */
    val pending: Int @Synchronized get() = tasks.values.count { !it.result.isCompleted }

    /** true quando preparar não custa nada: quem pergunta pode ficar com a vaga. */
    fun isReady(name: String): Boolean {
        val result = synchronized(this) { tasks[name]?.result } ?: return false
        return result.isCompleted
    }

    /**
     * Espera até [waitMs], contados do primeiro pedido por este motor: os pedidos seguintes não pagam de novo a mesma espera.
     * Uma falha é devolvida a quem esperava e esquecida, para que outro pedido possa tentar.
     */
    suspend fun prepare(name: String, waitMs: Long, block: () -> Unit): Outcome {
        val task = synchronized(this) {
            if (closed) return Outcome.Loading
            tasks[name] ?: Task(block, clock.monotonicNs()).also {
                // Sem memória para a thread, nada fica na fila e quem pediu segue por outro motor.
                try { startWorker(name to it) } catch (e: OutOfMemoryError) { return Outcome.Failed(e) }
                tasks[name] = it
            }
        }
        if (task.result.isCompleted) return task.result.await()
        val left = waitMs - (clock.monotonicNs() - task.startedNs) / 1_000_000
        if (left <= 0) return Outcome.Loading
        return withTimeoutOrNull(left) { task.result.await() } ?: Outcome.Loading
    }

    private fun startWorker(entry: Pair<String, Task>) {
        queue += entry
        if (worker != null) return
        try { worker = start(::work) } catch (e: OutOfMemoryError) { queue -= entry; throw e }
    }

    private fun work() {
        while (true) {
            val (name, task) = synchronized(this) { queue.removeFirstOrNull() ?: run { worker = null; return } }
            val outcome = try {
                task.block()
                Outcome.Ready
            } catch (e: Throwable) {
                synchronized(this) { tasks -= name }
                Outcome.Failed(e)
            }
            task.result.complete(outcome)
        }
    }

    /** O carregamento em curso termina sozinho na thread dele e não deixa nada aberto; os da fila não começam. */
    override fun close() {
        val waiting = synchronized(this) {
            if (closed) return
            closed = true
            queue.clear()
            tasks.values.toList()
        }
        waiting.forEach { it.result.complete(Outcome.Loading) }
    }
}
