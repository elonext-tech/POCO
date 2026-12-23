package com.elonext.poco.memory.model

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
import com.elonext.poco.memory.tensor.wipe
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** A sessão faz parte da chave: o cache de uma nunca é encontrado por outra. */
public data class KvKey(val sessionId: String, val modelId: String, val modelVersion: String, val configuration: String) {
    init { require(sessionId.isNotBlank() && modelId.isNotBlank() && modelVersion.isNotBlank()) { "Chave de cache incompleta" } }
}

/** Dimensões de chaves e valores. [bytesPerValue] é o do cache sem quantização. */
public data class KvShape(val layers: Int, val heads: Int, val headDim: Int, val bytesPerValue: Int) {
    init { require(layers in 1..1024 && heads in 1..1024 && headDim in 1..8192 && bytesPerValue in 1..8) { "Dimensões inválidas" } }

    /** Bytes de uma camada para [tokens] posições: chaves e valores, arredondado para cima. */
    public fun layerBytes(tokens: Int, quantization: KvQuantization = KvQuantization.NONE): Long =
        (2L * heads * headDim * tokens * (quantization.bits ?: (bytesPerValue * 8)) + 7) / 8

    public fun bytes(tokens: Int, quantization: KvQuantization = KvQuantization.NONE): Long = layers * layerBytes(tokens, quantization)
}

/** Só o motor sabe ler um cache quantizado; a conta não inclui escalas e pontos zero, que ficam com ele. */
public enum class KvQuantization(internal val bits: Int?) { NONE(null), INT8(8), INT4(4) }

public enum class KvRefusal { CONTEXT, BYTES, MEMORY, UNPROVEN_QUANTIZATION, IN_USE, CLOSED }

public sealed interface KvResult {
    /** [reusedTokens]: posições iniciais já calculadas para exatamente este começo de texto. */
    public class Ready(public val lease: KvLease, public val reusedTokens: Int) : KvResult
    public data class Refused(val reason: KvRefusal, val detail: String) : KvResult
}

/** Uso exclusivo do cache de uma sessão. O motor não pode tocar nos buffers depois de [close] ou [discard]. */
public class KvLease internal constructor(private val manager: KvCacheManager, private val cache: KvCacheManager.Cache) : AutoCloseable {
    private var returned = false

    public val capacityTokens: Int get() = cache.capacity
    public val bytes: Long get() = cache.bytes

    /** Um buffer direto por camada, com chaves e valores. A disposição interna é do motor. */
    public val buffers: List<ByteBuffer> get() = open { cache.buffers.map { it.duplicate().order(ByteOrder.LITTLE_ENDIAN) } }

    /** Posições já preenchidas. */
    public val tokens: Int get() = open { cache.count }

    /** Declara as posições que o motor acabou de preencher. Só o que foi declarado pode ser reaproveitado depois. */
    public fun append(tokens: IntArray): Unit = open { cache.append(tokens) }

    /** Guarda o cache para a mesma sessão continuar; ele é apagado quando sair da memória. Sem nada declarado, apaga já. */
    override fun close(): Unit = end(false)

    /** Apaga e devolve a memória já. */
    public fun discard(): Unit = end(true)

    private fun end(wipe: Boolean) {
        synchronized(this) { if (returned) return; returned = true }
        manager.giveBack(cache, wipe)
    }

    private inline fun <R> open(block: () -> R): R = synchronized(this) {
        check(!returned) { "Cache usado depois da devolução" }
        block()
    }
}

/**
 * Um cache por sessão, modelo, versão e configuração, só em memória: nunca é gravado nem serve de memória do usuário.
 * [provenQuantization] são os formatos que o motor em uso comprovou; vazio recusa qualquer quantização.
 */
