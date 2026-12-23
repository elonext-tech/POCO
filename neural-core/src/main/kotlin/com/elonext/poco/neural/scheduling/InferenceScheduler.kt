package com.elonext.poco.neural.scheduling

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import java.util.PriorityQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Pedido de interrupção visto pelo trabalho em curso. */
public class CancelToken {
    private var handler: (() -> Unit)? = null
    private var requested = false

    @get:Synchronized
    public val cancelled: Boolean get() = requested

    public fun throwIfCancelled() { if (cancelled) throw CancellationException("Inferência cancelada") }

    /** [action] roda uma vez, na hora se o cancelamento já foi pedido. null remove a ação. */
    public fun onCancel(action: (() -> Unit)?) {
        val now = synchronized(this) { handler = action; requested }
        if (now) action?.invoke()
    }

    internal fun cancel() {
        val action = synchronized(this) { if (requested) return; requested = true; handler }
        action?.invoke()
    }
}

@Serializable
public data class SchedulerStats(
    val running: Int, val queued: Int, val threads: Int,
    /** Parte de [running] que não obedeceu ao cancelamento. Continua contando no limite, porque continua usando o hardware. */
    val unresponsive: Int,
)

/**
 * Fila limitada com prioridade. Cada trabalho ocupa uma thread; o número de trabalhos simultâneos nunca passa de
 * [maxThreads] nem de [limit], que acompanha a política vigente. Um trabalho que ignora o cancelamento ocupa a vaga até
 * parar de fato: com todas as vagas presas, os pedidos seguintes terminam por prazo. As threads terminam quando não há o que fazer.
 */
