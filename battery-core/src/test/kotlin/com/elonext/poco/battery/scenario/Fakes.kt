@file:OptIn(ExperimentalCoroutinesApi::class)

package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.*
import com.elonext.poco.battery.contracts.*
import com.elonext.poco.battery.governor.*
import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.*
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.Selection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal const val SECOND = 1_000L
internal const val MINUTE = 60_000L
internal const val HOUR = 3_600_000L
internal const val NS = 1_000_000L

/** 30, 15 e 5%: os limites declarados do perfil médio. */
internal val STANDARD: EnergyProfile = EnergyProfiles.of(EnergyHardware(5_000, 8, 8_000))
internal val PROFILES: List<EnergyProfile> = listOf(EnergyProfiles.of(null), STANDARD, EnergyProfiles.of(EnergyHardware(6_500, 8, 12_000)))

/** Do melhor para o pior. Desconhecido tem o mesmo cuidado de atenção. */
internal val WORSENING = listOf(EnergyLevel.NORMAL, EnergyLevel.ATTENTION, EnergyLevel.LOW, EnergyLevel.CRITICAL)

/** Aparelho falso: conta leituras e ouvintes, e falha quando o teste manda. */
internal class FakeBattery(private val clock: EngineClock) : BatteryPlatform {
    private val lock = Any()
    private val active = ArrayList<() -> Unit>()

    @Volatile var percent: Int? = 80
    @Volatile var status: ChargeStatus? = ChargeStatus.DISCHARGING
    @Volatile var plug: PlugSource? = PlugSource.NONE
    @Volatile var millivolts: Int? = 4_000
    @Volatile var chargeUah: Long? = null
    @Volatile var energyNwh: Long? = null
    @Volatile var currentUa: Long? = null
    @Volatile var lowFlag: Boolean? = null
    @Volatile var chargeRemainingMs: Long? = null
    /** Desvio do instante da leitura em relação ao relógio. */
    @Volatile var skewMs = 0L
    @Volatile var conditions = PowerConditions()
    @Volatile var capabilities = BatteryCapabilities(36, false, Support.SUPPORTED, Support.SUPPORTED, Support.UNSUPPORTED, Support.SUPPORTED, Support.SUPPORTED, Support.SUPPORTED, Support.SUPPORTED, Support.SUPPORTED)
    @Volatile var failSample = false
    @Volatile var failConditions = false
    @Volatile var failCapabilities = false
    @Volatile var failListen = false
    @Volatile var acceptsListener = true
    private val reads = AtomicInteger()
    val samples: Int get() = reads.get()
    val listeners: Int get() = synchronized(lock) { active.size }

    fun emit() = synchronized(lock) { active.toList() }.forEach { it() }

    fun unplugged(percent: Int? = this.percent) { this.percent = percent; plug = PlugSource.NONE; status = ChargeStatus.DISCHARGING }
    fun plugged(status: ChargeStatus = ChargeStatus.CHARGING, percent: Int? = this.percent) { this.percent = percent; plug = PlugSource.AC; this.status = status }

    override fun capabilities(): BatteryCapabilities = if (failCapabilities) throw SecurityException(SECRET) else capabilities
    override fun conditions(): PowerConditions = if (failConditions) throw SecurityException(SECRET) else conditions
    override fun sample(): BatterySample {
        reads.incrementAndGet()
        if (failSample) throw IllegalStateException(SECRET)
        return BatterySample(clock.monotonicNs() + skewMs * NS, percent, status, plug, millivolts, chargeUah, energyNwh, currentUa, lowFlag, chargeRemainingMs)
    }
    override fun listen(listener: () -> Unit): AutoCloseable? {
        if (failListen) throw SecurityException(SECRET)
        if (!acceptsListener) return null
        synchronized(lock) { active += listener }
        val closed = AtomicBoolean()
        return AutoCloseable { if (closed.compareAndSet(false, true)) synchronized(lock) { active.remove(listener) } }
    }
    override fun close() {}

    companion object { const val SECRET = "conteudo-privado-do-fabricante" }
}

