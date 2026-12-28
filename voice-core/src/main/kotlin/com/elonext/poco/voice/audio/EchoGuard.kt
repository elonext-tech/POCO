package com.elonext.poco.voice.audio

import java.text.Normalizer
import kotlin.math.abs
import kotlinx.serialization.Serializable

@Serializable
public enum class EchoDecision {
    /** É a pessoa falando. */
    USER,
    /** É a própria resposta voltando pelo microfone. */
    ECHO,
    /** Pode ser os dois. Quem chama confirma com a pessoa; nunca descarta calado. */
    DOUBTFUL,
}

@Serializable
public enum class EchoReason {
    /** Não havia resposta audível naquele momento. */
    NOT_SPEAKING,
    /** Começou depois da resposta e durou mais que a cauda do som. */
    AFTER_SPEECH,
    DIFFERENT_WORDS,
    /** Palavras da resposta, mas não no momento em que ela as dizia. */
    OTHER_MOMENT,
    /** As mesmas palavras, no mesmo momento. */
    SPOKEN_TEXT,
    /** Poucas palavras, iguais a um pedaço da resposta. */
    SHARED_WORDS,
    /** Parecido com a resposta, com erros demais para afirmar. */
    SIMILAR_WORDS,
    /** Resposta e fala da pessoa no mesmo trecho; ver [EchoVerdict.withoutEcho]. */
    MIXED,
    NOTHING_RECOGNIZED,
}

public class EchoVerdict(
    public val decision: EchoDecision,
    public val reason: EchoReason,
    /** O que sobra tirando o trecho da resposta, quando o som mistura os dois. */
    public val withoutEcho: String? = null,
) {
    /** Texto falado nunca aparece em log. */
    override fun toString(): String = "EchoVerdict($decision, $reason)"
}

@Serializable
public data class EchoSettings(
    /** Quanto o som da resposta ainda pode chegar ao microfone depois do fim. */
    val tailMs: Int = 500,
    /** Ritmo suposto da voz enquanto a duração real não é conhecida. */
    val lettersPerSecond: Float = 14f,
) {
    init { require(tailMs in 100..2_000 && lettersPerSecond in 5f..40f) { "Eco inválido" } }
}

/**
 * Alternativa quando não há cancelador de eco: compara o que foi reconhecido com o que o ELONEXT disse e com o momento em que
 * disse. Só chama de eco quando palavras e momento coincidem. Guarda as últimas [MAX_UTTERANCES] falas, só na memória.
 */
public class EchoGuard(public val settings: EchoSettings = EchoSettings()) {
    private class Utterance(val words: List<String>, val start: Long, val expectedMs: Long?) { var end: Long? = null; var completed = false }
    private class Spoken(val word: String, val start: Long, val end: Long, val estimated: Boolean, val since: Long)
    private class Block(val from: Int, val to: Int, val first: Int, val last: Int, val matches: Int, val score: Int)

    private val utterances = ArrayDeque<Utterance>()

    /** A resposta começou a tocar. [expectedMs] é a duração do áudio, quando a síntese a conhece. */
    @Synchronized public fun started(text: String, nowMs: Long, expectedMs: Long? = null) {
        utterances.lastOrNull()?.let { if (it.end == null) it.end = nowMs }
        if (utterances.size == MAX_UTTERANCES) utterances.removeFirst()
        utterances.addLast(Utterance(words(text), nowMs, expectedMs?.takeIf { it > 0 }))
    }

    /** A resposta parou. [completed] é falso quando foi interrompida: o resto do texto não chegou a tocar. */
    @Synchronized public fun ended(nowMs: Long, completed: Boolean = true) {
        utterances.lastOrNull()?.let { if (it.end == null) { it.end = nowMs; it.completed = completed } }
    }

    /** O som da resposta ainda pode estar no microfone. */
    @Synchronized public fun audible(nowMs: Long): Boolean = utterances.any { nowMs >= it.start && nowMs <= (it.end ?: Long.MAX_VALUE - settings.tailMs) + settings.tailMs }

    @Synchronized public fun clear(): Unit = utterances.clear()

