package com.elonext.poco.instant.decision

import com.elonext.poco.instant.InstantConfig
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.RiskLevel

public enum class Certainty { HIGH, MEDIUM, LOW }

/** Decide se a interpretação basta. Não autoriza nada: isso é do [SecurityGate]. */
public class ConfidenceEngine(private val config: InstantConfig = InstantConfig()) {
    public fun classify(command: Interpretation.Command, risk: RiskLevel, transcription: Float? = null): Certainty {
        // Uma transcrição ruim limita a certeza da frase inteira, por mais exato que seja o casamento.
        val confidence = minOf(command.confidence, transcription?.let { it + TRANSCRIPTION_MARGIN } ?: 1f)
        return when {
            confidence.isNaN() || confidence < config.lowConfidence -> Certainty.LOW
            // Texto apenas parecido nunca basta para algo sensível, seja qual for a nota.
            risk != RiskLevel.SIMPLE && command.match == MatchKind.FUZZY -> Certainty.LOW
            confidence < config.highConfidence -> Certainty.MEDIUM
            else -> Certainty.HIGH
        }
    }

    private companion object { const val TRANSCRIPTION_MARGIN = 0.25f }
}
