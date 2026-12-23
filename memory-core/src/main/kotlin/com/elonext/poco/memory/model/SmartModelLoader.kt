package com.elonext.poco.memory.model

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.contracts.MemoryConsumer
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.ReleaseStage
import com.elonext.poco.memory.contracts.TaskClass
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext

public sealed interface LoadResult<out T> {
    public class Ready<out T>(public val lease: ModelLease<T>) : LoadResult<T>
    public data class Refused(val grant: MemoryGrant.Refused) : LoadResult<Nothing>
    public data class Failed(val cause: Throwable) : LoadResult<Nothing>
}

/** Uma referência ao modelo. Enquanto existir uma aberta, ele não é descarregado, nem em nível crítico. */
public class ModelLease<out T> internal constructor(private val held: T, private val giveBack: () -> Unit) : AutoCloseable {
    private val returned = AtomicBoolean()

    /** Recusa o uso depois da devolução: o modelo pode já ter sido fechado. */
    public val value: T
        get() {
            check(!returned.get()) { "Modelo usado depois da devolução" }
            return held
        }

    override fun close() {
        if (returned.compareAndSet(false, true)) giveBack()
    }
}

/**
 * Uma carga por modelo, compartilhada por todos os que chegarem. A carga não pertence a quem a iniciou: só é cancelada quando
 * ninguém mais espera. As dependências são carregadas antes e ficam retidas enquanto o modelo estiver em memória.
 *
 * [open] deve fechar o que tiver criado quando lança; o que ele devolve passa a ser fechado aqui, uma única vez. [context] é
 * onde a carga roda (no Android, um despachante fora da thread principal); null usa o de quem iniciou.
 */
