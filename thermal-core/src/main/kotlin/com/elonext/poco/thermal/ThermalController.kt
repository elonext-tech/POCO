package com.elonext.poco.thermal

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.NeuralEngineHost
import com.elonext.poco.core.policy.ThermalControl
import com.elonext.poco.thermal.contracts.InferenceKnob
import com.elonext.poco.thermal.contracts.InferenceTuning
import com.elonext.poco.thermal.contracts.Recovery
import com.elonext.poco.thermal.contracts.ResourceRequest
import com.elonext.poco.thermal.contracts.RiskAssessment
import com.elonext.poco.thermal.contracts.RiskReason
import com.elonext.poco.thermal.contracts.SamplingPlan
import com.elonext.poco.thermal.contracts.Support
import com.elonext.poco.thermal.contracts.ThermalActivity
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.contracts.ThermalSignal
import com.elonext.poco.thermal.contracts.ThermalTrend
import com.elonext.poco.thermal.contracts.TrustedReadings
import com.elonext.poco.thermal.contracts.TunedInference
import com.elonext.poco.thermal.governor.AcceleratorGovernor
import com.elonext.poco.thermal.governor.BackgroundWorkGovernor
import com.elonext.poco.thermal.governor.CooldownManager
import com.elonext.poco.thermal.governor.CpuGovernor
import com.elonext.poco.thermal.governor.EmergencyGuard
import com.elonext.poco.thermal.governor.InferenceOptimizer
import com.elonext.poco.thermal.governor.ResourceCoordinator
import com.elonext.poco.thermal.governor.ThermalBudgetGovernor
import com.elonext.poco.thermal.governor.ThermalProfile
import com.elonext.poco.thermal.governor.ThermalStateMachine
import com.elonext.poco.thermal.sensing.AdaptiveSampler
import com.elonext.poco.thermal.sensing.HeadroomGate
import com.elonext.poco.thermal.sensing.RiskClassifier
import com.elonext.poco.thermal.sensing.SensorReliability
import com.elonext.poco.thermal.sensing.TrendEstimator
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

public class ThermalConfig(
    /** Quanto à frente a margem é prevista; o Android aceita de 0 a 60 s. 0 desliga a previsão. */
    public val forecastSeconds: Int = 10,
    /** Tempo contínuo de melhora exigido para descer um nível. */
    public val holdNs: Long = 30_000_000_000,
    public val historySize: Int = 64,
) {
    init { require(forecastSeconds in 0..60 && holdNs > 0 && historySize in 1..1_000) { "Configuração inválida" } }
}

/** Retrato imutável; tudo nele foi decidido na mesma avaliação. */
public data class ThermalSnapshot(
    val level: ThermalRisk,
    val assessment: RiskAssessment,
    val readings: TrustedReadings,
    val trend: ThermalTrend,
    val recovery: Recovery,
    val limits: ThermalLimits,
    val capabilities: ThermalCapabilities,
    val running: Boolean,
    val sampling: SamplingPlan,
    /** Ordem da decisão; um retrato mais antigo nunca substitui um mais novo. */
    val sequence: Long = 0,
)

public sealed interface HeavyOutcome<out T> {
    public data class Done<T>(val value: T) : HeavyOutcome<T>
    /** Não começou. */
    public data class Refused(val reason: String) : HeavyOutcome<Nothing>
    /** Começou e foi interrompido pela proteção térmica. */
    public data class Interrupted(val level: ThermalRisk) : HeavyOutcome<Nothing>
}

/**
 * Decide quanto trabalho de IA o aparelho sustenta agora. Só reduz o que os pilares anteriores permitiram.
 * Em repouso não consulta nada: reage ao ouvinte do Android. Parado, o nível nunca é tratado como normal.
 * [context] roda apenas as esperas e a retomada de trabalho; as decisões são feitas em quem entrega o sinal.
 */
