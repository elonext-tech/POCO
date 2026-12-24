package com.elonext.poco.battery

import com.elonext.poco.battery.contracts.Autonomy
import com.elonext.poco.battery.contracts.BatteryCapabilities
import com.elonext.poco.battery.contracts.BatteryPlatform
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.Consumption
import com.elonext.poco.battery.contracts.EnergyActivity
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.battery.contracts.EnergyProfile
import com.elonext.poco.battery.contracts.EnergyReason
import com.elonext.poco.battery.contracts.EnergyTuning
import com.elonext.poco.battery.contracts.PowerConditions
import com.elonext.poco.battery.contracts.ReadingIssue
import com.elonext.poco.battery.governor.AcceleratorEnergyGovernor
import com.elonext.poco.battery.governor.ChargingWindow
import com.elonext.poco.battery.governor.CriticalBatteryGuard
import com.elonext.poco.battery.governor.EnergyBudget
import com.elonext.poco.battery.governor.EnergyHardware
import com.elonext.poco.battery.governor.EnergyOptimizer
import com.elonext.poco.battery.governor.EnergyProfiles
import com.elonext.poco.battery.governor.EnergyScheduler
import com.elonext.poco.battery.governor.SchedulerView
import com.elonext.poco.battery.governor.WakeupGovernor
import com.elonext.poco.battery.governor.WindowFit
import com.elonext.poco.battery.meter.ConsumptionMeter
import com.elonext.poco.battery.meter.MeterPoint
import com.elonext.poco.battery.meter.TaskEnergyLedger
import com.elonext.poco.battery.sensing.ChargeAnalyzer
import com.elonext.poco.battery.sensing.LevelAssessment
import com.elonext.poco.battery.sensing.LevelClassifier
import com.elonext.poco.battery.sensing.LevelStateMachine
import com.elonext.poco.battery.sensing.ReadingReliability
import com.elonext.poco.battery.sensing.TrustedBattery
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.BatteryIntelligence
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.thermal.contracts.InferenceKnob
import com.elonext.poco.thermal.contracts.InferenceTuning
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.CoroutineContext

public class BatteryConfig(
    /** Leitura mais nova que isto serve para decidir sem consultar o Android de novo. */
    public val freshMs: Long = 60_000,
    /** Leitura mais velha que isto não vale mais nada. */
    public val lifeMs: Long = 600_000,
    /** Tempo contínuo de melhora exigido para cada degrau. */
    public val holdMs: Long = 30_000,
    public val historySize: Int = 64,
    public val maxQueue: Int = 32,
) {
    init { require(freshMs in 0..lifeMs && lifeMs > 0 && holdMs > 0 && historySize in 1..1_000 && maxQueue in 1..1_000) { "Configuração inválida" } }
}

/** Retrato imutável; tudo nele foi decidido na mesma avaliação. [sequence] só cresce. */
public data class BatterySnapshot(
    val level: EnergyLevel,
    val reasons: List<EnergyReason>,
    val sample: BatterySample?,
    val issues: Set<ReadingIssue>,
    val phase: ChargePhase,
    val conditions: PowerConditions,
    val consumption: Consumption,
    val autonomy: Autonomy?,
    val profile: EnergyProfile,
    val limits: EnergyLimits,
    val capabilities: BatteryCapabilities,
    val running: Boolean,
    val sequence: Long = 0,
)

public sealed interface EnergyOutcome<out T> {
    public data class Done<T>(val value: T) : EnergyOutcome<T>
    /** Não começou. */
    public data class Refused(val reason: String) : EnergyOutcome<Nothing>
    /** Começou e foi interrompido porque a bateria ficou crítica. */
    public data object Interrupted : EnergyOutcome<Nothing>
}

/**
 * Battery Intelligence. Decide quanto trabalho de IA a bateria sustenta agora; só reduz o que os pilares anteriores permitiram.
 * Em repouso não consulta nada: reage aos avisos do Android. Parado, o nível nunca é tratado como normal.
 * [profile] null = escolhido pela leitura e por [hardware]. [context] roda só esperas e trabalho de segundo plano.
 */
