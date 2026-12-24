package com.elonext.poco.voice.command

/**
 * A nota de cada modelo tem escala própria. Aqui ela vira a certeza que o Instant Response espera: abaixo de [reject] o texto não vale,
 * acima de [accept] ele vale como foi dito, e no meio a pessoa confirma. Os limites de cada modelo saem do conjunto de ajuste, nunca do final.
 */
public class ConfidenceScale(public val reject: Float, public val accept: Float) {
    init { require(reject in 0f..1f && accept in 0f..1f && reject < accept) { "Limites de confiança inválidos" } }

    public fun certainty(score: Float?): Float? = when {
        score == null || score.isNaN() -> null
        score < reject -> 0f
        score >= accept -> 1f
        else -> ASK_FROM + (ASK_TO - ASK_FROM) * (score - reject) / (accept - reject)
    }

    public companion object {
        /** Faixa em que o Instant Response pergunta antes de agir. */
        private const val ASK_FROM = 0.36f
        private const val ASK_TO = 0.59f

        /** Sem ajuste medido: aceita só o que é muito provável. */
        public val CAUTIOUS: ConfidenceScale = ConfidenceScale(0.5f, 0.85f)

        /**
         * Kroko em português, pelos conjuntos de ajuste (580 áudios): abaixo de 0,85 nenhum dos 113 textos virou um comando errado, e
         * a maioria estava certa. Os enganos vieram todos com nota alta, então quem os segura é a gramática e a confirmação do Instant Response.
         */
        public val KROKO_PT: ConfidenceScale = ConfidenceScale(0.25f, 0.5f)
    }
}
