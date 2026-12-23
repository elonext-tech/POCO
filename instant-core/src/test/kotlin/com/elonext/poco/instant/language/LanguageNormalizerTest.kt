package com.elonext.poco.instant.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageNormalizerTest {
    private fun check(vararg cases: Pair<String, String>) {
        val wrong = cases.mapNotNull { (input, expected) -> LanguageNormalizer.normalize(input).text.takeIf { it != expected }?.let { "\"$input\" -> \"$it\", esperado \"$expected\"" } }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }

    @Test fun `acentos maiúsculas pontuação e letras repetidas`() = check(
        "ABREEE o Zap!!!" to "abre o zap", "  Próxima   música. " to "proxima musica", "abre o wi-fi" to "abre o wifi", "ａｂｒｅ o zap" to "abre o zap", "a\u0301gua" to "agua",
    )

    @Test fun `números falados`() = check(
        "vinte e cinco" to "25", "duzentos" to "200", "cento e noventa" to "190", "mil e duzentos" to "1200", "dois mil e quinhentos" to "2500", "um milhão e meio" to "1500000",
        "três milhões duzentos e dez mil e cinco" to "3210005", "2 mil" to "2000", "meia hora" to "30 minutos", "sete e meia" to "7:30", "uma hora e quinze" to "1 hora e 15", "trinta por cento" to "30%",
        "30 %" to "30%", "dois vírgula cinco" to "2,5", "um nove zero" to "1 9 0", "cinco e vinte" to "5 e 20", "19h30" to "19 horas 30", "5min" to "5 minutos", "25x12" to "25 x 12", "100/4" to "100 / 4",
    )

    @Test fun `um só é número quando conta alguma coisa`() = check("abre um aplicativo" to "abre um aplicativo", "um minuto" to "1 minuto", "toca uma música" to "toca uma musica")

    @Test fun `abreviações`() = check("vc abre pra mim o zap" to "abre o zap", "q dia é hj" to "que dia e hoje", "manda msg pro João" to "manda mensagem para joao", "temporizador 30 seg" to "temporizador 30 segundos")

    @Test fun `cortesia some mas nome negação e valor ficam`() = check(
        "ô Elonext, abre o zap por favor" to "abre o zap", "mano, dá pra você abrir aí o zap?" to "abrir o zap", "eu quero que você não abra o zap" to "nao abra o zap",
        "abre o Elonext" to "abre o elonext", "procura mano brown no youtube" to "procura mano brown no youtube", "nem pensa em abrir" to "nem pensa em abrir", "por favor" to "por favor",
    )

    @Test fun `o trecho original é recuperável`() {
        val text = LanguageNormalizer.normalize("Procura  Ação & Reação no YouTube")
        assertEquals("Ação & Reação", text.raw(1, 3))
    }

    @Test fun `entrada enorme ou estranha não trava`() {
        assertTrue(LanguageNormalizer.normalize("a b ".repeat(25_000)).overlong)
        assertTrue(LanguageNormalizer.normalize(" ".repeat(100_000)).tokens.isEmpty())
        assertTrue(LanguageNormalizer.normalize("\u0000\u0007😀🔥\u200b").tokens.isEmpty())
    }
}
