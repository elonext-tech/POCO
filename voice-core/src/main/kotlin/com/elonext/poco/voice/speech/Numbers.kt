package com.elonext.poco.voice.speech

/** Números por extenso em português do Brasil. */
internal object Numbers {
    private val ONES = listOf(
        "zero", "um", "dois", "três", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "onze", "doze", "treze", "quatorze", "quinze",
        "dezesseis", "dezessete", "dezoito", "dezenove",
    )
    private val TENS = listOf("", "", "vinte", "trinta", "quarenta", "cinquenta", "sessenta", "setenta", "oitenta", "noventa")
    private val HUNDREDS = listOf("", "cento", "duzentos", "trezentos", "quatrocentos", "quinhentos", "seiscentos", "setecentos", "oitocentos", "novecentos")
    private val SCALES = listOf("" to "", "mil" to "mil", "milhão" to "milhões", "bilhão" to "bilhões", "trilhão" to "trilhões")
    private val ORDINALS = listOf("", "primeiro", "segundo", "terceiro", "quarto", "quinto", "sexto", "sétimo", "oitavo", "nono")
    private val ORDINAL_TENS =
        listOf("", "décimo", "vigésimo", "trigésimo", "quadragésimo", "quinquagésimo", "sexagésimo", "septuagésimo", "octogésimo", "nonagésimo")

    /** Maior número lido por extenso; daí em diante, dígito por dígito. */
    const val LIMIT = 999_999_999_999_999L

    fun cardinal(value: Long, feminine: Boolean = false): String {
        require(value in 0..LIMIT)
        if (value == 0L) return ONES[0]
        val groups = generateSequence(value) { it / 1000 }.takeWhile { it > 0 }.map { (it % 1000).toInt() }.toList()
        val parts = ArrayList<Pair<Int, String>>()
        for (i in groups.indices.reversed()) {
            val g = groups[i]
            if (g == 0) continue
            // "mil" não leva "um", e só milhar e unidade concordam em gênero: duas mil, dois milhões.
            val words = if (i == 1 && g == 1) "mil" else listOf(hundreds(g, feminine && i <= 1), SCALES[i].let { if (g == 1) it.first else it.second }).filter { it.isNotEmpty() }.joinToString(" ")
            parts += g to words
        }
        val out = StringBuilder(parts[0].second)
        for (i in 1 until parts.size) {
            val (g, words) = parts[i]
            out.append(if (i == parts.size - 1 && (g <= 100 || g % 100 == 0)) " e " else " ").append(words)
        }
        return out.toString()
    }

    private fun hundreds(n: Int, feminine: Boolean): String {
        if (n == 100) return "cem"
        val out = ArrayList<String>(3)
        if (n >= 100) out += HUNDREDS[n / 100].let { if (feminine && n >= 200) it.dropLast(2) + "as" else it }
        val rest = n % 100
        if (rest in 1..19) out += one(rest, feminine) else if (rest >= 20) { out += TENS[rest / 10]; if (rest % 10 > 0) out += one(rest % 10, feminine) }
        return out.joinToString(" e ")
    }

    private fun one(n: Int, feminine: Boolean) = if (feminine && n == 1) "uma" else if (feminine && n == 2) "duas" else ONES[n]

    fun ordinal(value: Int, feminine: Boolean): String? {
        if (value !in 1..99) return null
        val words = listOf(ORDINAL_TENS[value / 10], ORDINALS[value % 10]).filter { it.isNotEmpty() }
        return words.joinToString(" ") { if (feminine) it.dropLast(1) + "a" else it }
    }

    fun digits(text: String): String = text.filter { it in '0'..'9' }.map { ONES[it - '0'] }.joinToString(" ")

    /** Casas decimais: até duas como número (três vírgula quatorze), o resto dígito por dígito. */
    fun fraction(text: String): String = if (text.length <= 2 && !text.startsWith("0")) cardinal(text.toLong()) else digits(text)
}
