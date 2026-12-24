package com.elonext.poco.voice.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenTextTest {
    private val plain = SpokenText()
    private fun says(vararg pairs: Pair<String, String>) { for ((written, spoken) in pairs) assertEquals(written, spoken, plain.normalize(written)) }

    @Test fun numeros() = says(
        "0" to "zero", "14" to "quatorze", "21 itens" to "vinte e um itens", "100" to "cem", "101" to "cento e um", "1000" to "mil",
        "1.234" to "mil duzentos e trinta e quatro", "1.200" to "mil e duzentos", "2.005" to "dois mil e cinco",
        "1.000.000" to "um milhão", "2.500.000" to "dois milhões e quinhentos mil", "3,14" to "três vírgula quatorze", "0,05" to "zero vírgula zero cinco",
        "3,1415" to "três vírgula um quatro um cinco", "versão 1.2.3" to "versão um ponto dois ponto três", "3.5" to "três ponto cinco",
        "007" to "zero zero sete", "faz -5 lá" to "faz menos cinco lá", "12345678901234567890" to "um dois três quatro cinco seis sete oito nove zero um dois três quatro cinco seis sete oito nove zero",
    )

    @Test fun genero() = says(
        "2 mensagens" to "duas mensagens", "1 hora" to "uma hora", "200 pessoas" to "duzentas pessoas", "2 dias" to "dois dias", "1 aplicativo" to "um aplicativo",
        "2 problemas" to "dois problemas", "22 fotos" to "vinte e duas fotos", "2.000 músicas" to "duas mil músicas",
    )

    @Test fun horarios() = says(
        "às 14:30" to "às quatorze e trinta", "às 14:00" to "às quatorze horas", "às 1:05" to "às uma e cinco", "0:15" to "zero hora e quinze",
        "14h" to "quatorze horas", "2h30" to "duas horas e trinta", "1h" to "uma hora", "21h45min" to "vinte e uma horas e quarenta e cinco",
        "10:20:30" to "dez horas e vinte minutos e trinta segundos",
    )

    @Test fun datas() = says(
        "24/12/2026" to "vinte e quatro de dezembro de dois mil e vinte e seis", "01/05/2026" to "primeiro de maio de dois mil e vinte e seis",
        "2026-12-24" to "vinte e quatro de dezembro de dois mil e vinte e seis", "dia 7/9" to "dia sete de setembro", "25/12" to "vinte e cinco de dezembro",
        "31/12/99" to "trinta e um de dezembro de dois mil e noventa e nove", "1/2 xícara" to "meia xícara", "1/2 copo" to "meio copo", "45/13" to "quarenta e cinco barra treze", "1º de maio" to "primeiro de maio",
    )

    @Test fun valores() = says(
        "R$ 1.234,56" to "mil duzentos e trinta e quatro reais e cinquenta e seis centavos", "R$ 1,00" to "um real", "R$1,01" to "um real e um centavo", "R$ 0,50" to "cinquenta centavos",
        "R$ 2,5 milhões" to "dois vírgula cinco milhões de reais", "R$ 1.000.000" to "um milhão de reais", "US$ 10" to "dez dólares", "Custa R$ 15." to "Custa quinze reais.",
    )

    @Test fun medidas() = says(
        "87%" to "oitenta e sete por cento", "12,5 %" to "doze vírgula cinco por cento", "25°C" to "vinte e cinco graus Celsius", "1 °C" to "um grau Celsius", "-3°C" to "menos três graus Celsius",
        "80 km/h" to "oitenta quilômetros por hora", "1 km" to "um quilômetro", "1,5 km" to "um vírgula cinco quilômetro", "8 GB" to "oito gigabytes", "5000 mAh" to "cinco mil miliamperes-hora",
        "2 t" to "duas toneladas", "10 min" to "dez minutos",
    )

    @Test fun `telefones ordinais e abreviacoes`() = says(
        "(11) 98765-4321" to "um um, nove oito sete seis cinco, quatro três dois um", "2ª tentativa" to "segunda tentativa", "23º" to "vigésimo terceiro",
        "Dr. Paulo" to "Doutor Paulo", "nº 5" to "número cinco", "pão & leite" to "pão e leite",
    )

    @Test fun siglas() = says(
        "CPF" to "cê pê efe", "o USB" to "o u ésse bê", "rede 5G" to "rede cinco gê", "SUS" to "SUS", "NASA" to "NASA", "OK, feito" to "oquei, feito", "TV ligada" to "tê vê ligada",
        "Abrir o FF" to "Abrir o efe efe", "POCO X7 Pro" to "POCO X sete Pro", "NÃO ABRA A PORTA" to "NÃO ABRA A PORTA",
    )

    @Test fun `texto comum e enderecos nao mudam`() {
        for (t in listOf("", "  ", "Oi, tudo bem?", "Abri o WhatsApp para você.", "Está calor... e agora?", "veja https://exemplo.com/a1?b=2 depois", "maria2@exemplo.com.br", "é — sim, “claro”", "linha\noutra"))
            assertEquals(t, plain.normalize(t))
    }

    @Test fun `dicionario vale antes das regras e nao pega pedaco de palavra`() {
        val s = SpokenText(mapOf("FF" to "Free Fire", "WhatsApp" to "uótsap", "CPF" to "cepeéfe", "Elonext" to "ilonécst", "$1" to "um dólar", " " to "x"))
        assertEquals("Abri o Free Fire e o uótsap", s.normalize("Abri o FF e o whatsapp"))
        assertEquals("FFX cepeéfe", s.normalize("FFX CPF"))
        assertEquals("ilonécst: duas mensagens", s.normalize("ELONEXT: 2 mensagens"))
        assertEquals("um dólar", s.normalize("$1"))
    }

    @Test fun `texto longo termina rapido`() {
        val started = System.nanoTime()
        plain.normalize("1.234,56 R$ 10 às 14:30 com 5% de CPF, ".repeat(500) + "1".repeat(5_000) + "-".repeat(5_000))
        assert(System.nanoTime() - started < 5_000_000_000)
    }
}
