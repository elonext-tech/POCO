package com.elonext.poco.voice.contracts

import kotlinx.serialization.Serializable

/** Frase que o reconhecedor deve preferir quando o som permitir. [boost] em log-probabilidade por símbolo, de 0 a 10. */
public data class ContextPhrase(val text: String, val boost: Float = 1.5f) {
    init { require(boost in 0f..10f) { "boost=$boost" } }
}

public class Transcript(
    public val text: String,
    /** Certeza média do reconhecedor, de 0 a 1; null quando ele não a informa. */
    public val confidence: Float? = null,
    /** Outras leituras do mesmo som, da mais à menos provável, sem repetir [text]. */
    public val alternatives: List<String> = emptyList(),
    /** Quantos caracteres do começo de [text] não mudam mais neste turno. No resultado final é o texto inteiro. */
    public val stableChars: Int = text.length,
) {
    init { require(stableChars in 0..text.length) { "Trecho estável maior que o texto" } }

    /** O que a pessoa disse nunca aparece por acidente em um log. */
    override fun toString(): String = "Transcript(${text.length} letras, $confidence)"
}

/** Motor carregado. Pode abrir vários fluxos em sequência, um por vez. */
public interface SpeechRecognizer : AutoCloseable {
    public val modelId: String

    /** Verdadeiro quando o modelo usa [context] de fato. */
    public val supportsContext: Boolean
    public fun open(context: List<ContextPhrase> = emptyList()): RecognitionStream
}

/** Uma fala. As chamadas bloqueiam e vêm de uma thread por vez. */
public interface RecognitionStream : AutoCloseable {
    /** Entrega áudio e processa o que já for possível. */
    public fun accept(samples: FloatArray)
    public fun partial(): Transcript

    /** Processa o resto e encerra. Depois disso só [close] é permitido. */
    public fun finish(): Transcript
}

/** Vetor normalizado que representa uma voz. É dado biométrico: não aparece em log nem sai do aparelho. */
public class VoicePrint(public val modelId: String, public val values: FloatArray) {
    override fun toString(): String = "VoicePrint($modelId, ${values.size})"
}

public interface SpeakerEncoder : AutoCloseable {
    public val modelId: String

    /** null quando há menos fala que o mínimo do modelo. */
    public fun encode(samples: FloatArray): VoicePrint?
}

public data class SpeechStyle(val rate: Float = 1f, val volume: Float = 1f, val pitch: Float = 1f) {
    init { require(rate in 0.5f..2f && volume in 0f..1f && pitch in 0.5f..2f) { "Estilo de fala inválido" } }
}

@Serializable
public enum class SpeechControl { RATE, VOLUME, PITCH }

@Serializable
public enum class SpeechProblem { NO_LOCAL_VOICE, NOT_INSTALLED, NO_MEMORY, AUDIO_OUTPUT, ENGINE_ERROR, TIMEOUT }

public sealed interface SpeechEnd {
    public data object Completed : SpeechEnd

    /** Interrompida por [SpeechVoice.stop] ou cancelamento. */
    public data object Interrupted : SpeechEnd
    public data class Failed(val problem: SpeechProblem, val detail: String = "") : SpeechEnd
}

/** Voz local pronta para falar. Só uma fala por vez. */
public interface SpeechVoice : AutoCloseable {
    public val id: String
    public val controls: Set<SpeechControl>

    /** Suspende até terminar. [onStart] é chamado quando o primeiro som sai. */
    public suspend fun speak(text: String, style: SpeechStyle = SpeechStyle(), onStart: () -> Unit = {}): SpeechEnd

    /** Para na hora; chamável de qualquer thread. */
    public fun stop()
}