public class ThermalController(
    private val platform: ThermalPlatform,
    profile: ThermalProfile,
    private val clock: EngineClock,
    context: CoroutineContext,
    private val config: ThermalConfig = ThermalConfig(),
) : AutoCloseable {
    private val lock = Any()
    private val scope = CoroutineScope(context + SupervisorJob(context[Job]))
    private val reliability = SensorReliability(clock)
    private val estimator = TrendEstimator()
    private val gate = HeadroomGate(clock)
    private val machine = ThermalStateMachine(clock, config.holdNs)
    private val cooldown = CooldownManager(clock)

    @Volatile private var level = ThermalRisk.UNKNOWN
    @Volatile private var recovery = Recovery.DONE
    /** Conta os avisos do ouvinte: uma consulta iniciada antes de um aviso não pode apagá-lo. */
    private var statusEvents = 0L
    private var classifier = RiskClassifier()
    private var listener: AutoCloseable? = null
    private var timer: Job? = null
    private var running = false
    private var closed = false
    private var generation = 0
    private var readings = TrustedReadings()
    private var trend = ThermalTrend()
    private var capabilities = ThermalCapabilities(0)
    private var sampling = SamplingPlan.NONE
    private var forecasting = false
    private val failures = LinkedHashSet<String>()
    private var batteryDueNs = Long.MIN_VALUE
    private val active = HashMap<Any, ThermalActivity>()
    private val hosts = ArrayList<ThermalHost>()

    public val accelerators: AcceleratorGovernor = AcceleratorGovernor(clock)
    private val budget = ThermalBudgetGovernor(profile, { level }, { recovery }, accelerators)

    /** Para `BudgetControls(thermal = …)` do Neural Engine. */
    public val control: ThermalControl = budget
    public val cpu: CpuGovernor = CpuGovernor(::limits)
    public val resources: ResourceCoordinator = ResourceCoordinator(::limits)
    public val background: BackgroundWorkGovernor = BackgroundWorkGovernor(::limits, scope)
    public val emergency: EmergencyGuard = EmergencyGuard(::limits)
    private val optimizer = InferenceOptimizer(::limits)
    public val diagnostics: ThermalDiagnostics = ThermalDiagnostics(config.historySize, clock, ::report)

    private var latest = snapshot(RiskAssessment(ThermalRisk.UNKNOWN, listOf(RiskReason.NO_RELIABLE_READING)))
    private val _state = MutableStateFlow(latest)
    public val state: StateFlow<ThermalSnapshot> = _state.asStateFlow()

    /** Limites vigentes, já com a recuperação gradual. Consultar não toca em sensor. */
    public fun limits(): ThermalLimits = budget.limits()

    public fun tune(requested: InferenceTuning, supported: Set<InferenceKnob>): TunedInference = optimizer.tune(requested, supported)

    /** Começa a observar. Chamar de novo já em execução não faz nada. */
    public fun start() {
        val turn = synchronized(lock) {
            check(!closed) { "Controlador encerrado" }
            if (running) return
            running = true
            ++generation
        }
        val thresholds = safely("limiares", emptyMap()) { platform.headroomThresholds() }
        synchronized(lock) { classifier = RiskClassifier(thresholds) }
        val handle = safely("ouvinte", null) {
            platform.listen { state -> if (current(turn)) onStatus(state) }
        }
        val keep = synchronized(lock) { (running && turn == generation).also { if (it) listener = handle } }
        if (!keep) { release(handle); return }
        readStatus()
        evaluate(sample = true)
    }

    /** Remove o ouvinte e as esperas. As leituras deixam de valer: o nível vira desconhecido ou, se era mais alto, fica como estava. */
    public fun stop() {
        val handle = synchronized(lock) {
            if (!running) return
            running = false
            generation++
            timer?.cancel(); timer = null
            reliability.reset(); estimator.reset(); machine.pause()
            listener.also { listener = null }
        }
        release(handle)
        evaluate(sample = false)
    }

    override fun close() {
        synchronized(lock) { if (closed) return; closed = true }
        stop()
        synchronized(lock) { generation++; timer?.cancel(); timer = null; hosts.clear() }
        background.close()
        scope.cancel()
    }

    /** Reavalia agora. O intervalo mínimo entre consultas da margem continua valendo. */
    public fun refresh() { if (synchronized(lock) { running }) { readStatus(); evaluate(sample = true) } }

    /** Informa trabalho em andamento; decide a frequência das consultas. Feche ao terminar. */
    public fun begin(activity: ThermalActivity): AutoCloseable {
        val key = Any()
        synchronized(lock) { active[key] = activity }
        if (activity != ThermalActivity.IDLE && synchronized(lock) { running }) { if (statusMissing()) readStatus(); evaluate(sample = true) }
        return AutoCloseable { if (synchronized(lock) { active.remove(key) } != null) evaluate(sample = false) }
    }

    /** Tira a GPU das opções por um tempo; volta sozinha. Não libera nada que o nível atual proíba. */
    public fun suspendGpu(ms: Long) { accelerators.suspendGpu(ms); evaluate(sample = false); notifyHosts() }

    public fun suspendNpu(ms: Long) { accelerators.suspendNpu(ms); evaluate(sample = false); notifyHosts() }

    /**
     * Hospedeiro para os pilares 02, 03 e 17, com a admissão do POCO Engine e os limites térmicos juntos. Um por engine:
     * pedir de novo devolve o mesmo. Depois de [close], a política dele deixa de ser atualizada; volte a usar o engine.
     */
    public fun guard(host: NeuralEngineHost): ThermalHost = synchronized(lock) {
        check(!closed) { "Controlador encerrado" }
        hosts.firstOrNull { it.covers(host) } ?: ThermalHost(host, this, scope).also { hosts += it }
    }

    /**
     * Roda trabalho pesado sob o coordenador e a proteção de emergência. O recurso volta em sucesso, erro e
     * cancelamento, e só depois que [block] parou de fato.
     */
    public suspend fun <T> heavy(request: ResourceRequest, waitMs: Long, block: suspend () -> T): HeavyOutcome<T> = supervisorScope {
        class Box(val value: T)
        val interrupted = AtomicBoolean()
        val started = AtomicBoolean()
        val work = async(start = CoroutineStart.LAZY) {
            resources.use(request, waitMs) { started.set(true); begin(ThermalActivity.HEAVY).use { Box(block()) } }
        }
        val registration = emergency.register(request.id) { interrupted.set(true); work.cancel() }
        if (registration == null) {
            work.cancel()
            return@supervisorScope HeavyOutcome.Refused("Trabalho pesado suspenso no nível $level")
        }
        try {
            work.await()?.let { HeavyOutcome.Done(it.value) } ?: HeavyOutcome.Refused("Recurso ocupado")
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            // Um bloco pode responder ao cancelamento com outro erro; a causa continua sendo a proteção.
            when {
                !interrupted.get() -> throw e
                started.get() -> HeavyOutcome.Interrupted(level)
                else -> HeavyOutcome.Refused("Trabalho pesado suspenso no nível $level")
            }
        } finally {
            withContext(NonCancellable) { work.cancel(); work.join() }
            registration.close()
        }
    }

    /** Reavalia mesmo quando o sinal é recusado: "desconhecido" apaga o estado anterior e precisa valer na hora. */
    private fun onStatus(state: ThermalState) {
        val signal = ThermalSignal.Status(state, clock.monotonicNs())
        synchronized(lock) { statusEvents++; if (reliability.accept(signal)) estimator.add(signal) }
        evaluate(sample = false)
    }

    private fun notifyHosts() = synchronized(lock) { hosts.toList() }.forEach { it.refresh() }

    private fun current(turn: Int) = synchronized(lock) { running && turn == generation }

    /** O contrato proíbe exceção, mas um serviço de fabricante pode surpreender: vira ausência de leitura registrada. */
    private inline fun <T> safely(source: String, absent: T, call: () -> T): T = try {
        call().also { synchronized(lock) { failures -= source } }
    } catch (_: RuntimeException) {
        synchronized(lock) { failures += source }
        absent
    }

    private fun release(handle: AutoCloseable?) { safely("ouvinte", Unit) { handle?.close() } }

    private fun readStatus() {
        val (events, startedNs) = synchronized(lock) { statusEvents to clock.monotonicNs() }
        val state = safely("estado", ThermalState.UNKNOWN) { platform.status() }
        synchronized(lock) { if (running && events == statusEvents) reliability.accept(ThermalSignal.Status(state, startedNs)) }
    }

    private fun readSensors() {
        val now = clock.monotonicNs()
        if (gate.tryAcquire()) {
            // Uma consulta por intervalo. No ritmo mais rápido, a margem prevista alterna com a atual e nenhuma das duas vence;
            // nos mais lentos, só a atual, que é a que pode comprovar limitação severa.
            val ahead = synchronized(lock) {
                val fast = sampling.headroomMs == SamplingPlan.MIN_HEADROOM_MS
                forecasting = fast && !forecasting && readings.headroom != null
                if (forecasting) config.forecastSeconds else 0
            }
            safely("margem", null) { platform.headroom(ahead) }?.let { add(ThermalSignal.Headroom(it, ahead, now)) }
        }
        val due = synchronized(lock) { (now >= batteryDueNs).also { if (it) batteryDueNs = now + BATTERY_GAP_NS } }
        if (due) safely("bateria", null) { platform.battery() }?.let { add(ThermalSignal.Battery(it.batteryCelsius, it.overheated, now)) }
    }

    private fun add(signal: ThermalSignal): Unit = synchronized(lock) { if (running && reliability.accept(signal)) estimator.add(signal) }

    /** Única porta de decisão. Callbacks de terceiros rodam depois, fora da trava. */
    private fun evaluate(sample: Boolean) {
        if (sample) readSensors()
        val found = safely("capacidades", ThermalCapabilities(0)) { platform.capabilities() }
        val changed: Boolean
        val after: ThermalSnapshot
        val watching: List<ThermalHost>
        synchronized(lock) {
            capabilities = if (failures.isEmpty()) found else found.copy(limitations = found.limitations + failures.map { "Falha ao consultar $it" })
            readings = reliability.readings(statusLive = running && listener != null)
            trend = estimator.trend(clock.monotonicNs())
            val assessment = classifier.classify(readings, trend)
            val before = level
            if (running) cooldown.onStep(machine.update(assessment.risk))
            val decided = machine.level
            // Parado, um nível baixo não tem quem o confirme.
            val next = if (running || decided.severity >= ThermalRisk.UNKNOWN.severity) decided else ThermalRisk.UNKNOWN
            // Nesta ordem: quem consultar no meio de uma descida vê o orçamento já reduzido, nunca o cheio.
            recovery = cooldown.recovery()
            accelerators.held = next.severity >= ThermalRisk.ELEVATED.severity || accelerators.held && recovery.active
            level = next
            sampling = if (running) AdaptiveSampler.plan(activity(), level, trend, capabilities) else SamplingPlan.NONE
            // Sem mudança de conteúdo, o retrato é o mesmo e ninguém é acordado.
            after = snapshot(assessment, latest.sequence).let { if (it == latest) latest else it.copy(sequence = latest.sequence + 1) }
            changed = before != next || latest.limits != after.limits
            latest = after
            if (before != next) diagnostics.record(before, next, assessment.reasons)
            schedule()
            watching = if (changed) hosts.toList() else emptyList()
        }
        publish(after)
        if (changed) {
            emergency.onLevel { level }
            resources.limitsChanged()
            background.limitsChanged()
            watching.forEach { it.refresh() }
        }
    }

    /** Fora da trava: um coletor imediato roda aqui dentro e pode chamar o controlador. */
    private fun publish(after: ThermalSnapshot) {
        while (true) {
            val shown = _state.value
            if (shown.sequence >= after.sequence || _state.compareAndSet(shown, after)) return
        }
    }

    /** Uma única espera, refeita a cada decisão; sem nada pendente, nenhuma. */
    private fun schedule() {
        timer?.cancel(); timer = null
        if (closed) return
        // A suspensão pedida tem prazo e se desfaz mesmo com o controlador parado; o resto só interessa em execução.
        val suspended = listOf(accelerators.gpuSuspendedMs(), accelerators.npuSuspendedMs()).filter { it > 0 }
        val waits = suspended + if (!running) emptyList() else listOfNotNull(
            sampling.headroomMs?.coerceAtLeast(gate.remainingMs()), sampling.batteryMs, machine.holdRemainingMs(),
            // Em nível elevado ou pior a recuperação está parada; não há etapa a esperar.
            recovery.takeIf { it.active && level.severity < ThermalRisk.ELEVATED.severity }?.remainingMs,
            // Sem ouvinte, o estado precisa ser consultado enquanto há trabalho ou calor; em repouso, não.
            // Sem ouvinte, a última leitura vence mesmo que nada mais aconteça: confere uma vez, sem consultar sensor.
            READING_LIFE_MS.takeIf { listener == null && readings.reliable },
            STATUS_POLL_MS.takeIf { (listener == null || readings.status == null) && capabilities.status != Support.UNSUPPORTED && (activity() != ThermalActivity.IDLE || level.severity > ThermalRisk.UNKNOWN.severity || level.severity > 0 && readings.status != null) },
        )
        val wait = (waits.minOrNull() ?: return).coerceAtLeast(MIN_WAIT_MS)
        val turn = generation
        val observing = running
        val probing = sampling != SamplingPlan.NONE
        timer = scope.launch { delay(wait); if (synchronized(lock) { !closed && turn == generation }) { if (observing && statusMissing()) readStatus(); evaluate(sample = observing && probing); notifyHosts() } }
    }

    private fun statusMissing() = synchronized(lock) { listener == null || readings.status == null }

    private fun activity() = active.values.maxOrNull() ?: ThermalActivity.IDLE

    private fun snapshot(assessment: RiskAssessment, sequence: Long = 0) =
        ThermalSnapshot(level, assessment, readings, trend, recovery, limits(), capabilities, running, sampling, sequence)

    private fun report() = _state.value to background.pending()

    private companion object {
        const val STATUS_POLL_MS = 20_000L
        const val READING_LIFE_MS = 30_500L
        const val BATTERY_GAP_NS = 10_000_000_000
        /** Impede que um resto de poucos milissegundos vire uma sequência de despertares. */
        const val MIN_WAIT_MS = 250L
    }
}
