package com.elonext.poco.core.policy

import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.CpuFeature
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.EngineError
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.GpuFamily
import com.elonext.poco.core.contracts.GraphicsStage
import com.elonext.poco.core.contracts.HardwareProfile
import com.elonext.poco.core.contracts.MemoryPressure
import com.elonext.poco.core.contracts.NeuralStatus
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.contracts.ThermalState
import kotlinx.serialization.Serializable

/** Do mais restrito ao mais capaz; a ordem é usada nas comparações. */
@Serializable
public enum class PerformanceProfile { ULTRA_LITE, LITE, BALANCED, PERFORMANCE, PRO, ULTRA }

@Serializable
public enum class ConfigInput {
    RAM_PHYSICAL, RAM_AVAILABLE, CPU, SOC, GPU, NPU, STORAGE, THERMAL, ENERGY, RUNTIME, PREFERENCE, HYSTERESIS, FAIL_SAFE
}

/** Teto imposto por uma entrada, com a razão em texto. */
@Serializable
public data class Ceiling(val input: ConfigInput, val max: PerformanceProfile, val reason: String)

@Serializable
public data class AdaptiveDecision(
    val profile: PerformanceProfile,
    /** Teto do hardware, sem as condições do momento. */
    val hardwareCeiling: PerformanceProfile,
    val ceilings: List<Ceiling>,
    val error: EngineError? = null,
) {
    /** Entradas que determinaram o resultado. */
    val limitedBy: List<Ceiling> get() = ceilings.filter { it.max <= profile }

    public companion object {
        public fun failSafe(error: EngineError): AdaptiveDecision = AdaptiveDecision(
            PerformanceProfile.ULTRA_LITE,
            PerformanceProfile.ULTRA_LITE,
            listOf(Ceiling(ConfigInput.FAIL_SAFE, PerformanceProfile.ULTRA_LITE, "Configuração segura por falha de cálculo")),
            error,
        )
    }
}

/** Preferência autorizada pelo usuário. Só pode reduzir: nunca ultrapassa o teto do hardware. */
@Serializable
public data class UserPreference(val maxProfile: PerformanceProfile = PerformanceProfile.ULTRA)

/**
 * O perfil é o menor teto entre todas as entradas. Regra simples, determinística e explicável:
 * nenhuma entrada isolada (nem a RAM, nem o nome do aparelho) promove o perfil.
 */
public object AdaptiveRules {
    private const val GIB = 1024.0 * 1024 * 1024

    public fun hardwareCeilings(hw: HardwareProfile): List<Ceiling> =
        listOf(ram(hw), cpu(hw), soc(hw), gpu(hw), npu(hw), storage(hw), runtime(hw))

    public fun stateCeilings(state: SystemState): List<Ceiling> = listOf(thermal(state), energy(state), memoryNow(state))

    public fun decide(hw: HardwareProfile, state: SystemState, preference: UserPreference): AdaptiveDecision = try {
        val hardware = hardwareCeilings(hw)
        val all = hardware + stateCeilings(state) +
            Ceiling(ConfigInput.PREFERENCE, preference.maxProfile, "Limite escolhido pelo usuário")
        AdaptiveDecision(all.minOf { it.max }, hardware.minOf { it.max }, all)
    } catch (e: RuntimeException) {
        AdaptiveDecision.failSafe(EngineError.of(ErrorCode.CONFIGURATION_INVALID, e))
    }

    private fun ram(hw: HardwareProfile): Ceiling {
        val total = hw.memory.physicalBytes.value
        val low = hw.memory.lowRamDevice.value == true
        // Faixas sobre a memória visível ao kernel, já descontada a reserva do sistema.
        val max = when {
            low || total == null -> if (low) PerformanceProfile.ULTRA_LITE else PerformanceProfile.LITE
            total < 2.6 * GIB -> PerformanceProfile.ULTRA_LITE
            total < 4.1 * GIB -> PerformanceProfile.LITE
            total < 6.1 * GIB -> PerformanceProfile.BALANCED
            total < 8.1 * GIB -> PerformanceProfile.PERFORMANCE
            total < 12.1 * GIB -> PerformanceProfile.PRO
            else -> PerformanceProfile.ULTRA
        }
        val reason = when {
            low -> "Android classifica o aparelho como de pouca memória"
            total == null -> "RAM física não informada"
            else -> "RAM física visível: %.1f GB".format(java.util.Locale.ROOT, total / GIB)
        }
        return Ceiling(ConfigInput.RAM_PHYSICAL, max, reason)
    }