public class SmartModelLoader<T : AutoCloseable>(
    private val registry: ModelRegistry,
    private val broker: MemoryBroker,
    private val clock: EngineClock,
    private val timeoutMs: Long,
    private val context: CoroutineContext?,
    private val open: suspend (ModelEntry) -> T,
) : MemoryConsumer, AutoCloseable {
    public constructor(registry: ModelRegistry, broker: MemoryBroker, clock: EngineClock, timeoutMs: Long, open: suspend (ModelEntry) -> T) :
        this(registry, broker, clock, timeoutMs, null, open)

    private enum class Stop { ABANDONED, SUPERSEDED, CLOSED }

    private sealed interface Outcome {
        data object Loaded : Outcome
        data object Retry : Outcome
        data class Refused(val grant: MemoryGrant.Refused) : Outcome
        data class Failed(val cause: Throwable) : Outcome
    }

    /** O que uma carga já adquiriu; fechado na ordem inversa da aquisição. */
    private inner class Parts {
        val dependencies = ArrayList<ModelLease<T>>()
        var grant: MemoryGrant.Lease? = null
        var value: T? = null
        var bytes = 0L

        fun dispose() {
            quietly { value?.close() }
            quietly { grant?.close() }
            dependencies.asReversed().forEach { it.close() }
        }
    }

    private class Load(val task: TaskClass) {
        val done = CompletableDeferred<Outcome>()
        val job = Job()
        var waiters = 1
        var stop: Stop? = null
        var granted = false
        var published = false
    }

    private inner class Slot(val id: String) {
        var load: Load? = null
        var held: Parts? = null
        var closing: CompletableDeferred<Unit>? = null
        var users = 0
        var lastUsedNs = 0L
        var demand = 0.0
        var demandNs = 0L
        var priority = TaskClass.BACKGROUND

        /** Prioridade de quem pediu a troca de uma carga na fila por outra mais importante. */
        var raisedTo: TaskClass? = null
    }

    private val lock = Any()
    private val slots = LinkedHashMap<String, Slot>()
    private var closed = false
    @Volatile private var limits: MemoryLimits? = null
    private val failedCloses = AtomicInteger()

    init { require(timeoutMs >= 0) { "timeoutMs=$timeoutMs" } }

    override val name: String get() = "models"
    override val stage: ReleaseStage get() = ReleaseStage.IDLE_MODEL

    /** Recursos cujo fechamento lançou. A reserva é devolvida mesmo assim, e o fechamento não é repetido. */
    public val closeFailures: Int get() = failedCloses.get()

    /** Só os modelos ociosos: é o que [release] pode soltar. */
    override fun heldBytes(): Long = synchronized(lock) { slots.values.sumOf { if (it.users == 0) it.held?.bytes ?: 0L else 0L } }

    /**
     * Devolva sempre o lease. Se o chamador for envolvido por withTimeout, guarde o lease dentro do próprio bloco: um resultado
     * descartado pelo prazo não tem como ser devolvido por ninguém.
     */
    public suspend fun acquire(id: String, task: TaskClass): LoadResult<T> {
        if (registry.entry(id) == null) return LoadResult.Failed(IllegalArgumentException("Modelo desconhecido: ${id.take(64)}"))
        while (true) {
            currentCoroutineContext().ensureActive()
            var wait: Job? = null
            var superseded: Load? = null
            var started = false
            var load: Load? = null
            val slot = synchronized(lock) {
                if (closed) return LoadResult.Refused(CLOSED)
                val slot = slots.getOrPut(id) { Slot(id) }
                val current = slot.load
                val held = slot.held
                when {
                    slot.closing != null -> wait = slot.closing
                    held != null -> {
                        if (slot.users++ == 0) registry.move(id, ModelState.IN_USE)
                        touch(slot, task)
                        return LoadResult.Ready(lease(slot, held))
                    }
                    current == null -> {
                        registry.move(id, ModelState.QUEUED)
                        load = Load(minOf(task, slot.raisedTo ?: task)).also { slot.load = it }
                        slot.raisedTo = null
                        started = true
                    }
                    current.stop != null -> wait = current.done
                    // Quem é mais importante não espera na fila com a prioridade de quem chegou antes.
                    task < current.task && !current.granted -> {
                        current.stop = Stop.SUPERSEDED
                        slot.raisedTo = task
                        superseded = current
                        wait = current.done
                    }
                    else -> {
                        current.waiters++
                        load = current
                    }
                }
                slot
            }
            superseded?.job?.cancel()
            try {
                wait?.join()
            } catch (e: CancellationException) {
                // Quem pediu a prioridade desistiu; a próxima carga usa a de quem a iniciar.
                if (superseded != null) synchronized(lock) { slot.raisedTo = null }
                throw e
            }
            val mine = load ?: continue
            if (started) start(slot, mine)
            val outcome = try {
                mine.done.await()
            } catch (e: Throwable) {
                leave(slot, mine)
                throw e
            }
            when (outcome) {
                // O uso já foi contado para cada um que esperava, no mesmo instante da publicação.
                Outcome.Loaded -> return LoadResult.Ready(synchronized(lock) { touch(slot, task); lease(slot, slot.held!!) })
                Outcome.Retry -> continue
                is Outcome.Refused -> return LoadResult.Refused(outcome.grant)
                is Outcome.Failed -> return LoadResult.Failed(outcome.cause)
            }
        }
    }

    private fun lease(slot: Slot, held: Parts) = ModelLease(held.value!!) { giveBack(slot) }

    private fun touch(slot: Slot, task: TaskClass) {
        val now = clock.monotonicNs()
        slot.demand = ModelUnloader.decay(slot.demand, (now - slot.demandNs) / 1_000_000) + 1
        slot.demandNs = now
        slot.lastUsedNs = now
        slot.priority = minOf(slot.priority, task)
    }

    /** ATOMIC: uma carga cancelada antes de começar ainda passa pela limpeza e avisa quem espera por ela. */
    @OptIn(DelicateCoroutinesApi::class, ExperimentalCoroutinesApi::class)
    private suspend fun start(slot: Slot, load: Load) {
        val base = context ?: currentCoroutineContext()
        CoroutineScope(base.minusKey(Job) + load.job).launch(start = CoroutineStart.ATOMIC) { run(slot, load) }
    }

    /** Quem esperava desistiu: devolve o uso já contado ou, sendo o último, cancela a carga. */
    private fun leave(slot: Slot, load: Load) {
        val published = synchronized(lock) {
            if (!load.published) {
                load.waiters--
                if (load.waiters > 0 || load.stop != null) return
                load.stop = Stop.ABANDONED
            }
            load.published
        }
        if (published) giveBack(slot) else load.job.cancel()
    }

    private suspend fun run(slot: Slot, load: Load) {
        val parts = Parts()
        var outcome = try {
            attempt(slot, load, parts)
        } catch (e: Throwable) {
            Outcome.Failed(e)
        }
        val published = synchronized(lock) {
            if (outcome == Outcome.Loaded && load.stop == null) {
                slot.held = parts
                slot.users = load.waiters
                slot.priority = load.task
                slot.lastUsedNs = clock.monotonicNs()
                slot.load = null
                load.published = true
                registry.move(slot.id, ModelState.READY)
                registry.move(slot.id, ModelState.IN_USE)
            }
            load.published
        }
        if (!published) {
            // Só depois da limpeza outra carga pode começar: dois exemplares nunca coexistem.
            parts.dispose()
            synchronized(lock) {
                slot.load = null
                registry.move(
                    slot.id,
                    when {
                        load.stop != null -> ModelState.CANCELLED
                        outcome is Outcome.Failed || load.granted -> ModelState.FAILED
                        else -> ModelState.UNLOADED
                    },
                )
                when (load.stop) {
                    Stop.CLOSED -> outcome = Outcome.Refused(CLOSED)
                    null -> Unit
                    else -> outcome = Outcome.Retry
                }
            }
        }
        load.done.complete(outcome)
        load.job.complete()
    }

    private suspend fun attempt(slot: Slot, load: Load, parts: Parts): Outcome {
        val entry = registry.entry(slot.id)!!
        for (id in entry.dependencies) {
            when (val dependency = acquire(id, load.task)) {
                is LoadResult.Ready -> parts.dependencies += dependency.lease
                is LoadResult.Refused -> return Outcome.Refused(dependency.grant)
                is LoadResult.Failed -> return Outcome.Failed(dependency.cause)
            }
        }
        val grant = when (val g = reserve(MemoryRequest("model:${entry.id}", entry.reserveBytes, load.task, MemoryKind.MODEL))) {
            is MemoryGrant.Refused -> return Outcome.Refused(g)
            is MemoryGrant.Lease -> g
        }
        parts.grant = grant
        // Cede a vez antes da parte cara: uma desistência já ocorrida chega aqui antes de abrir.
        yield()
        synchronized(lock) {
            if (load.stop != null) throw CancellationException("Carga interrompida")
            load.granted = true
            registry.move(slot.id, ModelState.LOADING)
        }
        val began = clock.monotonicNs()
        parts.value = open(entry)
        registry.recordLoad(entry.id, ((clock.monotonicNs() - began) / 1_000_000).coerceAtLeast(0))
        currentCoroutineContext().ensureActive()
        parts.bytes = minOf(entry.estimatedBytes, entry.reserveBytes)
        if (parts.bytes < entry.reserveBytes) grant.shrink(parts.bytes)
        grant.commit()
        return Outcome.Loaded
    }

    /** Antes de entrar na fila, abre espaço com os modelos ociosos daqui: ninguém mais os soltaria a tempo. */
    private suspend fun reserve(request: MemoryRequest): MemoryGrant {
        val first = broker.tryReserve(request)
        if (first !is MemoryGrant.Refused) return first
        val now = limits
        if ((first.reason == RefusalReason.OVER_BUDGET || first.reason == RefusalReason.NO_FREE_MEMORY) && (now == null || request.bytes <= now.budgetBytes)) {
            release(now?.level ?: MemoryLevel.UNKNOWN, request.bytes)
        }
        return broker.reserve(request, timeoutMs)
    }

    private fun giveBack(slot: Slot) {
        val evictNow = synchronized(lock) {
            slot.lastUsedNs = clock.monotonicNs()
            if (--slot.users > 0) return
            registry.move(slot.id, ModelState.READY)
            closed || deadlineMs() == 0L
        }
        if (evictNow) evict(slot)
    }

    private fun deadlineMs(): Long = limits?.let { ModelUnloader.deadlineMs(it.idleModelMs, it.level) } ?: DEFAULT_IDLE_MS

    /** Devolve quantos bytes soltou; 0 quando o modelo voltou a ser usado ou já saiu. */
    private fun evict(slot: Slot): Long {
        val done = CompletableDeferred<Unit>()
        val held = synchronized(lock) {
            val held = slot.held
            if (held == null || slot.users > 0) return 0
            registry.move(slot.id, ModelState.EVICTING)
            slot.held = null
            slot.closing = done
            held
        }
        held.dispose()
        synchronized(lock) {
            slot.closing = null
            registry.move(slot.id, ModelState.UNLOADED)
        }
        done.complete(Unit)
        return held.bytes
    }

    private fun idle(): List<IdleModel> = synchronized(lock) {
        val now = clock.monotonicNs()
        slots.values.mapNotNull { s ->
            val held = s.held
            if (held == null || s.users > 0) return@mapNotNull null
            IdleModel(
                s.id, held.bytes, ((now - s.lastUsedNs) / 1_000_000).coerceAtLeast(0), s.priority,
                ModelUnloader.decay(s.demand, (now - s.demandNs) / 1_000_000), registry.entry(s.id)?.measuredLoadMs,
            )
        }
    }

    private fun slot(id: String) = synchronized(lock) { slots[id] }

    override fun release(level: MemoryLevel, bytes: Long): Long {
        var freed = 0L
        // Recalcula a cada saída, porque descarregar um modelo pode deixar ociosas as suas dependências.
        repeat(synchronized(lock) { slots.size }) {
            if (freed >= bytes) return freed
            freed += evict(slot(ModelUnloader.order(idle(), level).firstOrNull() ?: return freed)!!)
        }
        return freed
    }

    override fun limits(limits: MemoryLimits) {
        this.limits = limits
        releaseIdle()
    }

    override fun expire() { releaseIdle() }

    /** Descarrega os vencidos. Devolve em quantos ms o próximo vence, ou null quando não há modelo ocioso. */
    public fun releaseIdle(): Long? {
        val level = limits?.level ?: MemoryLevel.UNKNOWN
        ModelUnloader.expired(idle(), deadlineMs(), level).forEach { evict(slot(it)!!) }
        return idle().minOfOrNull { deadlineMs() - it.idleMs }?.coerceAtLeast(1)
    }

    /** Descarrega um modelo ocioso; devolve false se estiver em uso ou fora da memória. */
    public fun unload(id: String): Boolean = slot(id)?.let { evict(it) > 0 } ?: false

    /** Cancela as cargas e solta os ociosos; os que estão em uso saem na devolução. */
    override fun close() {
        val loads = synchronized(lock) {
            closed = true
            slots.values.mapNotNull { it.load }.onEach { if (it.stop == null) it.stop = Stop.CLOSED }
        }
        loads.forEach { it.job.cancel() }
        synchronized(lock) { slots.values.toList() }.forEach(::evict)
    }

    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (_: Throwable) {
            failedCloses.incrementAndGet()
        }
    }

    private companion object {
        /** Vale só até chegar o primeiro limite; é o mesmo prazo das sessões do pilar 02. */
        const val DEFAULT_IDLE_MS = 30_000L
        val CLOSED = MemoryGrant.Refused(RefusalReason.CLOSED, "Carregador encerrado")
    }
}
