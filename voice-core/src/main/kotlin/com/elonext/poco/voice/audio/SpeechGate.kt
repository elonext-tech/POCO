package com.elonext.poco.voice.audio

import com.elonext.poco.voice.contracts.AudioFrame
import com.elonext.poco.voice.contracts.VoiceAudio
import kotlinx.serialization.Serializable

@Serializable
public enum class SoundState { SILENCE, NOISE, SPEECH }

@Serializable
public data class GateSettings(
    /** Probabilidade para começar a contar como fala. */
    val enter: Float = 0.5f,
    /** Abaixo disto o quadro deixa de ter voz. Menor que [enter] para a decisão não oscilar. */
    val exit: Float = 0.35f,
    /** Quadros seguidos com voz para abrir. */
    val startFrames: Int = 2,
    /** Quadros sem voz ainda entregues depois da fala. */
    val tailFrames: Int = 10,
    /** Quadros guardados antes do início detectado. */
    val preRollFrames: Int = 10,
    /** Som sem fala a partir deste nível é ruído; abaixo, silêncio. */
    val noiseRms: Float = 0.006f,
) {
    init {
        require(enter in 0.2f..0.9f && exit in 0.05f..enter) { "Limiares inválidos: $enter e $exit" }
        require(startFrames in 1..8 && tailFrames in 1..32 && preRollFrames in 0..32) { "Quadros inválidos" }
        require(noiseRms in 0.0005f..0.1f) { "noiseRms=$noiseRms" }
    }
}

public class GateResult(
    public val state: SoundState,
    /** O que vai para o reconhecedor, em ordem. Vazio em silêncio e ruído: nenhum reconhecimento é executado. */
    public val frames: List<AudioFrame>,
    /** Este quadro abriu a fala; [frames] começa pelo áudio guardado antes dela. */
    public val opened: Boolean,
    /** Este quadro, sozinho, tem voz. É o que o fim de fala conta. */
    public val voiced: Boolean,
)

/** Porta entre o microfone e o reconhecedor. Uma pausa curta não fecha a porta; uma longa fecha e reabre com o áudio guardado. */
public class SpeechGate(public val settings: GateSettings = GateSettings()) {
    private val ring = FrameRing(settings.preRollFrames + settings.startFrames)
    private var run = 0
    private var quiet = 0

    public var state: SoundState = SoundState.SILENCE
        private set

    public fun accept(frame: AudioFrame, probability: Float): GateResult {
        val speaking = state == SoundState.SPEECH
        val voiced = probability >= if (speaking) settings.exit else settings.enter
        if (speaking) {
            quiet = if (voiced) 0 else quiet + 1
            if (quiet <= settings.tailFrames) return GateResult(state, listOf(frame), opened = false, voiced = voiced)
            run = 0
        } else run = if (voiced) run + 1 else 0
        ring.add(frame)
        if (run >= settings.startFrames) {
            state = SoundState.SPEECH
            quiet = 0
            return GateResult(state, ring.drain(), opened = true, voiced = true)
        }
        state = if (Levels.rms(frame.samples) >= settings.noiseRms) SoundState.NOISE else SoundState.SILENCE
        return GateResult(state, emptyList(), opened = false, voiced = voiced)
    }

    public fun reset() { ring.drain(); run = 0; quiet = 0; state = SoundState.SILENCE }

    public companion object {
        public const val DEFAULT_PRE_ROLL_MS: Int = 10 * VoiceAudio.FRAME_MS
    }
}

/** Últimos quadros, com tamanho fixo. */
internal class FrameRing(private val capacity: Int) {
    private val frames = arrayOfNulls<AudioFrame>(capacity)
    private var head = 0
    private var size = 0

    fun add(frame: AudioFrame) {
        frames[(head + size) % capacity] = frame
        if (size < capacity) size++ else head = (head + 1) % capacity
    }

    /** Devolve do mais antigo ao mais novo e esvazia. */
    fun drain(): List<AudioFrame> {
        val out = List(size) { frames[(head + it) % capacity]!! }
        frames.fill(null)
        head = 0
        size = 0
        return out
    }
}
