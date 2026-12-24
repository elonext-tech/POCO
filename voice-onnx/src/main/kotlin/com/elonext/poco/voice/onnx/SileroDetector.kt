package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.contracts.VoiceAudio
import com.elonext.poco.voice.contracts.VoiceDetector
import java.nio.file.Path

/** Silero VAD v5 e v6: quadros de 512 amostras precedidos das 64 anteriores. Usa uma thread só, porque a rede é minúscula. */
public class SileroDetector(file: Path, override val id: String = "silero-vad-6") : VoiceDetector {
    private val model = OnnxModel(file, OnnxTuning(threads = 1))
    private val window = FloatArray(CONTEXT + VoiceAudio.FRAME_SAMPLES)
    private val state = FloatArray(STATE)
    private var closed = false

    init {
        if (!model.inputs.keys.containsAll(listOf("input", "state", "sr"))) { model.close(); error("O arquivo não é um Silero VAD v5 ou v6") }
    }

    @Synchronized
    override fun probability(samples: FloatArray): Float {
        check(!closed) { "Detector fechado" }
        require(samples.size == VoiceAudio.FRAME_SAMPLES) { "Quadro com ${samples.size} amostras" }
        window.copyInto(window, 0, window.size - CONTEXT, window.size)
        samples.copyInto(window, CONTEXT)
        return model.floats(window, 1, window.size.toLong()).use { x ->
            model.floats(state, 2, 1, STATE / 2L).use { s ->
                model.longs(longArrayOf(VoiceAudio.SAMPLE_RATE.toLong())).use { rate ->
                    model.run(mapOf("input" to x, "state" to s, "sr" to rate)).use { r ->
                        r.tensor("stateN").floatArray().copyInto(state)
                        r.tensor("output").floatArray()[0].coerceIn(0f, 1f)
                    }
                }
            }
        }
    }

    @Synchronized
    override fun reset() { window.fill(0f); state.fill(0f) }

    @Synchronized
    override fun close() { if (!closed) { closed = true; reset(); model.close() } }

    private companion object {
        const val CONTEXT = 64
        const val STATE = 256
    }
}
