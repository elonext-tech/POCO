package com.elonext.poco.core.policy

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.MemoryPressure
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.runtime.Backend
import kotlinx.serialization.Serializable

@Serializable
public enum class WorkPriority { CRITICAL, USER_VISIBLE, BACKGROUND, OPPORTUNISTIC }

@Serializable
public enum class PolicyCondition {
    THERMAL_CRITICAL, THERMAL_SEVERE, MEMORY_CRITICAL, MEMORY_LOW, POWER_SAVE, BATTERY_LOW, APP_IN_BACKGROUND
}

/** Limites sempre finitos: o construtor recusa qualquer política ilimitada. */
@Serializable
public data class ResourcePolicy(
    val profile: PerformanceProfile,
    val memoryBudgetMb: Int,
    val maxConcurrency: Int,
    val maxHeavyOperations: Int,
    val operationTimeoutMs: Long,
    val backendPreference: List<Backend>,
    /** Classes de trabalho aceitas no estado atual. */
    val allowedPriorities: Set<WorkPriority>,
    val suspendWhen: Set<PolicyCondition>,
    val degradeWhen: Set<PolicyCondition>,
    val restrictions: List<String> = emptyList(),
) {
    init {
        require(memoryBudgetMb in 1..MAX_MEMORY_MB) { "memoryBudgetMb=$memoryBudgetMb" }
        require(maxConcurrency in 1..MAX_CONCURRENCY) { "maxConcurrency=$maxConcurrency" }
        require(maxHeavyOperations in 0..maxConcurrency) { "maxHeavyOperations=$maxHeavyOperations" }
        require(operationTimeoutMs in 1..MAX_TIMEOUT_MS) { "operationTimeoutMs=$operationTimeoutMs" }
        require(Backend.CPU_BASIC in backendPreference) { "CPU básica é obrigatória como último recurso" }
    }

    public companion object {
        public const val MAX_MEMORY_MB: Int = 4096
        public const val MAX_CONCURRENCY: Int = 8
        public const val MAX_TIMEOUT_MS: Long = 60_000

        public val CONSERVATIVE: ResourcePolicy = ResourcePolicy(
            profile = PerformanceProfile.ULTRA_LITE,
            memoryBudgetMb = 32,
            maxConcurrency = 1,
            maxHeavyOperations = 0,
            operationTimeoutMs = 2_000,
            backendPreference = listOf(Backend.CPU_BASIC),
            allowedPriorities = setOf(WorkPriority.CRITICAL, WorkPriority.USER_VISIBLE),
            suspendWhen = PolicyCondition.entries.toSet() - PolicyCondition.APP_IN_BACKGROUND,
            degradeWhen = emptySet(),
            restrictions = listOf("Política conservadora: informações insuficientes"),
        )
    }
}

public object ResourcePolicyEngine {
    private class Limits(val memoryPercent: Int, val memoryCapMb: Int, val concurrency: Int, val heavy: Int, val timeoutMs: Long)

    private val table = mapOf(
        PerformanceProfile.ULTRA_LITE to Limits(3, 64, 1, 0, 2_000),
        PerformanceProfile.LITE to Limits(5, 192, 2, 1, 5_000),
        PerformanceProfile.BALANCED to Limits(8, 512, 3, 1, 10_000),
        PerformanceProfile.PERFORMANCE to Limits(12, 1024, 4, 2, 15_000),
        PerformanceProfile.PRO to Limits(16, 2048, 6, 2, 20_000),
        PerformanceProfile.ULTRA to Limits(20, 3072, 8, 3, 30_000),
    )

    public fun derive(decision: AdaptiveDecision, caps: CapabilitySnapshot, state: SystemState): ResourcePolicy {
        val physicalMb = caps.amount("memory.physical")?.div(MB)
        val availableMb = (state.availableMemoryBytes ?: caps.amount("memory.available"))?.div(MB)
        val cores = (caps.amount("cpu.cores-online") ?: caps.amount("cpu.cores-configured"))?.toInt()
        if (physicalMb == null || availableMb == null || cores == null) {
            return conservative(state)
        }
        val limits = table.getValue(decision.profile)
        val thresholdMb = (caps.amount("memory.low-threshold") ?: 0) / MB
        // Nunca reserva mais do que metade do que sobra acima do limite de pouca memória do Android.
        val headroom = ((availableMb - thresholdMb) / 2).coerceAtLeast(0)
        val budget = minOf(physicalMb * limits.memoryPercent / 100, headroom, limits.memoryCapMb.toLong()).coerceAtLeast(16).toInt()
        val concurrency = minOf(limits.concurrency, (cores - 1).coerceAtLeast(1))
        val active = activeConditions(state)
        return ResourcePolicy(
            profile = decision.profile,
            memoryBudgetMb = budget,
            maxConcurrency = concurrency,
            maxHeavyOperations = if (active.any { it in suspend || it in degrade }) 0 else minOf(limits.heavy, concurrency),
            operationTimeoutMs = limits.timeoutMs,
            backendPreference = preference(decision.profile, active),
            allowedPriorities = priorities(active),
            suspendWhen = suspend,
            degradeWhen = degrade,
            restrictions = active.map { "Condição ativa: $it" },
        )
    }

