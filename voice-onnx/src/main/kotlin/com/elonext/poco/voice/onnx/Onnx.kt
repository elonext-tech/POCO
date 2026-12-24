package com.elonext.poco.voice.onnx

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.nio.file.Path

/** Como o ONNX Runtime usa o processador. Quem decide [threads] é o governador de recursos. */
public data class OnnxTuning(
    val threads: Int = 2,
    /** Mantém os núcleos girando à espera de trabalho: um pouco mais rápido, bem mais gasto de bateria. */
    val spinning: Boolean = false,
    /**
     * Não faz a cópia dos pesos reorganizada para o processador. Com os pesos em arquivo separado, eles ficam mapeados do disco e o Android
     * pode recolhê-los; custa um pouco de velocidade.
     */
    val compact: Boolean = false,
) {
    init { require(threads in 1..16) { "threads=$threads" } }
}

/** Uma sessão do ONNX Runtime. Fechar interrompe a execução em curso, espera ela sair e libera a memória nativa. */
internal class OnnxModel(file: Path, tuning: OnnxTuning) : AutoCloseable {
    // As versões 1.30 a 1.32 enviam estatísticas de uso à Microsoft no Android. A versão fixada não tem isso; o desligamento fica por garantia.
    private val environment = OrtEnvironment.getEnvironment().also { it.setTelemetry(false) }
    private val lock = Any()
    private val options = Any()
    private val session: OrtSession
    private val stop = OrtSession.RunOptions()
    private var released = false

    @Volatile private var closed = false

    init {
        session = try {
            OrtSession.SessionOptions().use {
                it.setIntraOpNumThreads(tuning.threads)
                it.setInterOpNumThreads(1)
                it.addConfigEntry("session.intra_op.allow_spinning", if (tuning.spinning) "1" else "0")
                if (tuning.compact) it.addConfigEntry("session.disable_prepacking", "1")
                environment.createSession(file.toString(), it)
            }
        } catch (e: Throwable) {
            stop.close()
            throw e
        }
    }

    val metadata: Map<String, String> = session.metadata.customMetadata
    val inputs: Map<String, TensorInfo> = session.inputInfo.mapValues { it.value.info as TensorInfo }
    val outputs: List<String> = session.outputNames.toList()

    fun number(key: String): Int = metadata[key]?.trim()?.toIntOrNull() ?: error("Modelo sem o metadado $key")

    /** O dono do resultado é quem chama. As entradas continuam sendo de quem as criou. */
    fun run(feed: Map<String, OnnxTensor>): OrtSession.Result = synchronized(lock) {
        check(!closed) { "Modelo fechado" }
        session.run(feed, stop)
    }

    /** Faz a execução em curso falhar logo; [rearm] volta a permitir. */
    fun interrupt() { synchronized(options) { if (!closed) stop.setTerminate(true) } }
    fun rearm() { synchronized(options) { if (!closed) stop.setTerminate(false) } }

    fun floats(values: FloatArray, vararg shape: Long): OnnxTensor = OnnxTensor.createTensor(environment, FloatBuffer.wrap(values), shape)
    fun longs(values: LongArray, vararg shape: Long): OnnxTensor = OnnxTensor.createTensor(environment, LongBuffer.wrap(values), shape)
    fun ints(values: IntArray, vararg shape: Long): OnnxTensor = OnnxTensor.createTensor(environment, IntBuffer.wrap(values), shape)

    /** Tensor de zeros com a forma da entrada [name]; toda dimensão livre vale 1. */
    fun zeros(name: String): OnnxTensor {
        val info = inputs.getValue(name)
        val shape = LongArray(info.shape.size) { if (info.shape[it] < 0) 1 else info.shape[it] }
        val count = shape.fold(1L) { a, b -> Math.multiplyExact(a, b) }
        val bytes = Math.toIntExact(Math.multiplyExact(count, info.type.size.toLong()))
        return OnnxTensor.createTensor(environment, ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()), shape, info.type)
    }

    override fun close() {
        // Só pede a parada; quem libera espera a execução sair, senão a memória some com ela rodando.
        synchronized(options) { if (!closed) { closed = true; stop.setTerminate(true) } }
        synchronized(lock) {
            if (released) return
            released = true
            session.close()
            stop.close()
        }
    }
}

internal fun OrtSession.Result.tensor(name: String): OnnxTensor = get(name).get() as OnnxTensor

internal fun OnnxTensor.floatArray(): FloatArray { val b = floatBuffer; return FloatArray(b.remaining()).also { b.get(it) } }

/** Abre vários recursos em ordem; se um falhar, fecha os anteriores. */
internal class Opening {
    private val open = ArrayList<AutoCloseable>()
    fun <T : AutoCloseable> add(item: T): T { open += item; return item }
    fun undo() { open.asReversed().forEach { runCatching { it.close() } } }
}

internal inline fun <T> opening(block: Opening.() -> T): T {
    val o = Opening()
    return try { o.block() } catch (e: Throwable) { o.undo(); throw e }
}
