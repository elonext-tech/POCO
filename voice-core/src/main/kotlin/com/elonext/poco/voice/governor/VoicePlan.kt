package com.elonext.poco.voice.governor

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.policy.VoiceEnergyPolicy
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelRole
import kotlinx.serialization.Serializable

/** O que a voz pode usar agora. */
@Serializable
public data class VoicePlan(
    /** null quando nenhum reconhecedor instalado cabe. */
    val recognizer: String?,
    /** Segunda etapa permitida; quem decide usá-la é a política das duas etapas. */
    val careful: String?,
    /** null usa a voz do Android. */
    val synthesizer: String?,
    val threads: Int,
    val partialEveryMs: Int,
    val maxTurnMs: Int,
    /** Tempo que o reconhecedor fica pronto depois do turno; 0 descarrega na hora. */
    val keepWarmMs: Long,
    /** Reconhecedor e voz neural podem ficar carregados juntos. */
    val together: Boolean,
    val reasons: List<String>,
) {
    init { require(threads in 1..MAX_THREADS && partialEveryMs >= 100 && maxTurnMs in 1_000..60_000 && keepWarmMs >= 0) { "Plano inválido" } }
    public companion object { public const val MAX_THREADS: Int = 4 }
}

/**
 * Regra pura. [policy] já vem com o POCO Engine, o Neural Engine, a temperatura, a memória e a bateria aplicados, porque os hospedeiros se
 * encaixam um no outro; o nível de energia e a pressão de memória só apertam mais.
 */
public object VoicePlanner {
    public fun plan(policy: ResourcePolicy, energy: EnergyLevel, memoryTight: Boolean, installed: List<VoiceModel>, maxThreads: Int): VoicePlan {
        val reasons = ArrayList<String>()
        val budget = policy.memoryBudgetMb * MB
        val energyPlan = VoiceEnergyPolicy.plan(energy)
        fun fits(model: VoiceModel) = model.memoryBytes <= budget
        val fast = installed.filter { it.role == VoiceModelRole.FAST_RECOGNIZER }.sortedByDescending { it.memoryBytes }
        val recognizer = fast.firstOrNull(::fits)
        if (fast.isEmpty()) reasons += "Nenhum reconhecedor instalado" else if (recognizer == null) reasons += "Nenhum reconhecedor cabe em ${policy.memoryBudgetMb} MB"
        val heavyAllowed = energyPlan.largeModel && !memoryTight && policy.maxHeavyOperations > 0 && WorkPriority.USER_VISIBLE in policy.allowedPriorities
        val careful = installed.firstOrNull { it.role == VoiceModelRole.CAREFUL_RECOGNIZER && fits(it) }?.takeIf { heavyAllowed }
        if (!heavyAllowed) reasons += "Modelo grande suspenso por bateria, temperatura ou memória"
        val voice = installed.firstOrNull { it.role == VoiceModelRole.SYNTHESIZER && fits(it) }?.takeIf { heavyAllowed }
        val calm = policy.profile >= PerformanceProfile.BALANCED && energy != EnergyLevel.CRITICAL && energy != EnergyLevel.LOW && heavyAllowed
        return VoicePlan(
            recognizer = recognizer?.id, careful = careful?.id, synthesizer = voice?.id,
            threads = (if (calm) 2 else 1).coerceAtMost(maxThreads.coerceIn(1, VoicePlan.MAX_THREADS)),
            partialEveryMs = if (calm) 320 else 960,
            maxTurnMs = if (calm) 20_000 else 10_000,
            keepWarmMs = if (memoryTight || energy == EnergyLevel.CRITICAL) 0 else if (calm) 60_000 else 15_000,
            together = recognizer != null && voice != null && recognizer.memoryBytes + voice.memoryBytes <= budget,
            reasons = reasons,
        )
    }

    private const val MB = 1024L * 1024
}
