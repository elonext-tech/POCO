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
import org.tensorflow.lite.executionPlanLength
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

    private val silence = LogSilence()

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
            var plan: ReducedPlan? = null
            val budget = ProofBudget()
            val stop = budget.limit(options.stopProof)
            fun reduced() = created?.let { ReducedPlan.of(model.graph.operators.size, it.executionPlanLength()) }
            if (useXnnpack && silence.shouldSearch()) {
                val first = observer.start(create)
                search = first
                // O estado do Interpreter não se perde sob carga; o log só é lido quando ele não decide.
                plan = reduced()
                if (plan == null) {
                    // O sistema pode ter descartado a linha: abre-se de novo uma única vez, e a prova é sempre da sessão entregue.
                    delegation = budget.spend { first.find(stop) }
                    if (delegation == null && !stop()) {
                        val second = observer.start(create)
                        search = second
                        delegation = budget.spend { second.find(stop) }
                    }
                    if (delegation != null) silence.found()
                    // Interrompida pelo prazo do pedido, a busca não diz nada sobre o log. Nos dois casos ela continua depois da
                    // execução, dentro do mesmo teto: sob carga a linha pode chegar ao log mais tarde.
                    else if (!options.stopProof()) silence.missed()
                }
            } else {
                create()
                if (useXnnpack) plan = reduced()
            }
            return LiteRtCpuSession(checkNotNull(created), cpuPlacement(useXnnpack, delegation, plan), search.takeIf { delegation == null && plan == null }?.let { PendingProof(it, budget, silence::found) })
        } catch (e: LinkageError) {
            created?.close()
            throw NeuralException(NeuralErrorCode.BACKEND_FAILED, "Runtime LiteRT não carregou: ${e.message}", e)
        } catch (e: RuntimeException) {
            created?.close()
            throw e
        }
    }
}

/**
 * Aberturas seguidas sem nenhuma prova: há aparelhos com o log desativado, e insistir custaria tempo a cada sessão.
 * Uma carga passageira parece igual: a prova que uma sessão já aberta achar depois libera a procura de novo.
 */
internal class LogSilence {
    private val silent = AtomicInteger()

    fun shouldSearch(): Boolean = silent.get() < MAX_SILENT
    fun missed() { silent.incrementAndGet() }
    fun found() { silent.set(0) }

    internal companion object {
        /** Alto o bastante para o descarte ocasional de linhas não ser confundido com log desativado. */
        const val MAX_SILENT = 8
    }
}

/**
 * Plano menor que o grafo: um delegado substituiu nós. O Interpreter é aberto só com a opção do XNNPACK, sem NNAPI nem outro
 * delegado, então foi ele. Plano igual não prova o contrário: um nó trocado por outro mantém o tamanho.
 */
internal data class ReducedPlan(val operators: Int, val planned: Int) {
    internal companion object {
        fun of(operators: Int, planned: Int): ReducedPlan? = if (planned in 1 until operators) ReducedPlan(operators, planned) else null
    }
}

/** Teto do tempo gasto lendo o log em uma sessão, somadas a abertura e todas as execuções. */
internal class ProofBudget(private val totalNs: Long = 500_000_000, private val now: () -> Long = System::nanoTime) {
    private var spent = 0L
    private var since: Long? = null

    val exhausted: Boolean get() = spent + (since?.let { now() - it } ?: 0) >= totalNs

    fun limit(stop: () -> Boolean): () -> Boolean = { exhausted || stop() }

    fun <T> spend(block: () -> T): T {
        val start = now()
        since = start
        try { return block() } finally { since = null; spent += now() - start }
    }
}

/** Busca da prova ainda sem resposta. Com o log lento ou desativado, insistir a cada inferência custaria tempo e bateria. */
internal class PendingProof(private var search: DelegationSearch?, private val budget: ProofBudget, private val onFound: () -> Unit) {
    constructor(search: DelegationSearch?, onFound: () -> Unit) : this(search, ProofBudget(), onFound)

    private var runs = 0
    private var next = 1

    /** Procura nas execuções 1, 2, 4, 8... até a [LAST_RUN]: uma carga passageira não esgota as tentativas de uma vez. */
    fun find(stop: () -> Boolean): XnnpackDelegation? {
        val current = search ?: return null
        if (++runs < next) return null
        next *= 2
        val found = budget.spend { current.find(budget.limit(stop)) }
        if (found != null) onFound()
        if (found != null || next > LAST_RUN || budget.exhausted) search = null
        return found
    }

    private companion object { const val LAST_RUN = 256 }
}

/** Operadores personalizados e do TensorFlow completo não existem neste runtime. */
internal fun externalOperators(graph: ModelGraph): Set<String> =
    graph.operatorCodes.filterTo(sortedSetOf()) { it.startsWith("CUSTOM") || it.startsWith("Flex") || it == "DELEGATE" }

/** Um Interpreter sem delegado de acelerador só executa na CPU; o que exige prova é o uso do XNNPACK. */
internal fun cpuPlacement(useXnnpack: Boolean, delegation: XnnpackDelegation?, plan: ReducedPlan? = null): Placement = when {
    !useXnnpack -> Placement(
        Backend.CPU_OPTIMIZED, setOf(Backend.CPU_OPTIMIZED), PlacementEvidence.RUNTIME_REPORT,
        detail = "Interpreter sem delegado: rotinas próprias do LiteRT na CPU",
    )
    plan != null -> Placement(
        Backend.CPU_OPTIMIZED, setOf(Backend.CPU_OPTIMIZED), PlacementEvidence.RUNTIME_REPORT,
        detail = "XNNPACK assumiu nós do modelo: plano de execução de ${plan.planned} nós para ${plan.operators} operadores",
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

private class LiteRtCpuSession(private val interpreter: Interpreter, placement: Placement, private val proof: PendingProof?) : InferenceSession {
    override var placement: Placement = placement
        private set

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
        proof?.find(stop)?.let { placement = cpuPlacement(useXnnpack = true, it) }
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