    private fun cpu(hw: HardwareProfile): Ceiling {
        val c = hw.cpu
        val cores = c.coresConfigured.value ?: 0
        return when {
            c.arch == CpuArch.UNKNOWN -> Ceiling(ConfigInput.CPU, PerformanceProfile.LITE, "CPU não identificada")
            c.arch == CpuArch.ARM32 || c.arch == CpuArch.X86 -> Ceiling(ConfigInput.CPU, PerformanceProfile.LITE, "Processo de 32 bits")
            cores < 4 -> Ceiling(ConfigInput.CPU, PerformanceProfile.LITE, "Menos de 4 núcleos comprovados")
            !c.has(CpuFeature.DOTPROD) -> Ceiling(ConfigInput.CPU, PerformanceProfile.BALANCED, "Sem Dot Product")
            !c.has(CpuFeature.I8MM) -> Ceiling(ConfigInput.CPU, PerformanceProfile.PERFORMANCE, "Dot Product sem I8MM")
            else -> Ceiling(ConfigInput.CPU, PerformanceProfile.ULTRA, "Dot Product e I8MM presentes")
        }
    }

    private fun soc(hw: HardwareProfile): Ceiling =
        if (hw.soc.recognized) Ceiling(ConfigInput.SOC, PerformanceProfile.ULTRA, "SoC reconhecido; as capacidades decidem")
        else Ceiling(ConfigInput.SOC, PerformanceProfile.BALANCED, "SoC desconhecido: perfil conservador")

    private fun gpu(hw: HardwareProfile): Ceiling {
        val verified = hw.gpu.vulkan.stage == GraphicsStage.OPERATION_VERIFIED || hw.gpu.openGlEs.stage == GraphicsStage.OPERATION_VERIFIED
        val failed = hw.gpu.vulkan.stage == GraphicsStage.DRIVER_FAILURE || hw.gpu.openGlEs.stage == GraphicsStage.DRIVER_FAILURE
        return when {
            hw.gpu.family.value == GpuFamily.SOFTWARE -> Ceiling(ConfigInput.GPU, PerformanceProfile.LITE, "Renderização por software")
            failed -> Ceiling(ConfigInput.GPU, PerformanceProfile.BALANCED, "Falha de driver gráfico")
            verified -> Ceiling(ConfigInput.GPU, PerformanceProfile.ULTRA, "GPU comprovada em operação de teste")
            else -> Ceiling(ConfigInput.GPU, PerformanceProfile.PERFORMANCE, "GPU ainda não comprovada")
        }
    }

    private fun npu(hw: HardwareProfile): Ceiling =
        if (hw.neural.status == NeuralStatus.VERIFIED) Ceiling(ConfigInput.NPU, PerformanceProfile.ULTRA, "Acelerador neural comprovado")
        else Ceiling(ConfigInput.NPU, PerformanceProfile.PRO, "Sem acelerador neural comprovado")

    private fun storage(hw: HardwareProfile): Ceiling {
        val free = hw.storage.usableBytes.value
        val max = when {
            hw.storage.privateWritable.value == false -> PerformanceProfile.ULTRA_LITE
            free == null -> PerformanceProfile.BALANCED
            free < 0.5 * GIB -> PerformanceProfile.ULTRA_LITE
            free < 2 * GIB -> PerformanceProfile.LITE
            free < 6 * GIB -> PerformanceProfile.PERFORMANCE
            else -> PerformanceProfile.ULTRA
        }
        return Ceiling(ConfigInput.STORAGE, max, free?.let { "Espaço livre: %.1f GB".format(java.util.Locale.ROOT, it / GIB) } ?: "Espaço livre desconhecido")
    }

