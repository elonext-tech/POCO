package com.elonext.poco.memory.contracts

import kotlinx.serialization.Serializable

/** Ordem de cuidado em [severity]: desconhecido fica acima do normal, porque falta de leitura não é memória livre. */
@Serializable
public enum class MemoryLevel(public val severity: Int) { NORMAL(0), UNKNOWN(1), MODERATE(2), ELEVATED(3), CRITICAL(4) }

/** Leitura de um instante. Campo null = o sistema não informou; nunca é zero nem estimativa. */
@Serializable
public data class MemorySample(
    /** Relógio monotônico, em nanossegundos. */
    val atNs: Long,
    /** RAM física visível ao kernel. Nunca inclui swap nem expansão virtual. */
    val physicalBytes: Long? = null,
    /** O que o Android informa como disponível no aparelho inteiro. */
    val availableBytes: Long? = null,
    /** Abaixo disto o Android se considera com pouca memória. */
    val thresholdBytes: Long? = null,
    val lowMemory: Boolean? = null,
    val lowRamDevice: Boolean? = null,
    /** Swap e expansão virtual: só informativos, nunca somados à RAM física. */
    val swapTotalBytes: Long? = null,
    val swapFreeBytes: Long? = null,
    val javaUsedBytes: Long? = null,
    val javaMaxBytes: Long? = null,
    val nativeAllocatedBytes: Long? = null,
    /** Só em [SampleDepth.PROCESS]. */
    val pssBytes: Long? = null,
    val rssBytes: Long? = null,
    val sharedBytes: Long? = null,
)

/** [QUICK]: barata, para decidir. [PROCESS]: inclui PSS e RSS, mais cara, só a pedido. */
public enum class SampleDepth { QUICK, PROCESS }

/** Avisos do Android, já traduzidos. */
public sealed interface MemorySignal {
    public data class Trim(val kind: TrimKind) : MemorySignal
    public data class Foreground(val visible: Boolean) : MemorySignal
}

public enum class TrimKind {
    /** A interface saiu da tela: hora de soltar o descartável, mas não é falta de memória. */
    UI_HIDDEN,
    BACKGROUND,
    RUNNING_MODERATE,
    RUNNING_LOW,
    RUNNING_CRITICAL,
    /** Níveis antigos de segundo plano com o aparelho pressionado (MODERATE e COMPLETE) e onLowMemory. */
    BACKGROUND_PRESSURE,
}

@Serializable
public enum class Support { SUPPORTED, UNSUPPORTED, FAILED, UNPROVEN }

@Serializable
public data class MemoryCapabilities(
    val sdk: Int,
    val systemMemory: Support,
    val processMemory: Support,
    val swap: Support,
    val signals: Support,
    val exitReasons: Support,
    val limitations: List<String> = emptyList(),
)

@Serializable
public enum class ExitCause { LOW_MEMORY, SIGNALED, CRASH, NATIVE_CRASH, NOT_RESPONDING, USER, OTHER }

@Serializable
public data class ProcessExit(val cause: ExitCause, val wallMs: Long, val pssBytes: Long?)

/** O que o Android oferece. Implementações não lançam por ausência de serviço; o núcleo ainda protege cada chamada. */
public interface MemoryPlatform : AutoCloseable {
    public fun capabilities(): MemoryCapabilities
    public fun sample(depth: SampleDepth): MemorySample

    /** null quando o aparelho recusa o ouvinte. Fechar remove o registro. */
    public fun listen(listener: (MemorySignal) -> Unit): AutoCloseable?

    /** Encerramentos anteriores deste aplicativo, do mais novo ao mais antigo; vazio quando não há API. */
    public fun exits(): List<ProcessExit>
}

@Serializable
public enum class PressureReason { LOW_MEMORY_FLAG, NEAR_THRESHOLD, TRIM_SIGNAL, JAVA_HEAP, LOW_PHYSICAL_SHARE, STALE, INCONSISTENT, NO_READING }

/** Resultado do classificador, antes da histerese. */
@Serializable
public data class PressureAssessment(val level: MemoryLevel, val reasons: List<PressureReason>)

/** Resultado depois da histerese. [held]: o sinal melhorou, mas o nível ainda é mantido. */
@Serializable
public data class PressureStep(val level: MemoryLevel, val previous: MemoryLevel, val changed: Boolean, val held: Boolean)
