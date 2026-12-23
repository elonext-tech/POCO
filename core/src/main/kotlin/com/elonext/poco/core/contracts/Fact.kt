package com.elonext.poco.core.contracts

import kotlinx.serialization.Serializable

/** Estados obrigatórios de qualquer informação do engine. */
@Serializable
public enum class FactState(public val carriesValue: Boolean) {
    /** Não foi possível saber. */
    UNKNOWN(false),

    /** Informado por terceiros (fabricante, catálogo, propriedade declarada). */
    REPORTED(true),

    /** Lido diretamente do sistema em execução. */
    DETECTED(true),

    /** Comprovado por uma operação executada com sucesso. */
    VERIFIED(true),

    /** O sistema respondeu que o recurso não existe. */
    UNAVAILABLE(false),

    /** Existe (ou pode existir), mas o acesso foi negado. */
    BLOCKED(false),

    /** A consulta falhou. */
    ERROR(false),
}

@Serializable
public enum class Confidence { NONE, LOW, MEDIUM, HIGH }

/**
 * Valor com procedência. O construtor impede valor inventado: estados sem informação
 * nunca carregam valor e estados com informação sempre carregam.
 */
@Serializable
public data class Fact<out T>(
    val value: T? = null,
    val state: FactState,
    val source: String = "",
    val confidence: Confidence = Confidence.NONE,
    val note: String = "",
) {
    init {
        require(state.carriesValue == (value != null)) { "Fact $state com value=$value" }
        require(state.carriesValue || confidence == Confidence.NONE) { "Fact $state não admite confiança" }
    }

    public companion object {
        public fun unknown(note: String = ""): Fact<Nothing> = Fact(state = FactState.UNKNOWN, note = note)
        public fun unavailable(source: String, note: String = ""): Fact<Nothing> =
            Fact(state = FactState.UNAVAILABLE, source = source, note = note)

        public fun blocked(source: String, note: String = ""): Fact<Nothing> =
            Fact(state = FactState.BLOCKED, source = source, note = note)

        public fun error(source: String, note: String = ""): Fact<Nothing> =
            Fact(state = FactState.ERROR, source = source, note = note)

        public fun <T : Any> reported(value: T, source: String, confidence: Confidence, note: String = ""): Fact<T> =
            Fact(value, FactState.REPORTED, source, confidence, note)

        public fun <T : Any> detected(
            value: T,
            source: String,
            confidence: Confidence = Confidence.HIGH,
            note: String = "",
        ): Fact<T> = Fact(value, FactState.DETECTED, source, confidence, note)

        /** Valor lido do sistema ou UNKNOWN quando ausente. */
        public fun <T : Any> ofNullable(value: T?, source: String, confidence: Confidence = Confidence.HIGH): Fact<T> =
            if (value == null) unknown("$source não informou") else detected(value, source, confidence)
    }
}

/** Relógios injetáveis: testes nunca dependem do tempo real. */
public interface EngineClock {
    public fun wallMs(): Long
    public fun monotonicNs(): Long

    public object System : EngineClock {
        override fun wallMs(): Long = java.lang.System.currentTimeMillis()
        override fun monotonicNs(): Long = java.lang.System.nanoTime()
    }
}
