package com.elonext.poco.voice.audio

import com.elonext.poco.voice.contracts.AudioFrame
import com.elonext.poco.voice.contracts.VoiceAudio
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Sons sintéticos e repetíveis. Servem para testar regras; não medem reconhecimento de voz humana. */
internal object Sounds {
    /** Vogal: 120 Hz e harmônicos. */
    fun vowel(samples: Int, rms: Float, from: Int = 0): FloatArray {
        val out = FloatArray(samples) { i -> (1..12).sumOf { h -> sin(2 * PI * 120 * h * (i + from) / VoiceAudio.SAMPLE_RATE) / h }.toFloat() }
        return scaled(out, rms)
    }
    fun noise(samples: Int, rms: Float, seed: Int = 1): FloatArray { val r = Random(seed); return scaled(FloatArray(samples) { r.nextFloat() * 2 - 1 }, rms) }
    fun tone(samples: Int, hz: Double, rate: Int, amplitude: Float = 0.5f) = FloatArray(samples) { (amplitude * sin(2 * PI * hz * it / rate)).toFloat() }
    fun scaled(x: FloatArray, rms: Float): FloatArray { val g = rms / Levels.rms(x); return FloatArray(x.size) { x[it] * g } }
    fun frame(index: Int, samples: FloatArray = FloatArray(VoiceAudio.FRAME_SAMPLES)) = AudioFrame(samples, index.toLong() * VoiceAudio.FRAME_SAMPLES)
    fun frames(x: FloatArray): List<FloatArray> = (0 until x.size / 512).map { x.copyOfRange(it * 512, (it + 1) * 512) }
}
