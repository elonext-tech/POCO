package com.elonext.poco.instant.language

/** Números falados viram algarismos: "vinte e cinco" -> 25, "sete e meia" -> 7:30, "meia hora" -> 30 minutos. */
internal object SpokenNumbers {
    private val UNITS = values("zero", "um", "dois", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove") +
        mapOf("uma" to 1L, "duas" to 2L, "treis" to 3L)
    private val TEENS = values("dez", "onze", "doze", "treze", "quatorze", "quinze", "dezesseis", "dezessete", "dezoito", "dezenove", first = 10) +
        mapOf("catorze" to 14L, "dezasseis" to 16L, "dezassete" to 17L, "dezanove" to 19L)
    private val TENS = mapOf(
        "vinte" to 20L, "trinta" to 30L, "quarenta" to 40L, "cinquenta" to 50L, "cincoenta" to 50L, "cincuenta" to 50L, "sessenta" to 60L, "setenta" to 70L, "oitenta" to 80L, "noventa" to 90L,
    )
    private val HUNDREDS = HashMap<String, Long>().apply {
        put("cem", 100); put("cento", 100)
        listOf("duzent", "trezent", "quatrocent", "quinhent", "seiscent", "setecent", "oitocent", "novecent")
            .forEachIndexed { i, stem -> put(stem + "os", (i + 2) * 100L); put(stem + "as", (i + 2) * 100L) }
    }
    private val WORDS: Map<String, Long> = UNITS + TEENS + TENS + HUNDREDS
    private val SCALES = mapOf("mil" to 1_000L, "milhao" to 1_000_000L, "milhoes" to 1_000_000L)

    /** "um" e "uma" só são número antes destas palavras: "uma hora", mas não "uma música". */
    private val COUNTED = setOf(
        "hora", "minuto", "segundo", "dia", "semana", "mes", "ano", "nivel", "ponto", "passo", "vez", "pouco", "%", "mais", "menos", "vezes", "x", "+", "-", "*", "/",
        "dividido", "mil", "milhao", "quilo", "quilometro", "km", "kg", "metro", "centimetro", "milimetro", "litro", "mililitro", "grama", "tonelada", "milha",
        "polegada", "pe", "libra", "onca", "giga", "mega", "tera", "gigabyte", "megabyte", "terabyte", "kilobyte", "hectare", "virgula", "tracinho", "risquinho",
    )
    private val PERIODS = setOf("manha", "tarde", "noite", "madrugada")
    private val BEFORE = setOf("vezes", "mais", "menos", "por", "x", "+", "-", "*", "/", "as", "numero", "volume")

    /** Palavras que a transcrição costuma trocar por outra de mesmo som. */
    val spoken: Set<String> get() = WORDS.keys

    private fun values(vararg names: String, first: Long = 0) = names.mapIndexed { i, name -> name to first + i }.toMap()

    fun isNumber(text: String): Boolean = text.isNotEmpty() && text[0] in '0'..'9'

    fun rewrite(source: List<Token>): List<Token> {
        val out = ArrayList<Token>(source.size)
        var i = 0
        while (i < source.size) {
            val token = source[i]
            val next = source.getOrNull(i + 1)?.text
            if (token.text == "meia" && next == "hora") {
                out += Token("30", token.start, token.end, token.breakBefore)
                out += Token("minutos", source[i + 1].start, source[i + 1].end)
                i += 2
                continue
            }
            // "nove meia dois": seis, ao ditar um telefone.
            if (token.text == "meia" && out.lastOrNull()?.text?.let(::isNumber) == true && (next == null || next in UNITS)) {
                out += Token("6", token.start, token.end)
                i++
                continue
            }
            if (token.text == "por" && next == "cento") {
                out += Token("%", token.start, source[i + 1].end)
                i += 2
                continue
            }
            val end = if (accepts(source, i, out)) read(source, i, token, out) else -1
            if (end < 0) { out += token; i++ } else i = end
        }
        return joinFractions(out)
    }

    private fun accepts(source: List<Token>, i: Int, out: List<Token>): Boolean {
        val text = source[i].text
        if (text == "mil") return true
        if (text != "um" && text != "uma") return text in WORDS || (isNumber(text) && source.getOrNull(i + 1)?.text in SCALES)
        val next = source.getOrNull(i + 1)?.text
        val previous = out.lastOrNull()?.text
        val after = source.getOrNull(i + 2)?.text
        // "uma da tarde", "uma e meia", "uma e quinze"
        if (text == "uma" && ((next == "da" && after in PERIODS) || (next == "e" && (after == "meia" || after in TEENS || after in TENS)))) return true
        return (next != null && (next in COUNTED || next in WORDS)) || (previous != null && (isNumber(previous) || (next == null && previous in BEFORE)))
    }

    /** Lê um número a partir de [start] e devolve onde parou. */
    private fun read(source: List<Token>, start: Int, first: Token, out: MutableList<Token>): Int {
        var total = 0L
        var group = 0L
        // Só um valor menor completa o anterior: "vinte e cinco" soma, "cinco e vinte" não.
        var room = Long.MAX_VALUE
        var lastScale = Long.MAX_VALUE
        var i = start
        var end = start
        while (i < source.size) {
            var at = i
            if (i > start) {
                if (source[i].breakBefore) break
                if (source[i].text == "e") at++
            }
            val word = source.getOrNull(at)?.text ?: break
            // "um milhão e meio"
            if (word == "meio" && at > i && group == 0L && lastScale != Long.MAX_VALUE) { total += lastScale / 2; end = at + 1; break }
            val scale = SCALES[word]
            if (scale != null) {
                if (scale >= lastScale || at != i && group == 0L) break
                total += maxOf(group, 1L) * scale
                group = 0
                room = Long.MAX_VALUE
                lastScale = scale
            } else {
                val value = WORDS[word] ?: (if (i == start || lastScale != Long.MAX_VALUE && group == 0L) word.takeIf { it.length <= 9 }?.toLongOrNull() else null) ?: break
                val spoken = word in WORDS
                // "oitocentos sete dois" e "zero oitocentos vinte" são algarismos ditados; a soma pede "e".
                if (at == i && i > start && group >= 100 && (value < 10 || out.lastOrNull()?.text == "0")) break
                if (value >= room || (lastScale != Long.MAX_VALUE && value >= lastScale) || (value == 0L && i > start)) break
                group += value
                room = when {
                    !spoken -> 0
                    value >= 100 -> 100
                    value >= 20 -> 10
                    else -> 0
                }
                if (i == start && !spoken && source.getOrNull(at + 1)?.text !in SCALES) return -1
            }
            i = at + 1
            end = i
        }
        if (end == start) return -1
        out += Token((total + group).toString(), first.start, source[end - 1].end, first.breakBefore)
        return end
    }

    private val MEASURES = setOf("quilo", "quilos", "litro", "litros", "metro", "metros", "quilometro", "quilometros", "km", "kg", "l", "tonelada", "toneladas", "centimetro", "centimetros", "cm", "milha", "milhas", "giga", "gigas", "gb", "mega", "megas", "mb", "grama", "gramas")

    /** "2 virgula 5" -> 2,5; "7 e meia" -> 7:30; "5 e meio" -> 5,5; "30 por cento" -> 30%. */
    private fun joinFractions(tokens: List<Token>): List<Token> {
        val out = ArrayList<Token>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            var text = token.text
            var used = 1
            if (isNumber(text) && !text.endsWith('%')) {
                fun at(offset: Int) = tokens.getOrNull(i + used + offset)?.text
                val plain = text.all { it in '0'..'9' }
                if (plain && at(0) == "virgula" && at(1)?.let(::isNumber) == true) { text = "$text,${at(1)}"; used += 2 }
                else if (plain && at(0) == "e" && at(1) == "meia" && text.length <= 2 && at(2) != "hora") { text = "$text:30"; used += 2 }
                else if (plain && at(0) == "e" && at(1) == "meio") { text = "$text,5"; used += 2 }
                // "um quilo e meio", "dois metros e meio": a fração vem depois da unidade.
                if (plain && at(0) in MEASURES && at(1) == "e" && (at(2) == "meio" || at(2) == "meia")) {
                    val unit = tokens[i + used]
                    out += Token("$text,5", token.start, token.end, token.breakBefore)
                    out += Token(unit.text, unit.start, tokens[i + used + 2].end)
                    i += used + 3
                    continue
                }
                when {
                    at(0) == "%" || at(0) == "porcento" -> { text += "%"; used++ }
                }
            }
            out += if (used == 1) token else Token(text, token.start, tokens[i + used - 1].end, token.breakBefore)
            i += used
        }
        return out
    }
}