public class BatteryController(
    private val platform: BatteryPlatform,
    private val clock: EngineClock,
    context: CoroutineContext,
    private val config: BatteryConfig = BatteryConfig(),
    profile: EnergyProfile? = null,
    private val hardware: EnergyHardware? = null,
) : AutoCloseable {
    /** O que os consumidores leem sem trava, trocado de uma vez. */
    private class Shared(val limits: EnergyLimits, val phase: ChargePhase, val conditions: PowerConditions, val running: Boolean)

    private val lock = Any()
    private val scope = CoroutineScope(context + SupervisorJob(context[Job]))
    private val reliability = ReadingReliability(config.lifeMs * NS_PER_MS)
    private val charger = ChargeAnalyzer()
    private val machine = LevelStateMachine(config.holdMs * NS_PER_MS)
    private val meter = ConsumptionMeter { capabilities.virtual }

    // Usados só dentro de lock, salvo os voláteis.
    private val fixedProfile = profile != null
    private var active: EnergyProfile = profile ?: EnergyProfiles.of(null)
    private var classifier = LevelClassifier(active)
    @Volatile private var capabilities = BatteryCapabilities(0)
    @Volatile private var shared = Shared(active.of(EnergyLevel.UNKNOWN), ChargePhase.UNKNOWN, PowerConditions(), false)
    private var listener: AutoCloseable? = null
    private var timer: Job? = null
    private var running = false
    private var closed = false
    private var generation = 0
    private var epoch = 0
    private var sampledNs = Long.MIN_VALUE
    private var settleNs: Long? = null
    /** Ordem em que as leituras foram pedidas: uma que demorou não desfaz a mais nova. */
    private var asked = 0L
    private var applied = 0L
    /** Atividades abertas até hoje, para saber se uma medição foi dividida. */
    private var begun = 0
    /** Porcentagem em que a capacidade foi estimada; a de maior carga é a mais precisa. */
    private var estimatedAt = 0
    private var conditions = PowerConditions()
    private val failures = LinkedHashSet<String>()
    private val activities = HashMap<Any, EnergyActivity>()
    private val hosts = ArrayList<BatteryHost>()

    /** Para `BudgetControls(battery = …)` do Neural Engine. */
    public val control: BatteryIntelligence = BatteryIntelligence { policy, _ -> freshen(); restrict(policy) }
    public val ledger: TaskEnergyLedger = TaskEnergyLedger(::point)
    public val accelerators: AcceleratorEnergyGovernor = AcceleratorEnergyGovernor(::limits, ledger)
    public val scheduler: EnergyScheduler = EnergyScheduler(
        { shared.let { SchedulerView(it.limits, it.phase, it.conditions, it.running) } }, scope, config.maxQueue,
        object : EnergyScheduler.Hooks {
            override fun freshen() = this@BatteryController.freshen()
            override fun begin(activity: EnergyActivity) = this@BatteryController.begin(activity)
            override fun protect(id: String, cancel: () -> Unit) = critical.register(id, cancel)
            override fun waiting() { synchronized(lock) { if (timer == null) schedule(clock.monotonicNs()) } }
        },
    )
    public val critical: CriticalBatteryGuard = CriticalBatteryGuard { shared.limits.level }
    public val wakeups: WakeupGovernor = WakeupGovernor(::limits)
    private val optimizer = EnergyOptimizer(::limits)
    public val diagnostics: BatteryDiagnostics = BatteryDiagnostics(config.historySize, clock, ::report)

    private var latest = BatterySnapshot(
        EnergyLevel.UNKNOWN, listOf(EnergyReason.NO_READING), null, setOf(ReadingIssue.NO_READING), ChargePhase.UNKNOWN, conditions, Consumption(), null,
        active, shared.limits, capabilities, false,
    )
    private val _state = MutableStateFlow(latest)
    public val state: StateFlow<BatterySnapshot> = _state.asStateFlow()

    /** Limites vigentes. Consultar não toca no Android. */
    public fun limits(): EnergyLimits = shared.limits

    public fun restrict(policy: ResourcePolicy): ResourcePolicy = EnergyBudget.apply(policy, shared.limits)

    public fun tune(requested: InferenceTuning, supported: Set<InferenceKnob>): EnergyTuning = optimizer.tune(requested, supported)

    /** O trabalho cabe no tempo que resta na tomada? */
    public fun chargingFits(durationMs: Long): WindowFit { freshen(); return synchronized(lock) { ChargingWindow.fits(durationMs, latest.phase, latest.sample) } }

    /** Começa a observar. Chamar de novo já em execução não faz nada; depois de [close], lança [IllegalStateException]. */
    public fun start() {
        val turn = synchronized(lock) {
            check(!closed) { "Controlador encerrado" }
            if (running) return
            running = true
            ++generation
        }
        // Recusar o ouvinte e falhar dão no mesmo: fica a limitação, e as leituras antes de cada decisão continuam.
        val handle = safely("ouvinte", null) { platform.listen { if (current(turn)) onEvent() } ?: throw UnsupportedOperationException() }
        val keep = synchronized(lock) { (running && turn == generation).also { if (it) listener = handle } }
        if (!keep) { release(handle); return }
        evaluate(sample = true)
    }

    /** Remove o ouvinte e as esperas. As leituras deixam de valer: o nível vira desconhecido ou, se era pior, fica como estava. */
    public fun stop() {
        val handle = synchronized(lock) {
            if (!running) return
            running = false
            generation++
            timer?.cancel(); timer = null; settleNs = null
            reliability.reset(); charger.reset(); meter.reset(); machine.pause(clock.monotonicNs())
            epoch++
            sampledNs = Long.MIN_VALUE
            // Parado, uma recarga passa sem ser vista; a próxima leitura refaz a estimativa.
            estimatedAt = 0
            listener.also { listener = null }
        }
        release(handle)
        evaluate(sample = false)
    }

    override fun close() {
        synchronized(lock) { if (closed) return; closed = true }
        // Antes de parar, para que a parada não solte a fila.
        scheduler.close()
        stop()
        synchronized(lock) { generation++; timer?.cancel(); timer = null; hosts.clear() }
        scope.cancel()
        safely("encerramento", Unit) { platform.close() }
    }

    /** Relê agora. */
    public fun refresh() { if (synchronized(lock) { running }) evaluate(sample = true) }

    /** Relê só se a última leitura passou do prazo. Chamado antes de decidir trabalho; comandos rápidos não esperam por isto. */
    internal fun freshen() {
        val due = synchronized(lock) { running && (sampledNs == Long.MIN_VALUE || clock.monotonicNs() - sampledNs > config.freshMs * NS_PER_MS) }
        if (due) evaluate(sample = true)
    }

    /** Informa trabalho em andamento; decide a frequência das leituras. Feche ao terminar. */
    public fun begin(activity: EnergyActivity): AutoCloseable {
        val key = Any()
        synchronized(lock) { activities[key] = activity; begun++ }
        if (synchronized(lock) { running }) evaluate(sample = true)
        return AutoCloseable { if (synchronized(lock) { activities.remove(key) } != null) evaluate(sample = false) }
    }

    /**
     * Hospedeiro para os pilares 02, 03 e 17, com a admissão dos anteriores e os limites da bateria. Um por hospedeiro: pedir de
     * novo devolve o mesmo. Depois de [close], a política dele deixa de ser atualizada; volte a usar o anterior.
     */
    public fun guard(host: NeuralEngineHost): BatteryHost = synchronized(lock) {
        check(!closed) { "Controlador encerrado" }
        hosts.firstOrNull { it.covers(host) } ?: BatteryHost(host, this, scope).also { hosts += it }
    }

    /** Roda trabalho pesado sob a proteção de bateria crítica. Só retorna depois que [block] parou de fato. Não reserva vaga: peça ao hospedeiro. */
    public suspend fun <T> heavy(id: String, block: suspend () -> T): EnergyOutcome<T> = supervisorScope {
        freshen()
        val refused = EnergyOutcome.Refused("Trabalho pesado suspenso para poupar bateria")
        if (limits().maxHeavy == 0) return@supervisorScope refused
        val interrupted = AtomicBoolean()
        val started = AtomicBoolean()
        val work = async(start = CoroutineStart.LAZY) {
            begin(EnergyActivity.HEAVY).use {
                // Abrir a atividade relê a bateria: se o nível caiu agora, o bloco nem começa.
                currentCoroutineContext().ensureActive()
                if (limits().maxHeavy == 0) return@async refused
                started.set(true)
                EnergyOutcome.Done(block())
            }
        }
        val registration = critical.register(id) { interrupted.set(true); work.cancel() }
        if (registration == null) { work.cancel(); return@supervisorScope refused }
        try {
            work.await()
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            // Um bloco pode responder ao cancelamento com outro erro; a causa continua sendo a proteção.
            if (!interrupted.get()) throw e
            if (started.get()) EnergyOutcome.Interrupted else refused
        } finally {
            withContext(NonCancellable) { work.cancel(); work.join() }
            registration.close()
        }
    }

    /** O valor do sistema pode chegar pouco depois do aviso: relê agora e de novo em seguida. */
    private fun onEvent() {
        synchronized(lock) { settleNs = clock.monotonicNs() + SETTLE_MS * NS_PER_MS }
        evaluate(sample = true)
    }

    private fun current(turn: Int) = synchronized(lock) { running && turn == generation }

    /** O contrato proíbe exceção, mas um serviço de fabricante pode surpreender: vira ausência de leitura registrada. */
    private inline fun <T> safely(source: String, absent: T, call: () -> T): T = try {
        call().also { synchronized(lock) { failures -= source } }
    } catch (_: RuntimeException) {
        synchronized(lock) { failures += source }
        absent
    }

    private fun release(handle: AutoCloseable?) { if (handle != null) safely("ouvinte", Unit) { handle.close() } }

    /** Leitura nova para medir uma tarefa, com a fase conferida. */
    private fun point(): MeterPoint {
        val since = clock.monotonicNs()
        refresh()
        return synchronized(lock) { MeterPoint(latest.sample?.takeIf { it.atNs >= since }, latest.phase, epoch, capabilities.virtual, latest.level, activities.size, begun) }
    }

    /** Única porta de decisão. Chamadas ao sistema e avisos a terceiros ficam fora da trava. */
    private fun evaluate(sample: Boolean) {
        val turn: Int
        val ticket: Long
        synchronized(lock) { turn = generation; ticket = ++asked }
        val reading = if (sample) safely("bateria", null) { platform.sample() } else null
        val power = if (sample) safely("economia e sono", null) { platform.conditions() } else null
        val found = safely("capacidades", BatteryCapabilities(0)) { platform.capabilities() }
        val after: BatterySnapshot
        val changed: Boolean
        val watching: List<BatteryHost>
        synchronized(lock) {
            val now = clock.monotonicNs()
            capabilities = if (failures.isEmpty()) found else found.copy(limitations = found.limitations + failures.map { "Falha ao consultar $it" })
            // Uma leitura pedida antes de parar não vale para a execução seguinte.
            if (sample && running && turn == generation) {
                sampledNs = now
                if (reading != null) reliability.accept(reading, now, late = ticket < applied)
                if (power != null && ticket >= applied) conditions = power
                applied = maxOf(applied, ticket)
            }
            if (!running) conditions = PowerConditions()
            settleNs?.let { if (now >= it) settleNs = null }
            val trusted = reliability.current(now)
            val before = latest
            // Leitura contraditória não diz como a energia entra.
            val phase = if (trusted.contradictory) ChargePhase.UNKNOWN else charger.phase(trusted.sample)
            if (phase != before.phase) epoch++
            // A cada recarga, a mesma carga de antes já refaz a estimativa: um contador recalibrado não vale para sempre.
            if (before.phase == ChargePhase.ON_BATTERY && phase != ChargePhase.ON_BATTERY && phase != ChargePhase.UNKNOWN) estimatedAt = maxOf(estimatedAt - 1, 0)
            if (phase == ChargePhase.ON_BATTERY) ledger.observe(trusted.sample)
            meter.add(trusted.sample, phase)
            chooseProfile(trusted.sample)
            val consumption = meter.consumption()
            val autonomy = meter.autonomy()
            val assessment = decide(trusted, phase, autonomy, now)
            val limits = active.of(assessment.level)
            val resumed = shared.running != running
            shared = Shared(limits, phase, conditions, running)
            // Sem mudança de conteúdo, o retrato é o mesmo e ninguém é acordado.
            val next = BatterySnapshot(assessment.level, assessment.reasons, trusted.sample, trusted.issues, phase, conditions, consumption, autonomy, active, limits, capabilities, running, before.sequence)
            after = if (next == before) before else next.copy(sequence = before.sequence + 1)
            changed = resumed || before.limits != limits || before.phase != phase || before.conditions != conditions
            latest = after
            if (before.level != after.level) diagnostics.record(before.level, after.level, after.reasons)
            schedule(now)
            watching = if (changed) hosts.toList() else emptyList()
        }
        publish(after)
        if (changed) {
            critical.changed()
            scheduler.changed()
            watching.forEach { it.refresh() }
        }
    }

    private fun chooseProfile(sample: BatterySample?) {
        if (fixedProfile) return
        val percent = sample?.percent ?: 0
        // Uma estimativa só dá lugar a outra feita com mais carga. Refazê-la a cada ponto da descarga faria o perfil alternar.
        if (hardware?.capacityMah == null && percent <= estimatedAt) return
        val capacity = hardware?.capacityMah ?: EnergyProfiles.capacityMah(percent, sample?.chargeUah) ?: return
        if (hardware?.capacityMah == null) estimatedAt = percent
        val chosen = EnergyProfiles.of((hardware ?: EnergyHardware()).copy(capacityMah = capacity))
        if (chosen != active) { active = chosen; classifier = LevelClassifier(chosen) }
    }

    private fun decide(trusted: TrustedBattery, phase: ChargePhase, autonomy: Autonomy?, now: Long): LevelAssessment {
        if (!running) return LevelAssessment(machine.level, listOf(EnergyReason.NO_READING))
        var raw = classifier.classify(trusted.sample, phase, conditions.powerSave, autonomy)
        // Sinais que se desmentem não comprovam bateria boa, nem na primeira leitura.
        if (trusted.contradictory && raw.level == EnergyLevel.NORMAL) raw = raw.copy(level = EnergyLevel.UNKNOWN)
        var cautious = classifier.classify(trusted.sample, phase, conditions.powerSave, autonomy, MARGIN_PERCENT).level
        val blind = trusted.sample?.percent == null
        if (trusted.contradictory || blind) cautious = maxOf(cautious, raw.level, machine.level, compareBy { it.severity })
        val level = machine.update(raw.level, cautious, now, trusted.contradictory || blind || EnergyReason.CHARGING in raw.reasons)
        val notes = listOfNotNull(EnergyReason.CONTRADICTION.takeIf { trusted.contradictory }, EnergyReason.HELD.takeIf { level.severity > raw.level.severity })
        return LevelAssessment(level, raw.reasons + notes)
    }

    /** Fora da trava: um coletor imediato roda aqui dentro e pode chamar o controlador. */
    private fun publish(after: BatterySnapshot) {
        while (true) {
            val shown = _state.value
            if (shown.sequence >= after.sequence || _state.compareAndSet(shown, after)) return
        }
    }

    /** Uma única espera, refeita a cada decisão; sem nada pendente, nenhuma. Não segura o sono do aparelho. */
    private fun schedule(now: Long) {
        timer?.cancel(); timer = null
        if (closed || !running) return
        val phase = latest.phase
        val waits = listOfNotNull(
            when (activities.values.maxOrNull()) { EnergyActivity.HEAVY -> HEAVY_MS; EnergyActivity.LIGHT -> LIGHT_MS; null -> null },
            machine.holdRemainingNs(now)?.div(NS_PER_MS),
            settleNs?.let { (it - now) / NS_PER_MS },
            // Na tomada com o nível ainda reduzido, a carga sobe sem nenhum aviso do Android.
            RECOVERY_MS.takeIf { latest.level != EnergyLevel.NORMAL && (phase == ChargePhase.CHARGING || phase == ChargePhase.FULL) && !onlyPowerSave() },
            // Uso do aplicativo, restrição e carregador fraco que se recupera não têm aviso do Android.
            maxOf(QUEUE_MS, shared.limits.minWakeMs).takeIf { scheduler.hasQueue },
        )
        val wait = (waits.minOrNull() ?: return).coerceAtLeast(MIN_WAIT_MS)
        val turn = generation
        timer = scope.launch { delay(wait); if (current(turn)) {
            evaluate(sample = true)
            // Mesmo sem mudança a anunciar, a fila é conferida: é a garantia contra um aviso perdido.
            if (scheduler.hasQueue) scheduler.changed()
        } }
    }

    /** A economia tem aviso próprio: com carga de sobra não há o que esperar da tomada. */
    private fun onlyPowerSave() = conditions.powerSave == true && (latest.sample?.percent ?: 0) > active.attentionPercent + MARGIN_PERCENT

    private fun report(history: List<EnergyEvent>): BatteryReport = _state.value.let { s ->
        BatteryReport(
            s.level, s.reasons, s.issues, s.phase, s.sample, s.conditions, s.consumption, s.autonomy, s.profile.size, s.profile.calibrated, s.limits,
            scheduler.pending().size, ledger.records().size, s.capabilities, history,
        )
    }

    private companion object {
        const val NS_PER_MS = 1_000_000L
        const val MARGIN_PERCENT = 2
        const val HEAVY_MS = 30_000L
        const val LIGHT_MS = 60_000L
        const val RECOVERY_MS = 60_000L
        const val QUEUE_MS = 300_000L
        const val SETTLE_MS = 2_000L
        /** Impede que um resto de poucos milissegundos vire uma sequência de despertares. */
        const val MIN_WAIT_MS = 250L
    }
}
