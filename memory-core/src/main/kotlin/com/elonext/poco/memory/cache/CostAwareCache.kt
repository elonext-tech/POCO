package com.elonext.poco.memory.cache

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.contracts.MemoryConsumer
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.ReleaseStage
import com.elonext.poco.memory.contracts.TaskClass
import java.util.concurrent.atomic.AtomicBoolean

/** Impede o descarte de [value] até o fechamento; fechar outra vez não tem efeito. */
public class Pinned<out V> internal constructor(public val value: V, private val unpin: () -> Unit) : AutoCloseable {
    private val returned = AtomicBoolean()
    override fun close() {
        if (returned.compareAndSet(false, true)) unpin()
    }
}

/**
 * Cache com teto em bytes e em entradas. Sai primeiro o que custa menos refazer por byte ocupado, pesado pela prioridade e
 * pelo tempo sem acesso; em empate, o acessado há mais tempo. [onDropped] recebe, fora das travas, cada valor que sai.
 */
public class CostAwareCache<K : Any, V : Any>(
    override val name: String,
    private val maxBytes: () -> Long,
    private val clock: EngineClock,
    private val broker: MemoryBroker? = null,
    private val maxEntries: Int = 256,
    private val onDropped: (V) -> Unit = {},
) : MemoryConsumer, AutoCloseable {
    private class Entry<K, V>(val key: K, val value: V, val bytes: Long, val cost: Long, val priority: TaskClass, val grant: MemoryGrant.Lease?) {
        var pins = 0
        var doomed = false
        var atNs = 0L
        var order = 0L
    }

    private val lock = Any()
    private val entries = HashMap<K, Entry<K, V>>()
    private var total = 0L
    private var accesses = 0L
    private var ceiling = Long.MAX_VALUE
    private var idleMs = Long.MAX_VALUE
    private var closed = false

    init { require(name.isNotBlank() && name.length <= 80 && maxEntries > 0) { "Cache inválido" } }

    override val stage: ReleaseStage get() = ReleaseStage.CACHE

    /** Tudo o que está guardado, inclusive o que está em uso. */
    public val totalBytes: Long get() = synchronized(lock) { total }
    public val size: Int get() = synchronized(lock) { entries.size }

    /** Só as entradas livres: é o que [release] pode soltar. */
    override fun heldBytes(): Long = synchronized(lock) { entries.values.sumOf { if (it.pins == 0) it.bytes else 0L } }

    /**
     * [cost] é o tempo medido para refazer o valor, em ms. Devolve false, sem guardar, quando não cabe, quando o coordenador
     * recusa ou quando a mesma chave está em uso. Um valor antigo livre sai mesmo na recusa: ele já não é o atual.
     */
    public fun put(key: K, value: V, bytes: Long, cost: Long, priority: TaskClass = TaskClass.CONVERSATION): Boolean {
        require(bytes >= 0 && cost >= 0) { "bytes=$bytes cost=$cost" }
        val declared = maxBytes()
        val gone = ArrayList<Entry<K, V>>()
        val room = synchronized(lock) { !closed && clear(key, gone) && makeRoom(bytes, declared, gone) }
        val renewed = gone.any { it.value === value }
        drop(gone, value)
        if (!room) return false.also { if (renewed) discard(value) }
        val grant = when (val g = broker?.tryReserve(MemoryRequest("cache:$name", bytes, priority, MemoryKind.CACHE))) {
            is MemoryGrant.Refused -> return false.also { if (renewed) discard(value) }
            is MemoryGrant.Lease -> g
            null -> null
        }
        gone.clear()
        // A trava foi solta para falar com o coordenador; o espaço é conferido outra vez antes de entrar.
        val stored = synchronized(lock) {
            val fits = !closed && clear(key, gone) && makeRoom(bytes, declared, gone)
            if (fits) {
                entries[key] = Entry(key, value, bytes, cost, priority, grant).also(::touch)
                total += bytes
            }
            fits
        }
        if (stored) grant?.commit() else grant?.close()
        drop(gone, value.takeIf { stored })
        if (!stored && renewed) discard(value)
        return stored
    }

    /** Retira o valor atual de [key]; false se ele estiver em uso. */
    private fun clear(key: K, gone: MutableList<Entry<K, V>>): Boolean {
        val old = entries[key] ?: return true
        if (old.pins > 0) return false
        gone += take(old)
        return true
    }

    /** Só descarta quando o resultado cabe de fato; do contrário não sacrifica ninguém. */
    private fun makeRoom(bytes: Long, declared: Long, gone: MutableList<Entry<K, V>>): Boolean {
        val limit = minOf(declared, ceiling)
        val pinned = entries.values.filter { it.pins > 0 }
        if (bytes > limit - pinned.sumOf { it.bytes } || pinned.size >= maxEntries) return false
        while (total > limit - bytes || entries.size >= maxEntries) gone += take(worst()!!)
        return true
    }

    private fun take(entry: Entry<K, V>): Entry<K, V> {
        entries.remove(entry.key)
        total -= entry.bytes
        return entry
    }

    /** Solta o que está livre e sem acesso há mais tempo que o prazo de ociosidade do nível. */
    override fun expire() {
        val now = clock.monotonicNs()
        drop(synchronized(lock) { entries.values.filter { it.pins == 0 && (now - it.atNs) / 1_000_000 >= idleMs }.map(::take) })
    }

    /** Outra thread pode ter guardado o mesmo objeto nesse meio-tempo: aí ele continua em uso. Regravar o mesmo objeto em paralelo pode descartá-lo mais de uma vez; não faça isso com recurso nativo. */
    private fun discard(value: V) {
        if (synchronized(lock) { entries.values.none { it.value === value } }) onDropped(value)
    }

    private fun touch(entry: Entry<K, V>) {
        entry.atNs = clock.monotonicNs()
        entry.order = ++accesses
    }

    private fun worst(): Entry<K, V>? {
        val now = clock.monotonicNs()
        return entries.values.filter { it.pins == 0 }.minWithOrNull(compareBy<Entry<K, V>> { worth(it, now) }.thenBy { it.order })
    }

    private fun worth(e: Entry<K, V>, now: Long): Double {
        val weight = TaskClass.entries.size - e.priority.ordinal
        val idleSeconds = (now - e.atNs).coerceAtLeast(0) / 1e9
        return weight * (1.0 + e.cost) / (1.0 + e.bytes / 1024.0) / (1.0 + idleSeconds)
    }

    /** [keeping] acabou de ser guardado de novo: a reserva antiga volta, mas o valor não é descartado. */
    private fun drop(gone: List<Entry<K, V>>, keeping: V? = null) {
        var failure: Throwable? = null
        gone.forEach {
            try {
                if (it.value !== keeping) onDropped(it.value)
            } catch (e: Throwable) {
                failure = failure ?: e
            }
            it.grant?.close()
        }
        // Só depois de devolver todas as reservas.
        failure?.let { throw it }
    }

    public operator fun get(key: K): V? = synchronized(lock) { live(key)?.also(::touch)?.value }

    public fun pin(key: K): Pinned<V>? = synchronized(lock) {
        val entry = live(key) ?: return null
        touch(entry)
        entry.pins++
        Pinned(entry.value) { unpin(entry) }
    }

    private fun live(key: K) = entries[key]?.takeIf { !it.doomed }

    private fun unpin(entry: Entry<K, V>) {
        val gone = synchronized(lock) {
            entry.pins--
            touch(entry)
            if (entry.pins == 0 && (entry.doomed || closed)) listOf(take(entry)) else emptyList()
        }
        drop(gone)
        fit()
    }

    /** Uma entrada em uso deixa de ser servida já e sai quando for solta. Devolve false se a chave não existia. */
    public fun remove(key: K): Boolean {
        val gone = synchronized(lock) {
            val entry = live(key) ?: return false
            entry.doomed = true
            if (entry.pins == 0) listOf(take(entry)) else emptyList()
        }
        drop(gone)
        return true
    }

    private fun fit() {
        val declared = maxBytes().coerceAtLeast(0)
        evictWhile { total > minOf(declared, ceiling) }
    }

    private fun evictWhile(condition: (freed: Long) -> Boolean): Long {
        val gone = ArrayList<Entry<K, V>>()
        var freed = 0L
        synchronized(lock) {
            while (condition(freed)) {
                val next = worst() ?: break
                gone += take(next)
                freed += next.bytes
            }
        }
        drop(gone)
        return freed
    }

    override fun release(level: MemoryLevel, bytes: Long): Long = evictWhile { it < bytes }

    override fun limits(limits: MemoryLimits) {
        synchronized(lock) { ceiling = limits.cacheBytes; idleMs = limits.idleModelMs }
        fit()
    }

    override fun close() {
        synchronized(lock) { closed = true }
        evictWhile { true }
    }
}
