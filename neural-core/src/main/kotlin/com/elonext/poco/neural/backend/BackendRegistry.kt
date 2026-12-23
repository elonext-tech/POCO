package com.elonext.poco.neural.backend

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.fallback.CircuitBreaker
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.Availability
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralError
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.precision.PrecisionReport
import com.elonext.poco.neural.routing.EngineFacts
import com.elonext.poco.neural.contracts.ModelGraph
import kotlinx.serialization.Serializable

/** Resultado da validação de um backend para um modelo, válido só no ambiente em que foi obtido. */
@Serializable
public data class Calibration(
    val engine: String,
    val modelId: String,
    val modelSha256: String,
    /** Sistema, versão do engine e tipo de aparelho; um registro de outro ambiente é ignorado. */
    val environment: String,
    val precision: PrecisionReport,
    val medianNs: Long? = null,
)

/** Persistência das calibrações; o Android usa o armazenamento privado. */
public interface CalibrationStore {
    public fun load(): List<Calibration>
    public fun save(calibrations: List<Calibration>)

    public object None : CalibrationStore {
        override fun load(): List<Calibration> = emptyList()
        override fun save(calibrations: List<Calibration>): Unit = Unit
    }
}

@Serializable
public data class BackendStatus(
    val engine: String,
    val backend: Backend,
    val availability: Availability,
    val state: String,
    /** Posição no registro; menor é preferido quando não há medição. */
    val priority: Int,
    /** Operadores que os modelos já abertos provaram funcionar neste backend. */
    val provenOperators: Set<String>,
    val compatibleModels: Set<String>,
    val rejectedModels: Set<String>,
    val successes: Long,
    val failures: Long,
    val recentFailures: List<NeuralError>,
    /** Medido pelo benchmark, em mWh por mil inferências, por id de modelo; ausência significa desconhecido. */
    val measuredEnergyMwhPer1000: Map<String, Double>,
)

