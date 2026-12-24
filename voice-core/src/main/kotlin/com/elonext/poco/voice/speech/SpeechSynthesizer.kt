package com.elonext.poco.voice.speech

/** Rede neural que transforma texto já normalizado em som. Quem toca é outro. */
public interface SpeechSynthesizer : AutoCloseable {
    public val id: String
    public val sampleRate: Int

    /**
     * Gera a fala frase por frase, bloqueando. [onAudio] recebe amostras de -1 a 1 e devolve falso para parar. Devolve falso quando não chegou
     * ao fim. [rate] 1 é a velocidade normal.
     */
    public fun synthesize(text: String, rate: Float = 1f, onAudio: (FloatArray) -> Boolean): Boolean

    /** Interrompe a geração em curso; chamável de qualquer thread. Sem geração em curso não faz nada. */
    public fun cancel()
}

/** Divide o texto em trechos que a rede fala bem, sem cortar palavra. O primeiro é curto, para o som começar logo. */
public object SpeechChunks {
    public fun split(text: String, first: Int = 80, max: Int = 200): List<String> {
        require(first in 20..max) { "Tamanho de trecho inválido" }
        val out = ArrayList<String>()
        var rest = text.replace(Regex("\\s+"), " ").trim()
        while (rest.isNotEmpty()) {
            val limit = if (out.isEmpty()) first else max
            val cut = cut(rest, limit, max)
            val piece = rest.substring(0, cut).trim()
            if (piece.any { it.isLetterOrDigit() }) out += piece
            rest = rest.substring(cut).trim()
        }
        return out
    }

    private fun cut(text: String, limit: Int, max: Int): Int {
        val end = SENTENCE.findAll(text).map { it.range.last + 1 }.toList()
        // Frases inteiras até o limite; se a primeira já passa dele, ela sai inteira quando ainda cabe no máximo.
        val whole = end.lastOrNull { it <= limit } ?: end.firstOrNull()?.takeIf { it <= max }
        if (whole != null) return whole
        if (text.length <= max) return text.length
        val comma = text.lastIndexOfAny(charArrayOf(',', ';', ':'), max - 1)
        if (comma > max / 3) return comma + 1
        val space = text.lastIndexOf(' ', max - 1)
        if (space > 0) return space
        return if (text[max - 1].isHighSurrogate()) max - 1 else max
    }

    private val SENTENCE = Regex("[.!?…]+[\"”’)]*(?=\\s|$)")
}
