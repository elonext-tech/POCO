package com.elonext.poco.instant.utility

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class QuickUtilitiesTest {
    private val dates = Dates(Clock.fixed(Instant.parse("2026-12-23T17:05:00Z"), ZoneId.of("America/Sao_Paulo")))
    private fun calc(text: String) = Calculator.format(Calculator.evaluate(text))

    @Test
    fun `contas exatas`() {
        mapOf(
            "25 vezes 12" to "300", "25 x 12" to "300", "15% de 200" to "30", "15 por cento de 200" to "30", "200 mais 10%" to "220", "200 menos 10%" to "180",
            "2 + 3 * 4" to "14", "(2 + 3) * 4" to "20", "10 dividido por 4" to "2,5", "7 por 2" to "3,5", "1.234,5 + 0,5" to "1.235", "1.000 vezes 2" to "2.000",
            "0,1 + 0,2" to "0,3", "2 elevado a 10" to "1.024", "9 ao quadrado" to "81", "raiz quadrada de 144" to "12", "metade de 90" to "45", "o dobro de 21" to "42",
            "10 / 3" to "3,333333", "-5 + 2" to "-3", "10% + 5%" to "0,15", "100 - 30 - 20" to "50", "10% de 50% de 200" to "10",
        ).forEach { (text, expected) -> assertEquals(text, expected, calc(text)) }
    }

    @Test
    fun `conta impossivel ou codigo vira recusa`() {
        listOf(
            "1 dividido por 0", "", "2 +", "+", "(2", "2)", "2 2", "9 elevado a 999", "2 elevado a 0,5", "raiz de -4", "9".repeat(40), "9 ^ 99 * 9 ^ 99", "(".repeat(100) + "1",
            "Runtime.getRuntime()", "1; rm -rf", "java.lang.System", "1,2,3", "abc", "1".repeat(500), "-".repeat(150) + "1",
        ).forEach { text -> assertThrows(text, CalculationException::class.java) { Calculator.evaluate(text) } }
    }

    @Test
    fun `conversoes`() {
        fun convert(value: String, from: String, to: String) = Units.convert(BigDecimal(value), from, to)
        assertEquals("3 km são 3.000 m.", convert("3", "km", "metros"))
        assertEquals("30 °C são 86 °F.", convert("30", "celsius", "fahrenheit"))
        assertEquals("32 °F são 0 °C.", convert("32", "fahrenheit", "celsius"))
        assertEquals("2 GB são 2.048 MB.", convert("2", "gigas", "megas"))
        assertEquals("90 min são 1,5 h.", convert("90", "minutos", "horas"))
        assertEquals("1 pol são 2,54 cm.", convert("1", "polegada", "cm"))
        assertThrows(CalculationException::class.java) { convert("1", "kg", "metros") }
        assertThrows(CalculationException::class.java) { convert("1", "dolar", "real") }
        assertThrows(CalculationException::class.java) { convert("-300", "celsius", "kelvin") }
        assertThrows(CalculationException::class.java) { convert("-1", "km", "m") }
    }

    @Test
    fun `datas e horas`() {
        assertEquals("São 14h05.", dates.time())
        assertEquals("Faltam 2 dias para 25 de dezembro de 2026.", dates.until("25 de dezembro"))
        assertEquals("Faltam 2 dias para 25 de dezembro de 2026.", dates.until("natal"))
        assertEquals("Faltam 9 dias para 1º de janeiro de 2027.", dates.until("ano novo"))
        assertEquals("É hoje.", dates.until("23/12"))
        assertEquals("Falta 1 dia: é amanhã.", dates.until("amanha"))
        assertEquals("Essa data já passou há 357 dias.", dates.until("31/12/2025"))
        assertEquals("Faltam 432 dias para 28 de fevereiro de 2028.", dates.until("28/02/2028"))
        assertEquals("Faltam 433 dias para 29 de fevereiro de 2028.", dates.until("29 de fevereiro"))
        assertEquals("Entre 1º de março de 2026 e 10 de abril de 2026 há 40 dias.", dates.between("1 de marco", "10 de abril"))
        listOf("31 de fevereiro", "32/01", "10 de abc", "xyz", "0/0", "").forEach { assertThrows(it, CalculationException::class.java) { dates.until(it) } }
    }
}
