package com.elonext.poco.battery.meter

import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.MeterSource
import com.elonext.poco.core.runtime.Backend
import kotlinx.serialization.Serializable

/** Leitura usada para medir uma tarefa. [epoch] muda sempre que o carregador entra ou sai. */
public data class MeterPoint(
    val sample: BatterySample?,
    val phase: ChargePhase,
    val epoch: Int,
    val virtual: Boolean,
    val level: EnergyLevel = EnergyLevel.NORMAL,
    /** Atividades de IA abertas neste instante e quantas já foram abertas até ele. */
    val busy: Int = 0,
    val begun: Int = 0,
)

@Serializable
public enum class TaskGap { VIRTUAL_DEVICE, NOT_ON_BATTERY, NO_COUNTER, SHORT, NO_CHANGE, SHARED, LEVEL_CHANGED }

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
    /** Nível em que rodou: em outro nível a mesma carga faz menos trabalho. */
    val level: EnergyLevel = EnergyLevel.NORMAL,
) {
    val perUnit: Double? get() = milliwattHours?.div(units)
}

/**
 * Energia medida durante tarefas de IA, por carga de trabalho e motor. Tudo fica na memória do processo, com tamanho fixo.
 * [read] precisa trazer uma leitura nova. Tarefas que se cruzam, entre si ou com outra atividade de IA, ficam marcadas e fora das médias.
 */
public class TaskEnergyLedger internal constructor(private val read: () -> MeterPoint) {
    internal class Open(val workload: String, val backend: Backend, val start: MeterPoint, val own: Int) { var shared = false; var closed = false }

    /** Uma medição em andamento. Sem [finish], [close] a descarta. */
    public inner class Measurement internal constructor(private val open: Open) : AutoCloseable {
        /** Encerra com o número de execuções feitas; a segunda chamada devolve null. */
        public fun finish(units: Int): TaskEnergy? { require(units >= 1) { "units=$units" }; return end(open, units) }
        override fun close() { synchronized(lock) { open.closed = true; active -= open } }
    }

    private val lock = Any()
    private val active = mutableSetOf<Open>()
    private val records = ArrayDeque<TaskEnergy>()

    private val energySteps = CounterStep()
    private val chargeSteps = CounterStep()

    /**
     * [workload] é um identificador do catálogo, nunca o texto do pedido; outro formato é recusado. [insideActivity] = a medição
     * roda dentro da própria atividade, como o bloco de `heavy`; sem isso, qualquer atividade aberta conta como divisão.
     */
    public fun begin(workload: String, backend: Backend, insideActivity: Boolean = false): Measurement {
        require(NAME.matches(workload)) { "Identificador de carga inválido" }
        val open = Open(workload, backend, read(), if (insideActivity) 1 else 0)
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

    /**
     * Faixa da energia por execução em [level], com o erro de um passo do contador por medição. As que não moveram o contador
     * também entram: deixá-las fora aumentaria o valor. null com menos de [MIN_RECORDS] ou sem conhecer o passo.
     */
    internal fun range(workload: String, backend: Backend, level: EnergyLevel): ClosedFloatingPointRange<Double>? = synchronized(lock) {
        val same = records.filter { it.workload == workload && it.backend == backend && it.level == level && it.source != null }
        val source = same.lastOrNull()?.source ?: return null
        val used = same.filter { it.source == source }
        if (used.size < MIN_RECORDS) return null
        val total = used.sumOf { it.milliwattHours ?: 0.0 }
        val step = (if (source == MeterSource.ENERGY_COUNTER) energySteps.size() else chargeSteps.size()) ?: return null
        val error = used.size * if (source == MeterSource.ENERGY_COUNTER) step / 1e6 else step / 1e6 * MAX_VOLTS_MV
        val units = used.sumOf { it.units }
        return ((total - error).coerceAtLeast(0.0) / units)..((total + error) / units)
    }

    /** Toda leitura fora da tomada ensina o passo dos contadores, com ou sem medição em andamento. */
    internal fun observe(sample: BatterySample?) {
        synchronized(lock) {
            energySteps.add(sample?.energyNwh)
            chargeSteps.add(sample?.chargeUah)
        }
    }

    /**
     * Passo do contador: o primeiro quarto das quedas entre leituras seguidas, e ao menos a terceira menor. Uma queda nunca é menor
     * que o passo real, qualquer que seja o arredondamento, e recalibrações pequenas e raras não enganam. Leituras espaçadas só
     * aumentam o valor.
     */
    private class CounterStep {
        private var last: Long? = null
        private val drops = ArrayDeque<Long>()

        fun add(value: Long?) {
            if (value == null || value == last) return
            last?.let { if (value < it) drops += it - value }
            last = value
            if (drops.size > MAX_DROPS) drops.removeFirst()
        }

        fun size(): Long? = if (drops.size < MIN_DROPS) null else drops.sorted()[maxOf(MIN_DROPS, drops.size / 4) - 1]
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
        val base = TaskEnergy(open.workload, open.backend, units, durationNs / 1_000_000, level = open.start.level)
        val gap = when {
            open.start.virtual || end.virtual -> TaskGap.VIRTUAL_DEVICE
            open.shared || open.start.busy > open.own || end.begun != open.start.begun -> TaskGap.SHARED
            open.start.phase != ChargePhase.ON_BATTERY || end.phase != ChargePhase.ON_BATTERY || open.start.epoch != end.epoch -> TaskGap.NOT_ON_BATTERY
            from == null || to == null -> TaskGap.NO_COUNTER
            open.start.level != end.level -> TaskGap.LEVEL_CHANGED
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
        return if (value < 0) base.copy(gap = TaskGap.NO_CHANGE) else if (value == 0.0) base.copy(gap = TaskGap.NO_CHANGE, source = source) else base.copy(milliwattHours = value, source = source)
    }

    public companion object {
        public const val MIN_RECORDS: Int = 3
        internal const val CAPACITY = 128
        private const val MAX_DROPS = 64
        private const val MIN_DROPS = 3
        /** Tensão usada para converter o passo do contador de carga; a maior de uma célula, para não subestimar o erro. */
        private const val MAX_VOLTS_MV = 4_500
        internal const val MIN_TASK_NS = 30_000_000_000
        private val NAME = Regex("[a-z0-9][a-z0-9._-]{0,63}")
    }
}
