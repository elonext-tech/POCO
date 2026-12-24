package com.elonext.poco.voice.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlangEngineTest {
    private fun standard(text: String) = SlangEngine.standard(text).text

    @Test fun `as treze expressoes do pedido sao reconhecidas`() {
        val expected = mapOf(
            "abre o Zap" to "WhatsApp", "abre o Whats" to "WhatsApp", "abre o WhatsApp" to "WhatsApp", "abre o FF" to "Free Fire", "abre o efe efe" to "Free Fire", "abre o Free Fire" to "Free Fire",
            "abre o Insta" to "Instagram", "abre o Tiktok" to "TikTok", "cê vem hoje" to "você", "tá chovendo" to "está", "tô com fome" to "estou", "vai pra casa" to "para", "bora jogar" to "vamos",
        )
        assertEquals(13, expected.size)
        for ((text, meaning) in expected) {
            val reading = SlangEngine.standard(text)
            assertEquals(text, 1, reading.readings.size)
            assertTrue("$text -> ${reading.text}", reading.text.contains(meaning, ignoreCase = true))
            assertTrue(text, reading.ambiguous.isEmpty())
        }
    }

    @Test fun `o sentido e preservado`() {
        assertEquals("Você está em casa?", standard("Cê tá em casa?"))
        assertEquals("Lavei a face e o rosto", standard("Lavei a face e o rosto"))
        assertEquals("abre o Facebook", standard("abre o face"))
        assertEquals("nota da TO, estado TO", standard("nota da TO, estado TO"))
        assertEquals("comprei um zapato", standard("comprei um zapato"))
    }

    @Test fun `mais de um sentido e sinalizado com as alternativas`() {
        val alone = SlangEngine.standard("face")
        assertEquals("face", alone.text)
        assertEquals(listOf("Facebook", "face"), alone.ambiguous.single().meanings)
        assertEquals(listOf("está", "certo"), SlangEngine.standard("onde cê tá").ambiguous.single().meanings)
        assertEquals("certo, vamos abrir o WhatsApp".lowercase(), standard("tá, bora abrir o zap").lowercase())
    }
}
