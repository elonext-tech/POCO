package com.elonext.poco.instant.intent

import com.elonext.poco.instant.contracts.AudioStream
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.ParameterProblem
import com.elonext.poco.instant.language.Token

/** Valor lido até o token [end] (exclusivo), ou o problema encontrado nele. */
internal class Read(val end: Int, val value: Parameter?, val problem: ParameterProblem? = null)

internal object ValueParser {
    private val STREAMS = HashMap<String, AudioStream>().apply {
        listOf("musica", "musicas", "midia", "video", "videos", "jogo", "jogos", "filme").forEach { put(it, AudioStream.MEDIA) }
        listOf("chamada", "chamadas", "ligacao", "ligacoes").forEach { put(it, AudioStream.CALL) }
        listOf("notificacao", "notificacoes", "toque", "campainha", "avisos").forEach { put(it, AudioStream.NOTIFICATION) }
        listOf("alarme", "alarmes", "despertador").forEach { put(it, AudioStream.ALARM) }
    }
    private val LINKS = setOf("de", "do", "da", "dos", "das")
    private val UNIT_SECONDS = mapOf("hora" to 3600L, "horas" to 3600L, "minuto" to 60L, "minutos" to 60L, "m" to 60L, "minutinho" to 60L, "minutinhos" to 60L, "segundo" to 1L, "segundos" to 1L)

    /** "do toque de alarme", "do som das notificações": o segundo nome é o canal. */
    fun stream(tokens: List<Token>, at: Int): Read? =
        nested(tokens, at) ?:
        STREAMS[tokens[at].text]?.let { Read(at + 1, Parameter.Text(it.name, tokens[at].text)) }

    private fun nested(tokens: List<Token>, at: Int): Read? {
        if (tokens[at].text != "toque" && tokens[at].text != "som" || tokens.getOrNull(at + 1)?.text !in LINKS) return null
        return tokens.getOrNull(at + 2)?.let { STREAMS[it.text] }?.let { Read(at + 3, Parameter.Text(it.name, tokens[at + 2].text)) }
    }

    /** Número simples; [percent] exige "%", [bare] aceita sem ele. */
    fun number(tokens: List<Token>, start: Int, percent: Boolean, bare: Boolean): Read? {
        val negative = tokens[start].text == "-"
        val at = if (negative) start + 1 else start
        val text = tokens.getOrNull(at)?.text ?: return null
        val marked = text.endsWith('%')
        if (text[0] !in '0'..'9' || (marked && !percent) || (!marked && !bare)) return null
        val value = decimal(text.removeSuffix("%")) ?: return Read(at + 1, null, ParameterProblem.INVALID)
        val signed = if (negative) -value else value
        return Read(at + 1, if (percent) Parameter.Percent(signed) else Parameter.Number(signed))
    }

    /** "1.500" é milhar; "2,5" e "2.5" são decimais. */
    fun decimal(text: String): Double? {
        if (text.any { it !in "0123456789.," }) return null
        val groups = text.split('.')
        val plain = when {
            ',' in text -> text.replace(".", "").replace(',', '.')
            groups.size > 1 && groups[0].length in 1..3 && groups[0] != "0" && groups.drop(1).all { it.length == 3 } -> groups.joinToString("")
            else -> text
        }
        return plain.toDoubleOrNull()?.takeIf { it.isFinite() }
    }

    /** "1 hora e 15", "2 minutos e meio", "1 hora 20 minutos 5 segundos". */
    fun duration(tokens: List<Token>, start: Int, end: Int): Read? {
        var total = 0.0
        var smallest = Long.MAX_VALUE
        var at = start
        var last = start
        while (at < end) {
            if (at > start && tokens[at].text == "e") at++
            val text = tokens.getOrNull(at)?.takeIf { at < end }?.text ?: break
            if (at > start && (text == "meia" || text == "meio") && smallest < Long.MAX_VALUE) { total += smallest / 2.0; last = at + 1; break }
            val amount = text.takeIf { it[0] in '0'..'9' }?.let(::decimal) ?: break
            val unit = tokens.getOrNull(at + 1)?.takeIf { at + 1 < end }?.text?.let(UNIT_SECONDS::get)
            if (unit == null) {
                // "1 hora e 15": a unidade seguinte fica implícita.
                if (smallest == 3600L || smallest == 60L) { total += amount * smallest / 60; last = at + 1 }
                break
            }
            if (unit >= smallest) break
            total += amount * unit
            smallest = unit
            at += 2
            last = at
        }
        if (last == start) return if (tokens[start].text[0] in '0'..'9') Read(start + 1, null, ParameterProblem.INVALID) else null
        return Read(last, Parameter.Duration(if (total > MAX_SECONDS) MAX_SECONDS else Math.round(total)))
    }