public class KvCacheManager(
    private val broker: MemoryBroker,
    private val maxContextTokens: Int,
    private val maxBytes: () -> Long,
    private val timeoutMs: Long = 2_000,
    private val provenQuantization: Set<KvQuantization> = emptySet(),
    private val clock: EngineClock = EngineClock.System,
    private val allocate: (Int) -> ByteBuffer = { ByteBuffer.allocateDirect(it) },
) : MemoryConsumer, AutoCloseable {
    internal class Cache(
        val key: KvKey, val shape: KvShape, val quantization: KvQuantization, val capacity: Int, val bytes: Long,
        val grant: MemoryGrant.Lease, val buffers: List<ByteBuffer>,
    ) {
        var busy = true
        var doomed = false
        var lastUse = 0L
        var idleSinceNs = 0L
        var count = 0
        private var tokens = IntArray(0)

        fun append(more: IntArray) {
            require(more.size <= capacity - count) { "${count + more.size} posições, capacidade de $capacity" }
            if (tokens.size < count + more.size) {
                val old = tokens
                tokens = old.copyOf(minOf(capacity, maxOf(count + more.size, old.size * 2)))
                old.fill(0)
            }
            more.copyInto(tokens, count)
            count += more.size
        }

        fun commonPrefix(prompt: IntArray): Int {
            var n = 0
            while (n < count && n < prompt.size && tokens[n] == prompt[n]) n++
            return n
        }

        fun dispose() {
            buffers.forEach { it.wipe() }
            tokens.fill(0)
            grant.close()
        }
    }

    private class Opening(val key: KvKey, val bytes: Long) { var doomed = false }

    private val lock = Any()
    private val caches = LinkedHashMap<KvKey, Cache>()
    private val opening = LinkedHashMap<KvKey, Opening>()
    private var uses = 0L
    private var closed = false
    @Volatile private var contextPercent = 100
    @Volatile private var idleMs = Long.MAX_VALUE

    init { require(maxContextTokens > 0 && timeoutMs >= 0) { "Limites inválidos" } }

    override val name: String get() = "kv-cache"
    override val stage: ReleaseStage get() = ReleaseStage.CACHE

    /** Só os ociosos: é o que [release] pode soltar. */
    override fun heldBytes(): Long = synchronized(lock) { caches.values.sumOf { if (it.busy) 0L else it.bytes } }

    /**
     * Capacidade de até [maxTokens], reduzida ao contexto que o nível atual permite; veja [KvLease.capacityTokens]. O começo
     * comum entre [prompt] e o que a mesma sessão já calculou é reaproveitado; o resto precisa ser calculado e declarado.
     */
    public suspend fun open(
        key: KvKey,
        shape: KvShape,
        prompt: IntArray,
        maxTokens: Int,
        task: TaskClass = TaskClass.CONVERSATION,
        quantization: KvQuantization = KvQuantization.NONE,
    ): KvResult {
        require(maxTokens > 0) { "maxTokens=$maxTokens" }
        if (quantization != KvQuantization.NONE && quantization !in provenQuantization) {
            return KvResult.Refused(KvRefusal.UNPROVEN_QUANTIZATION, "$quantization sem suporte comprovado pelo motor")
        }
        val capacity = minOf(maxTokens.toLong(), (maxContextTokens.toLong() * contextPercent / 100).coerceAtLeast(1)).toInt()
        val layer = shape.layerBytes(capacity, quantization)
        val bytes = shape.bytes(capacity, quantization)
        val limit = maxBytes()
        val evicted = ArrayList<Cache>()
        val mine = Opening(key, bytes)
        val refused = synchronized(lock) {
            val old = caches[key]
            if (closed) return KvResult.Refused(KvRefusal.CLOSED, "Caches encerrados")
            if (old?.busy == true || key in opening) return KvResult.Refused(KvRefusal.IN_USE, "A sessão já está usando este cache")
            if (old != null && old.shape == shape && old.quantization == quantization && old.capacity >= maxOf(capacity, prompt.size)) {
                val reused = old.commonPrefix(prompt)
                if (reused > 0) {
                    old.count = reused
                    old.busy = true
                    old.lastUse = ++uses
                    return KvResult.Ready(KvLease(this, old), reused)
                }
            }
            when {
                prompt.size > capacity -> KvResult.Refused(KvRefusal.CONTEXT, "${prompt.size} posições, permitidas $capacity")
                layer > Int.MAX_VALUE -> KvResult.Refused(KvRefusal.BYTES, "Camada acima de 2 GB")
                bytes > limit - pinnedBytes() -> KvResult.Refused(KvRefusal.BYTES, "$bytes bytes, limite de $limit")
                else -> {
                    if (old != null) evicted += caches.remove(key)!!
                    while (usedBytes() + bytes > limit) evicted += caches.remove(oldestIdle()!!.key)!!
                    opening[key] = mine
                    null
                }
            }
        }
        evicted.forEach { it.dispose() }
        return refused ?: create(mine, shape, quantization, capacity, layer.toInt(), task)
    }

    private fun usedBytes() = caches.values.sumOf { it.bytes } + opening.values.sumOf { it.bytes }
    private fun pinnedBytes() = caches.values.sumOf { if (it.busy) it.bytes else 0L } + opening.values.sumOf { it.bytes }
    private fun oldestIdle() = caches.values.filter { !it.busy }.minByOrNull { it.lastUse }

    private suspend fun create(mine: Opening, shape: KvShape, quantization: KvQuantization, capacity: Int, layer: Int, task: TaskClass): KvResult {
        var grant: MemoryGrant.Lease? = null
        var cache: Cache? = null
        try {
            val request = MemoryRequest("kv-cache:${mine.key.modelId}".take(96), mine.bytes, task, MemoryKind.KV_CACHE)
            var answer = broker.tryReserve(request)
            if (answer is MemoryGrant.Refused) {
                release(MemoryLevel.UNKNOWN, mine.bytes)
                answer = broker.reserve(request, timeoutMs)
            }
            when (answer) {
                is MemoryGrant.Refused -> return KvResult.Refused(KvRefusal.MEMORY, "${answer.reason}: ${answer.detail}")
                is MemoryGrant.Lease -> grant = answer
            }
            currentCoroutineContext().ensureActive()
            val buffers = try {
                List(shape.layers) { allocate(layer) }
            } catch (_: OutOfMemoryError) {
                return KvResult.Refused(KvRefusal.MEMORY, "${mine.bytes} bytes: alocação recusada pelo sistema")
            }
            grant.commit()
            val fresh = Cache(mine.key, shape, quantization, capacity, mine.bytes, grant, buffers)
            synchronized(lock) {
                if (closed || mine.doomed) return KvResult.Refused(KvRefusal.CLOSED, "Sessão encerrada durante a abertura")
                fresh.lastUse = ++uses
                caches[mine.key] = fresh
                cache = fresh
            }
            return KvResult.Ready(KvLease(this, fresh), 0)
        } finally {
            synchronized(lock) { opening.remove(mine.key) }
            if (cache == null) grant?.close()
        }
    }

    internal fun giveBack(cache: Cache, wipe: Boolean) {
        val gone = synchronized(lock) {
            cache.busy = false
            cache.lastUse = ++uses
            cache.idleSinceNs = clock.monotonicNs()
            val gone = wipe || closed || cache.doomed || cache.count == 0
            if (gone) caches.remove(cache.key)
            gone
        }
        if (gone) cache.dispose()
    }

    /** Fim da conversa: apaga os caches da sessão; o que estiver em uso é apagado na devolução. */
    public fun endSession(sessionId: String) {
        val gone = synchronized(lock) {
            opening.values.forEach { if (it.key.sessionId == sessionId) it.doomed = true }
            val ours = caches.values.filter { it.key.sessionId == sessionId }
            ours.forEach { it.doomed = true }
            ours.filter { !it.busy }.onEach { caches.remove(it.key) }
        }
        gone.forEach { it.dispose() }
    }

    override fun release(level: MemoryLevel, bytes: Long): Long {
        val out = ArrayList<Cache>()
        var freed = 0L
        synchronized(lock) {
            while (freed < bytes) {
                val next = oldestIdle() ?: break
                out += caches.remove(next.key)!!
                freed += next.bytes
            }
        }
        out.forEach { it.dispose() }
        return freed
    }

    /** O contexto menor vale para caches novos; os abertos mantêm a capacidade que já têm. */
    override fun limits(limits: MemoryLimits) { contextPercent = limits.contextPercent; idleMs = limits.idleModelMs }

    /** Apaga as sessões paradas há mais tempo que o prazo do nível; a conversa recomeça relendo o contexto. */
    override fun expire() {
        val now = clock.monotonicNs()
        val gone = synchronized(lock) { caches.values.filter { !it.busy && (now - it.idleSinceNs) / 1_000_000 >= idleMs }.onEach { caches.remove(it.key) } }
        gone.forEach { it.dispose() }
    }

    override fun close() {
        synchronized(lock) { closed = true }
        release(MemoryLevel.CRITICAL, Long.MAX_VALUE)
    }
}
