package com.elonext.poco.neural.session

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.scheduling.CancelToken
import kotlinx.serialization.Serializable
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Serializable
public data class SessionStats(val open: Int, val busy: Int, val memoryMb: Int, val opened: Long, val reused: Long, val closed: Long)

/**
 * Uma sessão por modelo e backend. Quem chega durante a abertura ou o uso espera a mesma sessão em vez de abrir outra.
 * Uma sessão em uso nunca é fechada: ela é marcada e fechada na devolução.
 */
public class SessionManager(
    private val memoryLimitMb: () -> Int,
    private val idleMs: Long = 30_000,
    private val clock: EngineClock = EngineClock.System,
    /** Chamado, fora das travas, quando uma sessão nova abre: enquanto ela existir, o modelo está em memória. */
    private val onOpened: (LoadedModel) -> Unit = {},
    /** Chamado, fora das travas, quando não resta sessão do modelo. */
    private val onUnused: (modelId: String) -> Unit = {},
) : AutoCloseable {
    private data class Key(val modelId: String, val sha256: String, val engine: String)

    private class Slot(val key: Key, val threads: Int, val memoryMb: Int) {
        var session: InferenceSession? = null
        var busy = true
        var doomed = false
        var lastUsedNs = 0L
        private val gate = Any()
        private var ended = false

        /** Um cancelamento que chega depois do fechamento não toca na sessão, que pode ser nativa. */
        fun cancel() { synchronized(gate) { if (!ended) session?.cancel() } }
        fun end() { synchronized(gate) { ended = true; session?.close() } }
    }

    /** Direito exclusivo de uso; devolver mais de uma vez é inofensivo. */
    public inner class Lease internal constructor(private val slot: Any, public val session: InferenceSession, public val reused: Boolean) {
        private var returned = false

        /** Interrompe a execução em curso; pode vir de outra thread, mesmo atrasado. Quem cancela deve devolver com healthy=false. */
        public fun cancel(): Unit = (slot as Slot).cancel()

        /** Use healthy=false depois de falha, tempo esgotado ou cancelamento: a sessão é descartada. */
        public fun release(healthy: Boolean) {
            synchronized(this) { if (returned) return; returned = true }
            giveBack(slot as Slot, healthy)
        }
    }

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()
    private val slots = LinkedHashMap<Key, Slot>()
    private var opened = 0L
    private var reused = 0L
    private var closedCount = 0L
    private var closed = false

    public val stats: SessionStats
        get() = lock.withLock { SessionStats(slots.size, slots.values.count { it.busy }, used(), opened, reused, closedCount) }

    /** Modelos com sessão aberta ou abrindo. */
    public val modelIds: Set<String> get() = lock.withLock { slots.keys.mapTo(mutableSetOf()) { it.modelId } }

    private fun used() = slots.values.sumOf { it.memoryMb }

    public fun acquire(model: LoadedModel, backend: InferenceBackend, options: SessionOptions, token: CancelToken = CancelToken()): Lease {
        val key = Key(model.manifest.id, model.manifest.sha256, backend.name)
        val evicted = mutableListOf<Slot>()
        var fresh = false
        val slot = try {
            lock.withLock {
                while (true) {
                    token.throwIfCancelled()
                    if (closed) throw NeuralException(NeuralErrorCode.ENGINE_CLOSED, "sessões encerradas")
                    val found = slots[key]
                    if (found == null) {
                        makeRoom(model.manifest.memoryMb, evicted)
                        fresh = true
                        return@withLock Slot(key, options.threads, model.manifest.memoryMb).also { slots[key] = it }
                    }
                    if (!found.busy) {
                        if (found.threads <= options.threads && !found.doomed) {
                            found.busy = true
                            reused++
                            return@withLock found
                        }
                        // Aberta com mais threads do que o orçamento atual permite.
                        slots -= key
                        evicted += found
                    } else {
                        changed.awaitNanos(WAIT_NS)
                    }
                }
                @Suppress("UNREACHABLE_CODE") error("inalcançável")
            }
        } finally {
            evicted.forEach(::dispose)
        }
        if (!fresh) return Lease(slot, slot.session!!, reused = true)
        try {
            val session = backend.open(model, options)
            lock.withLock { slot.session = session; opened++ }
            onOpened(model)
            return Lease(slot, session, reused = false)
        } catch (e: Throwable) {
            lock.withLock { slots -= key; changed.signalAll() }
            throw e
        }
    }

    /** Fecha as ociosas mais antigas até caber; nunca toca nas que estão em uso. */
    private fun makeRoom(memoryMb: Int, evicted: MutableList<Slot>) {
        val limit = memoryLimitMb()
        val idle = slots.values.filter { !it.busy }.sortedBy { it.lastUsedNs }.iterator()
        while (used() + memoryMb > limit && idle.hasNext()) idle.next().let { slots -= it.key; evicted += it }
        if (used() + memoryMb > limit) throw NeuralException(NeuralErrorCode.MODEL_OVER_BUDGET, "$memoryMb MB pedidos, ${limit - used()} MB livres")
    }

    private fun giveBack(slot: Slot, healthy: Boolean) {
        val dispose = lock.withLock {
            slot.busy = false
            slot.lastUsedNs = clock.monotonicNs()
            val discard = !healthy || slot.doomed || closed
            if (discard) slots -= slot.key
            changed.signalAll()
            discard
        }
        if (dispose) dispose(slot)
    }

    private fun dispose(slot: Slot) {
        try {
            slot.end()
        } catch (_: Exception) {
            // Fechar é a última operação da sessão; não há o que recuperar.
        }
        val unused = lock.withLock { closedCount++; slots.keys.none { it.modelId == slot.key.modelId } }
        if (unused) onUnused(slot.key.modelId)
    }

    private fun closeWhere(predicate: (Slot) -> Boolean) {
        val free = lock.withLock {
            val chosen = slots.values.filter(predicate)
            chosen.filter { it.busy }.forEach { it.doomed = true }
            chosen.filter { !it.busy }.onEach { slots -= it.key }.also { changed.signalAll() }
        }
        free.forEach(::dispose)
    }

    /** O orçamento encolheu: fecha as ociosas mais antigas até caber. */
    private fun fit() {
        val evicted = mutableListOf<Slot>()
        lock.withLock {
            val limit = memoryLimitMb()
            val idle = slots.values.filter { !it.busy }.sortedBy { it.lastUsedNs }.iterator()
            while (used() > limit && idle.hasNext()) idle.next().let { slots -= it.key; evicted += it }
        }
        evicted.forEach(::dispose)
    }

    /** Fecha as ociosas que não cabem mais no orçamento ou paradas há mais de [idleMs]. Devolve em quantos ms a próxima vence, ou null quando não há sessão ociosa. */
    public fun releaseIdle(): Long? {
        fit()
        val now = clock.monotonicNs()
        closeWhere { !it.busy && now - it.lastUsedNs >= idleMs * 1_000_000 }
        return lock.withLock {
            slots.values.filter { !it.busy }.minOfOrNull { idleMs - (now - it.lastUsedNs) / 1_000_000 }?.coerceAtLeast(1)
        }
    }

    /** Descarrega um modelo; uma execução em curso termina antes. */
    public fun unload(modelId: String): Unit = closeWhere { it.key.modelId == modelId }

    /** Pressão de memória: fecha tudo o que não está em uso. */
    public fun trim(): Unit = closeWhere { !it.busy }

    override fun close() {
        lock.withLock { closed = true }
        closeWhere { true }
    }

    private companion object { const val WAIT_NS = 20_000_000L }
}