    public fun activeConditions(state: SystemState): Set<PolicyCondition> = buildSet {
        if (state.thermal >= ThermalState.CRITICAL) add(PolicyCondition.THERMAL_CRITICAL)
        if (state.thermal == ThermalState.SEVERE) add(PolicyCondition.THERMAL_SEVERE)
        if (state.pressure == MemoryPressure.CRITICAL) add(PolicyCondition.MEMORY_CRITICAL)
        if (state.pressure == MemoryPressure.LOW) add(PolicyCondition.MEMORY_LOW)
        if (state.powerSave == true) add(PolicyCondition.POWER_SAVE)
        if (state.charging != true && (state.batteryPercent ?: 100) <= 15) add(PolicyCondition.BATTERY_LOW)
        if (state.foreground == false) add(PolicyCondition.APP_IN_BACKGROUND)
    }

    private fun preference(profile: PerformanceProfile, active: Set<PolicyCondition>): List<Backend> = when {
        profile == PerformanceProfile.ULTRA_LITE -> listOf(Backend.CPU_OPTIMIZED, Backend.CPU_BASIC)
        // Aceleradores mantêm partes do SoC acordadas; em economia a CPU otimizada curta é preferida.
        active.any { it == PolicyCondition.POWER_SAVE || it == PolicyCondition.BATTERY_LOW } ->
            listOf(Backend.CPU_OPTIMIZED, Backend.CPU_BASIC)
        profile <= PerformanceProfile.BALANCED -> listOf(Backend.CPU_OPTIMIZED, Backend.GPU, Backend.CPU_BASIC)
        else -> listOf(Backend.NPU_QUALCOMM, Backend.NPU_MEDIATEK, Backend.CPU_OPTIMIZED, Backend.GPU, Backend.CPU_BASIC)
    }

    /** Sem dados de hardware os limites são mínimos, mas o estado do sistema continua valendo. */
    private fun conservative(state: SystemState): ResourcePolicy {
        val active = activeConditions(state)
        val base = ResourcePolicy.CONSERVATIVE
        return base.copy(
            allowedPriorities = base.allowedPriorities intersect priorities(active),
            restrictions = base.restrictions + active.map { "Condição ativa: $it" },
        )
    }

    private fun priorities(active: Set<PolicyCondition>): Set<WorkPriority> = when {
        active.any { it in suspend } -> setOf(WorkPriority.CRITICAL)
        active.any { it in degrade } -> setOf(WorkPriority.CRITICAL, WorkPriority.USER_VISIBLE)
        PolicyCondition.APP_IN_BACKGROUND in active -> setOf(WorkPriority.CRITICAL, WorkPriority.USER_VISIBLE, WorkPriority.BACKGROUND)
        else -> WorkPriority.entries.toSet()
    }

    private val suspend = setOf(PolicyCondition.THERMAL_CRITICAL, PolicyCondition.MEMORY_CRITICAL)
    private val degrade = setOf(PolicyCondition.THERMAL_SEVERE, PolicyCondition.MEMORY_LOW, PolicyCondition.POWER_SAVE, PolicyCondition.BATTERY_LOW)
    private const val MB = 1024L * 1024
}

/** Pedido de trabalho que os próximos pilares submetem antes de executar. */
public data class WorkRequest(
    val id: String,
    val priority: WorkPriority,
    val memoryMb: Int,
    val heavy: Boolean = false,
)

public sealed interface Admission {
    /** Deve ser fechada ao terminar; fechar mais de uma vez é inofensivo. */
    public class Granted internal constructor(private val release: () -> Unit) : Admission, AutoCloseable {
        private val closed = java.util.concurrent.atomic.AtomicBoolean()
        override fun close() { if (closed.compareAndSet(false, true)) release() }
    }

    public data class Refused(val reason: String) : Admission
}

/** Aplica a política: nenhum trabalho roda fora dos limites vigentes. */
public class ResourceGovernor(initial: ResourcePolicy = ResourcePolicy.CONSERVATIVE) {
    private val lock = Any()
    private var policy = initial
    private var running = 0
    private var heavy = 0
    private var memoryMb = 0

    public fun update(policy: ResourcePolicy): Unit = synchronized(lock) { this.policy = policy }

    public fun admit(request: WorkRequest): Admission = synchronized(lock) {
        require(request.memoryMb >= 0) { "memoryMb negativo" }
        when {
            request.priority !in policy.allowedPriorities -> Admission.Refused("Prioridade ${request.priority} suspensa no estado atual")
            running >= policy.maxConcurrency -> Admission.Refused("Limite de ${policy.maxConcurrency} operações simultâneas")
            request.heavy && heavy >= policy.maxHeavyOperations -> Admission.Refused("Limite de ${policy.maxHeavyOperations} operações custosas")
            request.memoryMb > policy.memoryBudgetMb - memoryMb -> Admission.Refused("Orçamento de ${policy.memoryBudgetMb} MB excedido")
            else -> {
                running++
                if (request.heavy) heavy++
                memoryMb += request.memoryMb
                Admission.Granted {
                    synchronized(lock) {
                        running--
                        if (request.heavy) heavy--
                        memoryMb -= request.memoryMb
                    }
                }
            }
        }
    }
}
