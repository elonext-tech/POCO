package com.elonext.poco.battery.meter

import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.MeterSource
import com.elonext.poco.core.runtime.Backend
import kotlinx.serialization.Serializable

/** Leitura usada para medir uma tarefa. [epoch] muda sempre que o carregador entra ou sai. */
public data class MeterPoint(val sample: BatterySample?, val phase: ChargePhase, val epoch: Int, val virtual: Boolean)

@Serializable
public enum class TaskGap { VIRTUAL_DEVICE, NOT_ON_BATTERY, NO_COUNTER, SHORT, NO_CHANGE, SHARED }

/** [milliwattHours] é o consumo do aparelho inteiro durante a tarefa, tela incluída; não é a parte da tarefa. */
@Serializable
public data class TaskEnergy(
    val workload: String,
    val backend: Backend,
    val units: Int,
    val durationMs: Long,
    val milliwattHours: Double? = null,
    val source: MeterSource? = null,
    val gap: TaskGap? = null,
) {
    val perUnit: Double? get() = milliwattHours?.div(units)
}

/**
 * Energia medida durante tarefas de IA, por carga de trabalho e motor. Tudo fica na memória do processo, com tamanho fixo.
 * [read] precisa trazer uma leitura nova. Tarefas que se cruzam ficam marcadas e fora das médias.
 */
public class TaskEnergyLedger internal constructor(private val read: () -> MeterPoint) {
    internal class Open(val workload: String, val backend: Backend, val start: MeterPoint) { var shared = false; var closed = false }

    /** Uma medição em andamento. Sem [finish], [close] a descarta. */
    public inner class Measurement internal constructor(private val open: Open) : AutoCloseable {
        /** Encerra com o número de execuções feitas; a segunda chamada devolve null. */
        public fun finish(units: Int): TaskEnergy? { require(units >= 1) { "units=$units" }; return end(open, units) }
        override fun close() { synchronized(lock) { open.closed = true; active -= open } }
    }

    private val lock = Any()
    private val active = mutableSetOf<Open>()
    private val records = ArrayDeque<TaskEnergy>()

    /** [workload] é um identificador do catálogo, nunca o texto do pedido; outro formato é recusado. */
    public fun begin(workload: String, backend: Backend): Measurement {
        require(NAME.matches(workload)) { "Identificador de carga inválido" }
        val open = Open(workload, backend, read())
        synchronized(lock) {
            if (active.isNotEmpty()) { open.shared = true; active.forEach { it.shared = true } }
            active += open
        }
        return Measurement(open)
    }

    /** Da mais antiga à mais nova, inclusive as que não tiveram valor. */
    public fun records(): List<TaskEnergy> = synchronized(lock) { records.toList() }

    public fun clear() { synchronized(lock) { records.clear() } }

    /** Mediana por execução, só com medições próprias; null com menos de [MIN_RECORDS]. */
    public fun medianPerUnit(workload: String, backend: Backend): Double? {
        val values = synchronized(lock) { records.filter { it.workload == workload && it.backend == backend }.mapNotNull { it.perUnit } }.sorted()
        return if (values.size < MIN_RECORDS) null else values[(values.size - 1) / 2]
    }

    private fun end(open: Open, units: Int): TaskEnergy? {
        val finish = read()
        return synchronized(lock) {
            if (open.closed) return null
            open.closed = true
            active -= open
            measure(open, finish, units).also { if (records.size == CAPACITY) records.removeFirst(); records += it }
        }
    }

    private fun measure(open: Open, end: MeterPoint, units: Int): TaskEnergy {
        val from = open.start.sample
        val to = end.sample
        val durationNs = if (from != null && to != null) to.atNs - from.atNs else 0
        val base = TaskEnergy(open.workload, open.backend, units, durationNs / 1_000_000)
        val gap = when {
            open.start.virtual || end.virtual -> TaskGap.VIRTUAL_DEVICE
            open.shared -> TaskGap.SHARED
            open.start.phase != ChargePhase.ON_BATTERY || end.phase != ChargePhase.ON_BATTERY || open.start.epoch != end.epoch -> TaskGap.NOT_ON_BATTERY
            from == null || to == null -> TaskGap.NO_COUNTER
            durationNs < MIN_TASK_NS -> TaskGap.SHORT
            else -> null
        }
        if (gap != null || from == null || to == null) return base.copy(gap = gap)
        val energyFrom = from.energyNwh
        val energyTo = to.energyNwh
        val chargeFrom = from.chargeUah
        val chargeTo = to.chargeUah
        val voltsFrom = from.millivolts
        val voltsTo = to.millivolts
        val (value, source) = when {
            energyFrom != null && energyTo != null -> (energyFrom - energyTo) / 1e6 to MeterSource.ENERGY_COUNTER
            chargeFrom != null && chargeTo != null && voltsFrom != null && voltsTo != null ->
                (chargeFrom - chargeTo) / 1000.0 * (voltsFrom + voltsTo) / 2 / 1000.0 to MeterSource.CHARGE_COUNTER
            else -> return base.copy(gap = TaskGap.NO_COUNTER)
        }
        return if (value <= 0) base.copy(gap = TaskGap.NO_CHANGE) else base.copy(milliwattHours = value, source = source)
    }

    public companion object {
        public const val MIN_RECORDS: Int = 3
        internal const val CAPACITY = 128
        internal const val MIN_TASK_NS = 30_000_000_000
        private val NAME = Regex("[a-z0-9][a-z0-9._-]{0,63}")
    }
}