    /** Julga um texto reconhecido entre [startMs] e [endMs], no mesmo relógio de [started]. */
    @Synchronized public fun judge(recognized: String, startMs: Long, endMs: Long): EchoVerdict {
        require(endMs >= startMs) { "Intervalo invertido" }
        val original = recognized.split(SEPARATOR).filter { normalize(it).isNotEmpty() }
        val heard = original.map(::normalize)
        if (heard.isEmpty()) return EchoVerdict(EchoDecision.DOUBTFUL, EchoReason.NOTHING_RECOGNIZED)
        val audible = utterances.filter { it.start <= endMs && startMs <= (it.end ?: endMs) + settings.tailMs }
        if (audible.isEmpty()) return USER_ALONE
        val spoken = audible.flatMap(::timeline).filter { it.start <= endMs + SLACK_MS + drift(it, endMs) && it.end + settings.tailMs + SLACK_MS + drift(it, endMs) >= startMs }
        val after = audible.all { it.end != null && startMs >= it.end!! }
        if (after && endMs > audible.maxOf { it.end!! } + settings.tailMs) return EchoVerdict(EchoDecision.USER, EchoReason.AFTER_SPEECH)

        val block = align(heard, spoken, startMs) ?: return EchoVerdict(EchoDecision.USER, EchoReason.DIFFERENT_WORDS)
        val share = block.matches.toFloat() / heard.size
        val outside = block.from + heard.size - block.to
        // O reconhecedor também junta e separa palavras ("FF ou o" vira "FFO"): letra por letra a resposta continua a mesma.
        val contained = outside == 0 && share >= 0.75f || sameLetters(heard, spoken.map { it.word })
        if (after) return if (contained) EchoVerdict(EchoDecision.DOUBTFUL, EchoReason.SHARED_WORDS) else EchoVerdict(EchoDecision.USER, EchoReason.DIFFERENT_WORDS)

        val first = spoken[block.first]
        val last = spoken[block.last]
        val startsTogether = block.from > 0 || abs(startMs - first.start) <= SLACK_MS + drift(first, startMs)
        val endsTogether = block.to < heard.size || endMs in last.end - SLACK_MS - drift(last, endMs)..last.end + settings.tailMs + SLACK_MS + drift(last, endMs)
        if (!startsTogether || !endsTogether) {
            // Com a duração só estimada, o descompasso pode ser da conta, e não da pessoa.
            return EchoVerdict(if (contained && first.estimated) EchoDecision.DOUBTFUL else EchoDecision.USER, EchoReason.OTHER_MOMENT)
        }
        if (contained) {
            val whole = block.matches >= 0.6f * audible.sumOf { it.words.size }
            return if (heard.size >= 3 || whole) EchoVerdict(EchoDecision.ECHO, EchoReason.SPOKEN_TEXT) else EchoVerdict(EchoDecision.DOUBTFUL, EchoReason.SHARED_WORDS)
        }
        if (outside > 0 && block.matches >= 2) {
            val rest = (original.subList(0, block.from) + original.subList(block.to, original.size)).joinToString(" ")
            return EchoVerdict(if (outside >= 2) EchoDecision.USER else EchoDecision.DOUBTFUL, EchoReason.MIXED, rest)
        }
        return if (share >= 0.5f && heard.size > 1) EchoVerdict(EchoDecision.DOUBTFUL, EchoReason.SIMILAR_WORDS) else EchoVerdict(EchoDecision.USER, EchoReason.DIFFERENT_WORDS)
    }

    /** Erro aceito na posição de uma palavra: cresce com o tempo de fala, mais ainda quando a duração é estimada. */
    private fun drift(word: Spoken, nowMs: Long): Long = ((nowMs - word.since).coerceAtLeast(0) * if (word.estimated) 0.3f else 0.08f).toLong()

    private fun timeline(utterance: Utterance): List<Spoken> {
        val letters = utterance.words.sumOf { it.length + 1 }
        if (letters == 0) return emptyList()
        val end = utterance.end
        val known = utterance.expectedMs ?: if (end != null && utterance.completed) end - utterance.start else null
        val duration = known ?: (letters * 1_000 / settings.lettersPerSecond).toLong()
        var passed = 0
        return utterance.words.map { word ->
            val from = utterance.start + duration * passed / letters
            passed += word.length + 1
            Spoken(word, from, utterance.start + duration * passed / letters, known == null, utterance.start)
        }.filter { end == null || it.start < end }
    }

