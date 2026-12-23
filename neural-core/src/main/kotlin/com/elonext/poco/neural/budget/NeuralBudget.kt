package com.elonext.poco.neural.budget

import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.MemoryProfile
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.BatteryIntelligence
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.SmartRam
import com.elonext.poco.core.policy.ThermalControl
import com.elonext.poco.core.policy.restrict
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.hardware.NeuralHardware
import kotlinx.serialization.Serializable

/**
 * Perfis universais. A letra descreve o que o aparelho comprovou, não a linha em que é vendido:
 * um POCO X antigo pode receber C e um POCO M novo pode receber X.
 */
@Serializable
public enum class NeuralProfile(internal val memoryMb: Int, internal val concurrency: Int, internal val threads: Int, internal val accelerators: Boolean) {
    /** Baixo consumo, só CPU, modelos pequenos. */
    C(64, 1, 2, false),

    /** Equilíbrio entre velocidade e consumo. */
    M(256, 2, 2, true),

    /** Aceleração avançada, porque há acelerador comprovado. */
    X(512, 2, 4, true),

    /** Alto desempenho, dentro dos limites de temperatura. */
    F(1024, 3, 4, true),
    ;

    public companion object {
        /** Toda informação ausente leva ao perfil mais conservador. */
        public fun of(hardware: NeuralHardware): NeuralProfile {
            val memory = hardware.physicalMemoryMb ?: return C
            val cores = hardware.cores ?: return C
            if (hardware.arch != CpuArch.ARM64 && hardware.arch != CpuArch.X86_64) return C
            return when {
                memory < 3_500 || cores < 4 -> C
                memory >= 7_000 && cores >= 8 && hardware.gpuProven && CpuFeature.I8MM in hardware.cpuFeatures -> F
                memory >= 5_000 && cores >= 6 && hardware.gpuProven && CpuFeature.DOTPROD in hardware.cpuFeatures -> X
                else -> M
            }
        }
    }
}

@Serializable
public data class NeuralBudget(
    val profile: NeuralProfile,
    val memoryMb: Int,
    val concurrency: Int,
    val threads: Int,
    val timeoutMs: Long,
    /** Tipos de hardware permitidos agora; a CPU de referência está sempre presente. */
    val backends: List<Backend>,
    val restrictions: List<String>,
)

/**
 * Pontos de encaixe dos pilares 04, 05 e 06, que ainda não existem. Sem implementação instalada nada muda;
 * com uma, ela só consegue reduzir o que o POCO Engine já permitiu.
 */
public class BudgetControls(
    public val thermal: ThermalControl? = null,
    public val memory: SmartRam? = null,
    public val battery: BatteryIntelligence? = null,
)

public object ResourceBudget {
    public fun derive(
        policy: ResourcePolicy,
        hardware: NeuralHardware,
        state: SystemState = SystemState(),
        memory: MemoryProfile? = null,
        controls: BudgetControls = BudgetControls(),
    ): NeuralBudget {
        var limited = policy
        controls.thermal?.let { limited = limited.restrict(it.adjust(limited, state.thermal)) }
        if (memory != null) controls.memory?.let { limited = limited.restrict(it.adjust(limited, memory, state)) }
        controls.battery?.let { limited = limited.restrict(it.adjust(limited, state)) }
        val profile = NeuralProfile.of(hardware)
        val notes = limited.restrictions.toMutableList()
        // Trabalho custoso suspenso pela política ou pela temperatura: nenhum acelerador.
        val accelerators = when {
            !profile.accelerators -> false.also { notes += "Perfil ${profile.name}: somente CPU" }
            limited.maxHeavyOperations == 0 -> false.also { notes += "Operações custosas suspensas: somente CPU" }
            state.thermal >= ThermalState.SEVERE -> false.also { notes += "Temperatura ${state.thermal}: somente CPU" }
            else -> true
        }
        val concurrency = minOf(limited.maxConcurrency, profile.concurrency)
        val cores = hardware.cores ?: 1
        return NeuralBudget(
            profile = profile,
            memoryMb = minOf(limited.memoryBudgetMb, profile.memoryMb),
            concurrency = concurrency,
            threads = minOf(profile.threads, limited.maxConcurrency, (cores / 2).coerceAtLeast(1)),
            timeoutMs = limited.operationTimeoutMs,
            backends = limited.backendPreference.filter { !it.accelerator || accelerators },
            restrictions = notes.distinct(),
        )
    }
}

internal val Backend.accelerator: Boolean
    get() = this == Backend.GPU || this == Backend.NPU_QUALCOMM || this == Backend.NPU_MEDIATEK
