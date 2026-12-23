package com.elonext.poco.thermal.contracts

import com.elonext.poco.core.contracts.ThermalState
import kotlinx.serialization.Serializable

/**
 * Risco térmico. [severity] ordena o que cada nível restringe. Desconhecido não é normal: sem leitura confiável o
 * aparelho é tratado como em risco moderado.
 */
@Serializable
public enum class ThermalRisk(public val severity: Int) {
    UNKNOWN(2), NORMAL(0), ATTENTION(1), MODERATE(2), ELEVATED(3), CRITICAL(4), EMERGENCY(5);

    public companion object {
        public fun of(state: ThermalState): ThermalRisk = when (state) {
            ThermalState.UNKNOWN -> UNKNOWN
            ThermalState.NONE -> NORMAL
            ThermalState.LIGHT -> ATTENTION
            ThermalState.MODERATE -> MODERATE
            ThermalState.SEVERE -> ELEVATED
            ThermalState.CRITICAL -> CRITICAL
            ThermalState.EMERGENCY, ThermalState.SHUTDOWN -> EMERGENCY
        }
    }
}

/** Leitura com o instante, no relógio monotônico, em que foi feita. */
public sealed interface ThermalSignal {
    public val atNs: Long

    public data class Status(val state: ThermalState, override val atNs: Long) : ThermalSignal

    /** 1,0 é o limiar de limitação severa do Android. [forecastSeconds] = 0 é o momento atual. */
    public data class Headroom(val value: Float, val forecastSeconds: Int, override val atNs: Long) : ThermalSignal

    /** Somente da bateria. O Android não publica a temperatura da CPU, da GPU nem da NPU. */
    public data class Battery(val batteryCelsius: Double?, val overheated: Boolean?, override val atNs: Long) : ThermalSignal
}

/** Aviso fixo da bateria. [overheated] é o diagnóstico do próprio Android (BATTERY_HEALTH_OVERHEAT). */
public data class BatteryHeat(val batteryCelsius: Double?, val overheated: Boolean?)

@Serializable
public enum class Support {
    /** Respondeu com valor válido neste aparelho. */
    SUPPORTED,
    /** A API não existe nesta versão ou o aparelho disse que não a oferece. */
    UNSUPPORTED,
    /** A API existe, mas falhou ao ser usada. */
    FAILED,
    /** A API existe e ainda não deu resposta que a comprove. */
    UNPROVEN,
}

@Serializable
public data class ThermalCapabilities(
    val sdk: Int,
    val status: Support = Support.UNSUPPORTED,
    val headroom: Support = Support.UNSUPPORTED,
    val headroomThresholds: Support = Support.UNSUPPORTED,
    val batteryTemperature: Support = Support.UNSUPPORTED,
    val performanceHints: Support = Support.UNSUPPORTED,
    /** Frases curtas e fixas, sem texto vindo de exceções. */
    val limitations: List<String> = emptyList(),
)

/** Única porta para o sistema. Nenhum método lança por falha prevista; o que falta volta null, NaN ou UNKNOWN. */
public interface ThermalPlatform {
    public fun capabilities(): ThermalCapabilities
    public fun status(): ThermalState

    /** Registra o ouvinte de estado; null quando o aparelho não o aceita. Fechar o remove, e fechar de novo é inofensivo. */
    public fun listen(listener: (ThermalState) -> Unit): AutoCloseable?

    /** Valor cru do Android, inclusive NaN; null sem a API. O intervalo entre consultas é responsabilidade de quem chama. */
    public fun headroom(forecastSeconds: Int): Float?

    /** Limiares do fabricante por estado; vazio quando não informados. */
    public fun headroomThresholds(): Map<ThermalState, Float>
    public fun battery(): BatteryHeat?

    /** Sessão de dicas para as threads informadas; null quando o Android não a cria. */
    public fun hints(threadIds: IntArray, targetNs: Long): HintSession? = null
}

/** PerformanceHintManager.Session. Só orienta o agendador do Android; não altera frequência. */
public interface HintSession : AutoCloseable {
    public fun target(ns: Long)
    public fun report(actualNs: Long)
    public fun preferEfficiency(enabled: Boolean)
}

@Serializable
public enum class SensorIssue { NO_READING, STALE, OUT_OF_ORDER, INVALID_VALUE, CONTRADICTION, FUTURE_TIMESTAMP }

/** O que restou das leituras depois da conferência; null é ausência, nunca segurança. */
public data class TrustedReadings(
    val status: ThermalState? = null,
    val headroom: Float? = null,
    /** Margem prevista pelo Android para o futuro próximo. */
    val forecast: Float? = null,
    val batteryCelsius: Double? = null,
    val batteryOverheated: Boolean? = null,
    val issues: Set<SensorIssue> = emptySet(),
) {
    /** A bateria sozinha não descreve o processador e não comprova normalidade. */
    val reliable: Boolean get() = status != null || headroom != null
}

@Serializable
public data class ThermalTrend(
    /** Variação da margem por minuto; positiva é aquecimento. null sem amostras suficientes. */
    val headroomPerMinute: Double? = null,
    val batteryCelsiusPerMinute: Double? = null,
    /** Tempo estimado até a margem 1,0; null sem alta sustentada. */
    val secondsToSevere: Long? = null,
    val rising: Boolean = false,
)

@Serializable
public enum class RiskReason {
    ANDROID_STATUS, HEADROOM, HEADROOM_FORECAST, RISING_TREND, BATTERY_OVERHEAT, BATTERY_RISING, NO_RELIABLE_READING, CONTRADICTORY_SIGNALS,
}

@Serializable
public data class RiskAssessment(val risk: ThermalRisk, val reasons: List<RiskReason>)

/** O que a IA está fazendo agora; decide a frequência das consultas. */
public enum class ThermalActivity { IDLE, LIGHT, HEAVY }

/** Próximas consultas. null: nenhuma agendada, só eventos. */
public data class SamplingPlan(val headroomMs: Long?, val batteryMs: Long?) {
    public companion object {
        public const val MIN_HEADROOM_MS: Long = 10_000
        public val NONE: SamplingPlan = SamplingPlan(null, null)
    }
}
