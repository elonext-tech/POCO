package com.elonext.poco.memory.sensing

import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.PressureAssessment
import com.elonext.poco.memory.contracts.PressureReason
import com.elonext.poco.memory.contracts.TrimKind

/**
 * O sinal confiável mais grave decide. A base é o critério do próprio Android (lowMemory e threshold); as margens acima dele são
 * escolha do projeto, ainda sem calibração em aparelho POCO. Swap não entra: ele esconde a pressão, não a resolve.
 */
public object PressureClassifier {
    /** Múltiplos do limite de pouca memória do Android. */
    public const val ELEVATED_MARGIN: Double = 1.5
    public const val MODERATE_MARGIN: Double = 2.5

    /** Fração da RAM física ainda disponível. */
    public const val ELEVATED_SHARE: Double = 0.08
    public const val MODERATE_SHARE: Double = 0.15

    /** Fração usada do heap Java. */
    public const val CRITICAL_HEAP: Double = 0.97
    public const val ELEVATED_HEAP: Double = 0.90

    public fun assess(sample: MemorySample?, trim: TrimKind?, stale: Boolean = false, inconsistent: Boolean = false): PressureAssessment {
        val found = mutableListOf<Pair<MemoryLevel, PressureReason>>()
        val usable = sample?.takeUnless { stale || inconsistent }
        when {
            inconsistent -> found += MemoryLevel.UNKNOWN to PressureReason.INCONSISTENT
            stale -> found += MemoryLevel.UNKNOWN to PressureReason.STALE
            // Sem os dois valores não há como afirmar que a memória está normal.
            usable?.availableBytes == null || usable.thresholdBytes == null -> found += MemoryLevel.UNKNOWN to PressureReason.NO_READING
        }
        usable?.let { s ->
            if (s.lowMemory == true) found += MemoryLevel.CRITICAL to PressureReason.LOW_MEMORY_FLAG
            system(s)?.let { found += it to PressureReason.NEAR_THRESHOLD }
            share(s)?.let { found += it to PressureReason.LOW_PHYSICAL_SHARE }
            heap(s)?.let { found += it to PressureReason.JAVA_HEAP }
        }
        trim?.let(::signal)?.let { found += it to PressureReason.TRIM_SIGNAL }
        return PressureAssessment(found.maxOfOrNull { it.first.severity }?.let(::level) ?: MemoryLevel.NORMAL, found.map { it.second })
    }

    private fun level(severity: Int) = MemoryLevel.entries.first { it.severity == severity }

    private fun system(s: MemorySample): MemoryLevel? {
        val available = s.availableBytes ?: return null
        val threshold = s.thresholdBytes ?: return null
        return when {
            available <= threshold -> MemoryLevel.CRITICAL
            available <= threshold * ELEVATED_MARGIN -> MemoryLevel.ELEVATED
            available <= threshold * MODERATE_MARGIN -> MemoryLevel.MODERATE
            else -> null
        }
    }

    private fun share(s: MemorySample): MemoryLevel? {
        val available = s.availableBytes ?: return null
        val physical = s.physicalBytes?.takeIf { it > 0 } ?: return null
        return when {
            available <= physical * ELEVATED_SHARE -> MemoryLevel.ELEVATED
            available <= physical * MODERATE_SHARE -> MemoryLevel.MODERATE
            else -> null
        }
    }

    private fun heap(s: MemorySample): MemoryLevel? {
        val used = s.javaUsedBytes ?: return null
        val max = s.javaMaxBytes?.takeIf { it > 0 } ?: return null
        return when {
            used >= max * CRITICAL_HEAP -> MemoryLevel.CRITICAL
            used >= max * ELEVATED_HEAP -> MemoryLevel.ELEVATED
            else -> null
        }
    }

    internal fun signal(kind: TrimKind): MemoryLevel? = when (kind) {
        TrimKind.RUNNING_CRITICAL -> MemoryLevel.CRITICAL
        TrimKind.RUNNING_LOW, TrimKind.BACKGROUND_PRESSURE -> MemoryLevel.ELEVATED
        TrimKind.RUNNING_MODERATE -> MemoryLevel.MODERATE
        // Só dizem que a interface saiu da tela.
        TrimKind.UI_HIDDEN, TrimKind.BACKGROUND -> null
    }
}