    /** Melhor trecho comum (Smith-Waterman por palavra). No empate vale o trecho dito mais perto de [startMs]. */
    private fun align(heard: List<String>, spoken: List<Spoken>, startMs: Long): Block? {
        var best: Block? = null
        var above = arrayOfNulls<Block>(spoken.size + 1)
        for (i in heard.indices) {
            val row = arrayOfNulls<Block>(spoken.size + 1)
            for (j in spoken.indices) {
                val same = similar(heard[i], spoken[j].word)
                val diagonal = above[j]
                var cell: Block? = when {
                    same && diagonal != null -> Block(diagonal.from, i + 1, diagonal.first, j, diagonal.matches + 1, diagonal.score + 2)
                    same -> Block(i, i + 1, j, j, 1, 2)
                    diagonal != null -> Block(diagonal.from, i + 1, diagonal.first, j, diagonal.matches, diagonal.score - 1)
                    else -> null
                }
                above[j + 1]?.let { if (it.score - 1 > (cell?.score ?: 0)) cell = Block(it.from, i + 1, it.first, it.last, it.matches, it.score - 1) }
                row[j]?.let { if (it.score - 1 > (cell?.score ?: 0)) cell = Block(it.from, it.to, it.first, j, it.matches, it.score - 1) }
                val value = cell?.takeIf { it.score > 0 }
                row[j + 1] = value
                if (value == null || !same) continue
                val old = best
                if (old == null || value.score > old.score || value.score == old.score && abs(spoken[value.first].start - startMs) < abs(spoken[old.first].start - startMs)) best = value
            }
            above = row
        }
        return best
    }

    public companion object {
        public const val MAX_UTTERANCES: Int = 8
        private const val SLACK_MS = 350L
        private const val MIN_LETTERS = 12
        private const val MAX_WRONG = 4
        private val USER_ALONE = EchoVerdict(EchoDecision.USER, EchoReason.NOT_SPEAKING)
        private val SEPARATOR = Regex("[^\\p{L}\\p{N}]+")
        private val MARKS = Regex("\\p{M}+")

        private fun normalize(word: String): String = Normalizer.normalize(word.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")
        private fun words(text: String): List<String> = text.split(SEPARATOR).map(::normalize).filter { it.isNotEmpty() }

        /** Igual, ou com até um quarto das letras trocadas pelo reconhecedor. */
        private fun similar(a: String, b: String): Boolean {
            if (a == b) return true
            val allowed = maxOf(a.length, b.length) / 4
            return allowed > 0 && abs(a.length - b.length) <= allowed && distance(a, b) <= allowed
        }

        /**
         * [said] aparece em [spoke], juntando tudo, com poucas letras trocadas e só no meio: palavra nova em uma das pontas é da pessoa.
         * Trecho curto não prova nada.
         */
        private fun sameLetters(said: List<String>, spoke: List<String>): Boolean {
            val heard = said.joinToString("")
            val spoken = spoke.joinToString("")
            if (heard.length < MIN_LETTERS || spoke.none { similar(said.first(), it) } || spoke.none { similar(said.last(), it) }) return false
            var previous = IntArray(spoken.length + 1)
            for (i in heard.indices) {
                val row = IntArray(spoken.length + 1)
                row[0] = i + 1
                for (j in spoken.indices) row[j + 1] = minOf(previous[j] + (if (heard[i] == spoken[j]) 0 else 1), previous[j + 1] + 1, row[j] + 1)
                previous = row
            }
            return previous.min() <= minOf(heard.length / 6, MAX_WRONG)
        }

        private fun distance(a: String, b: String): Int {
            var previous = IntArray(b.length + 1) { it }
            for (i in a.indices) {
                val row = IntArray(b.length + 1)
                row[0] = i + 1
                for (j in b.indices) row[j + 1] = minOf(previous[j] + (if (a[i] == b[j]) 0 else 1), previous[j + 1] + 1, row[j] + 1)
                previous = row
            }
            return previous[b.length]
        }
    }
}
