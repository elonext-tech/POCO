package com.elonext.poco.voice.benchmark

import com.elonext.poco.voice.language.WordForms
import kotlinx.serialization.Serializable

/** Erros somados de um conjunto: a taxa é sobre o total, não a média das frases. */
@Serializable
public data class ErrorRate(val errors: Long, val total: Long) {
    val percent: Double? get() = if (total == 0L) null else errors * 100.0 / total
    public operator fun plus(other: ErrorRate): ErrorRate = ErrorRate(errors + other.errors, total + other.total)
}

@Serializable
public data class Percentiles(val count: Int, val p50: Double?, val p95: Double?, val p99: Double?, val max: Double?) {
    public companion object {
        /** Posição mais próxima, sem interpolar: o valor publicado sempre foi medido. */
        public fun of(values: Collection<Double>): Percentiles {
            require(values.all { it.isFinite() }) { "Medida inválida" }
            val sorted = values.sorted()
            fun at(p: Double) = if (sorted.isEmpty()) null else sorted[(kotlin.math.ceil(p * sorted.size).toInt() - 1).coerceIn(sorted.indices)]
            return Percentiles(sorted.size, at(0.50), at(0.95), at(0.99), sorted.lastOrNull())
        }
    }
}

/** Contagem de comandos. Falsa aceitação: agiu sem dever ou agiu errado. Falsa rejeição: devia agir e não agiu. */
@Serializable
public data class CommandScore(val expected: Int = 0, val right: Int = 0, val falseRejects: Int = 0, val nonCommands: Int = 0, val falseAccepts: Int = 0) {
    val accuracyPercent: Double? get() = if (expected == 0) null else right * 100.0 / expected

    /** [expected] e [actual] são ids de comando com o alvo, por exemplo `app.open:Free Fire`; null quando não há ação. */
    public fun add(expected: String?, actual: String?): CommandScore = when {
        expected == null -> copy(nonCommands = nonCommands + 1, falseAccepts = falseAccepts + if (actual == null) 0 else 1)
        actual == expected -> copy(expected = this.expected + 1, right = right + 1)
        actual == null -> copy(expected = this.expected + 1, falseRejects = falseRejects + 1)
        else -> copy(expected = this.expected + 1, falseAccepts = falseAccepts + 1)
    }
}

public object VoiceMetrics {
    public fun wordErrors(reference: String, heard: String): ErrorRate {
        val want = WordForms.words(reference)
        return ErrorRate(distance(want, WordForms.words(heard)).toLong(), want.size.toLong())
    }

    public fun characterErrors(reference: String, heard: String): ErrorRate {
        val want = WordForms.words(reference).joinToString(" ").toList()
        return ErrorRate(distance(want, WordForms.words(heard).joinToString(" ").toList()).toLong(), want.size.toLong())
    }

    /** Trocas, faltas e sobras. */
    private fun <T> distance(a: List<T>, b: List<T>): Int {
        var row = IntArray(b.size + 1) { it }
        for (i in 1..a.size) {
            val next = IntArray(b.size + 1)
            next[0] = i
            for (j in 1..b.size) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row[b.size]
    }
}
