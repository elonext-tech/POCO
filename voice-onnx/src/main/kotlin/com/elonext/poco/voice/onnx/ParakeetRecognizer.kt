package com.elonext.poco.voice.onnx

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import com.elonext.poco.voice.contracts.ContextPhrase
import com.elonext.poco.voice.contracts.RecognitionStream
import com.elonext.poco.voice.contracts.SpeechRecognizer
import com.elonext.poco.voice.contracts.Transcript
import com.elonext.poco.voice.contracts.VoiceAudio
import java.nio.file.Path
import kotlin.math.exp

public data class ParakeetFiles(val encoder: Path, val decoder: Path, val joiner: Path, val tokens: Path) {
    public companion object {
        /** Pasta de um modelo instalado, com os nomes do catálogo. */
        public fun of(folder: Path): ParakeetFiles = ParakeetFiles(
            folder.resolve("encoder.int8.onnx"), folder.resolve("decoder.int8.onnx"), folder.resolve("joiner.int8.onnx"), folder.resolve("tokens.txt"),
        )
    }
}

/**
 * Parakeet TDT, a segunda etapa: ouve a fala inteira e só escreve no fim, por isso [RecognitionStream.partial] é vazio. Fechar em outra
 * thread interrompe a leitura em curso.
 */
public class ParakeetRecognizer(
    override val modelId: String,
    files: ParakeetFiles,
    tuning: OnnxTuning = OnnxTuning(),
    /** A memória cresce com a duração; fala maior que isto é recusada. */
    private val maxMillis: Int = 30_000,
) : SpeechRecognizer {
    private val tokens = Tokens.read(files.tokens)
    private val encoder: OnnxModel
    private val decoder: OnnxModel
    private val joiner: OnnxModel
    private val bins: Int
    private val blank: Int

    init {
        val all = opening { Triple(add(OnnxModel(files.encoder, tuning)), add(OnnxModel(files.decoder, tuning.copy(threads = 1))), add(OnnxModel(files.joiner, tuning.copy(threads = 1)))) }
        encoder = all.first
        decoder = all.second
        joiner = all.third
        try {
            bins = encoder.number("feat_dim")
            blank = encoder.number("vocab_size")
            require(encoder.metadata["normalize_type"] == "per_feature") { "Preparação de áudio desconhecida" }
            require(tokens.size == blank + 1 && tokens.id("<blk>") == blank) { "Vocabulário de ${tokens.size} para modelo de ${blank + 1}" }
        } catch (e: Throwable) {
            release()
            throw e
        }
    }

    private val predictorStates = decoder.inputs.keys.filter { it != "targets" && it != "target_length" }
    private val predictorOutputs = decoder.outputs.filter { it != "outputs" && it != "prednet_lengths" }

    override val supportsContext: Boolean get() = false

    private val gate = Any()
    private var active: Stream? = null
    private var closed = false

    /** [context] é aceito e ignorado: [supportsContext] diz isso. */
    override fun open(context: List<ContextPhrase>): RecognitionStream = synchronized(gate) {
        check(!closed) { "Reconhecedor fechado" }
        check(active == null) { "Já existe uma fala aberta" }
        Stream().also { active = it }
    }

    override fun close() {
        val stream = synchronized(gate) { if (closed) return; closed = true; active }
        release()
        stream?.close()
    }

    private fun release() { encoder.close(); decoder.close(); joiner.close() }

    private inner class Stream : RecognitionStream {
        private val lock = Any()
        private var audio = FloatArray(VoiceAudio.SAMPLE_RATE * 4)
        private var size = 0
        private var finished = false
        private var ended = false

        override fun accept(samples: FloatArray): Unit = synchronized(lock) {
            usable()
            require(size + samples.size <= VoiceAudio.samples(maxMillis.toLong())) { "Fala maior que $maxMillis ms" }
            if (size + samples.size > audio.size) audio = audio.copyOf(maxOf(audio.size * 2, size + samples.size))
            samples.copyInto(audio, size)
            size += samples.size
        }

        override fun partial(): Transcript = synchronized(lock) { usable(); Transcript("") }

        override fun finish(): Transcript = synchronized(lock) {
            usable()
            finished = true
            val features = NemoFeatures.compute(audio.copyOf(size), bins)
            audio = FloatArray(0)
            if (features.isEmpty()) return Transcript("")
            val frames = features.size / bins
            val (sound, steps, width) = encoder.floats(features, 1, bins.toLong(), frames.toLong()).use { x ->
                encoder.longs(longArrayOf(frames.toLong()), 1).use { length ->
                    encoder.run(mapOf("audio_signal" to x, "length" to length)).use { r ->
                        val out = r.tensor("outputs")
                        val shape = out.info.shape
                        val valid = r.tensor("encoded_lengths").longBuffer.get(0).toInt()
                        Encoded(byFrame(out.floatArray(), shape[1].toInt(), shape[2].toInt()), minOf(valid, shape[2].toInt()), shape[1].toInt())
                    }
                }
            }
            decode(sound, steps, width)
        }

        private fun byFrame(flat: FloatArray, width: Int, steps: Int) = FloatArray(flat.size) { flat[(it % width) * steps + it / width] }

        /** Busca gulosa do TDT: além do pedaço, a rede diz quantos quadros pular. */
        private fun decode(sound: FloatArray, steps: Int, width: Int): Transcript {
            val out = ArrayList<Int>()
            var logs = 0.0
            var prediction = predict(blank, null)
            try {
                var t = 0
                var here = 0
                while (t < steps) {
                    val logits = joiner.floats(sound.copyOfRange(t * width, (t + 1) * width), 1, width.toLong(), 1).use { s ->
                        joiner.run(mapOf("encoder_outputs" to s, "decoder_outputs" to prediction.tensor("outputs"))).use { it.tensor("outputs").floatArray() }
                    }
                    val row = logits.copyOf(blank + 1)
                    val token = row.indices.maxBy { row[it] }
                    var skip = (blank + 1 until logits.size).maxBy { logits[it] } - blank - 1
                    if (token != blank) {
                        logSoftmax(row)
                        logs += row[token]
                        out += token
                        val next = predict(token, prediction)
                        prediction.close()
                        prediction = next
                        here++
                    }
                    if (skip == 0 && (token == blank || here >= MAX_PER_FRAME)) skip = 1
                    if (skip > 0) here = 0
                    t += skip
                }
            } finally {
                prediction.close()
            }
            val text = tokens.text(out.toIntArray())
            return Transcript(text, if (out.isEmpty()) null else exp(logs / out.size).toFloat().coerceIn(0f, 1f))
        }

        private fun predict(token: Int, before: OrtSession.Result?): OrtSession.Result {
            val zeros = if (before == null) opening { predictorStates.map { add(decoder.zeros(it)) } } else emptyList()
            try {
                return decoder.ints(intArrayOf(token), 1, 1).use { target ->
                    decoder.ints(intArrayOf(1), 1).use { length ->
                        val feed = HashMap<String, OnnxTensor>()
                        feed["targets"] = target
                        feed["target_length"] = length
                        predictorStates.forEachIndexed { i, name -> feed[name] = before?.tensor(predictorOutputs[i]) ?: zeros[i] }
                        decoder.run(feed)
                    }
                }
            } finally {
                zeros.forEach { it.close() }
            }
        }

        private fun usable() { check(!ended) { "Fala encerrada" }; check(!finished) { "Fala já finalizada" } }

        override fun close() {
            synchronized(lock) { ended = true; audio = FloatArray(0) }
            synchronized(gate) { if (active === this) active = null }
        }
    }

    private data class Encoded(val sound: FloatArray, val steps: Int, val width: Int)

    private companion object { const val MAX_PER_FRAME = 5 }
}
