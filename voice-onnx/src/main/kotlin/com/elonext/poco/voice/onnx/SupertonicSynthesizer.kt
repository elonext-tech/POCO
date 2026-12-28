package com.elonext.poco.voice.onnx

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtException
import com.elonext.poco.voice.speech.SpeechChunks
import com.elonext.poco.voice.speech.SpeechSynthesizer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.text.Normalizer
import java.util.Random
import kotlin.math.ceil

/**
 * Supertonic 3: voz neural em português sem regras de pronúncia externas (não usa espeak-ng). [folder] traz os arquivos com os nomes do
 * catálogo. Dentro de uma fala, quatro redes trabalham em sequência; [steps] passos de refinamento trocam tempo por qualidade.
 */
public class SupertonicSynthesizer(
    override val id: String,
    folder: Path,
    tuning: OnnxTuning = OnnxTuning(),
    /** Qual das vozes do arquivo. */
    speaker: Int = 0,
    private val steps: Int = 5,
    private val language: String = "pt",
) : SpeechSynthesizer {
    private val indexer: IntArray
    private val style: Style
    private val chunkSamples: Int
    private val channels: Int
    override val sampleRate: Int
    private val duration: OnnxModel
    private val reader: OnnxModel
    private val painter: OnnxModel
    private val vocoder: OnnxModel

    init {
        require(steps in 1..32) { "passos=$steps" }
        val config = Json.parseToJsonElement(String(Files.readAllBytes(folder.resolve("tts.json")), Charsets.UTF_8)).jsonObject
        val audio = config.getValue("ae").jsonObject
        val latent = config.getValue("ttl").jsonObject
        sampleRate = audio.number("sample_rate")
        chunkSamples = audio.number("base_chunk_size") * latent.number("chunk_compress_factor")
        channels = latent.number("latent_dim") * latent.number("chunk_compress_factor")
        require(sampleRate in 8_000..96_000 && chunkSamples > 0 && channels > 0) { "Configuração de voz inválida" }
        indexer = little(folder.resolve("unicode_indexer.bin")).asIntBuffer().let { b -> IntArray(b.remaining()).also { b.get(it) } }
        style = Style.read(little(folder.resolve("voice.bin")), speaker)
        val all = opening {
            listOf("duration_predictor", "text_encoder", "vector_estimator", "vocoder").map { add(OnnxModel(folder.resolve("$it.int8.onnx"), tuning)) }
        }
        duration = all[0]; reader = all[1]; painter = all[2]; vocoder = all[3]
    }

    private val models get() = listOf(duration, reader, painter, vocoder)

    @Volatile private var cancelled = false
    @Volatile private var closed = false

    override fun cancel() { cancelled = true; models.forEach { it.interrupt() } }

    @Synchronized
    override fun synthesize(text: String, rate: Float, onAudio: (FloatArray) -> Boolean): Boolean {
        check(!closed) { "Voz fechada" }
        require(rate in 0.5f..2f) { "velocidade=$rate" }
        cancelled = false
        models.forEach { it.rearm() }
        for ((i, piece) in SpeechChunks.split(text).withIndex()) {
            val sound = try {
                speak(piece, rate * PACE)
            } catch (e: OrtException) {
                if (cancelled || closed) return false
                throw e
            }
            if (cancelled || closed) return false
            if (!onAudio(if (i == 0) sound else FloatArray(sampleRate / 5) + sound)) return false
        }
        return !cancelled
    }

    private fun speak(text: String, speed: Float): FloatArray {
        val ids = encode(text)
        val n = ids.size.toLong()
        val held = ArrayList<AutoCloseable>()
        fun <T : AutoCloseable> hold(t: T): T { held += t; return t }
        try {
            val chars = hold(reader.longs(ids, 1, n))
            val mask = hold(reader.floats(FloatArray(ids.size) { 1f }, 1, 1, n))
            val voice = hold(reader.floats(style.voice, 1, style.voiceShape[0], style.voiceShape[1]))
            val rhythm = hold(reader.floats(style.rhythm, 1, style.rhythmShape[0], style.rhythmShape[1]))
            val seconds = duration.run(mapOf("text_ids" to chars, "style_dp" to rhythm, "text_mask" to mask)).use { it.tensor("duration").floatArray()[0] } / speed
            check(seconds.isFinite() && seconds > 0 && seconds < MAX_SECONDS) { "Duração inválida" }
            val samples = (seconds.coerceAtLeast(0.1f) * sampleRate).toInt()
            val length = ceil(samples / chunkSamples.toDouble()).toInt()
            val meaning: OnnxTensor = hold(reader.run(mapOf("text_ids" to chars, "style_ttl" to voice, "text_mask" to mask))).tensor("text_emb")
            val soundMask = hold(reader.floats(FloatArray(length) { 1f }, 1, 1, length.toLong()))
            val total = hold(reader.floats(floatArrayOf(steps.toFloat()), 1))
            val random = Random(SEED)
            var latent = FloatArray(channels * length) { random.nextGaussian().toFloat() }
            for (step in 0 until steps) {
                if (cancelled || closed) return FloatArray(0)
                latent = painter.floats(latent, 1, channels.toLong(), length.toLong()).use { x ->
                    painter.floats(floatArrayOf(step.toFloat()), 1).use { now ->
                        painter.run(
                            mapOf(
                                "noisy_latent" to x, "text_emb" to meaning, "style_ttl" to voice, "latent_mask" to soundMask, "text_mask" to mask,
                                "current_step" to now, "total_step" to total,
                            ),
                        ).use { it.tensor("denoised_latent").floatArray() }
                    }
                }
            }
            val wave = vocoder.floats(latent, 1, channels.toLong(), length.toLong()).use { x -> vocoder.run(mapOf("latent" to x)).use { it.tensor("wav_tts").floatArray() } }
            return FloatArray(minOf(samples, wave.size)) { wave[it].coerceIn(-1f, 1f) }
        } finally {
            held.asReversed().forEach { it.close() }
        }
    }

    /** O modelo lê letras decompostas (á vira a + acento) entre marcas do idioma. Letra desconhecida é pulada pelo próprio modelo. */
    internal fun encode(text: String): LongArray {
        var t = text.replace('´', '\'').replace('‑', '-')
        t = Normalizer.normalize(t, Normalizer.Form.NFKD).filter { !it.isSurrogate() && it.code !in 0x2600..0x27BF }
        for ((from, to) in PLAIN) t = t.replace(from, to)
        t = t.replace(Regex(" (?=[,.!?;:'])"), "").replace(Regex("\"{2,}"), "\"").replace(Regex("'{2,}"), "'").replace(Regex("\\s+"), " ").trim()
        if (t.isNotEmpty() && t.last() !in ENDINGS) t += "."
        t = "<$language>$t</$language>"
        return LongArray(t.length) { indexer.getOrElse(t[it].code) { 0 }.toLong() }
    }

    override fun close() {
        closed = true
        models.forEach { it.interrupt() }
        synchronized(this) { models.forEach { it.close() } }
    }

    private class Style(val voice: FloatArray, val voiceShape: LongArray, val rhythm: FloatArray, val rhythmShape: LongArray) {
        companion object {
            /** Seis dimensões de 64 bits (vozes, linhas, colunas; duas vezes) e depois os dois blocos de pontos flutuantes. */
            fun read(b: ByteBuffer, speaker: Int): Style {
                require(b.remaining() > 48) { "Arquivo de vozes curto" }
                val d = LongArray(6) { b.getLong() }
                require(d.all { it in 1..4096 } && d[0] == d[3]) { "Arquivo de vozes inválido" }
                require(speaker in 0 until d[0]) { "Voz $speaker de ${d[0]}" }
                val f = b.slice().order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                val one = Math.toIntExact(d[1] * d[2])
                val two = Math.toIntExact(d[4] * d[5])
                require(f.remaining().toLong() == d[0] * (one.toLong() + two)) { "Arquivo de vozes com tamanho errado" }
                fun cut(at: Int, size: Int) = FloatArray(size) { f.get(at + it) }
                return Style(cut(speaker * one, one), longArrayOf(d[1], d[2]), cut(d[0].toInt() * one + speaker * two, two), longArrayOf(d[4], d[5]))
            }
        }
    }

    private companion object {
        /** Ritmo recomendado pelos autores para velocidade normal. */
        const val PACE = 1.05f
        const val MAX_SECONDS = 60f
        const val SEED = 7L
        const val ENDINGS = ".!?;:,'\")]}>…»”’"
        val PLAIN = listOf(
            "–" to "-", "—" to "-", "_" to " ", "“" to "\"", "”" to "\"", "‘" to "'", "’" to "'", "`" to "'", "[" to " ", "]" to " ", "|" to " ", "/" to " ",
            "#" to " ", "→" to " ", "←" to " ", "©" to "", "\\" to "", "@" to " arroba ",
        )

        fun JsonObject.number(key: String): Int = getValue(key).jsonPrimitive.int
        fun little(file: Path): ByteBuffer = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN)
    }
}
