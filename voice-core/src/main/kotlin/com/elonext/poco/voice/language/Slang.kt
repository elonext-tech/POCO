package com.elonext.poco.voice.language

import kotlinx.serialization.Serializable

@Serializable
public enum class SlangKind { APP, WORD, INVITATION }

/** Leitura de uma gíria na frase. [meanings] tem mais de um item quando o contexto não decide. */
@Serializable
public data class SlangReading(val heard: String, val kind: SlangKind, val meanings: List<String>) {
    val ambiguous: Boolean get() = meanings.size > 1
}

public class StandardText(public val text: String, public val readings: List<SlangReading>) {
    public val ambiguous: List<SlangReading> get() = readings.filter { it.ambiguous }
    override fun toString(): String = "StandardText(${readings.size} gírias)"
}

/**
 * Gírias e abreviações na forma padrão, para quem recebe texto comum. O roteador de comandos não depende disto: o Instant Response tem o
 * próprio dicionário. Palavra que muda de sentido conforme a frase só é trocada quando a frase decide.
 */
public object SlangEngine {
    private class Term(val kind: SlangKind, val standard: String, vararg val also: String)

    private val PHRASES = mapOf(
        "zap" to Term(SlangKind.APP, "WhatsApp"), "zapzap" to Term(SlangKind.APP, "WhatsApp"), "zap zap" to Term(SlangKind.APP, "WhatsApp"), "whats" to Term(SlangKind.APP, "WhatsApp"),
        "whatsapp" to Term(SlangKind.APP, "WhatsApp"), "ff" to Term(SlangKind.APP, "Free Fire"), "efe efe" to Term(SlangKind.APP, "Free Fire"), "free fire" to Term(SlangKind.APP, "Free Fire"),
        "insta" to Term(SlangKind.APP, "Instagram"), "tiktok" to Term(SlangKind.APP, "TikTok"), "tik tok" to Term(SlangKind.APP, "TikTok"),
        // Também são palavras comuns: só viram aplicativo depois de "abre" ou "no/pelo".
        "face" to Term(SlangKind.APP, "Facebook", "face"), "tele" to Term(SlangKind.APP, "Telegram", "tele"),
        "ce" to Term(SlangKind.WORD, "você"), "to" to Term(SlangKind.WORD, "estou"), "pra" to Term(SlangKind.WORD, "para"), "pro" to Term(SlangKind.WORD, "para o"),
        "ta" to Term(SlangKind.WORD, "está", "certo"), "bora" to Term(SlangKind.INVITATION, "vamos"),
    )
    private val OPENS = setOf("abre", "abra", "abrir", "abri", "inicia", "no", "pelo", "do", "usa", "usar")
    private val ARTICLES = setOf("o", "a", "meu")

    public fun standard(text: String): StandardText {
        val words = Words.split(text)
        val out = ArrayList<String>(words.size)
        val readings = ArrayList<SlangReading>()
        var i = 0
        while (i < words.size) {
            val size = if (i + 1 < words.size && "${words[i].plain} ${words[i + 1].plain}" in PHRASES) 2 else 1
            val key = words.subList(i, i + size).joinToString(" ") { it.plain }
            val term = PHRASES[key]
            if (term == null || !written(words[i], key)) { out += words[i].raw; i++; continue }
            val meanings = meanings(term, words, i, size)
            readings += SlangReading(key, term.kind, meanings)
            // Em dúvida a palavra fica como foi dita.
            val last = words[i + size - 1].raw
            if (meanings.size > 1 || meanings[0] == key) out += words.subList(i, i + size).map { it.raw } else out += cased(meanings[0], words[i].raw) + last.takeLastWhile { !it.isLetterOrDigit() }
            i += size
        }
        return StandardText(out.joinToString(" "), readings)
    }

    /** "cê" e "tô" têm acento; "ce" sem acento também vale, mas "to" sem acento é raro e "TO" é sigla. */
    private fun written(word: Word, key: String): Boolean = key != "to" || word.raw.lowercase().startsWith("tô")

    private fun meanings(term: Term, words: List<Word>, at: Int, size: Int): List<String> {
        if (term.also.isEmpty()) return listOf(term.standard)
        val other = term.also.toList()
        if (term.kind == SlangKind.APP) {
            var before = at - 1
            while (before >= 0 && words[before].plain in ARTICLES) before--
            return when {
                before >= 0 && words[before].plain in OPENS -> listOf(term.standard)
                before < 0 && at + size == words.size -> listOf(term.standard) + other
                else -> other
            }
        }
        // "Tá": sozinho ou seguido de pausa concorda; seguido de complemento é o verbo.
        val pause = words[at].raw.last() in ",.!;"
        return when {
            at + size == words.size && at == 0 || pause && at == 0 -> other
            at + size == words.size && at > 0 -> listOf(term.standard) + other
            else -> listOf(term.standard)
        }
    }

    private fun cased(word: String, like: String): String = if (like.first().isUpperCase()) word.replaceFirstChar { it.uppercase() } else word
}
