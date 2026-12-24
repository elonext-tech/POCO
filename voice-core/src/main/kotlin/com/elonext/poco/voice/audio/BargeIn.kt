package com.elonext.poco.voice.audio

import com.elonext.poco.voice.contracts.AudioFrame
import com.elonext.poco.voice.contracts.CaptureEffects
import com.elonext.poco.voice.contracts.EffectState
import kotlinx.serialization.Serializable

@Serializable
public enum class ConversationMode {
    /** Ouve enquanto fala. Só com cancelador de eco ligado de fato. */
    DUPLEX,
    /** Uma pessoa por vez: durante a resposta o microfone não decide nada, e a interrupção vem de um toque. */
    HALF_DUPLEX;

    public companion object {
        public fun of(effects: CaptureEffects): ConversationMode = if (effects.echoCanceller == EffectState.ON) DUPLEX else HALF_DUPLEX
    }
}

@Serializable
public data class BargeInSettings(
    val probability: Float = 0.6f,
    /** Quanto a voz precisa passar do eco que sobra, em dB. */
    val marginDb: Float = 6f,
    /** Quadros com evidência, entre os últimos [windowFrames]. */
    val evidenceFrames: Int = 7,
    val windowFrames: Int = 10,
    /** Quadros iniciais da resposta usados só para medir o eco que sobra. */
    val learnFrames: Int = 10,
    /** Quadros devolvidos na interrupção, para não perder o começo da fala. */
    val preRollFrames: Int = 24,
) {
    init {
        require(probability in 0.3f..0.95f && marginDb in 1f..24f) { "Limiar de interrupção inválido" }
        require(windowFrames in 3..32 && evidenceFrames in 3..windowFrames && learnFrames in 1..32) { "Janela inválida" }
        require(preRollFrames in windowFrames..64) { "preRollFrames=$preRollFrames" }
    }
}

/** A pessoa começou a falar por cima. [frames] inclui o áudio desde antes do começo da fala dela. */
public class BargeIn(public val frames: List<AudioFrame>)

/**
 * Percebe a pessoa falando durante a resposta. Exige voz provável e energia acima do eco esperado, sustentadas: estalo, ruído
 * e sobra de eco não bastam. Em [ConversationMode.HALF_DUPLEX] nunca interrompe.
 */
public class BargeInDetector(public val settings: BargeInSettings = BargeInSettings()) {
    private val ring = FrameRing(settings.preRollFrames)
    private val evidence = BooleanArray(settings.windowFrames)
    private var seen = 0L
    private var fired = false

    public var mode: ConversationMode = ConversationMode.HALF_DUPLEX
        private set

    /** Nível do eco que ainda chega ao microfone, em dB da escala cheia. */
    public var echoDb: Float = Levels.decibels(0f)
        private set

    /** Começo de uma resposta. [effects] é o estado real da captura naquele momento. */
    public fun begin(effects: CaptureEffects) {
        mode = ConversationMode.of(effects)
        ring.drain()
        evidence.fill(false)
        seen = 0
        fired = false
        echoDb = Levels.decibels(0f)
    }

    /** Avisa uma única vez por resposta. */
    public fun accept(frame: AudioFrame, probability: Float): BargeIn? {
        if (mode == ConversationMode.HALF_DUPLEX || fired) return null
        ring.add(frame)
        val db = Levels.decibels(Levels.rms(frame.samples))
        val learning = seen < settings.learnFrames
        val strong = !learning && probability >= settings.probability && db >= maxOf(echoDb + settings.marginDb, MIN_LEVEL_DB)
        evidence[(seen % settings.windowFrames).toInt()] = strong
        seen++
        // Quem fala por cima não entra na medida do eco; senão a própria pessoa se esconderia.
        if (learning) echoDb = maxOf(echoDb, db) else if (!strong) echoDb += (db - echoDb) * (if (db > echoDb) 0.3f else 0.02f)
        if (!strong || evidence.count { it } < settings.evidenceFrames) return null
        fired = true
        return BargeIn(ring.drain())
    }

    private companion object { const val MIN_LEVEL_DB = -50f }
}
