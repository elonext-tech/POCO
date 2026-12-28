package com.elonext.poco.voice.onnx

import com.elonext.poco.voice.contracts.Transcript
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/** Sequência reconhecida, compartilhada entre as leituras: a mesma sequência é sempre o mesmo objeto. */
internal class Piece private constructor(val parent: Piece?, val token: Int, val depth: Int) {
    private val next = HashMap<Int, Piece>(2)
    var logProbability = 0f
        private set

    fun child(token: Int, logProbability: Float): Piece {
        val p = next.getOrPut(token) { Piece(this, token, depth + 1).also { it.logProbability = logProbability } }
        p.logProbability = max(p.logProbability, logProbability)
        return p
    }

    /** Esquece os ramos que nenhuma leitura viva usa. */
    fun keepOnly(alive: Set<Piece>) { next.values.retainAll(alive) }

    fun tokens(): IntArray {
        val out = IntArray(depth)
        var p: Piece? = this
        while (p != null && p.depth > 0) { out[p.depth - 1] = p.token; p = p.parent }
        return out
    }

    companion object { fun root() = Piece(null, 0, 0) }
}

/** Uma leitura do som até agora. */
internal class Reading(val piece: Piece, val score: Double, val state: ContextGraph.State?)

/** Rede de decisão do transdutor: recebe quadros e pares de contexto e devolve pontuações brutas. */
internal fun interface Joint {
    /** Uma linha de vocabulário por par (penúltimo, último pedaço). */
    fun logits(frame: Int, contexts: List<Pair<Int, Int>>): Array<FloatArray>
}

/** Busca em feixe do transdutor, um pedaço por quadro no máximo, com preferência por frases. Com feixe 1 é a busca gulosa. */
internal class BeamSearch(private val width: Int, private val blank: Int, private val unknown: Int, private val graph: ContextGraph?) {
    init { require(width in 1..16) { "feixe=$width" } }

    var readings: List<Reading> = listOf(Reading(Piece.root(), 0.0, graph?.root))
        private set

    fun advance(frames: Int, joint: Joint) { for (t in 0 until frames) step(t, joint) }

    private fun step(frame: Int, joint: Joint) {
        val now = readings
        val rows = joint.logits(frame, now.map { context(it.piece) })
        // Os [width] melhores (leitura, pedaço); o bônus da frase entra antes da escolha, senão a frase preferida nem chega ao feixe.
        val top = ArrayList<Candidate>(width + 1)
        for ((i, reading) in now.withIndex()) {
            val row = rows[i]
            logSoftmax(row)
            for (token in row.indices) {
                val plain = reading.score + row[token]
                val same = token == blank || token == unknown
                var bonus = 0f
                var state = reading.state
                if (!same && graph != null && state != null) {
                    if (top.size == width && plain + MAX_BONUS <= top.last().score) continue
                    graph.step(state, token) { gain, next -> bonus = gain; state = next }
                }
                val score = plain + bonus
                if (top.size == width && score <= top.last().score) continue
                var at = top.size
                while (at > 0 && top[at - 1].score < score) at--
                top.add(at, Candidate(reading, token, score, row[token], state, same))
                if (top.size > width) top.removeAt(width)
            }
        }
        val merged = LinkedHashMap<Piece, Reading>()
        for (c in top) {
            val piece = if (c.same) c.from.piece else c.from.piece.child(c.token, c.logProbability)
            val old = merged[piece]
            merged[piece] = if (old == null) Reading(piece, c.score, c.state) else Reading(piece, logAdd(old.score, c.score), old.state)
        }
        readings = merged.values.toList()
        if (++steps % 25 == 0) prune()
    }

    private var steps = 0

    private fun prune() {
        val alive = HashSet<Piece>()
        for (r in readings) { var p: Piece? = r.piece; while (p != null && alive.add(p)) p = p.parent }
        for (p in alive) p.keepOnly(alive)
    }

    private fun context(p: Piece): Pair<Int, Int> = when (p.depth) {
        0 -> -1 to blank
        1 -> blank to p.token
        else -> p.parent!!.token to p.token
    }

    /** [final] devolve os pontos das frases que ficaram pela metade. */
    fun transcript(tokens: Tokens, final: Boolean): Transcript {
        val ranked = readings.sortedByDescending { r ->
            val s = if (final && graph != null && r.state != null) r.score + graph.ending(r.state) else r.score
            s / (r.piece.depth + 2)
        }
        val best = ranked.first().piece
        val text = tokens.text(best.tokens())
        val others = ranked.drop(1).map { tokens.text(it.piece.tokens()) }.distinctBy(::spoken).filter { spoken(it) != spoken(text) && it.isNotBlank() }
        var common = best
        for (r in ranked) common = meet(common, r.piece)
        val stable = if (final) text.length else tokens.text(common.tokens()).length
        return Transcript(text, confidence(best), others, stable.coerceAtMost(text.length))
    }

    /** Pontuação e maiúsculas não fazem outra leitura. */
    private fun spoken(text: String) = text.lowercase().filter { it.isLetterOrDigit() || it == ' ' }.trim()

    private fun confidence(p: Piece): Float? {
        if (p.depth == 0) return null
        var sum = 0.0
        var at: Piece? = p
        while (at != null && at.depth > 0) { sum += at.logProbability; at = at.parent }
        return exp(sum / p.depth).toFloat().coerceIn(0f, 1f)
    }

    private fun meet(a: Piece, b: Piece): Piece {
        var x = a
        var y = b
        while (x !== y) if (x.depth >= y.depth) x = x.parent!! else y = y.parent!!
        return x
    }

    private class Candidate(
        val from: Reading, val token: Int, val score: Double, val logProbability: Float, val state: ContextGraph.State?, val same: Boolean,
    )

    private companion object {
        const val MAX_BONUS = ContextGraph.MAX_BOOST

        fun logAdd(a: Double, b: Double): Double { val m = max(a, b); return m + ln(1 + exp(minOf(a, b) - m)) }
    }
}

internal fun logSoftmax(row: FloatArray) {
    var top = Float.NEGATIVE_INFINITY
    for (v in row) if (v > top) top = v
    var sum = 0.0
    for (v in row) sum += exp((v - top).toDouble())
    val shift = top + ln(sum).toFloat()
    for (i in row.indices) row[i] -= shift
}
