package com.elonext.poco.memory.tensor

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
import com.elonext.poco.neural.contracts.ElementType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

public sealed interface TensorResult {
    public class Ready(public val lease: TensorLease) : TensorResult
    public data class Refused(val grant: MemoryGrant.Refused) : TensorResult
}

/** Uso exclusivo de um buffer zerado. Fechar outra vez não tem efeito; não use [data] em outra thread durante o fechamento. */
public class TensorLease internal constructor(buffer: ByteBuffer, private val giveBack: () -> Unit) : AutoCloseable {
    private val view = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
    private val returned = AtomicBoolean()

    /** Little-endian, com exatamente o tamanho pedido. */
    public val data: ByteBuffer
        get() {
            check(!returned.get()) { "Buffer usado depois da devolução" }
            return view
        }

    override fun close() {
        if (returned.compareAndSet(false, true)) giveBack()
    }
}

/**
 * Buffers temporários contados no orçamento único do Smart RAM. O TensorManager do pilar 02 continua dono dos tensores de
 * entrada e saída das inferências dele; use este nos buffers novos (voz, visão, conversão), que precisam de reserva,
 * alinhamento ou liberação sob pressão. Um mesmo buffer nunca deve passar pelos dois.
 */
public class TensorPool(
    private val maxIdleBytes: () -> Long,
    private val broker: MemoryBroker,
    private val allocate: (Int) -> ByteBuffer = { ByteBuffer.allocateDirect(it) },
) : MemoryConsumer, AutoCloseable {
    private data class Key(val bytes: Int, val type: ElementType, val alignment: Int)
    private class Block(val key: Key, val buffer: ByteBuffer, val grant: MemoryGrant.Lease, val reserved: Long, val keep: Boolean) {
        /** Já estava parado na última conferência. */
        var seen = false
    }

    private val lock = Any()

    /** Do devolvido há mais tempo ao mais recente. */
    private val idle = ArrayDeque<Block>()
    private var idleBytes = 0L
    private var ceiling = Long.MAX_VALUE
    private var closed = false

    override val name: String get() = "tensors"
    override val stage: ReleaseStage get() = ReleaseStage.POOL

    /** Só os parados: é o que [release] pode soltar. */
    override fun heldBytes(): Long = synchronized(lock) { idleBytes }

    /**
     * [alignment] em bytes, potência de dois. Até [NATURAL_ALIGNMENT] vale o de qualquer buffer direto; acima disso depende de
     * ByteBuffer.alignedSlice, ausente nos Androids antigos, onde lança [UnsupportedOperationException] em vez de fingir.
     */
    public fun acquire(bytes: Int, type: ElementType, alignment: Int = NATURAL_ALIGNMENT, task: TaskClass = TaskClass.CONVERSATION): TensorResult {
        require(bytes > 0) { "bytes=$bytes" }
        require(alignment in 1..MAX_ALIGNMENT && alignment.countOneBits() == 1) { "alignment=$alignment" }
        val key = Key(bytes, type, alignment)
        val reused = synchronized(lock) {
            if (closed) return TensorResult.Refused(MemoryGrant.Refused(RefusalReason.CLOSED, "Reserva de buffers encerrada"))
            val at = idle.indexOfLast { it.key == key }
            if (at < 0) null else idle.removeAt(at).also { idleBytes -= it.reserved }
        }
        if (reused != null) {
            val no = suspended(task) ?: return ready(reused)
            store(reused)
            return TensorResult.Refused(no)
        }

        val padding = if (alignment > NATURAL_ALIGNMENT) 2L * alignment else 0L
        val request = MemoryRequest("tensor", bytes + padding, task, MemoryKind.TENSOR)
        if (request.bytes > Int.MAX_VALUE) return TensorResult.Refused(MemoryGrant.Refused(RefusalReason.OVER_BUDGET, "Buffer acima de 2 GB"))
        var grant = broker.tryReserve(request)
        if (grant is MemoryGrant.Refused && release(MemoryLevel.UNKNOWN, request.bytes) > 0) grant = broker.tryReserve(request)
        return when (grant) {
            is MemoryGrant.Refused -> TensorResult.Refused(grant)
            is MemoryGrant.Lease -> create(key, request.bytes, grant)
        }
    }

    /** Reaproveitar não gasta memória, mas a tarefa continua sujeita ao nível: uma reserva vazia responde por ela. */
    private fun suspended(task: TaskClass): MemoryGrant.Refused? = when (val probe = broker.tryReserve(MemoryRequest("tensor", 0, task, MemoryKind.TENSOR))) {
        is MemoryGrant.Lease -> { probe.close(); null }
        is MemoryGrant.Refused -> probe.takeIf { it.reason == RefusalReason.TASK_SUSPENDED || it.reason == RefusalReason.CLOSED }
    }

    private fun create(key: Key, reserved: Long, grant: MemoryGrant.Lease): TensorResult {
        var kept = false
        try {
            val buffer = align(allocate(reserved.toInt()), key)
            grant.commit()
            kept = true
            return ready(Block(key, buffer, grant, reserved, keep = grant.request.task != TaskClass.LOCAL_COMMAND))
        } catch (_: OutOfMemoryError) {
            return TensorResult.Refused(MemoryGrant.Refused(RefusalReason.NO_FREE_MEMORY, "${key.bytes} bytes: alocação recusada pelo sistema"))
        } finally {
            if (!kept) grant.close()
        }
    }

    private fun align(raw: ByteBuffer, key: Key): ByteBuffer {
        if (key.alignment <= NATURAL_ALIGNMENT) return raw
        val aligned = try {
            raw.alignedSlice(key.alignment)
        } catch (e: NoSuchMethodError) {
            throw UnsupportedOperationException("Alinhamento de ${key.alignment} bytes indisponível nesta versão do Android", e)
        }
        aligned.window(0, key.bytes)
        return aligned.slice()
    }

    private fun ready(block: Block) = TensorResult.Ready(TensorLease(block.buffer) { giveBack(block) })

    private fun giveBack(block: Block) {
        block.buffer.wipe()
        block.seen = false
        store(block)
    }

    private fun store(block: Block) {
        // A reserva de comando local pode estar fora do orçamento: guardá-la ocuparia a vaga dos próximos comandos.
        val kept = synchronized(lock) {
            (!closed && block.keep).also {
                if (it) {
                    idle.addLast(block)
                    idleBytes += block.reserved
                }
            }
        }
        if (kept) fit() else block.grant.close()
    }

    /** Aplica o teto atual depois de toda mudança, inclusive de quem devolveu enquanto ele baixava. */
    private fun fit() {
        val declared = maxIdleBytes().coerceAtLeast(0)
        drop { idleBytes > minOf(declared, ceiling) || idle.size > MAX_IDLE }
    }

    private fun drop(whileTrue: () -> Boolean): Long {
        val out = ArrayList<Block>()
        synchronized(lock) {
            while (idle.isNotEmpty() && whileTrue()) out += idle.removeFirst().also { idleBytes -= it.reserved }
        }
        out.forEach { it.grant.close() }
        return out.sumOf { it.reserved }
    }

    override fun release(level: MemoryLevel, bytes: Long): Long {
        var left = bytes
        return drop { (left > 0).also { left -= idle.first().reserved } }
    }

    override fun limits(limits: MemoryLimits) {
        synchronized(lock) { ceiling = limits.cacheBytes }
        fit()
    }

    /** Solta o que ficou parado de uma conferência até a seguinte. */
    override fun expire() {
        val out = synchronized(lock) {
            val old = idle.filter { it.seen }
            idle.removeAll(old)
            idleBytes -= old.sumOf { it.reserved }
            idle.forEach { it.seen = true }
            old
        }
        out.forEach { it.grant.close() }
    }

    /** Solta os parados; os emprestados são soltos na devolução. */
    override fun close() {
        synchronized(lock) { closed = true }
        drop { true }
    }

    public companion object {
        /** Garantido por ByteBuffer.allocateDirect na JVM e no Android. */
        public const val NATURAL_ALIGNMENT: Int = 8
        private const val MAX_ALIGNMENT = 4096
        private const val MAX_IDLE = 256
    }
}