    private fun runtime(hw: HardwareProfile): Ceiling =
        if (hw.abi.selected.value == null) Ceiling(ConfigInput.RUNTIME, PerformanceProfile.LITE, "Biblioteca nativa indisponível: somente rotinas básicas")
        else Ceiling(ConfigInput.RUNTIME, PerformanceProfile.ULTRA, "Biblioteca nativa disponível para ${hw.abi.selected.value}")

    private fun thermal(s: SystemState): Ceiling = when (s.thermal) {
        ThermalState.CRITICAL, ThermalState.EMERGENCY, ThermalState.SHUTDOWN ->
            Ceiling(ConfigInput.THERMAL, PerformanceProfile.ULTRA_LITE, "Temperatura crítica")
        ThermalState.SEVERE -> Ceiling(ConfigInput.THERMAL, PerformanceProfile.LITE, "Temperatura severa")
        ThermalState.MODERATE -> Ceiling(ConfigInput.THERMAL, PerformanceProfile.BALANCED, "Temperatura moderada")
        ThermalState.UNKNOWN -> Ceiling(ConfigInput.THERMAL, PerformanceProfile.PRO, "Estado térmico desconhecido")
        else -> Ceiling(ConfigInput.THERMAL, PerformanceProfile.ULTRA, "Temperatura normal")
    }

    private fun energy(s: SystemState): Ceiling {
        val percent = s.batteryPercent
        return when {
            s.powerSave == true -> Ceiling(ConfigInput.ENERGY, PerformanceProfile.LITE, "Economia de bateria ativa")
            s.charging != true && percent != null && percent <= 15 -> Ceiling(ConfigInput.ENERGY, PerformanceProfile.LITE, "Bateria em $percent%")
            s.charging != true && percent != null && percent <= 30 -> Ceiling(ConfigInput.ENERGY, PerformanceProfile.PERFORMANCE, "Bateria em $percent%")
            else -> Ceiling(ConfigInput.ENERGY, PerformanceProfile.ULTRA, "Energia sem restrição informada")
        }
    }

    private fun memoryNow(s: SystemState): Ceiling = when (s.pressure) {
        MemoryPressure.CRITICAL -> Ceiling(ConfigInput.RAM_AVAILABLE, PerformanceProfile.ULTRA_LITE, "Memória disponível crítica")
        MemoryPressure.LOW -> Ceiling(ConfigInput.RAM_AVAILABLE, PerformanceProfile.LITE, "Pouca memória disponível")
        MemoryPressure.MODERATE -> Ceiling(ConfigInput.RAM_AVAILABLE, PerformanceProfile.PERFORMANCE, "Memória disponível moderada")
        MemoryPressure.UNKNOWN -> Ceiling(ConfigInput.RAM_AVAILABLE, PerformanceProfile.BALANCED, "Memória disponível desconhecida")
        MemoryPressure.NORMAL -> Ceiling(ConfigInput.RAM_AVAILABLE, PerformanceProfile.ULTRA, "Memória disponível normal")
    }
}

/**
 * Reduções valem na hora; elevações exigem estabilidade contínua e sobem um nível por vez,
 * para que oscilações de temperatura ou memória não façam o perfil ir e voltar.
 */
public class AdaptiveConfigurator(
    private val clock: EngineClock = EngineClock.System,
    private val upgradeStabilityMs: Long = 60_000,
) {
    private var current: AdaptiveDecision? = null
    private var pendingSinceNs: Long? = null

    @Synchronized
    public fun evaluate(hw: HardwareProfile, state: SystemState, preference: UserPreference = UserPreference()): AdaptiveDecision {
        val target = AdaptiveRules.decide(hw, state, preference)
        val previous = current
        if (previous == null || target.profile <= previous.profile) {
            pendingSinceNs = null
            current = target
            return target
        }
        val now = clock.monotonicNs()
        val since = pendingSinceNs ?: now.also { pendingSinceNs = it }
        val stable = now - since >= upgradeStabilityMs * 1_000_000
        val level = if (stable) PerformanceProfile.entries[previous.profile.ordinal + 1] else previous.profile
        if (stable) pendingSinceNs = now
        val held = if (level == target.profile) target else target.copy(
            profile = level,
            ceilings = target.ceilings + Ceiling(ConfigInput.HYSTERESIS, level, "Elevação gradual até ${target.profile}"),
        )
        current = held
        return held
    }
}
