package com.elonext.poco.instant.runtime

import com.elonext.poco.core.policy.WorkPriority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

public sealed interface Scheduled<out T> {
    public data class Completed<T>(val value: T) : Scheduled<T>
    public data object QueueFull : Scheduled<Nothing>

    /** Interrompido por [PriorityScheduler.cancelAll], não por quem chamou. */
    public data object Interrupted : Scheduled<Nothing>
}

/** Vagas por prioridade, sem thread própria: o trabalho roda na corrotina de quem pede, e parado não custa nada. */
public class PriorityScheduler(private val concurrency: () -> Int, private val queue: () -> Int) {
    private class Entry(val priority: WorkPriority, val order: Long) {
        val turn = CompletableDeferred<Unit>()
        var job: Deferred<*>? = null
        var interrupted = false
    }

    private val lock = Any()
    private val running = HashSet<Entry>()
    private val waiting = ArrayList<Entry>()
    private var order = 0L

    public val active: Int get() = synchronized(lock) { running.size + waiting.size }

    public suspend fun <T> run(priority: WorkPriority, block: suspend () -> T): Scheduled<T> {
        val entry = synchronized(lock) {
            val entry = Entry(priority, order++)
            when {
                running.size < concurrency().coerceAtLeast(1) && waiting.isEmpty() -> { running += entry; entry.turn.complete(Unit) }
                waiting.size >= queue() -> return Scheduled.QueueFull
                else -> waiting += entry
            }
            entry
        }
        try {
            return coroutineScope {
                val job = async { entry.turn.await(); block() }
                synchronized(lock) { entry.job = job; if (entry.interrupted) job.cancel() }
                try {
                    Scheduled.Completed(job.await())
                } catch (e: CancellationException) {
                    if (synchronized(lock) { entry.interrupted }) Scheduled.Interrupted else throw e
                }
            }
        } finally {
            synchronized(lock) {
                running -= entry
                waiting -= entry
                while (waiting.isNotEmpty() && running.size < concurrency().coerceAtLeast(1)) {
                    val next = waiting.minWith(compareBy({ it.priority }, { it.order }))
                    waiting -= next
                    running += next
                    next.turn.complete(Unit)
                }
            }
        }
    }

    /** Interrompe o que roda e o que espera; não passa pela fila. Devolve quantos foram atingidos. */
    public fun cancelAll(): Int = synchronized(lock) {
        val all = running + waiting
        all.forEach { it.interrupted = true; it.job?.cancel() }
        all.size
    }
}
