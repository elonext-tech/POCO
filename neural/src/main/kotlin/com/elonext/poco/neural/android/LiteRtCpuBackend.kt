package com.elonext.poco.neural.android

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
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.TensorFlowLite
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException

/**
 * CPU pelo Interpreter do LiteRT, com ou sem XNNPACK. Não usa NNAPI nem qualquer acelerador.
 * [useXnnpack] = false existe para medir antes e depois no mesmo runtime.
 */
public class LiteRtCpuBackend internal constructor(
    private val useXnnpack: Boolean,
    private val libraries: NativeLibraries,
    private val observer: DelegateObserver,
) : InferenceBackend {
    public constructor(useXnnpack: Boolean = true) : this(useXnnpack, NativeLibraries.App, DelegateLog)

    /** Aberturas seguidas sem nenhuma prova: há aparelhos com o log desativado, e insistir custaria tempo a cada sessão. */
    private val silent = AtomicInteger()

    override val backend: Backend = Backend.CPU_OPTIMIZED
    override val name: String = if (useXnnpack) "litert-xnnpack" else "litert-builtin"

    override fun availability(): Availability =
        if (libraries.path(LITERT_RUNTIME) == null) Availability(false, "Runtime LiteRT ausente do pacote para esta ABI")
        else Availability(true, "Runtime LiteRT presente no pacote", LITERT_VERSION)

    override fun unsupported(graph: ModelGraph): Set<String> = externalOperators(graph)

    /** A primeira carga da biblioteca nativa pode levar mais de um segundo em um aparelho simples. */
    override fun prepare() { if (availability().available) TensorFlowLite.init() }

    override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
        availability().let { if (!it.available) throw NeuralException(NeuralErrorCode.BACKEND_UNAVAILABLE, it.reason) }
        var created: Interpreter? = null
        val create = {
            val settings = Interpreter.Options().setNumThreads(options.threads).setUseXNNPACK(useXnnpack).setCancellable(true)
            created?.close()
            created = null
            created = Interpreter(model.bytes.duplicate().order(ByteOrder.nativeOrder()), settings).apply { allocateTensors() }
        }
        try {
            var delegation: XnnpackDelegation? = null
            var search: DelegationSearch? = null
            if (useXnnpack && silent.get() < MAX_SILENT) {
                // O sistema pode ter descartado a linha: abre-se de novo uma única vez, e a prova é sempre da sessão entregue.
                search = observer.start(create)
                delegation = search.find(options.stopProof)
                if (delegation == null && !options.stopProof()) {
                    search = observer.start(create)
                    delegation = search.find(options.stopProof)
                }
                if (delegation != null) silent.set(0)
                // Interrompida pelo prazo, a busca não diz nada sobre o log; ela continua depois da execução.
                else if (!options.stopProof()) { silent.incrementAndGet(); search = null }
            } else {
                create()
            }
            return LiteRtCpuSession(checkNotNull(created), cpuPlacement(useXnnpack, delegation), search.takeIf { delegation == null })
        } catch (e: LinkageError) {
            created?.close()
            throw NeuralException(NeuralErrorCode.BACKEND_FAILED, "Runtime LiteRT não carregou: ${e.message}", e)
        } catch (e: RuntimeException) {
            created?.close()
            throw e
        }
    }

    internal companion object {
        /** Alto o bastante para o descarte ocasional de linhas não ser confundido com log desativado. */
        const val MAX_SILENT = 8
    }
}

private const val MAX_SEARCHES = 5

/** Operadores personalizados e do TensorFlow completo não existem neste runtime. */
internal fun externalOperators(graph: ModelGraph): Set<String> =
    graph.operatorCodes.filterTo(sortedSetOf()) { it.startsWith("CUSTOM") || it.startsWith("Flex") || it == "DELEGATE" }

/** Um Interpreter sem delegado de acelerador só executa na CPU; o que exige prova é o uso do XNNPACK. */
internal fun cpuPlacement(useXnnpack: Boolean, delegation: XnnpackDelegation?): Placement = when {
    !useXnnpack -> Placement(
        Backend.CPU_OPTIMIZED, setOf(Backend.CPU_OPTIMIZED), PlacementEvidence.RUNTIME_REPORT,
        detail = "Interpreter sem delegado: rotinas próprias do LiteRT na CPU",
    )
    delegation == null -> Placement(
        Backend.CPU_OPTIMIZED, emptySet(), PlacementEvidence.NONE,
        detail = "O runtime não confirmou a delegação ao XNNPACK",
    )
    else -> Placement(
        Backend.CPU_OPTIMIZED, setOf(Backend.CPU_OPTIMIZED), PlacementEvidence.RUNTIME_REPORT,
        detail = "XNNPACK recebeu ${delegation.delegated} de ${delegation.total} nós" +
            if (delegation.delegated < delegation.total) "; os demais usam rotinas do LiteRT na CPU" else "",
    )
}

private class LiteRtCpuSession(private val interpreter: Interpreter, placement: Placement, private var search: DelegationSearch?) : InferenceSession {
    override var placement: Placement = placement
        private set
    private var searches = 0

    private val gate = Any()
    private var running = false
    private var cancelled = false
    private var closed = false

    override fun run(inputs: List<Tensor>, outputs: List<Tensor>) {
        synchronized(gate) {
            check(!closed) { "sessão encerrada" }
            running = true
        }
        var failure: RuntimeException? = null
        val interrupted = try {
            interpreter.runForMultipleInputsOutputs(
                Array<Any>(inputs.size) { inputs[it].data.view() },
                outputs.indices.associateWith<Int, Any> { outputs[it].data.view() },
            )
            finish()
        } catch (e: RuntimeException) {
            failure = e
            finish()
        }
        if (interrupted) throw CancellationException("Inferência cancelada").apply { failure?.let(::initCause) }
        failure?.let { throw it }
    }

    override fun prove(stop: () -> Boolean) {
        val found = (search ?: return).find(stop)
        if (found != null) placement = cpuPlacement(useXnnpack = true, found)
        // Com o log lento ou desativado, insistir a cada inferência custaria tempo e bateria.
        if (found != null || ++searches == MAX_SEARCHES) search = null
    }

    /** Devolve se houve pedido de cancelamento durante a execução e deixa a sessão pronta para outra. */
    private fun finish(): Boolean = synchronized(gate) {
        val requested = cancelled
        if (requested) interpreter.setCancelled(false)
        cancelled = false
        running = false
        requested
    }

    /** O runtime confere o pedido entre operadores; uma partição do XNNPACK é um único operador e termina antes. */
    override fun cancel(): Boolean = synchronized(gate) {
        if (running && !closed) {
            cancelled = true
            interpreter.setCancelled(true)
        }
        true
    }

    override fun close(): Unit = synchronized(gate) {
        if (!closed) {
            closed = true
            interpreter.close()
        }
    }
}

/** Cópia da visão: a posição do buffer de quem chamou nunca muda. */
internal fun ByteBuffer.view(): ByteBuffer = duplicate().order(ByteOrder.nativeOrder()).apply { clear() }