/** Backends instalados e o que se sabe de cada um neste aparelho. Aceita novos sem mudança no engine. */
public class BackendRegistry(
    backends: List<InferenceBackend>,
    private val environment: String,
    private val clock: EngineClock = EngineClock.System,
    private val store: CalibrationStore = CalibrationStore.None,
) {
    private class Entry(val backend: InferenceBackend, val breaker: CircuitBreaker) {
        var successes = 0L
        var failures = 0L
        val recent = ArrayDeque<NeuralError>()
        val operators = sortedSetOf<String>()
        /** Por SHA-256 do modelo: o consumo de um não descreve o de outro. */
        val energy = HashMap<String, Pair<String, Double>>()
        val latencies = HashMap<String, ArrayDeque<Long>>()
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, Entry>()
    private val calibrations = LinkedHashMap<Pair<String, String>, Calibration>()

    init {
        backends.forEach(::register)
        runCatching(store::load).getOrDefault(emptyList()).filter { it.environment == environment }
            .forEach { calibrations[it.engine to it.modelSha256] = it }
    }

    public fun register(backend: InferenceBackend): Unit = synchronized(lock) {
        require(backend.name !in entries) { "Backend repetido: ${backend.name}" }
        entries[backend.name] = Entry(backend, CircuitBreaker(clock))
    }

    internal fun find(engine: String): InferenceBackend? = synchronized(lock) { entries[engine]?.backend }
    public fun backend(engine: String): InferenceBackend = synchronized(lock) { entries.getValue(engine).backend }
    internal fun breaker(engine: String): CircuitBreaker = synchronized(lock) { entries.getValue(engine).breaker }

    /** O que o roteador precisa saber para um modelo. Sem [graph] a compatibilidade de operadores ainda é desconhecida. */
    public fun facts(manifest: ModelManifest, graph: ModelGraph?): List<EngineFacts> {
        val all = synchronized(lock) { entries.values.toList() }
        return all.map { e ->
            var availability = availability(e.backend)
            val unsupported = if (graph == null || !availability.available) emptySet() else try {
                e.backend.unsupported(graph)
            } catch (x: Exception) {
                availability = broken(x)
                emptySet()
            } catch (x: LinkageError) {
                availability = broken(x)
                emptySet()
            }
            synchronized(lock) {
                val calibration = calibrations[e.backend.name to manifest.sha256]
                EngineFacts(
                    engine = e.backend.name,
                    backend = e.backend.backend,
                    unavailable = if (availability.available) null else availability.reason,
                    unsupported = unsupported,
                    suspended = e.breaker.state.let { it == CircuitBreaker.State.OPEN || it == CircuitBreaker.State.DISABLED },
                    accepted = calibration?.precision?.accepted,
                    medianNs = e.latencies[manifest.sha256]?.takeIf { it.size >= MIN_LATENCIES }?.sorted()?.let { it[it.size / 2] } ?: calibration?.medianNs,
                    energyMwhPer1000 = e.energy[manifest.sha256]?.second,
                )
            }
        }
    }

    private fun broken(e: Throwable) = Availability(false, "consulta de operadores falhou: ${e.javaClass.simpleName}")

    private fun availability(backend: InferenceBackend) = try {
        backend.availability()
    } catch (e: Exception) {
        Availability(false, "consulta falhou: ${e.javaClass.simpleName}")
    } catch (e: LinkageError) {
        Availability(false, "biblioteca ausente: ${e.javaClass.simpleName}")
    }

    public fun calibration(engine: String, sha256: String): Calibration? = synchronized(lock) { calibrations[engine to sha256] }

    public fun record(calibration: Calibration) {
        val all = synchronized(lock) {
            calibrations[calibration.engine to calibration.modelSha256] = calibration
            // A medição nova vale mais que as latências de antes dela.
            entries[calibration.engine]?.latencies?.remove(calibration.modelSha256)
            // Uma comprovação nova, pedida pelo usuário, encerra a suspensão por falhas antigas.
            if (calibration.precision.accepted) entries[calibration.engine]?.breaker?.reset()
            calibrations.values.toList()
        }
        // Perder a gravação custa apenas repetir a validação.
        runCatching { store.save(all) }
    }

    internal fun success(engine: String, manifest: ModelManifest, operators: Set<String>, ns: Long) = synchronized(lock) {
        val e = entries.getValue(engine)
        e.breaker.success()
        e.successes++
        e.operators += operators
        val list = e.latencies.getOrPut(manifest.sha256) { ArrayDeque() }
        list += ns
        if (list.size > MAX_LATENCIES) list.removeFirst()
    }

    internal fun failure(engine: String, error: NeuralError, countsForBreaker: Boolean) = synchronized(lock) {
        val e = entries.getValue(engine)
        if (countsForBreaker) e.breaker.failure() else e.breaker.release()
        e.failures++
        e.recent += error.withoutText()
        if (e.recent.size > MAX_RECENT) e.recent.removeFirst()
    }

    /** Só valores medidos, nunca estimados. */
    public fun recordEnergy(engine: String, manifest: ModelManifest, mwhPer1000: Double): Unit = synchronized(lock) {
        require(mwhPer1000.isFinite() && mwhPer1000 >= 0) { "Consumo inválido" }
        entries.getValue(engine).energy[manifest.sha256] = manifest.id to mwhPer1000
    }

    public fun status(): List<BackendStatus> {
        val all = synchronized(lock) { entries.values.toList() }
        return all.mapIndexed { index, e ->
            val availability = availability(e.backend)
            synchronized(lock) {
                val own = calibrations.values.filter { it.engine == e.backend.name }
                BackendStatus(
                    e.backend.name, e.backend.backend, availability, e.breaker.state.name, index, e.operators.toSortedSet(),
                    own.filter { it.precision.accepted }.mapTo(sortedSetOf()) { it.modelId },
                    own.filter { !it.precision.accepted }.mapTo(sortedSetOf()) { it.modelId },
                    e.successes, e.failures, e.recent.toList(), e.energy.values.toMap(),
                )
            }
        }
    }

    private companion object {
        const val MAX_RECENT = 5
        const val MIN_LATENCIES = 5
        const val MAX_LATENCIES = 15
    }
}

internal fun neuralError(code: NeuralErrorCode, t: Throwable) =
    NeuralError(code, "${t.javaClass.simpleName}: ${t.message.orEmpty()}".take(200), t.javaClass.simpleName)

/** Para o que fica guardado: mensagens de exceção e nomes vindos do chamador podem conter dados dele. Resta o tipo da falha. */
internal fun NeuralError.withoutText() = NeuralError(code, type, type)
