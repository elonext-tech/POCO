package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.contracts.SpeakerEncoder
import com.elonext.poco.voice.contracts.VoiceAudio
import com.elonext.poco.voice.contracts.VoicePrint
import java.nio.file.Path
import kotlin.math.sqrt

/** CAM++ do 3D-Speaker: resume uma voz em um vetor de tamanho 1. */
public class CampPlusEncoder(
    override val modelId: String,
    file: Path,
    tuning: OnnxTuning = OnnxTuning(),
    /** Menos áudio que isto não representa uma voz. */
    private val minMillis: Int = 1_000,
) : SpeakerEncoder {
    private val model = OnnxModel(file, tuning)

    init {
        if (model.metadata["feature_normalize_type"] != "global-mean" || model.metadata["sample_rate"] != "16000") {
            model.close()
            error("Modelo de voz com preparação de áudio desconhecida")
        }
    }

    override fun encode(samples: FloatArray): VoicePrint? {
        if (samples.size < VoiceAudio.samples(minMillis.toLong()) || samples.all { it == 0f }) return null
        val fbank = KaldiFbank(BINS).apply { accept(samples); flush() }
        val frames = fbank.ready
        val x = fbank.peek(frames)
        for (b in 0 until BINS) {
            var mean = 0.0
            for (t in 0 until frames) mean += x[t * BINS + b]
            val m = (mean / frames).toFloat()
            for (t in 0 until frames) x[t * BINS + b] -= m
        }
        val v = model.floats(x, 1, frames.toLong(), BINS.toLong()).use { input -> model.run(mapOf("x" to input)).use { it.tensor("embedding").floatArray() } }
        val size = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
        if (!size.isFinite() || size == 0f) return null
        return VoicePrint(modelId, FloatArray(v.size) { v[it] / size })
    }

    override fun close(): Unit = model.close()

    private companion object { const val BINS = 80 }
}
