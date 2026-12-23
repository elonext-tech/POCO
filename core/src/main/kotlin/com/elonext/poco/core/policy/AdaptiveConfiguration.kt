package com.elonext.poco.core.policy

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.EngineError
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.GpuFamily
import com.elonext.poco.core.contracts.MemoryPressure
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
 * As entradas vêm do registro de capacidades, nunca de uma nova detecção:
 * nenhuma entrada isolada (nem a RAM, nem o nome do aparelho) promove o perfil.
 */
public object AdaptiveRules {
    private const val GIB = 1024.0 * 1024 * 1024

    public fun hardwareCeilings(caps: CapabilitySnapshot): List<Ceiling> =
        listOf(ram(caps), cpu(caps), soc(caps), gpu(caps), npu(caps), storage(caps), runtime(caps))

    public fun stateCeilings(state: SystemState): List<Ceiling> = listOf(thermal(state), energy(state), memoryNow(state))

    public fun decide(caps: CapabilitySnapshot, state: SystemState, preference: UserPreference): AdaptiveDecision = try {
        val hardware = hardwareCeilings(caps)
        val all = hardware + stateCeilings(state) +
            Ceiling(ConfigInput.PREFERENCE, preference.maxProfile, "Limite escolhido pelo usuário")
        AdaptiveDecision(all.minOf { it.max }, hardware.minOf { it.max }, all)
    } catch (e: RuntimeException) {
        AdaptiveDecision.failSafe(EngineError.of(ErrorCode.CONFIGURATION_INVALID, e))
    }

    private fun ram(caps: CapabilitySnapshot): Ceiling {
        val total = caps.amount("memory.physical")
        val low = caps.usable("memory.low-ram-device")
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

    private fun cpu(caps: CapabilitySnapshot): Ceiling {
        val arch = caps.text("cpu.arch")
        val cores = caps.amount("cpu.cores-configured") ?: 0
        return when {
            arch == null -> Ceiling(ConfigInput.CPU, PerformanceProfile.LITE, "CPU não identificada")
            arch == CpuArch.ARM32.name || arch == CpuArch.X86.name -> Ceiling(ConfigInput.CPU, PerformanceProfile.LITE, "Processo de 32 bits")
            cores < 4 -> Ceiling(ConfigInput.CPU, PerformanceProfile.LITE, "Menos de 4 núcleos comprovados")
            !caps.usable("cpu.dotprod") -> Ceiling(ConfigInput.CPU, PerformanceProfile.BALANCED, "Sem Dot Product")
            !caps.usable("cpu.i8mm") -> Ceiling(ConfigInput.CPU, PerformanceProfile.PERFORMANCE, "Dot Product sem I8MM")
            else -> Ceiling(ConfigInput.CPU, PerformanceProfile.ULTRA, "Dot Product e I8MM presentes")
        }
    }

    private fun soc(caps: CapabilitySnapshot): Ceiling =
        if (caps.state("soc.identity").carriesValue) Ceiling(ConfigInput.SOC, PerformanceProfile.ULTRA, "SoC reconhecido; as capacidades decidem")
        else Ceiling(ConfigInput.SOC, PerformanceProfile.BALANCED, "SoC desconhecido: perfil conservador")

    private fun gpu(caps: CapabilitySnapshot): Ceiling {
        val verified = caps.verified("gpu.vulkan") || caps.verified("gpu.opengl-es")
        val failed = caps.state("gpu.vulkan") == FactState.ERROR || caps.state("gpu.opengl-es") == FactState.ERROR
        return when {
            caps.text("gpu.family") == GpuFamily.SOFTWARE.name -> Ceiling(ConfigInput.GPU, PerformanceProfile.LITE, "Renderização por software")
            failed -> Ceiling(ConfigInput.GPU, PerformanceProfile.BALANCED, "Falha de driver gráfico")
            verified -> Ceiling(ConfigInput.GPU, PerformanceProfile.ULTRA, "GPU comprovada em operação de teste")
            else -> Ceiling(ConfigInput.GPU, PerformanceProfile.PERFORMANCE, "GPU ainda não comprovada")
        }
    }

    private fun npu(caps: CapabilitySnapshot): Ceiling =
        if (caps.verified("npu.accelerator")) Ceiling(ConfigInput.NPU, PerformanceProfile.ULTRA, "Acelerador neural comprovado")
        else Ceiling(ConfigInput.NPU, PerformanceProfile.PRO, "Sem acelerador neural comprovado")

    private fun storage(caps: CapabilitySnapshot): Ceiling {
        val free = caps.amount("storage.private")
        val max = when {
            caps.state("storage.writable") == FactState.UNAVAILABLE -> PerformanceProfile.ULTRA_LITE
            free == null -> PerformanceProfile.BALANCED
            free < 0.5 * GIB -> PerformanceProfile.ULTRA_LITE
            free < 2 * GIB -> PerformanceProfile.LITE
            free < 6 * GIB -> PerformanceProfile.PERFORMANCE
            else -> PerformanceProfile.ULTRA
        }
        return Ceiling(ConfigInput.STORAGE, max, free?.let { "Espaço livre: %.1f GB".format(java.util.Locale.ROOT, it / GIB) } ?: "Espaço livre desconhecido")
    }

    private fun runtime(caps: CapabilitySnapshot): Ceiling =
        if (caps.text("abi.selected") == null) Ceiling(ConfigInput.RUNTIME, PerformanceProfile.LITE, "Biblioteca nativa indisponível: somente rotinas básicas")
        else Ceiling(ConfigInput.RUNTIME, PerformanceProfile.ULTRA, "Biblioteca nativa disponível para ${caps.text("abi.selected")}")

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
    public fun evaluate(caps: CapabilitySnapshot, state: SystemState, preference: UserPreference = UserPreference()): AdaptiveDecision {
        val target = AdaptiveRules.decide(caps, state, preference)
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