public class InferenceScheduler(
    private val maxThreads: Int = 3,
    private val queueCapacity: Int = 16,
    private val limit: () -> Int = { maxThreads },
    /** Quanto esperar, depois do cancelamento, até considerar que o trabalho não responde. */
    private val graceMs: Long = 2_000,
    private val keepAliveMs: Long = 5_000,
    /** Manutenção feita quando sobra tempo; devolve em quantos ms deve ser chamada de novo, ou null. */
    private val idle: () -> Long? = { null },
) : AutoCloseable {
    init { require(maxThreads in 1..8 && queueCapacity in 1..1_024 && graceMs >= 0 && keepAliveMs > 0) { "Limites do agendador inválidos" } }

    private class Job(val priority: WorkPriority, val sequence: Long, val work: (CancelToken) -> Any?) {
        val token = CancelToken()
        val result = CompletableDeferred<Result<Any?>>()
        var running = false
        var unresponsive = false
    }

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val queue = PriorityQueue<Job>(compareBy<Job>({ it.priority.ordinal }, { it.sequence }))
    private val workers = HashSet<Thread>()
    private val current = HashSet<Job>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var sequence = 0L
    private var running = 0
    private var waiting = 0
    private var unresponsive = 0
    private var closed = false

    /** Conta os avisos de [refresh]: um que chegue durante a manutenção não pode se perder. */
    private var refreshes = 0L

    public val stats: SchedulerStats get() = lock.withLock { SchedulerStats(running, queue.size, workers.size, unresponsive) }

    /** Lança [NeuralException] com QUEUE_FULL, TIMEOUT ou ENGINE_CLOSED; falhas de [work] chegam como foram lançadas. */
    public suspend fun <T> submit(priority: WorkPriority, timeoutMs: Long, work: (CancelToken) -> T): T {
        require(timeoutMs > 0) { "timeoutMs=$timeoutMs" }
        val job = lock.withLock {
            if (closed) throw NeuralException(NeuralErrorCode.ENGINE_CLOSED, "agendador encerrado")
            if (queue.size >= queueCapacity) throw NeuralException(NeuralErrorCode.QUEUE_FULL, "$queueCapacity pedidos em espera")
            Job(priority, sequence++, work).also {
                queue += it
                // Uma thread já avisada para outro pedido ainda conta em [waiting]; por isso a comparação com a fila.
                if (queue.size > waiting) spawn()
                changed.signalAll()
            }
        }
        val result = try {
            withTimeoutOrNull(timeoutMs) { job.result.await() }
        } catch (e: CancellationException) {
            abandon(job)
            throw e
        }
        if (result == null) {
            abandon(job)
            throw NeuralException(NeuralErrorCode.TIMEOUT, "acima de $timeoutMs ms")
        }
        @Suppress("UNCHECKED_CAST")
        return result.getOrElse {
            // O chamador não cancelou: uma interrupção vinda do backend é falha dele.
            throw when {
                it !is CancellationException -> it
                lock.withLock { closed } -> NeuralException(NeuralErrorCode.ENGINE_CLOSED, "agendador encerrado", it)
                else -> NeuralException(NeuralErrorCode.BACKEND_FAILED, "interrompido pelo backend", it)
            }
        } as T
    }

    private fun abandon(job: Job) {
        val started = lock.withLock { !queue.remove(job) && job.running }
        if (!started) return
        try {
            job.token.cancel()
        } catch (_: RuntimeException) {
            // O backend recusou a interrupção; o prazo abaixo trata o caso.
        }
        scope.launch {
            delay(graceMs)
            lock.withLock {
                if (job.running && !job.unresponsive) {
                    job.unresponsive = true
                    unresponsive++
                }
            }
        }
    }

    /** Avisa que [limit] pode ter mudado. */
    public fun refresh(): Unit = lock.withLock { refreshes++; changed.signalAll() }

    private fun spawn() {
        if (workers.size >= maxThreads) return
        val thread = Thread(::loop, "poco-neural-${sequence}")
        thread.isDaemon = true
        workers += thread
        thread.start()
    }

    private fun loop() {
        try {
            while (true) {
                val job = next() ?: return
                val result = runCatching { job.token.throwIfCancelled(); job.work(job.token) }
                lock.withLock {
                    job.running = false
                    current -= job
                    running--
                    if (job.unresponsive) unresponsive--
                    changed.signalAll()
                }
                job.result.complete(result)
            }
        } finally {
            lock.withLock {
                workers -= Thread.currentThread()
                // Um trabalho pode ter chegado entre a decisão de sair e a saída.
                if (!closed && queue.isNotEmpty() && waiting == 0) spawn()
                changed.signalAll()
            }
        }
    }

    private fun next(): Job? {
        var deadline = System.nanoTime() + keepAliveMs * 1_000_000
        while (true) {
            // Fora do lock: a manutenção usa as travas das sessões.
            val (busy, seen) = lock.withLock { (closed || queue.isNotEmpty()) to refreshes }
            val again = if (busy) null else runCatching(idle).getOrNull()
            lock.withLock {
                if (closed) return null
                if (queue.isNotEmpty() && running < limit().coerceIn(1, maxThreads)) {
                    running++
                    return queue.poll()!!.also { it.running = true; current += it }
                }
                // A manutenção olhou os limites antigos: repete em vez de dormir.
                if (!busy && refreshes != seen) continue
                if (again != null) deadline = System.nanoTime() + keepAliveMs * 1_000_000
                val left = deadline - System.nanoTime()
                if (queue.isEmpty() && again == null && left <= 0) return null
                val wait = if (queue.isNotEmpty()) LIMITED_WAIT_MS * 1_000_000 else (again?.coerceAtLeast(1)?.times(1_000_000) ?: left)
                waiting++
                try { changed.awaitNanos(wait) } finally { waiting-- }
            }
        }
    }

    /** Cancela tudo e espera as threads terminarem. Devolve pelo [stats] quantas não responderam. */
    override fun close() {
        val (jobs, threads) = lock.withLock {
            if (closed) return
            closed = true
            val pending = queue.toList()
            queue.clear()
            changed.signalAll()
            pending.forEach { it.result.complete(Result.failure(NeuralException(NeuralErrorCode.ENGINE_CLOSED, "agendador encerrado"))) }
            current.toList() to workers.filter { it != Thread.currentThread() }
        }
        jobs.forEach { runCatching { it.token.cancel() } }
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(graceMs)
        threads.forEach { it.join(((end - System.nanoTime()) / 1_000_000).coerceAtLeast(1)) }
        scope.cancel()
    }

    private companion object {
        const val LIMITED_WAIT_MS = 50L
    }
}
