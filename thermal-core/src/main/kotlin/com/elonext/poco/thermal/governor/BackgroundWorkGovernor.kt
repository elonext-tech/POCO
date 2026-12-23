package com.elonext.poco.thermal.governor

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.thermal.contracts.ThermalLimits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

public sealed interface Deferral {
    public data object Started : Deferral
    /** Roda depois, sem novo pedido, quando o nível permitir. */
    public data class Deferred(val reason: String) : Deferral
    /** Não roda. */
    public data class Refused(val reason: String) : Deferral
}

/** Trabalho que terminou com erro. Guarda só o tipo: a mensagem pode conter dado da pessoa. */
public data class BackgroundFailure(val id: String, val type: String)

/**
 * Trabalho de segundo plano. O que o nível não permite entra em uma fila com limite e volta em ordem, um por vez. Enquanto houver
 * fila, pedidos novos vão para o fim dela.
 */
public class BackgroundWorkGovernor(limits: () -> ThermalLimits, private val scope: CoroutineScope, private val capacity: Int = 32) {
    private class Work(val id: String, val heavy: Boolean, val block: suspend () -> Unit) {
        var resumed = false
        var job: Job? = null
    }

    private val gate = LimitsGate(limits)
    private val queue = ArrayDeque<Work>()
    private val running = mutableMapOf<String, Work>()
    private val failed = ArrayDeque<BackgroundFailure>()
    private var failures = 0
    private var closed = false

    init { require(capacity >= 1) { "capacity=$capacity" } }

    /** Total de falhas desde a criação; [failures] guarda só as últimas. */
    public val failureCount: Int get() = gate.locked { failures }

    public fun submit(id: String, heavy: Boolean, block: suspend () -> Unit): Deferral {
        val work = Work(id, heavy, block)
        val result = gate.decide { limits ->
            val wait = if (queue.isNotEmpty()) "Há trabalho adiado na frente" else blocked(work, limits)
            when {
                closed || !scope.isActive -> Deferral.Refused("Encerrado")
                id in running || queue.any { it.id == id } -> Deferral.Refused("Já existe trabalho com este identificador")
                wait == null -> Deferral.Started.also { prepare(work) }
                queue.size >= capacity -> Deferral.Refused("Fila de $capacity trabalhos cheia")
                else -> Deferral.Deferred(wait).also { queue += work }
            }
        }
        if (result == Deferral.Started) start(work)
        return result
    }

    /** Retira da fila ou cancela o que está rodando. false = identificador desconhecido. */
    public fun cancel(id: String): Boolean {
        val (queued, job) = gate.locked { queue.removeAll { it.id == id } to running[id]?.job }
        job?.cancel()
        // O retirado podia ser o que segurava a fila.
        if (queued) pump()
        return queued || job != null
    }

    /** Adiados, na ordem em que voltarão. */
    public fun pending(): List<String> = gate.locked { queue.map { it.id } }

    /** Últimas falhas, da mais antiga para a mais nova. */
    public fun failures(): List<BackgroundFailure> = gate.locked { failed.toList() }

    public fun limitsChanged() {
        gate.changed()
        pump()
    }

    /** Cancela tudo, inclusive o que está rodando, e recusa novos pedidos. */
    public fun close() {
        val jobs = gate.locked {
            closed = true
            queue.clear()
            running.values.mapNotNull { it.job }
        }
        jobs.forEach { it.cancel() }
    }

    private fun blocked(work: Work, limits: ThermalLimits): String? = when {
        WorkPriority.BACKGROUND !in limits.priorities -> "Segundo plano suspenso no nível ${limits.risk}"
        work.heavy && limits.maxHeavy == 0 -> "Trabalho pesado suspenso no nível ${limits.risk}"
        running.size >= limits.maxConcurrency -> "Limite de ${limits.maxConcurrency} trabalhos simultâneos"
        work.heavy && running.values.count { it.heavy } >= limits.maxHeavy -> "Limite de ${limits.maxHeavy} trabalhos pesados"
        else -> null
    }

    /** Dentro da trava. O Job nasce parado, para que um cancelamento antes de [start] já impeça a execução. */
    private fun prepare(work: Work) {
        work.job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                work.block()
            } catch (error: Throwable) {
                // Cancelamento com o Job ainda ativo veio de dentro do bloco, como um prazo vencido: é falha.
                if (error is CancellationException && !currentCoroutineContext().isActive) throw error
                gate.locked {
                    failures++
                    failed += BackgroundFailure(work.id, error.javaClass.simpleName)
                    if (failed.size > MAX_FAILURES) failed.removeFirst()
                }
            }
        }
        running[work.id] = work
    }

    private fun start(work: Work) {
        val job = work.job ?: return
        // Vale também para o Job cancelado antes de começar, em que nenhum finally do bloco roda.
        job.invokeOnCompletion {
            gate.locked { running.remove(work.id) }
            pump()
        }
        job.start()
    }

    private fun pump() {
        val next = gate.decide { limits ->
            if (!scope.isActive) queue.clear()
            val head = queue.firstOrNull()
            if (closed || head == null || running.values.any { it.resumed } || blocked(head, limits) != null) emptyList() else {
                queue.removeFirst()
                head.resumed = true
                prepare(head)
                listOf(head)
            }
        }
        next.forEach(::start)
    }

    private companion object {
        const val MAX_FAILURES = 32
    }
}