    private const val MAX_SECONDS = 1_000_000_000L

    /** "7 da noite", "7:30", "19 horas 30", "15 para as 8", "meio dia e meia". */
    fun clock(tokens: List<Token>, start: Int, end: Int): Read? {
        fun word(i: Int): String? = if (i < end) tokens[i].text else null
        fun whole(i: Int): Int? = word(i)?.takeIf { it.length <= 4 && it.all { c -> c in '0'..'9' } }?.toInt()
        var at = start
        if (word(at) == "as" || word(at) == "a") at++
        var hour: Int
        var minute = 0
        val named = when {
            word(at) == "meio" && word(at + 1) == "dia" -> 12
            word(at) == "meia" && word(at + 1) == "noite" -> 0
            else -> -1
        }
        if (named >= 0) {
            hour = named
            at += 2
        } else {
            val text = word(at) ?: return null
            if (text[0] !in '0'..'9') return null
            val split = text.indexOf(':')
            if (split >= 0) {
                hour = text.substring(0, split).toIntOrNull() ?: return invalid(at)
                minute = text.substring(split + 1).toIntOrNull() ?: return invalid(at)
                at++
            } else {
                hour = whole(at) ?: return invalid(at)
                at++
                if (word(at) == "minutos") { if (word(at + 1) == "para") at++ else return null }
                // "15 para as 8", "10 pras 8"
                if (word(at) == "para" && hour in 1..59 && at + 1 < end) {
                    val target = clock(tokens, at + 1 + (if (word(at + 1) == "o") 1 else 0), end) ?: return null
                    val time = target.value as? Parameter.Clock ?: return target
                    val minutes = (time.hour * 60 + time.minute - hour + 1440) % 1440
                    return Read(target.end, Parameter.Clock(minutes / 60, minutes % 60))
                }
                if (word(at) == "horas" || word(at) == "hora") at++
            }
        }
        if (minute == 0) {
            val joined = if (word(at) == "e") at + 1 else at
            val extra = whole(joined)
            if (joined > at && (word(joined) == "meia" || word(joined) == "meio")) { minute = 30; at = joined + 1 }
            else if (extra != null) {
                minute = extra
                at = joined + 1
                if (word(at) == "minutos" || word(at) == "minuto") at++
            }
        }
        if (word(at) == "horas") at++
        if (word(at) == "em" && word(at + 1) == "ponto") at += 2
        val link = word(at) == "da" || word(at) == "de" || word(at) == "do"
        val period = if (link) word(at + 1) else null
        if (hour > 24 || minute > 59 || (hour == 24 && minute > 0)) {
            return Read(if (period in PERIODS) at + 2 else at, null, ParameterProblem.OUT_OF_RANGE)
        }
        if (hour == 24) hour = 0
        if (period in PERIODS) {
            at += 2
            hour = when (period) {
                "tarde" -> if (hour in 1..7) hour + 12 else hour
                "noite" -> if (hour in 6..11) hour + 12 else if (hour == 12) 0 else hour
                else -> if (hour == 12 && period == "madrugada") 0 else hour
            }
            // "8 da tarde" e "15 da manha" não existem.
            val fits = when (period) { "manha" -> hour in 0..12; "madrugada" -> hour in 0..6; "tarde" -> hour in 12..19; else -> hour >= 18 || hour <= 5 }
            if (!fits) return Read(at, null, ParameterProblem.INVALID)
        }
        return Read(at, Parameter.Clock(hour, minute))
    }

    private val PERIODS = setOf("manha", "tarde", "noite", "madrugada")
    private fun invalid(at: Int) = Read(at + 1, null, ParameterProblem.INVALID)
}
