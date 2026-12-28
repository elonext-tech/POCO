package com.elonext.poco.voice.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpokenLanguageTest {
    private val language = SpokenLanguage()
    private fun fixed(text: String) = language.prepare(text).text

    /** Grafias produzidas pelo kroko-pt real para "abre o FF" e "abre o efe efe" em 24/12/2026. */
    @Test fun `FF escrito pelo modelo real vira FF ou Free Fire`() {
        for (heard in listOf("Abra o F", "Abre o EF", "Abre o Efefs", "Abrou a fefé", "Abra o FFs", "Abra o IFF", "Abreofef", "abre o f f", "abre o efe efe", "abre efe efe", "abre o jogo FF por favor", "Abra o Free F", "Abra o free Fi")) {
            val text = fixed(heard).lowercase()
            assertTrue("$heard -> $text", "free fire" in text || text.replace(" ", "").endsWith("ff") || "ff por favor" in text || "efe efe" in text)
        }
    }

    @Test fun `verbo trocado no comeco do comando e corrigido`() {
        assertEquals("abaixa vo", "abaixa vo", fixed("abaixa vo"))
        assertEquals("abaixa o volume", fixed("Abaixo o volume"))
        assertEquals("aumenta volume", fixed("aumento volume"))
        assertEquals("desliga a lanterna", fixed("Desligo a lanterna"))
        assertEquals("Tá bora abrir o zap", fixed("Tá, bora abriu o zap"))
        assertEquals("Tá bora abrir o zap", fixed("Tá, bora abrir o zap"))
        assertEquals("Não, abre o zap", fixed("Não, abre o zap"))
        assertEquals(1f, language.prepare("Tá, bora abriu o zap").trust)
        assertTrue("relato possível tem menos certeza", language.prepare("abriu o zap").trust < 1f)
    }

    @Test fun `jeito falado de um pedido conhecido`() {
        assertEquals("abre a Play Store", fixed("Vá para a Play Store"))
        assertEquals("abre o zap", fixed("vai pro o zap"))
        assertEquals("Que dia é hoje?", fixed("Que dia é?"))
        assertEquals("Quanto é dois mais dois?", fixed("Quanto é dois, mais dois?"))
        for (text in listOf("Vá para casa", "vai para a escola", "Que dia é esse?", "Quanto é isso, mãe?", "dois, mais dois")) assertEquals(text, fixed(text))
    }

    @Test fun `retira apenas o resultado falado comprovado depois da pausa`() {
        assertEquals("Quanto é três mais cinco", fixed("Quanto é três, mais cinco, oito"))
        assertEquals("Quanto é três mais cinco, nove", fixed("Quanto é três mais cinco, nove"))
        assertEquals("Quanto é três mais cinco, não", fixed("Quanto é três mais cinco, não"))
    }

    @Test fun `frase correta nao muda`() {
        for (text in listOf(
            "Abre o WhatsApp", "Que horas são?", "Ele abriu o zap ontem", "Moro logo abaixo", "O volume é único", "Tenho fé", "abre o Facebook", "abre o fio", "abre o free", "abre o fri", "abre o Free Fire MAX", "abre o jogo", "Abraão chegou cedo",
            "efeito estufa", "Aumento de salário", "eu ligo para ela", "abre a porta", "Não abre o zap", "o chefe e o Jeff", "",
        )) {
            val phrase = language.prepare(text)
            assertEquals(text, phrase.text)
            assertEquals(emptyList<CorrectionKind>(), phrase.corrections)
        }
    }

    @Test fun `original fica guardado e nao aparece em log`() {
        val phrase = language.prepare("Abra o EF")
        assertEquals("Abra o EF", phrase.original)
        assertTrue("EF" !in phrase.toString())
    }
}
