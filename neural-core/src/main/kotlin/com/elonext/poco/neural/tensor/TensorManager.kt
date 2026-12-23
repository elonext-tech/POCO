package com.elonext.poco.neural.tensor

import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import java.nio.ByteBuffer
import java.util.IdentityHashMap

/**
 * Empresta buffers diretos e reaproveita os devolvidos, até [maxPooledBytes] parados. Todo buffer é zerado na devolução:
 * dados de um pedido nunca aparecem em outro. Pode ser usado por várias threads.
 */
public class TensorManager internal constructor(private val maxPooledBytes: Long, private val allocate: (Int) -> ByteBuffer) {
    public constructor(maxPooledBytes: Long) : this(maxPooledBytes, { ByteBuffer.allocateDirect(it) })

    init { require(maxPooledBytes >= 0) { "maxPooledBytes=$maxPooledBytes" } }

    private val pool = HashMap<Int, ArrayDeque<ByteBuffer>>()
    private val inUse = IdentityHashMap<Tensor, ByteBuffer>()
    private var pooled = 0L
    private var used = 0L

    public val pooledBytes: Long get() = synchronized(this) { pooled }
    public val inUseBytes: Long get() = synchronized(this) { used }

    /** Tensor zerado. Falta de memória devolve as reservas e tenta mais uma vez antes de falhar. */
    public fun acquire(spec: TensorSpec): Tensor = synchronized(this) {
        val size = spec.bytes
        if (size <= 0) throw NeuralException(NeuralErrorCode.INPUT_INVALID, "${spec.name}: tamanho inválido")
        val reused = pool[size]?.removeLastOrNull()?.also { pooled -= size }
        val buffer = reused ?: try {
            allocate(size)
        } catch (_: OutOfMemoryError) {
            trim()
            try {
                allocate(size)
            } catch (e: OutOfMemoryError) {
                throw NeuralException(NeuralErrorCode.MEMORY_EXHAUSTED, "${spec.name}: $size bytes", e)
            }
        }
        Tensor(spec, buffer).also {
            inUse[it] = buffer
            used += size
        }
    }

    /** Depois da devolução o tensor não pode mais ser usado. */
    public fun release(tensor: Tensor) {
        synchronized(this) {
            val buffer = inUse.remove(tensor)
                ?: throw NeuralException(NeuralErrorCode.INPUT_INVALID, "${tensor.spec.name}: tensor já devolvido ou de outra origem")
            val size = buffer.capacity()
            used -= size
            buffer.window()
            while (buffer.hasRemaining()) buffer.put(ZEROS, 0, minOf(ZEROS.size, buffer.remaining()))
            buffer.window()
            if (pooled + size <= maxPooledBytes) {
                pool.getOrPut(size) { ArrayDeque() }.addLast(buffer)
                pooled += size
            }
        }
    }

    /** Solta as reservas paradas; os tensores em uso não são afetados. */
    public fun trim() {
        synchronized(this) {
            pool.clear()
            pooled = 0
        }
    }

    /** Recusa quantidade, tipo, dimensões ou quantização diferentes do que o modelo exige. */
    public fun check(expected: List<TensorSpec>, given: List<Tensor>): Unit = checkTensors(expected, given)

    private companion object {
        val ZEROS = ByteArray(8192)
    }
}

internal fun checkTensors(expected: List<TensorSpec>, given: List<Tensor>) {
    fun invalid(detail: String): Nothing = throw NeuralException(NeuralErrorCode.INPUT_INVALID, detail)
    if (expected.size != given.size) invalid("${given.size} tensores, esperados ${expected.size}")
    expected.forEachIndexed { i, want ->
        val have = given[i].spec
        if (have.type != want.type) invalid("${want.name}: tipo ${have.type}, esperado ${want.type}")
        if (have.shape != want.shape) invalid("${want.name}: dimensões ${have.shape}, esperadas ${want.shape}")
        if (have.quantization != want.quantization) invalid("${want.name}: quantização diferente da do modelo")
    }
}
