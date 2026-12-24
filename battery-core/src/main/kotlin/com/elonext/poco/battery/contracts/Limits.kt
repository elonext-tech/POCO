package com.elonext.poco.battery.contracts

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.thermal.contracts.InferenceKnob
import com.elonext.poco.thermal.contracts.InferenceTuning
import kotlinx.serialization.Serializable

/** Teto de um nível. Percentuais incidem sobre o que os pilares anteriores já permitiram; nada aqui amplia. */
@Serializable
public data class EnergyLimits(
    val level: EnergyLevel,
    val memoryPercent: Int,
    val maxConcurrency: Int,
    val maxHeavy: Int,
    val maxThreads: Int,
    val acceleratorsAllowed: Boolean,
    val priorities: Set<WorkPriority>,
    val maxBatch: Int,
    val contextPercent: Int,
    val generationPercent: Int,
    /** Menor intervalo entre despertares periódicos. */
    val minWakeMs: Long,
) {
    init {
        require(memoryPercent in 1..100 && contextPercent in 1..100 && generationPercent in 1..100) { "Percentual fora de 1 a 100" }
        require(maxConcurrency >= 1 && maxHeavy in 0..maxConcurrency && maxThreads >= 1 && maxBatch >= 1 && minWakeMs > 0) { "Limite inválido" }
        require(WorkPriority.CRITICAL in priorities) { "Comandos rápidos nunca são suspensos" }
    }
}

@Serializable
public enum class ProfileSize { COMPACT, STANDARD, AMPLE }

/** [calibrated] só vira verdadeiro com medição em aparelho; hoje nenhum perfil está calibrado. */
@Serializable
public data class EnergyProfile(
    val size: ProfileSize,
    val attentionPercent: Int,
    val lowPercent: Int,
    val criticalPercent: Int,
    val limits: Map<EnergyLevel, EnergyLimits>,
    val calibrated: Boolean = false,
) {
    init {
        require(criticalPercent in 1 until lowPercent && lowPercent < attentionPercent && attentionPercent < 100) { "Limites de carga fora de ordem" }
        require(limits.keys.containsAll(EnergyLevel.entries)) { "Falta limite para algum nível" }
        require(limits.all { (level, l) -> l.level == level }) { "Limite no nível errado" }
    }

    public fun of(level: EnergyLevel): EnergyLimits = limits.getValue(level)
}

@Serializable
public data class EnergyReduction(
    val knob: InferenceKnob,
    val from: String,
    val to: String,
    val level: EnergyLevel,
    /** A redução pode mudar a resposta. */
    val changesAnswer: Boolean,
)

/** Quem pediu recebe [reductions]; com [mustInform], precisa avisar a pessoa antes ou junto da resposta. */
@Serializable
public data class EnergyTuning(val tuning: InferenceTuning, val reductions: List<EnergyReduction>) {
    val mustInform: Boolean get() = reductions.any { it.changesAnswer }
}

@Serializable
public enum class Confidence { LOW, HIGH }

@Serializable
public enum class MeterSource { ENERGY_COUNTER, CHARGE_COUNTER, PERCENT }

@Serializable
public enum class MeterGap { NOT_ON_BATTERY, VIRTUAL_DEVICE, NO_COUNTER, SHORT_WINDOW, NO_CHANGE }

/** Consumo do aparelho inteiro, tela e outros aplicativos incluídos. [gap] diz por que não há valor. */
@Serializable
public data class Consumption(
    val milliwatts: Int? = null,
    val minMilliwatts: Int? = null,
    val maxMilliwatts: Int? = null,
    val source: MeterSource? = null,
    val confidence: Confidence? = null,
    val windowMs: Long = 0,
    val gap: MeterGap? = null,
)

/** Tempo restante no ritmo medido agora. */
@Serializable
public data class Autonomy(val minMinutes: Int, val maxMinutes: Int, val source: MeterSource, val confidence: Confidence)
