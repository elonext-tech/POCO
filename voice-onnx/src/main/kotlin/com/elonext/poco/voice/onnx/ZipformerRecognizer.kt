package com.elonext.poco.voice.onnx

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import com.elonext.poco.voice.contracts.ContextPhrase
import com.elonext.poco.voice.contracts.RecognitionStream
import com.elonext.poco.voice.contracts.SpeechRecognizer
import com.elonext.poco.voice.contracts.Transcript
import java.nio.file.Path

public data class ZipformerFiles(val encoder: Path, val decoder: Path, val joiner: Path, val tokens: Path) {
    public companion object {
        /** Pasta de um modelo instalado, com os nomes do catálogo. */
        public fun of(folder: Path): ZipformerFiles =
            ZipformerFiles(folder.resolve("encoder.onnx"), folder.resolve("decoder.onnx"), folder.resolve("joiner.onnx"), folder.resolve("tokens.txt"))
    }
}

/** Zipformer transdutor em tempo real. O texto cresce durante a fala, em blocos do tamanho que o modelo exige ([blockMillis]). */
public class ZipformerRecognizer(
    override val modelId: String,
    files: ZipformerFiles,
    tuning: OnnxTuning = OnnxTuning(),
    /** Leituras mantidas ao mesmo tempo; 1 é a busca gulosa, mais leve e sem alternativas. */
    private val beam: Int = 4,
) : SpeechRecognizer {
    private val tokens = Tokens.read(files.tokens)
    private val encoder: OnnxModel
    private val decoder: OnnxModel
    private val joiner: OnnxModel

    init {
        require(beam in 1..16) { "feixe=$beam" }
        val all = opening { Triple(add(OnnxModel(files.encoder, tuning)), add(OnnxModel(files.decoder, tuning.copy(threads = 1))), add(OnnxModel(files.joiner, tuning.copy(threads = 1)))) }
        encoder = all.first
        decoder = all.second
        joiner = all.third
    }

    private val window: Int
    private val hop: Int
    private val vocabulary: Int
    private val states = encoder.inputs.keys.filter { it != "x" }
    private val blank: Int
    private val unknown: Int

    init {
        try {
            window = encoder.number("T")
            hop = encoder.number("decode_chunk_len")
            vocabulary = decoder.number("vocab_size")
            require(decoder.number("context_size") == 2) { "Contexto do decodificador não suportado" }
            require(vocabulary == tokens.size) { "Vocabulário de ${tokens.size} para modelo de $vocabulary" }
            require(window >= hop && states.all { "new_$it" in encoder.outputs }) { "Estados do modelo não reconhecidos" }
            blank = tokens.id("<blk>") ?: 0
            unknown = tokens.id("<unk>") ?: -1
        } catch (e: Throwable) {
            release()
            throw e
        }
    }

    /** Quadros de silêncio depois da fala: a janela à direita do bloco mais meio bloco de atraso de escrita. */
    internal var settle: Int = window - hop + hop / 2

    /** De quanto em quanto áudio o texto parcial pode mudar. */
    public val blockMillis: Int get() = hop * FRAME_MS

    override val supportsContext: Boolean get() = beam > 1

    private val gate = Any()
    private var active: Stream? = null
    private var closed = false

    override fun open(context: List<ContextPhrase>): RecognitionStream = synchronized(gate) {
        check(!closed) { "Reconhecedor fechado" }
        check(active == null) { "Já existe uma fala aberta" }
        Stream(if (supportsContext) ContextGraph.of(context, tokens) else null).also { active = it }
    }

    override fun close() {
        val stream = synchronized(gate) { if (closed) return; closed = true; active }
        // Interrompe a inferência antes de esperar por ela.
        release()
        stream?.close()
    }

    private fun release() { encoder.close(); decoder.close(); joiner.close() }

    private inner class Stream(graph: ContextGraph?) : RecognitionStream, Joint {
        private val lock = Any()
        private val fbank = KaldiFbank(BINS)
        private val search = BeamSearch(beam, blank, unknown, graph)

        /** Estados iniciais; depois do primeiro bloco quem os guarda é [last]. */
        private var initial: Map<String, OnnxTensor>? = null
        private var last: OrtSession.Result? = null
        private var output = FloatArray(0)
        private var width = 0
        private val predictions = HashMap<Pair<Int, Int>, FloatArray>()
        private var heard = 0L
        private var done = 0L
        private var finished = false
        private var ended = false

        override fun accept(samples: FloatArray): Unit = synchronized(lock) {
            usable()
            heard += samples.size
            fbank.accept(samples)
            drain()
        }

        override fun partial(): Transcript = synchronized(lock) { usable(); search.transcript(tokens, final = false) }

        /**
         * O modelo só escreve depois de ouvir o que vem à direita. A cauda de silêncio completa os blocos até o último quadro de fala ter
         * [settle] quadros já processados depois dele.
         */
        override fun finish(): Transcript = synchronized(lock) {
            usable()
            finished = true
            val spoken = heard / FRAME_SAMPLES
            val blocks = if (heard == 0L) 0 else (spoken + settle + hop - 1) / hop
            if (blocks > done) {
                val needed = (blocks - 1) * hop + window
                // O último quadro ainda usa 12,5 ms à direita do seu centro.
                fbank.accept(FloatArray(((needed + 2) * FRAME_SAMPLES - heard).coerceAtLeast(0).toInt()))
                drain(blocks)
            }
            search.transcript(tokens, final = true)
        }

        private fun usable() { check(!ended) { "Fala encerrada" }; check(!finished) { "Fala já finalizada" } }

        private fun drain(limit: Long = Long.MAX_VALUE) { while (fbank.ready >= window && done < limit) { encode(fbank.peek(window)); fbank.discard(hop) } }

        private fun encode(features: FloatArray) {
            val before = last
            if (before == null && initial == null) initial = opening { states.associateWith { add(encoder.zeros(it)) } }
            val result = encoder.floats(features, 1, window.toLong(), BINS.toLong()).use { x ->
                encoder.run(states.associateWithTo(HashMap(states.size * 2)) { before?.tensor("new_$it") ?: initial!!.getValue(it) }.also { it["x"] = x })
            }
            last = result
            before?.close()
            initial?.values?.forEach { it.close() }
            initial = null
            val out = result.tensor("encoder_out")
            width = out.info.shape[2].toInt()
            output = out.floatArray()
            search.advance(output.size / width, this)
            done++
        }

        override fun logits(frame: Int, contexts: List<Pair<Int, Int>>): Array<FloatArray> {
            if (predictions.size > 512) predictions.clear()
            predict(contexts.filter { it !in predictions })
            val n = contexts.size
            val sound = FloatArray(n * width)
            val text = FloatArray(n * width)
            for ((i, c) in contexts.withIndex()) {
                output.copyInto(sound, i * width, frame * width, (frame + 1) * width)
                predictions.getValue(c).copyInto(text, i * width)
            }
            val flat = joiner.floats(sound, n.toLong(), width.toLong()).use { a ->
                joiner.floats(text, n.toLong(), width.toLong()).use { b ->
                    joiner.run(mapOf("encoder_out" to a, "decoder_out" to b)).use { it.tensor("logit").floatArray() }
                }
            }
            return Array(n) { flat.copyOfRange(it * vocabulary, (it + 1) * vocabulary) }
        }

        /** O decodificador só olha dois pedaços, então cada par é calculado uma vez. */
        private fun predict(missing: List<Pair<Int, Int>>) {
            if (missing.isEmpty()) return
            val distinct = missing.distinct()
            val y = LongArray(distinct.size * 2) { val p = distinct[it / 2]; (if (it % 2 == 0) p.first else p.second).toLong() }
            val flat = decoder.longs(y, distinct.size.toLong(), 2).use { t -> decoder.run(mapOf("y" to t)).use { it.tensor("decoder_out").floatArray() } }
            val size = flat.size / distinct.size
            distinct.forEachIndexed { i, p -> predictions[p] = flat.copyOfRange(i * size, (i + 1) * size) }
        }

        override fun close() {
            synchronized(lock) {
                if (ended) return
                ended = true
                initial?.values?.forEach { it.close() }
                initial = null
                last?.close()
                last = null
                predictions.clear()
            }
            synchronized(gate) { if (active === this) active = null }
        }
    }

    private companion object {
        const val BINS = 80
        const val FRAME_MS = 10
        const val FRAME_SAMPLES = 160
    }
}
