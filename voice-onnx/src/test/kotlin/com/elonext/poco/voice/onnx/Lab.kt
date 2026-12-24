package com.elonext.poco.voice.onnx

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.Path
import java.text.Normalizer

/** Modelos e gravações reais, fora do repositório. Sem eles o teste falha: nunca é pulado. */
object Lab {
    val models: Path get() = folder("poco.voice.models")
    val corpus: Path get() = folder("poco.voice.corpus")
    private fun folder(key: String): Path = Path.of(checkNotNull(System.getProperty(key)) { "Falta -P$key=<pasta>" }).also { check(Files.isDirectory(it)) { "$it não existe" } }

    class Clip(val file: Path, val text: String)

    /** FLEURS pt_br, divisão de desenvolvimento, em amostras espaçadas. */
    fun dev(count: Int): List<Clip> {
        val rows = Files.readAllLines(corpus.resolve("dev.tsv")).map { it.split('\t') }
        val step = maxOf(1, rows.size / count)
        return rows.filterIndexed { i, _ -> i % step == 0 }.take(count).map { Clip(corpus.resolve("fl/dev/${it[1]}"), it[2]) }
    }

    /** WAV de 16 kHz mono, inteiro de 16 bits ou ponto flutuante. */
    fun wav(file: Path): FloatArray {
        val b = ByteBuffer.wrap(Files.readAllBytes(file)).order(ByteOrder.LITTLE_ENDIAN)
        var at = 12
        var bits = 16
        while (at + 8 <= b.capacity()) {
            val id = String(ByteArray(4) { b.get(at + it) })
            val size = b.getInt(at + 4)
            if (id == "fmt ") { check(b.getInt(at + 12) == 16_000 && b.getShort(at + 10).toInt() == 1) { "Formato de $file" }; bits = b.getShort(at + 22).toInt() }
            if (id == "data") { val n = minOf(size, b.capacity() - at - 8) / (bits / 8); return FloatArray(n) { if (bits == 16) b.getShort(at + 8 + 2 * it) / 32768f else b.getFloat(at + 8 + 4 * it) } }
            at += 8 + size + size % 2
        }
        error("WAV sem áudio: $file")
    }

    fun words(text: String): List<String> = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFC).replace(Regex("[^\\p{L}\\p{N}_\\s]"), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun distance(a: List<String>, b: List<String>): Int {
        var row = IntArray(b.size + 1) { it }
        for ((i, x) in a.withIndex()) {
            val next = IntArray(b.size + 1)
            next[0] = i + 1
            for ((j, y) in b.withIndex()) next[j + 1] = minOf(row[j + 1] + 1, next[j] + 1, row[j] + if (x == y) 0 else 1)
            row = next
        }
        return row.last()
    }

    class Errors { var wrong = 0; var total = 0; val rate get() = 100.0 * wrong / total
        fun add(expected: String, heard: String) { val e = words(expected); wrong += distance(e, words(heard)); total += e.size } }
}

/** Saídas do sherpa_onnx 2.0.4 e do onnxruntime em Python para as mesmas gravações e modelos. */
object Reference {
    private val rows by lazy { checkNotNull(Reference::class.java.getResourceAsStream("/reference.tsv")).bufferedReader().readLines().map { it.split('\t') } }
    fun of(kind: String): List<Pair<String, String>> = rows.filter { it[0] == kind }.map { it[1] to it[2] }
    fun audio(name: String): FloatArray = Lab.wav(Lab.corpus.resolve("fl/dev/$name"))
    fun vector(text: String): FloatArray = text.split(' ').map { it.toFloat() }.toFloatArray()
}
