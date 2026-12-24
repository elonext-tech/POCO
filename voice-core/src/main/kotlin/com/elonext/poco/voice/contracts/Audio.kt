package com.elonext.poco.voice.contracts

import kotlinx.serialization.Serializable

/** Formato único dentro do pilar: 16 kHz, mono, amostras de -1 a 1. Quem captura converte. */
public object VoiceAudio {
    public const val SAMPLE_RATE: Int = 16_000

    /** 32 ms, o quadro do Silero VAD. */
    public const val FRAME_SAMPLES: Int = 512
    public const val FRAME_MS: Int = 32

    public fun millis(samples: Long): Long = samples * 1000 / SAMPLE_RATE
    public fun samples(millis: Long): Int = (millis * SAMPLE_RATE / 1000).toInt()
}

/** Quadro capturado. O dono pode guardá-lo: a captura nunca reaproveita [samples]. */
public class AudioFrame(
    public val samples: FloatArray,
    /** Posição da primeira amostra desde o início da captura, contando as perdidas. */
    public val position: Long,
    /** Amostras perdidas imediatamente antes deste quadro. */
    public val lostBefore: Int = 0,
) {
    init { require(samples.size == VoiceAudio.FRAME_SAMPLES) { "Quadro com ${samples.size} amostras" } }

    /** Áudio nunca aparece em log. */
    override fun toString(): String = "AudioFrame($position)"
}

@Serializable
public enum class CaptureProblem {
    NO_PERMISSION,
    /** Já existe uma captura aberta por este processo. */
    ALREADY_CAPTURING,
    /** Outro aplicativo ou o sistema está com o microfone. */
    BUSY,
    /** O Android entrega silêncio: chamada em curso, privacidade ou aplicativo em segundo plano. */
    SILENCED,
    UNSUPPORTED, READ_ERROR, DISCONNECTED, CLOSED, SYSTEM_ERROR,
}

@Serializable
public enum class EffectState { UNSUPPORTED, OFF, ON, FAILED }

/** Estado real dos efeitos do aparelho, lido depois de ligar; pedir não é ter. */
@Serializable
public data class CaptureEffects(
    val echoCanceller: EffectState = EffectState.UNSUPPORTED,
    val noiseSuppressor: EffectState = EffectState.UNSUPPORTED,
    val automaticGain: EffectState = EffectState.UNSUPPORTED,
)

public data class CaptureRequest(
    val echoCanceller: Boolean = true,
    /** Desligado por padrão: só liga com ganho comprovado na medição. */
    val noiseSuppressor: Boolean = false,
    /** Identificador de dispositivo escolhido na detecção; null deixa o Android escolher. */
    val deviceId: Int? = null,
)

public sealed interface CaptureStart {
    public data class Open(val session: CaptureSession) : CaptureStart
    public data class Refused(val problem: CaptureProblem, val detail: String = "") : CaptureStart
}

/** Implementado no Android. Uma captura por vez no processo. */
public fun interface Microphone { public fun open(request: CaptureRequest): CaptureStart }

/** Fechar libera o microfone sempre; fechar de novo é inofensivo. */
public interface CaptureSession : AutoCloseable {
    public val effects: CaptureEffects

    /** Espera o próximo quadro. Cancelar a corrotina não fecha a sessão. Depois de [Captured.Ended] devolve sempre o mesmo fim. */
    public suspend fun next(): Captured

    /** Liga ou desliga o supressor durante a captura; devolve o estado real. */
    public fun noiseSuppressor(on: Boolean): EffectState
}

public sealed interface Captured {
    public data class Frame(val frame: AudioFrame) : Captured
    public data class Ended(val problem: CaptureProblem) : Captured
}

/** Probabilidade de haver fala em um quadro, de 0 a 1. Guarda estado entre quadros; [reset] começa um turno novo. */
public interface VoiceDetector : AutoCloseable {
    public val id: String
    public fun probability(samples: FloatArray): Float
    public fun reset()
}
