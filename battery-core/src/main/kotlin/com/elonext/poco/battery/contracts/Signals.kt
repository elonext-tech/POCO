package com.elonext.poco.battery.contracts

import kotlinx.serialization.Serializable

/** [severity] ordena o cuidado. Desconhecido fica acima do normal, porque falta de leitura não é bateria cheia. */
@Serializable
public enum class EnergyLevel(public val severity: Int) { NORMAL(0), UNKNOWN(1), ATTENTION(1), LOW(2), CRITICAL(3) }

@Serializable
public enum class PlugSource { NONE, AC, USB, WIRELESS, DOCK, OTHER }

/** O que o Android informa. Estar na tomada não garante [CHARGING]. */
@Serializable
public enum class ChargeStatus { CHARGING, DISCHARGING, NOT_CHARGING, FULL }

/** Leitura de um instante. Campo null = o sistema não informou; nunca é zero nem estimativa. */
@Serializable
public data class BatterySample(
    /** Relógio monotônico, em nanossegundos. */
    val atNs: Long,
    val percent: Int? = null,
    val status: ChargeStatus? = null,
    val plug: PlugSource? = null,
    val millivolts: Int? = null,
    /** Carga restante, em µAh. */
    val chargeUah: Long? = null,
    /** Energia restante, em nWh. Poucos aparelhos têm. */
    val energyNwh: Long? = null,
    /** Só informativa: unidade e sinal variam por fabricante, por isso nenhuma decisão a usa. */
    val currentUa: Long? = null,
    /** O próprio Android considera a bateria fraca. */
    val lowFlag: Boolean? = null,
    /** Previsões do Android, repassadas como vieram. */
    val chargeRemainingMs: Long? = null,
    val dischargeRemainingMs: Long? = null,
)

/** Classe de uso que o Android deu ao aplicativo, da menos à mais restrita. */
@Serializable
public enum class StandbyBucket { EXEMPTED, ACTIVE, WORKING_SET, FREQUENT, RARE, RESTRICTED }

/** Economia, sono e restrições. Só leitura: nada aqui é pedido nem alterado. */
@Serializable
public data class PowerConditions(
    val powerSave: Boolean? = null,
    val deviceIdle: Boolean? = null,
    val lightIdle: Boolean? = null,
    val bucket: StandbyBucket? = null,
    val backgroundRestricted: Boolean? = null,
    val ignoringOptimizations: Boolean? = null,
) {
    /** Motivo para o segundo plano esperar; null = nenhum. */
    val backgroundHold: String? get() = when {
        deviceIdle == true || lightIdle == true -> "Aparelho dormindo"
        backgroundRestricted == true -> "Segundo plano restrito pelo usuário"
        bucket != null && bucket >= StandbyBucket.RARE -> "Aplicativo pouco usado, limitado pelo Android"
        else -> null
    }
}

@Serializable
public enum class Support { SUPPORTED, UNSUPPORTED, FAILED, UNPROVEN }

@Serializable
public data class BatteryCapabilities(
    val sdk: Int,
    /** Emulador: a bateria é simulada e nenhum consumo é medido. */
    val virtual: Boolean = false,
    val state: Support = Support.UNSUPPORTED,
    val chargeCounter: Support = Support.UNSUPPORTED,
    val energyCounter: Support = Support.UNSUPPORTED,
    val events: Support = Support.UNSUPPORTED,
    val powerSave: Support = Support.UNSUPPORTED,
    val idle: Support = Support.UNSUPPORTED,
    val standby: Support = Support.UNSUPPORTED,
    val predictions: Support = Support.UNSUPPORTED,
    /** Frases curtas e fixas, sem texto vindo de exceções. */
    val limitations: List<String> = emptyList(),
)

/** Única porta para o sistema. O que falta volta null; o núcleo ainda protege cada chamada. */
public interface BatteryPlatform : AutoCloseable {
    public fun capabilities(): BatteryCapabilities
    public fun sample(): BatterySample
    public fun conditions(): PowerConditions

    /** Avisa que algo mudou, sem dizer o quê: o valor vem de uma nova leitura. null = o aparelho recusa o ouvinte. */
    public fun listen(listener: () -> Unit): AutoCloseable?
}

@Serializable
public enum class ReadingIssue { NO_READING, STALE, OUT_OF_ORDER, FUTURE_TIMESTAMP, INVALID_VALUE, CONTRADICTION }

/** Como a energia entra ou sai de fato. */
@Serializable
public enum class ChargePhase { UNKNOWN, ON_BATTERY, CHARGING, FULL, PLUGGED_NOT_CHARGING, PLUGGED_DRAINING }

@Serializable
public enum class EnergyReason { PERCENT, ANDROID_LOW, POWER_SAVE, SHORT_AUTONOMY, CHARGING, FULL, NO_READING, CONTRADICTION, HELD }

/** O que a IA está fazendo agora; decide a frequência das leituras. */
public enum class EnergyActivity { LIGHT, HEAVY }
