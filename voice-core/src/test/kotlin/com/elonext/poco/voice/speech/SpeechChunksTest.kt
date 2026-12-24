package com.elonext.poco.voice.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechChunksTest {
    @Test fun `corta em frases, comeca curto e nao perde palavra`() {
        assertEquals(listOf("Oi! Tudo bem?"), SpeechChunks.split("  Oi!  Tudo bem? "))
        assertEquals(emptyList<String>(), SpeechChunks.split(" ... "))
        val text = "Primeira frase curta. " + "Uma frase bem mais longa, com vírgulas, que passa do limite inicial de letras e continua. ".repeat(12)
        val pieces = SpeechChunks.split(text)
        assertEquals("Primeira frase curta.", pieces.first())
        assertTrue(pieces.all { it.length <= 200 })
        assertEquals(text.trim(), pieces.joinToString(" "))
        val noPoint = "palavra ".repeat(200).trim()
        assertEquals(noPoint, SpeechChunks.split(noPoint).joinToString(" "))
        assertEquals("a".repeat(500), SpeechChunks.split("a".repeat(500)).joinToString(""))
    }
}
