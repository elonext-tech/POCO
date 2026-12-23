package com.elonext.poco.instant.language

/** Palavra normalizada; [start] e [end] apontam para o texto original. [breakBefore]: havia pontuação antes dela. */
public class Token(public val text: String, public val start: Int, public val end: Int, public val breakBefore: Boolean = false) {
    override fun toString(): String = text
}

/** [overlong]: a entrada passou do limite e não deve virar comando. */
public class NormalizedText(public val original: String, public val tokens: List<Token>, public val overlong: Boolean = false) {
    public val text: String get() = tokens.joinToString(" ") { it.text }

    /** Trecho como foi escrito, do token [from] até antes de [to]. */
    public fun raw(from: Int, to: Int): String =
        if (from >= to) "" else original.substring(tokens[from].start, tokens[to - 1].end).trim()

    public fun value(from: Int, to: Int): String {
        if (to - from == 1) return tokens[from].text
        val out = StringBuilder()
        for (i in from until to) { if (i > from) out.append(' '); out.append(tokens[i].text) }
        return out.toString()
    }
}
