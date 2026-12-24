package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.EnergyActivity
import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.core.policy.WorkPriority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

public sealed interface Scheduling {
    public data object Started : Scheduling
    /** Roda depois, sem novo pedido. */
    public data class Deferred(val reason: String) : Scheduling
    /** Não roda. */
    public data class Refused(val reason: String) : Scheduling
}

/** Trabalho que terminou com erro. Guarda só o tipo: a mensagem pode conter dado da pessoa. */
public data class WorkFailure(val id: String, val type: String)

internal data class SchedulerView(val limits: EnergyLimits, val phase: ChargePhase, val conditions: PowerConditions)

/**
 * Segundo plano conforme a energia. Quem espera o carregador não segura quem pode rodar antes; entre os que podem, vale a
 * ordem de chegada. A fila tem limite e vive só na memória do processo.
 */
public class EnergyScheduler internal constructor(
    private val view: () -> SchedulerView,
    private val scope: CoroutineScope,
    private val capacity: Int = 32,
    /** Relê a bateria se a última leitura venceu. */
    private val freshen: () -> Unit = {},
    /** Mantém a leitura periódica enquanto o trabalho roda. */
    private val begin: (EnergyActivity) -> AutoCloseable = { AutoCloseable {} },
) {
    private class Work(val id: String, val need: EnergyNeed, val heavy: Boolean, val block: suspend () -> Unit) { var job: Job? = null; var lostCharger = false }

    private val lock = Any()
    private val queue = ArrayDeque<Work>()
    private val running = LinkedHashMap<String, Work>()
    private val failed = ArrayDeque<WorkFailure>()
    private var failureTotal = 0
    private var interruptedTotal = 0
    private var closed = false

    init { require(capacity >= 1) { "capacity=$capacity" } }

    public val failureCount: Int get() = synchronized(lock) { failureTotal }

    /** Interrompidos por perder o carregador. Não voltam sozinhos: quem pediu decide se repete. */
    public val interruptedCount: Int get() = synchronized(lock) { interruptedTotal }

    public fun submit(id: String, need: EnergyNeed, heavy: Boolean, block: suspend () -> Unit): Scheduling {
        freshen()
        val work = Work(id, need, heavy, block)
        val result = synchronized(lock) {
            val wait = blocked(work, view()) ?: "Há trabalho igual na frente".takeIf { queue.any { it.need == need && it.heavy == heavy } }
            when {
                closed || !scope.isActive -> Scheduling.Refused("Encerrado")
                id in running || queue.any { it.id == id } -> Scheduling.Refused("Já existe trabalho com este identificador")
                wait == null -> Scheduling.Started.also { prepare(work) }
                queue.size >= capacity -> Scheduling.Refused("Fila de $capacity trabalhos cheia")
                else -> Scheduling.Deferred(wait).also { queue += work }
            }
        }
        if (result == Scheduling.Started) start(work)
        return result
    }

    /** Retira da fila ou cancela o que está rodando. false = identificador desconhecido. */
    public fun cancel(id: String): Boolean {
        val (queued, job) = synchronized(lock) { queue.removeAll { it.id == id } to running[id]?.job }
        job?.cancel()
        if (queued) pump()
        return queued || job != null
    }

    public fun pending(): List<String> = synchronized(lock) { queue.map { it.id } }
    public fun running(): List<String> = synchronized(lock) { running.keys.toList() }

    /** Últimas falhas, da mais antiga para a mais nova. */
    public fun failures(): List<WorkFailure> = synchronized(lock) { failed.toList() }

    internal fun changed() {
        val lost = synchronized(lock) {
            if (charging(view().phase)) emptyList() else running.values.filter { it.need == EnergyNeed.CHARGING && !it.lostCharger }.onEach { it.lostCharger = true; interruptedTotal++ }
        }
        lost.forEach { it.job?.cancel() }
        pump()
    }

    internal fun close() {
        val jobs = synchronized(lock) { closed = true; queue.clear(); running.values.mapNotNull { it.job } }
        jobs.forEach { it.cancel() }
    }

    private fun charging(phase: ChargePhase) = phase == ChargePhase.CHARGING || phase == ChargePhase.FULL

    /** Dentro da trava. */
    private fun blocked(work: Work, now: SchedulerView): String? {
        val limits = now.limits
        return now.conditions.backgroundHold ?: when {
            work.need == EnergyNeed.CHARGING && !charging(now.phase) -> "Aguardando o carregador"
            WorkPriority.BACKGROUND !in limits.priorities -> "Segundo plano suspenso no nível ${limits.level}"
            work.heavy && limits.maxHeavy == 0 -> "Trabalho pesado suspenso no nível ${limits.level}"
            running.size >= minOf(limits.maxConcurrency, MAX_PARALLEL) -> "Limite de trabalhos simultâneos"
            work.heavy && running.values.any { it.heavy } -> "Já há trabalho pesado"
            else -> null
        }
    }

    /** Dentro da trava. O Job nasce parado, para que um cancelamento antes de [start] já impeça a execução. */
    private fun prepare(work: Work) {
        work.job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                work.block()
            } catch (error: Throwable) {
                // Cancelamento com o Job ainda ativo veio de dentro do bloco, como um prazo vencido: é falha.
                if (error is CancellationException && !currentCoroutineContext().isActive) throw error
                synchronized(lock) {
                    failureTotal++
                    failed += WorkFailure(work.id, error.javaClass.simpleName)
                    if (failed.size > MAX_FAILURES) failed.removeFirst()
                }
            }
        }
        running[work.id] = work
    }

    private fun start(work: Work) {
        val job = work.job ?: return
        // Vale também para o Job cancelado antes de começar, em que nenhum finally do bloco roda.
        val activity = begin(if (work.heavy) EnergyActivity.HEAVY else EnergyActivity.LIGHT)
        job.invokeOnCompletion { synchronized(lock) { running.remove(work.id, work) }; activity.close(); pump() }
        job.start()
    }

    private fun pump() {
        val ready = synchronized(lock) {
            if (!scope.isActive) queue.clear()
            val now = view()
            val next = if (closed) null else queue.firstOrNull { blocked(it, now) == null }
            next?.also { queue.remove(it); prepare(it) }
        } ?: return
        start(ready)
        // Um por vez, relendo os limites entre um e outro.
        pump()
    }

    private companion object {
        const val MAX_PARALLEL = 2
        const val MAX_FAILURES = 32
    }
}
