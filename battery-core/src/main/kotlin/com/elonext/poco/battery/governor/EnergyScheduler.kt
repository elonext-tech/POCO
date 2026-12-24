package com.elonext.poco.battery.governor

import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.EnergyActivity
import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.core.policy.WorkPriority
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

internal data class SchedulerView(val limits: EnergyLimits, val phase: ChargePhase, val conditions: PowerConditions, val running: Boolean = true)

/**
 * Segundo plano conforme a energia. Quem espera o carregador não segura quem pode rodar antes; entre os que podem, vale a
 * ordem de chegada. Trabalho pesado fica registrado na proteção de bateria crítica. A fila tem limite e vive só na memória do processo.
 */
public class EnergyScheduler internal constructor(
    private val view: () -> SchedulerView,
    private val scope: CoroutineScope,
    private val capacity: Int = 32,
    private val hooks: Hooks = object : Hooks {},
) {
    /** O que o agendador precisa do controlador. Chamado sempre fora da trava. */
    internal interface Hooks {
        /** Relê a bateria se a última leitura venceu. */
        fun freshen() {}
        /** Mantém a leitura periódica enquanto o trabalho roda; relê na hora. */
        fun begin(activity: EnergyActivity): AutoCloseable = AutoCloseable {}
        /** Pede cancelamento no nível crítico; null = já está crítico. */
        fun protect(id: String, cancel: () -> Unit): AutoCloseable? = AutoCloseable {}
        /** Há fila: nem toda condição que a solta tem aviso do Android. */
        fun waiting() {}
    }

    private class Work(val id: String, val need: EnergyNeed, val heavy: Boolean, val block: suspend () -> Unit) {
        var job: Job? = null
        /** O bloco foi chamado; antes disso, uma interrupção só devolve o trabalho à fila. */
        var began = false
        var interrupted = false
        var cancelled = false
    }

    private val lock = Any()
    private val queue = ArrayDeque<Work>()
    /** Inclui quem já tem a vaga e ainda não começou. */
    private val running = LinkedHashMap<String, Work>()
    private val failed = ArrayDeque<WorkFailure>()
    private val stopped = ArrayDeque<String>()
    private var failureTotal = 0
    private var interruptedTotal = 0
    private var closed = false

    /** Existe fila. Lido pelo controlador sem a trava daqui. */
    @Volatile internal var hasQueue: Boolean = false
        private set

    init { require(capacity >= 1) { "capacity=$capacity" } }

    public val failureCount: Int get() = synchronized(lock) { failureTotal }

    /** Interrompidos no meio, por perder o carregador ou por bateria crítica. Não voltam sozinhos: quem pediu decide se repete. */
    public val interruptedCount: Int get() = synchronized(lock) { interruptedTotal }

    /** Os últimos interrompidos, do mais antigo ao mais novo. */
    public fun interrupted(): List<String> = synchronized(lock) { stopped.toList() }

    public fun submit(id: String, need: EnergyNeed, heavy: Boolean, block: suspend () -> Unit): Scheduling {
        hooks.freshen()
        val work = Work(id, need, heavy, block)
        val result = synchronized(lock) {
            val wait = blocked(work, view()) ?: "Há trabalho igual na frente".takeIf { queue.any { it.need == need && it.heavy == heavy } }
            when {
                closed || !scope.isActive -> Scheduling.Refused("Encerrado")
                id in running || queue.any { it.id == id } -> Scheduling.Refused("Já existe trabalho com este identificador")
                wait == null -> Scheduling.Started.also { running[id] = work }
                queue.size >= capacity -> Scheduling.Refused("Fila de $capacity trabalhos cheia")
                else -> Scheduling.Deferred(wait).also { queue += work; hasQueue = true }
            }
        }
        if (result != Scheduling.Started) return result.also { if (it is Scheduling.Deferred) hooks.waiting() }
        val wait = start(work) ?: return Scheduling.Started
        // Voltou à fila: a vaga que ela ocupava pode servir a quem chegou nesse meio-tempo.
        pump()
        return Scheduling.Deferred(wait)
    }

    /** Retira da fila ou cancela o que está rodando. false = identificador desconhecido. */
    public fun cancel(id: String): Boolean {
        val (queued, active) = synchronized(lock) {
            val removed = queue.removeAll { it.id == id }
            hasQueue = queue.isNotEmpty()
            removed to running[id]?.also { it.cancelled = true; if (it.job == null) running.remove(id) }
        }
        active?.job?.cancel()
        if (queued || active != null) pump()
        return queued || active != null
    }

    public fun pending(): List<String> = synchronized(lock) { queue.map { it.id } }
    public fun running(): List<String> = synchronized(lock) { running.keys.toList() }

    /** Últimas falhas, da mais antiga para a mais nova. */
    public fun failures(): List<WorkFailure> = synchronized(lock) { failed.toList() }

    internal fun changed() {
        val lost = synchronized(lock) { if (charging(view().phase)) emptyList() else running.values.filter { it.need == EnergyNeed.CHARGING } }
        lost.forEach(::interrupt)
        pump()
    }

    internal fun close() {
        val jobs = synchronized(lock) { closed = true; queue.clear(); hasQueue = false; running.values.mapNotNull { it.job } }
        jobs.forEach { it.cancel() }
    }

    private fun charging(phase: ChargePhase) = phase == ChargePhase.CHARGING || phase == ChargePhase.FULL

    private fun interrupt(work: Work) { synchronized(lock) { work.job?.also { work.interrupted = true } }?.cancel() }

    /** Dentro da trava. */
    private fun blocked(work: Work, now: SchedulerView): String? {
        val limits = now.limits
        val others = running.values.filter { it !== work }
        if (!now.running) return "Battery Intelligence parado"
        return now.conditions.backgroundHold ?: when {
            work.need == EnergyNeed.CHARGING && !charging(now.phase) -> "Aguardando o carregador"
            WorkPriority.BACKGROUND !in limits.priorities -> "Segundo plano suspenso no nível ${limits.level}"
            work.heavy && limits.maxHeavy == 0 -> "Trabalho pesado suspenso no nível ${limits.level}"
            others.size >= minOf(limits.maxConcurrency, MAX_PARALLEL) -> "Limite de trabalhos simultâneos"
            work.heavy && others.any { it.heavy } -> "Já há trabalho pesado"
            else -> null
        }
    }

    /**
     * Começa quem já está em [running]. Abrir a atividade relê a bateria, então a condição é conferida de novo; se mudou, o
     * trabalho volta ao começo da fila e o motivo é devolvido.
     */
    private fun start(work: Work): String? {
        val activity = hooks.begin(if (work.heavy) EnergyActivity.HEAVY else EnergyActivity.LIGHT)
        val protection = if (work.heavy) hooks.protect(work.id) { interrupt(work) } else AutoCloseable {}
        var wait: String? = null
        val job = synchronized(lock) {
            when {
                running[work.id] !== work -> null
                closed -> { running.remove(work.id); null }
                else -> {
                    wait = blocked(work, view()) ?: "Trabalho pesado suspenso por bateria crítica".takeIf { protection == null }
                    if (wait != null) { requeue(work); null } else job(work).also { work.job = it }
                }
            }
        }
        if (job == null) {
            protection?.close()
            activity.close()
            if (wait != null) hooks.waiting()
            return wait
        }
        // Vale também para o Job cancelado antes de começar, em que nenhum finally do bloco roda.
        job.invokeOnCompletion {
            val again = synchronized(lock) { finished(work) }
            protection?.close()
            activity.close()
            if (again) hooks.waiting()
            pump()
        }
        job.start()
        return null
    }

    /** Dentro da trava. true = voltou à fila. */
    private fun finished(work: Work): Boolean {
        if (running[work.id] !== work) return false
        if (work.interrupted && !work.began && !work.cancelled && !closed) { requeue(work); return true }
        running.remove(work.id)
        if (work.interrupted && !work.cancelled) {
            interruptedTotal++
            stopped += work.id
            if (stopped.size > MAX_FAILURES) stopped.removeFirst()
        }
        return false
    }

    /** Dentro da trava. */
    private fun requeue(work: Work) {
        running.remove(work.id)
        work.job = null
        work.interrupted = false
        queue.addFirst(work)
        hasQueue = true
    }

    /** O Job nasce parado, para que um cancelamento antes de começar já impeça a execução. */
    private fun job(work: Work): Job = scope.launch(start = CoroutineStart.LAZY) {
        // Depois desta marca uma interrupção conta como trabalho interrompido; antes, o trabalho volta à fila.
        if (!synchronized(lock) { (!work.interrupted && !work.cancelled).also { work.began = it } }) return@launch
        try {
            work.block()
        } catch (error: Throwable) {
            // Já cancelado, o bloco pode responder com qualquer erro: não é falha dele. Com o Job ativo, um cancelamento veio de
            // dentro do bloco, como um prazo vencido: é falha.
            if (!currentCoroutineContext().isActive) return@launch
            synchronized(lock) {
                failureTotal++
                failed += WorkFailure(work.id, error.javaClass.simpleName)
                if (failed.size > MAX_FAILURES) failed.removeFirst()
            }
        }
    }

    private fun pump() {
        while (true) {
            val ready = synchronized(lock) {
                if (!scope.isActive) queue.clear()
                val now = view()
                val next = if (closed) null else queue.firstOrNull { blocked(it, now) == null }
                next?.also { queue.remove(it); running[it.id] = it }
                hasQueue = queue.isNotEmpty()
                next
            } ?: return
            // Um por vez, relendo os limites entre um e outro.
            start(ready)
        }
    }

    private companion object {
        const val MAX_PARALLEL = 2
        const val MAX_FAILURES = 32
    }
}
