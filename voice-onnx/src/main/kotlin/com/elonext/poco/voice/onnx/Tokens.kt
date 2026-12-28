package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.contracts.ContextPhrase
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale
import kotlin.math.ln

/** Vocabulário de pedaços de palavra (`tokens.txt`: pedaço, espaço, número). `▁` marca começo de palavra. */
internal class Tokens(lines: List<String>) {
    private val pieces: Array<String>
    private val ids = HashMap<String, Int>()
    private val longest: Int

    init {
        val pairs = lines.filter { it.isNotEmpty() }.map { line ->
            val cut = line.lastIndexOf(' ')
            require(cut >= 0) { "Linha inválida no vocabulário" }
            line.substring(0, cut) to line.substring(cut + 1).trim().toInt()
        }
        pieces = Array(pairs.size) { "" }
        for ((piece, id) in pairs) { require(id in pieces.indices) { "Número fora do vocabulário" }; pieces[id] = piece; ids[piece] = id }
        longest = pieces.maxOf { it.length }
    }

    val size: Int get() = pieces.size
    fun id(piece: String): Int? = ids[piece]
    private fun special(id: Int) = pieces[id].let { it.length > 2 && it.startsWith("<") && it.endsWith(">") }

    /** Texto dos pedaços, sem o espaço do começo. Pedaços `<0xNN>` são bytes de UTF-8. */
    fun text(sequence: IntArray): String {
        val out = StringBuilder()
        val bytes = java.io.ByteArrayOutputStream()
        fun flush() { if (bytes.size() > 0) { out.append(bytes.toString("UTF-8")); bytes.reset() } }
        for (id in sequence) {
            val piece = pieces[id]
            if (piece.length == 6 && piece.startsWith("<0x")) { bytes.write(piece.substring(3, 5).toInt(16)); continue }
            flush()
            if (!special(id)) out.append(piece.replace('▁', ' '))
        }
        flush()
        return out.toString().trimStart()
    }

    /**
     * Divide [text] em pedaços como o modelo os usa: o caminho mais provável, supondo que o vocabulário está em ordem de frequência, que é
     * como o SentencePiece o grava. null quando alguma letra não existe no vocabulário.
     */
    fun encode(text: String): IntArray? {
        val s = "▁" + text.trim().replace(Regex("\\s+"), "▁")
        if (s.length == 1) return null
        val cost = DoubleArray(s.length + 1) { Double.MAX_VALUE }
        val from = IntArray(s.length + 1)
        val used = IntArray(s.length + 1)
        cost[0] = 0.0
        for (end in 1..s.length) for (start in maxOf(0, end - longest) until end) {
            if (cost[start] == Double.MAX_VALUE) continue
            val id = ids[s.substring(start, end)] ?: continue
            if (special(id)) continue
            val c = cost[start] + ln(id + 1.0) + PIECE_COST
            if (c < cost[end]) { cost[end] = c; from[end] = start; used[end] = id }
        }
        if (cost[s.length] == Double.MAX_VALUE) return null
        val out = ArrayList<Int>()
        var at = s.length
        while (at > 0) { out += used[at]; at = from[at] }
        return out.asReversed().toIntArray()
    }

    companion object {
        private const val PIECE_COST = 4.0
        fun read(file: Path): Tokens = Tokens(Files.readAllLines(file))
    }
}

/** Frases preferidas em árvore. Cada pedaço certo rende pontos; quem abandona a frase no meio os devolve. */
internal class ContextGraph(phrases: List<Pair<IntArray, Float>>) {
    internal class State(val score: Float) {
        val next = HashMap<Int, State>()
        var fail: State? = null

        /** Pontos da maior frase já completa até aqui, que não são devolvidos. */
        var kept = 0f
    }

    val root = State(0f)

    init {
        for ((tokens, boost) in phrases) {
            var at = root
            for (t in tokens) {
                val before = at
                at = before.next.getOrPut(t) { State(before.score + boost) }
            }
            at.kept = at.score
        }
        val queue = ArrayDeque(root.next.values)
        root.next.values.forEach { it.fail = root }
        while (queue.isNotEmpty()) {
            val state = queue.removeFirst()
            for ((token, child) in state.next) {
                if (child.kept == 0f) child.kept = state.kept
                var f = state.fail
                while (f != null && token !in f.next) f = f.fail
                child.fail = f?.next?.get(token) ?: root
                queue += child
            }
        }
    }

    /** Pontos ganhos ou devolvidos com [token] e o estado seguinte. */
    inline fun step(state: State, token: Int, result: (Float, State) -> Unit) {
        val direct = state.next[token]
        if (direct != null) return result(direct.score - state.score, direct)
        // Depois de uma frase completa recomeça do zero; no meio de uma, tenta aproveitar o final já dito como começo de outra.
        var f: State? = if (state.kept > 0f) root else state.fail
        while (f != null && token !in f.next) f = f.fail
        val next = f?.next?.get(token) ?: root
        result(next.score - (state.score - state.kept), next)
    }

    /** Acerto no fim da fala: devolve o que veio de uma frase incompleta. */
    fun ending(state: State): Float = state.kept - state.score

    companion object {
        /** null quando nenhuma frase cabe no vocabulário. Cada uma entra como foi escrita e com a inicial maiúscula e minúscula. */
        fun of(phrases: List<ContextPhrase>, tokens: Tokens): ContextGraph? {
            val coded = phrases.filter { it.boost > 0f }.flatMap { phrase ->
                val t = phrase.text.trim()
                if (t.isEmpty()) return@flatMap emptyList()
                linkedSetOf(t, t.replaceFirstChar { it.lowercase(BRAZIL) }, t.replaceFirstChar { it.uppercase(BRAZIL) })
                    .mapNotNull { v -> tokens.encode(v)?.let { it to minOf(phrase.boost, MAX_BOOST) * if (v == t) 1f else OTHER_CASE } }
            }
            return if (coded.isEmpty()) null else ContextGraph(coded)
        }

        /** Medido com o kroko-pt: de 1,5 a 3 ajuda; de 5 em diante o modelo passa a inventar as frases preferidas. */
        const val MAX_BOOST = 4f

        /** A forma escrita na frase vence a mesma palavra com outra inicial. */
        private const val OTHER_CASE = 0.8f
        private val BRAZIL = Locale.forLanguageTag("pt-BR")
    }
}
