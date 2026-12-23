package com.elonext.poco.neural.android

import android.content.Context
import com.elonext.poco.core.contracts.CrashSentinel
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.Availability
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.Placement
import com.elonext.poco.neural.contracts.PlacementEvidence
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.LiteRtException
import com.google.ai.edge.litert.TensorBuffer
import java.io.File
import java.nio.ByteBuffer

/** O que se usa do CompiledModel; existe para testar as regras sem driver. */
internal interface CompiledHandle : AutoCloseable {
    /** Todos os operadores em GPU ou NPU, segundo o runtime. */
    val nonCpuFullyAccelerated: Boolean
    fun run(input: ByteBuffer, output: ByteBuffer)
}

/** Motor comum a GPU e NPU: mesma sessão, mesma proteção contra queda e mesma regra de prova. */
internal class CompiledBackend(
    override val backend: Backend,
    override val name: String,
    private val sentinel: CrashSentinel,
    private val check: () -> Availability,
    private val opener: (ByteBuffer) -> CompiledHandle,
) : InferenceBackend {
    private val key = backend.name.lowercase()

    override fun availability(): Availability = try {
        if (sentinel.crashedBefore(key)) Availability(false, "O driver derrubou o aplicativo antes, neste mesmo sistema") else check()
    } catch (e: RuntimeException) {
        Availability(false, "Detecção falhou: ${e.javaClass.simpleName}")
    } catch (e: LinkageError) {
        Availability(false, "Detecção falhou: ${e.javaClass.simpleName}")
    }

    /** O runtime só informa um operador recusado ao compilar; nesse caso [open] falha e a CPU atende. */
    override fun unsupported(graph: ModelGraph): Set<String> = externalOperators(graph)

    override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
        availability().let { if (!it.available) throw NeuralException(NeuralErrorCode.BACKEND_UNAVAILABLE, it.reason) }
        // A ordem dos tensores na assinatura do runtime não é garantida; trocar entradas daria resultado errado sem aviso.
        if (model.graph.inputs.size != 1 || model.graph.outputs.size != 1) {
            throw NeuralException(NeuralErrorCode.BACKEND_FAILED, "Somente modelos com uma entrada e uma saída")
        }
        val handle = guarded { opener(model.bytes) }
        return CompiledSession(handle)
    }

    private fun <T> guarded(block: () -> T): T = try {
        sentinel.guard(key, block)
    } catch (e: LiteRtException) {
        throw NeuralException(NeuralErrorCode.BACKEND_FAILED, "$name: ${e.message}", e)
    } catch (e: LinkageError) {
        throw NeuralException(NeuralErrorCode.BACKEND_FAILED, "$name: ${e.message}", e)
    }

    private inner class CompiledSession(private val handle: CompiledHandle) : InferenceSession {
        override var placement: Placement = Placement(backend, emptySet(), PlacementEvidence.NONE, detail = "Ainda não executou")
            private set
        private var executed = false

        override fun run(inputs: List<Tensor>, outputs: List<Tensor>) {
            val execute = { handle.run(inputs.single().data.view(), outputs.single().data.view()) }
            if (executed) return execute()
            guarded(execute)
            executed = true
            placement = acceleratedPlacement(backend, handle.nonCpuFullyAccelerated)
        }

        /** O CompiledModel não oferece interrupção. */
        override fun cancel(): Boolean = false
        override fun close(): Unit = handle.close()
    }
}

/**
 * O acelerador só é declarado quando o runtime confirma que nenhum operador ficou na CPU. Uma execução parcial
 * não tem prova de quais operadores foram para onde, então nada é declarado.
 */
internal fun acceleratedPlacement(requested: Backend, nonCpuFullyAccelerated: Boolean): Placement =
    if (nonCpuFullyAccelerated) {
        Placement(requested, setOf(requested), PlacementEvidence.RUNTIME_REPORT, detail = "CompiledModel.isNonCpuFullyAccelerated=true")
    } else {
        Placement(
            requested, emptySet(), PlacementEvidence.NONE,
            detail = "CompiledModel.isNonCpuFullyAccelerated=false: parte ou todo o modelo ficou na CPU", cpuShare = true,
        )
    }

/** Implementação real. O ambiente pertence à sessão, para que fechar devolva toda a memória. */
internal class LiteRtHandle private constructor(
    private val environment: Environment,
    private val model: CompiledModel,
    private val inputs: List<TensorBuffer>,
    private val outputs: List<TensorBuffer>,
) : CompiledHandle {
    override val nonCpuFullyAccelerated: Boolean get() = model.isNonCpuFullyAccelerated()

    override fun run(input: ByteBuffer, output: ByteBuffer) {
        inputs.single().write(input)
        model.run(inputs, outputs)
        outputs.single().read(output)
    }

    override fun close() {
        (inputs + outputs).forEach { it.close() }
        model.close()
        environment.close()
    }

    companion object {
        /** O CompiledModel só abre arquivos: o conteúdo já conferido vai para um temporário privado, apagado em seguida. */
        fun open(context: Context, bytes: ByteBuffer, options: CompiledModel.Options, environment: () -> Environment): CompiledHandle {
            val file = File.createTempFile("poco-neural-", ".tflite", context.cacheDir)
            val opened = mutableListOf<AutoCloseable>()
            try {
                file.outputStream().channel.use { channel -> bytes.view().let { while (it.hasRemaining()) channel.write(it) } }
                val env = environment().also { opened += it }
                val model = CompiledModel.create(file.path, options, env).also { opened += it }
                val inputs = model.createInputBuffers().also { opened += it }
                val outputs = model.createOutputBuffers().also { opened += it }
                return LiteRtHandle(env, model, inputs, outputs)
            } catch (e: Throwable) {
                opened.asReversed().forEach { it.close() }
                throw e
            } finally {
                file.delete()
            }
        }
    }
}
