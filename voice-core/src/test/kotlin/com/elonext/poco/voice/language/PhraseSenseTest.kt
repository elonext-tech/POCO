package com.elonext.poco.voice.language

import com.elonext.poco.voice.audio.PhraseCompleteness
import org.junit.Assert.assertEquals
import org.junit.Test

class PhraseSenseTest {
    private val sense = PhraseSense()

    @Test fun `frase inteira espera menos e frase aberta espera mais`() {
        for (text in listOf("Abre o Zap", "abre o WhatsApp", "abre o free fire", "Abaixa o volume", "liga a lanterna", "Que horas são", "tá, bora abrir o zap")) assertEquals(text, PhraseCompleteness.COMPLETE, sense.of(text))
        for (text in listOf("abre", "abre o", "abre o zap e", "manda mensagem para", "que horas são em", "liga a", "não", "bora")) assertEquals(text, PhraseCompleteness.INCOMPLETE, sense.of(text))
        for (text in listOf("", "bom dia", "abre o fre", "a grama do vizinho")) assertEquals(text, PhraseCompleteness.UNKNOWN, sense.of(text))
    }
}
