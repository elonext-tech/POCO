package com.elonext.poco.neural.benchmark

import com.elonext.poco.core.benchmark.BoundedBenchmark
import com.elonext.poco.core.benchmark.Measurement
import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.Placement
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import kotlinx.serialization.Serializable
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/** Memória residente do processo, em KB; null quando o ambiente não permite ler. */
public fun interface MemoryProbe { public fun residentKb(): Long? }

/** Energia acumulada, em mWh; null quando o aparelho não tem contador. */
public fun interface EnergyProbe { public fun consumedMwh(): Double? }

/** Funciona no Linux e no Android, sempre sobre o próprio processo. */
public object ProcMemoryProbe : MemoryProbe {
    override fun residentKb(): Long? = try {
        File("/proc/self/status").useLines { lines ->
            lines.firstOrNull { it.startsWith("VmRSS:") }?.filter(Char::isDigit)?.toLongOrNull()
        }
    } catch (_: IOException) {
        null
    }
}

@Serializable
public data class NeuralMeasurement(
    val engine: String,
    val requested: Backend,
    val modelId: String,
    val precision: Precision,
    val threads: Int,
    val loadNs: Long,
    /** Primeira inferência, antes do aquecimento. */
    val firstNs: Long,
    val iterations: Int,
    val medianNs: Long,
    val p95Ns: Long,
    val inferencesPerSecond: Double,
    /** Maior valor observado entre as leituras; null quando não mensurável. */
    val peakResidentKb: Long?,
    val residentGrowthKb: Long?,
    /** null quando não mensurável neste ambiente; nunca estimado. */
    val energyMwhPer1000: Double?,
    /** p95 dividido pela mediana; 1 significa latência constante. */
    val spread: Double,
    /** Todas as repetições da mesma entrada devolveram exatamente a mesma saída. */
    val repeatable: Boolean,
    val releaseNs: Long,
    val truncated: Boolean,
    val placement: Placement,
    val context: MeasurementContext,
    /** Só existe quando uma carga prolongada foi pedida; é dela que sai [energyMwhPer1000]. */
    val sustained: SustainedLoad? = null,
    val thermalBefore: ThermalReading? = null,
    val thermalAfter: ThermalReading? = null,
)

/** Mede um modelo em um backend, sempre por NeuralEngine.measure, que passa pela admissão do POCO Engine. O ambiente acompanha cada resultado; medir em computador ou emulador não descreve um POCO. */
public class NeuralBenchmark(
    private val context: MeasurementContext,
    private val memory: MemoryProbe = ProcMemoryProbe,
    private val energy: EnergyProbe = EnergyProbe { null },
    private val clock: EngineClock = EngineClock.System,
    private val warmup: Int = 20,
    private val iterations: Int = 100,
    private val budgetMs: Long = 5_000,
    private val thermal: ThermalProbe = ThermalProbe { null },
    /** Duração da carga prolongada que mede consumo e temperatura; 0 dispensa. */
    private val sustainedMs: Long = 0,
) {
    init { require(sustainedMs in 0..300_000) { "Carga prolongada de no máximo 5 minutos" } }

    /** Aquecimento, medição, conferência e folga para abrir a sessão. */
    internal val limitMs: Long get() = budgetMs * 2 + 10_000 + sustainedMs * 5 / 4

    internal fun measure(model: LoadedModel, backend: InferenceBackend, options: SessionOptions = SessionOptions(), beforeRun: () -> Unit = {}): NeuralMeasurement {
        val case = model.references.first()
        val inputs = model.graph.inputSpecs.mapIndexed { i, spec -> Tensor(spec, case.inputs[i]) }
        val outputs = model.graph.outputSpecs.map(::directTensor)
        val before = memory.residentKb()
        var peak = before
        fun sample() { memory.residentKb()?.let { peak = maxOf(peak ?: it, it) } }

        val start = clock.monotonicNs()
        val session = backend.open(model, options)
        val loadNs = clock.monotonicNs() - start
        var expected: List<ByteBuffer>? = null
        var repeatable = true
        val timing: Measurement
        val placement: Placement
        val energyBefore: Double?
        val energyAfter: Double?
        var runs = 0
        var releaseNs = 0L
        val thermalBefore = thermal.read()
        var sustained: SustainedLoad? = null
        try {
            sample()
            energyBefore = energy.consumedMwh()
            timing = BoundedBenchmark(context, clock, warmup, iterations, budgetMs).measure("${backend.name}/${model.manifest.id}") {
                beforeRun()
                session.run(inputs, outputs)
                runs++
            }
            energyAfter = energy.consumedMwh()
            sample()
            // Fora da medição de tempo.
            repeat(REPEATS) {
                session.run(inputs, outputs)
                val now = outputs.map { it.data.copy() }
                if (expected == null) expected = now else if (expected != now) repeatable = false
            }
            if (sustainedMs > 0) sustained = sustain(sustainedMs, energy, thermal, clock) { beforeRun(); session.run(inputs, outputs) }
            placement = session.placement
        } finally {
            sample()
            val t = clock.monotonicNs()
            session.close()
            releaseNs = clock.monotonicNs() - t
        }
        val spent = if (energyBefore != null && energyAfter != null) (energyAfter - energyBefore).takeIf { it > 0 } else null
        // A medição curta não resolve o medidor da bateria: havendo carga prolongada, só ela vale.
        val perThousand = if (sustainedMs > 0) sustained?.let { s -> s.energyMwh?.let { it * 1000 / s.inferences } } else spent?.let { it * 1000 / runs }
        return NeuralMeasurement(
            engine = backend.name, requested = backend.backend, modelId = model.manifest.id, precision = model.manifest.precision, threads = options.threads,
            loadNs = loadNs, firstNs = timing.coldNs, iterations = timing.iterations, medianNs = timing.medianNs, p95Ns = timing.p95Ns,
            inferencesPerSecond = 1e9 / timing.medianNs.coerceAtLeast(1),
            peakResidentKb = peak, residentGrowthKb = peak?.let { p -> before?.let { p - it } },
            energyMwhPer1000 = perThousand, spread = timing.p95Ns.toDouble() / timing.medianNs.coerceAtLeast(1),
            repeatable = repeatable, releaseNs = releaseNs, truncated = timing.truncated, placement = placement, context = context,
            sustained = sustained, thermalBefore = thermalBefore, thermalAfter = thermal.read(),
        )
    }

    private companion object { const val REPEATS = 3 }
}

internal fun directTensor(spec: TensorSpec): Tensor = Tensor(spec, ByteBuffer.allocateDirect(spec.bytes))
private fun ByteBuffer.copy(): ByteBuffer = ByteBuffer.allocate(capacity()).put(duplicate().apply { clear() }).apply { flip() }
