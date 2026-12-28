package com.elonext.poco.voice.governor

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.memory.contracts.MemoryConsumer
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.ReleaseStage
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelRole
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Junta os cinco pilares em um [VoicePlan] e solta modelos quando algum deles aperta. [host] é o hospedeiro mais externo
 * (`battery.guard(thermal.guard(memory.guard(engine)))`), então a política dele já é a mais restritiva.
 */
public class VoiceResourceGovernor(
    private val host: AgentOrchestratorHost,
    private val models: VoiceModels,
    private val installed: () -> List<VoiceModel>,
    private val energy: () -> EnergyLevel,
    private val memory: () -> MemoryLevel,
    private val maxThreads: Int = Runtime.getRuntime().availableProcessors(),
) : MemoryConsumer {
    /** O que a voz já reservou saiu do orçamento da política; sem devolver aqui, um modelo carregado pareceria não caber. */
    private fun policy(): ResourcePolicy = host.policy.value.let { it.copy(memoryBudgetMb = (it.memoryBudgetMb + (models.heldBytes / MB).toInt()).coerceAtMost(ResourcePolicy.MAX_MEMORY_MB)) }

    public fun plan(): VoicePlan = VoicePlanner.plan(policy(), energy(), memory().severity >= MemoryLevel.ELEVATED.severity, installed(), maxThreads)

    /** Acompanha mudanças enquanto [scope] viver. [changes] avisa novas leituras de energia. */
    public fun watch(scope: CoroutineScope, changes: Flow<*>): Job = scope.launch {
        combine(host.policy, changes) { _, _ -> plan() }.collect { adjust(it) }
    }

    /** Solta o que o plano novo não comporta mais. O comando em curso termina. */
    internal fun adjust(plan: VoicePlan) {
        val sizes = installed().associateBy { it.role }
        val tooBig = models.active.mapNotNull { sizes[it] }.any { it.memoryBytes > policy().memoryBudgetMb * MB }
        val heavyLoaded = models.active.any { it == VoiceModelRole.CAREFUL_RECOGNIZER || it == VoiceModelRole.SYNTHESIZER }
        if (plan.keepWarmMs == 0L || tooBig || heavyLoaded && plan.careful == null && plan.synthesizer == null) models.release()
    }

    override val name: String get() = "voice"
    override val stage: ReleaseStage get() = ReleaseStage.IDLE_MODEL

    /** A memória dos modelos já está reservada um a um; aqui não se conta de novo. */
    override fun heldBytes(): Long = 0

    override fun release(level: MemoryLevel, bytes: Long): Long = models.release()

    override fun expire() { models.expire() }

    private companion object { const val MB = 1024L * 1024 }
}
