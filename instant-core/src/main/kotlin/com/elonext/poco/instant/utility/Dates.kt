package com.elonext.poco.instant.utility

import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/** Datas em português, sem depender dos textos de idioma do aparelho. */
public class Dates(private val clock: Clock = Clock.systemDefaultZone()) {
    public fun time(): String {
        val now = LocalTime.now(clock)
        return (if (now.hour == 1) "É 1h" else "São ${now.hour}h") + "%02d.".format(java.util.Locale.ROOT, now.minute)
    }

    public fun date(): String = "Hoje é ${WEEK[today().dayOfWeek.value - 1]}, ${long(today())}."

    public fun until(text: String): String {
        val date = parse(text, future = true)
        val days = ChronoUnit.DAYS.between(today(), date)
        return when {
            days == 0L -> "É hoje."
            days == 1L -> "Falta 1 dia: é amanhã."
            days > 0 -> "Faltam $days dias para ${long(date)}."
            days == -1L -> "Foi ontem."
            else -> "Essa data já passou há ${-days} dias."
        }
    }

    public fun between(from: String, to: String): String {
        val start = parse(from, future = false)
        val end = parse(to, future = false).let { if (it < start && !YEAR.containsMatchIn(to) && !YEAR.containsMatchIn(from)) it.plusYears(1) else it }
        val days = kotlin.math.abs(ChronoUnit.DAYS.between(start, end))
        return "Entre ${long(start)} e ${long(end)} há $days ${if (days == 1L) "dia" else "dias"}."
    }

    /** [future] escolhe a próxima ocorrência quando o ano não foi dito. */
    internal fun parse(text: String, future: Boolean): LocalDate {
        val t = text.trim().removePrefix("o ").removePrefix("a ").removePrefix("dia ")
        val today = today()
        when (t) {
            "hoje" -> return today
            "amanha" -> return today.plusDays(1)
            "depois de amanha" -> return today.plusDays(2)
            "ontem" -> return today.minusDays(1)
            "anteontem" -> return today.minusDays(2)
        }
        val week = WEEK.indexOfFirst { plain(it).substringBefore('-') == t.substringBefore('-').substringBefore(' ') }
        if (week >= 0) return today.plusDays(((week + 1 - today.dayOfWeek.value + 7) % 7).toLong().let { if (it == 0L) 7 else it })
        val fixed = HOLIDAYS[t] ?: t
        val numeric = NUMERIC.matchEntire(fixed)
        val written = WRITTEN.matchEntire(fixed)
        val (day, month, year) = when {
            numeric != null -> numeric.groupValues.let { Triple(it[1].toInt(), it[2].toInt(), it[3]) }
            written != null -> written.groupValues.let { g -> Triple(if (g[1] == "primeiro") 1 else g[1].toInt(), MONTHS.indexOfFirst { plain(it) == g[2] } + 1, g[3]) }
            else -> throw CalculationException("Não entendi essa data.")
        }
        try {
            if (year.isNotEmpty()) return LocalDate.of(if (year.length == 2) 2000 + year.toInt() else year.toInt(), month, day)
            // 29 de fevereiro só existe em ano bissexto: procura o próximo.
            val years = if (future) today.year..today.year + 8 else today.year..today.year
            return years.firstNotNullOfOrNull { y -> runCatching { LocalDate.of(y, month, day) }.getOrNull()?.takeIf { !future || it >= today } }
                ?: throw CalculationException("Essa data não existe.")
        } catch (_: DateTimeException) {
            throw CalculationException("Essa data não existe.")
        }
    }

    private fun today() = LocalDate.now(clock)
    private fun long(date: LocalDate) = "${if (date.dayOfMonth == 1) "1º" else date.dayOfMonth} de ${MONTHS[date.monthValue - 1]} de ${date.year}"

    private companion object {
        val WEEK = listOf("segunda-feira", "terça-feira", "quarta-feira", "quinta-feira", "sexta-feira", "sábado", "domingo")
        val MONTHS = listOf("janeiro", "fevereiro", "março", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro")
        val HOLIDAYS = mapOf("natal" to "25 de dezembro", "ano novo" to "1 de janeiro", "reveillon" to "31 de dezembro", "dia das criancas" to "12 de outubro")
        val NUMERIC = Regex("""(\d{1,2})[/\-.](\d{1,2})(?:[/\-.](\d{4}|\d{2}))?""")
        val WRITTEN = Regex("""(\d{1,2}|primeiro) de ([a-z]+)(?: (?:de |do ano )?(\d{4}))?""")
        val YEAR = Regex("""\d{4}""")
        fun plain(text: String) = text.replace('ç', 'c').replace('á', 'a')
    }
}
