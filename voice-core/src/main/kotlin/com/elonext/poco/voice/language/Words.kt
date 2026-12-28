package com.elonext.poco.voice.language

import java.text.Normalizer

/** Palavra como foi transcrita e a mesma palavra sem acento, pontuação nem maiúscula. */
internal class Word(val raw: String, val plain: String)

internal object Words {
    private val MARKS = Regex("\\p{Mn}+")
    private val SPACES = Regex("\\s+")
    private val NOT_LETTERS = Regex("[^a-z0-9]")

    fun split(text: String): List<Word> = text.trim().split(SPACES).filter { it.isNotEmpty() }.map { Word(it, plain(it)) }

    /** Só letras e algarismos de uma palavra. */
    fun plain(word: String): String = NOT_LETTERS.replace(MARKS.replace(Normalizer.normalize(word.lowercase(), Normalizer.Form.NFD), ""), "")

    /** Frase inteira na mesma forma, com um espaço entre as palavras. */
    fun plainPhrase(text: String): String = split(text).map { it.plain }.filter { it.isNotEmpty() }.joinToString(" ")

    fun join(words: List<Word>): String = words.joinToString(" ") { it.raw }
}

/** Regra única de comparação de transcrições: minúsculas, com acento, sem pontuação. */
public object WordForms {
    private val OUT = Regex("[^\\p{L}\\p{N}\\s]")
    public fun words(text: String): List<String> = OUT.replace(Normalizer.normalize(text.lowercase(), Normalizer.Form.NFC), " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
}
