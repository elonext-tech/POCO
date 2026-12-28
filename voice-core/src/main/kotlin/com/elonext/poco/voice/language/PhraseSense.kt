package com.elonext.poco.voice.language

import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.language.AliasDictionary
import com.elonext.poco.voice.audio.PhraseCompleteness

/** Diz se um texto parcial já é uma frase inteira, para o fim de fala esperar menos ou mais. Não decide o que fazer com ela. */
public class PhraseSense(private val names: AppNames = AliasDictionary.bundled()) {
    public fun of(text: String): PhraseCompleteness {
        val words = Words.split(text).map { it.plain }.filter { it.isNotEmpty() }
        val last = words.lastOrNull() ?: return PhraseCompleteness.UNKNOWN
        val phrase = words.joinToString(" ")
        if (HOURS.containsMatchIn(phrase) && last !in OPEN_ENDED) return PhraseCompleteness.COMPLETE
        if (last in OPEN_ENDED || last in VERBS) return PhraseCompleteness.INCOMPLETE
        val verb = words.indexOfLast { it in VERBS }
        if (verb < 0) return PhraseCompleteness.UNKNOWN
        val target = words.drop(verb + 1).filter { it !in ARTICLES }.joinToString(" ")
        return if (target in TARGETS || names.find(target).any { it.exact }) PhraseCompleteness.COMPLETE else PhraseCompleteness.UNKNOWN
    }

    private companion object {
        val HOURS = Regex("\\bque horas? (sao|e)\\b")
        val ARTICLES = setOf("o", "a", "no", "na", "meu", "minha")
        val VERBS = setOf("abre", "abra", "abrir", "liga", "ligue", "ligar", "desliga", "desligue", "desligar", "aumenta", "aumente", "aumentar", "abaixa", "abaixe", "abaixar", "diminui", "diminuir", "manda", "mande", "toca", "coloca", "bota")
        val TARGETS = setOf("volume", "som", "lanterna", "brilho", "camera")
        val OPEN_ENDED = ARTICLES + setOf("os", "as", "um", "uma", "de", "do", "da", "em", "e", "ou", "que", "para", "pra", "pro", "por", "com", "se", "mas", "porque", "nao", "bora", "meia")
    }
}