/** Admissão real do pilar 01; a política pode mudar durante o teste. */
internal class FakeHost(initial: ResourcePolicy = roomy()) : NeuralEngineHost {
    private val governor = ResourceGovernor(initial)
    override val policy = MutableStateFlow(initial)
    override val capabilities: StateFlow<CapabilitySnapshot> = MutableStateFlow(CapabilitySnapshot())
    var selection = Selection(listOf(Backend.GPU, Backend.CPU_OPTIMIZED, Backend.CPU_BASIC), emptyList(), "teste")
    override fun select(operation: Operation): Selection = selection
    override fun admit(request: WorkRequest): Admission = governor.admit(request)
    fun change(policy: ResourcePolicy) { governor.update(policy); this.policy.value = policy }

    /** Nenhuma vaga, trabalho pesado ou memória ficou presa. */
    fun assertFree(message: String = "") {
        val p = policy.value
        val all = List(p.maxConcurrency) { i -> admit(WorkRequest("sonda", WorkPriority.CRITICAL, if (i == 0) p.memoryBudgetMb else 0, heavy = i < p.maxHeavyOperations)) }
        try { assertTrue("$message: ficou vaga presa: $all", all.all { it is Admission.Granted }) } finally { all.forEach { (it as? Admission.Granted)?.close() } }
    }
}

internal fun roomy(memoryMb: Int = 1_000, concurrency: Int = 4, heavy: Int = 2) = ResourcePolicy(
    PerformanceProfile.PRO, memoryMb, concurrency, heavy, 10_000, Backend.entries - Backend.EXTERNAL, WorkPriority.entries.toSet(), emptySet(), emptySet(),
)

internal fun ask(priority: WorkPriority = WorkPriority.USER_VISIBLE, memoryMb: Int = 1, heavy: Boolean = false) = WorkRequest("teste", priority, memoryMb, heavy)
internal fun Admission.granted(message: String = ""): Admission.Granted = this as? Admission.Granted ?: throw AssertionError("$message: esperava vaga, veio $this")
internal fun Admission.refused(message: String = ""): String {
    if (this is Admission.Granted) { close(); throw AssertionError("$message: esperava recusa") }
    return (this as Admission.Refused).reason.also { assertTrue("$message: recusa sem motivo", it.isNotBlank()) }
}

internal class VirtualClock(private val scheduler: TestCoroutineScheduler) : EngineClock {
    override fun wallMs(): Long = 1_700_000_000_000 + scheduler.currentTime
    override fun monotonicNs(): Long = (1_000_000 + scheduler.currentTime) * NS
}

internal class Lab(val scheduler: TestCoroutineScheduler, profile: EnergyProfile? = STANDARD, config: BatteryConfig = BatteryConfig()) : AutoCloseable {
    val clock = VirtualClock(scheduler)
    val phone = FakeBattery(clock)
    val parent: Job = SupervisorJob()
    val controller = BatteryController(phone, clock, StandardTestDispatcher(scheduler) + parent, config, profile)
    val snapshot: BatterySnapshot get() = controller.state.value
    val level: EnergyLevel get() = snapshot.level
    val nowMs: Long get() = scheduler.currentTime

    /** Corrotinas vivas do controlador: sem hospedeiro nem trabalho em fila, só pode ser a espera da próxima leitura. */
    val waits: Int get() = parent.children.sumOf { it.children.count() }

    fun start() { controller.start(); settle() }
    fun settle() = scheduler.runCurrent()
    fun advance(ms: Long) { scheduler.advanceTimeBy(ms); scheduler.runCurrent() }
    fun emit() { phone.emit(); settle() }
    fun change(edit: FakeBattery.() -> Unit) { phone.edit(); emit() }
    fun percent(value: Int?) = change { percent = value }
    override fun close() { controller.close(); settle() }
}

/** Monta, inicia, roda e fecha, tudo no relógio virtual, conferindo que nada sobra. */
internal fun scenario(
    setup: FakeBattery.() -> Unit = {}, profile: EnergyProfile? = STANDARD, config: BatteryConfig = BatteryConfig(), body: suspend TestScope.(Lab) -> Unit,
) = runTest {
    val lab = Lab(testScheduler, profile, config)
    lab.use { lab.phone.setup(); lab.start(); body(lab) }
    assertEquals("ouvinte sobrando", 0, lab.phone.listeners)
    assertEquals("corrotina sobrando", 0, lab.parent.children.count())
}

internal fun realTime(body: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000, body) }
internal fun events(): MutableList<String> = Collections.synchronizedList(ArrayList())
internal fun assertUp(message: String, better: Int, worse: Int) = assertTrue("$message: pior nível permite $worse, melhor permite $better", worse <= better)
