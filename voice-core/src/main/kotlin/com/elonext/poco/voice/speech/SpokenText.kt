package com.elonext.poco.voice.speech

import java.util.Locale

/**
 * Escreve o texto do jeito que ele é falado em português do Brasil: números, horários, datas, valores, porcentagens, medidas e siglas.
 * Texto comum sai igual. O [dictionary] (como se escreve → como se fala) vale antes de qualquer regra.
 */
public class SpokenText(dictionary: Map<String, String> = emptyMap()) {
    private val spoken = dictionary.filterKeys { it.isNotBlank() }.mapKeys { it.key.trim().lowercase(BRAZIL) }

    private class Rule(val pattern: Regex, val say: (MatchResult, String) -> String?)

    private val rules: List<Rule> = buildList {
        if (spoken.isNotEmpty()) {
            val names = spoken.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }
            add(Rule(Regex("(?<![\\p{L}\\p{N}])(?:$names)(?![\\p{L}\\p{N}])", setOf(RegexOption.IGNORE_CASE))) { m, _ -> spoken[m.value.lowercase(BRAZIL)] })
        }
        addAll(COMMON)
    }

    public fun normalize(text: String): String {
        val matches = arrayOfNulls<MatchResult>(rules.size)
        for (i in rules.indices) matches[i] = rules[i].pattern.find(text)
        val out = StringBuilder()
        var at = 0
        while (true) {
            val first = matches.indices.filter { matches[it] != null }.minByOrNull { matches[it]!!.range.first } ?: break
            val match = matches[first]!!
            val said = rules[first].say(match, text)
            if (said == null) { matches[first] = rules[first].pattern.find(text, match.range.first + 1); continue }
            out.append(text, at, match.range.first)
            // "X7" vira "X sete", nunca "Xsete".
            if (out.isNotEmpty() && out.last().isLetterOrDigit() && said.first().isLetter()) out.append(' ')
            out.append(said)
            at = match.range.last + 1
            if (at < text.length && text[at].isLetter() && said.last().isLetter()) out.append(' ')
            for (i in rules.indices) if (matches[i].let { it != null && it.range.first < at }) matches[i] = rules[i].pattern.find(text, at)
        }
        return out.append(text, at, text.length).toString()
    }

    private companion object {
        val BRAZIL: Locale = Locale.forLanguageTag("pt-BR")
        const val START = "(?<![\\p{N}.,])"
        const val WHOLE = "(?:\\d{1,3}(?:\\.\\d{3})+|\\d+)"
        const val NUMBER = "$WHOLE(?:,\\d+)?"
        const val END = "(?![\\p{L}\\p{N}])"

        val MONTHS = listOf("janeiro", "fevereiro", "março", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro")
        val LETTERS = mapOf(
            'A' to "á", 'B' to "bê", 'C' to "cê", 'D' to "dê", 'E' to "é", 'F' to "efe", 'G' to "gê", 'H' to "agá", 'I' to "i", 'J' to "jota",
            'K' to "cá", 'L' to "éle", 'M' to "eme", 'N' to "ene", 'O' to "ó", 'P' to "pê", 'Q' to "quê", 'R' to "érre", 'S' to "ésse",
            'T' to "tê", 'U' to "u", 'V' to "vê", 'W' to "dáblio", 'X' to "xis", 'Y' to "ípsilon", 'Z' to "zê",
        )

        /** Siglas curtas que se leem como palavra. */
        val WORDS = setOf("SUS", "PIX", "POCO", "NASA", "OTAN", "SIM", "GOL", "TAM", "UFO", "RAM", "ROM", "LED", "VIP", "PIN", "FIFA", "UEFA", "PROCON", "DETRAN", "SENAI", "SESI", "LAN", "SAC", "ZAP", "OI")
        val SPELLED = setOf("IBGE", "INSS", "CPF", "CNPJ", "IPVA", "IPTU", "HDMI", "USB", "ONU", "EUA", "FGTS", "IPCA", "IA", "TV")

        private class Unit(val one: String, val many: String, val feminine: Boolean = false)

        val UNITS: Map<String, Any> = mapOf(
            "km/h" to Unit("quilômetro por hora", "quilômetros por hora"), "m/s" to Unit("metro por segundo", "metros por segundo"),
            "km" to Unit("quilômetro", "quilômetros"), "m" to Unit("metro", "metros"), "cm" to Unit("centímetro", "centímetros"),
            "mm" to Unit("milímetro", "milímetros"), "m²" to Unit("metro quadrado", "metros quadrados"),
            "kg" to Unit("quilo", "quilos"), "g" to Unit("grama", "gramas"), "mg" to Unit("miligrama", "miligramas"),
            "t" to Unit("tonelada", "toneladas", feminine = true),
            "L" to Unit("litro", "litros"), "l" to Unit("litro", "litros"), "ml" to Unit("mililitro", "mililitros"), "mL" to Unit("mililitro", "mililitros"),
            "KB" to Unit("quilobyte", "quilobytes"), "MB" to Unit("megabyte", "megabytes"), "GB" to Unit("gigabyte", "gigabytes"), "TB" to Unit("terabyte", "terabytes"),
            "Mbps" to Unit("megabit por segundo", "megabits por segundo"),
            "Hz" to Unit("hertz", "hertz"), "MHz" to Unit("mega-hertz", "mega-hertz"), "GHz" to Unit("giga-hertz", "giga-hertz"),
            "W" to Unit("watt", "watts"), "kW" to Unit("quilowatt", "quilowatts"), "kWh" to Unit("quilowatt-hora", "quilowatts-hora"),
            "V" to Unit("volt", "volts"), "mAh" to Unit("miliampere-hora", "miliamperes-hora"),
            "ms" to Unit("milissegundo", "milissegundos"), "s" to Unit("segundo", "segundos"), "min" to Unit("minuto", "minutos"),
        )
        val MONEY = mapOf(
            "R$" to (("real" to "reais") to ("centavo" to "centavos")), "US$" to (("dólar" to "dólares") to ("centavo" to "centavos")),
            "€" to (("euro" to "euros") to ("centavo" to "centavos")),
        )
        val SHORT = mapOf(
            "dr" to "doutor", "dra" to "doutora", "sr" to "senhor", "sra" to "senhora", "prof" to "professor", "profa" to "professora", "av" to "avenida",
            "tel" to "telefone", "obs" to "observação", "pág" to "página",
        )

        /** Masculinos que terminam em "a", para não dizer "duas dias". */
        val MASCULINE = setOf(
            "dia", "dias", "problema", "problemas", "programa", "programas", "sistema", "sistemas", "tema", "temas", "mapa", "mapas", "planeta", "planetas",
            "grama", "gramas", "quilograma", "quilogramas", "miligrama", "miligramas", "idioma", "idiomas", "clima", "climas", "diploma", "diplomas",
            "telefonema", "telefonemas", "poema", "poemas", "cinema", "cinemas", "motorista", "motoristas", "colega", "colegas", "atleta", "atletas",
            "emblema", "emblemas", "esquema", "esquemas", "aplicativos", "mas", "para", "nada", "na", "da", "a", "as", "ou", "nas", "das", "cada",
        )
        val FEMININE_ENDINGS = listOf("a", "as", "ção", "ções", "são", "sões", "gem", "gens", "dade", "dades")
        val FEMININE = setOf("vez", "vezes", "noite", "noites", "tarde", "tardes", "fotos", "foto", "mães", "mulheres", "mulher", "luz", "luzes", "senhas", "redes", "rede", "chaves", "chave", "partes", "parte")

        fun feminineAfter(text: String, end: Int): Boolean {
            val next = NEXT_WORD.matchAt(text, end)?.groupValues?.get(1)?.lowercase(BRAZIL) ?: return false
            return next in FEMININE || (next !in MASCULINE && next.length > 2 && FEMININE_ENDINGS.any { next.endsWith(it) })
        }
        val NEXT_WORD = Regex("\\s+(\\p{L}+)")

        fun whole(text: String): String = text.replace(".", "")

        /** Número escrito à brasileira. null quando não cabe na leitura por extenso. */
        fun number(text: String, feminine: Boolean = false): String? {
            val parts = text.split(',')
            val left = whole(parts[0])
            if (left.length > 1 && left.startsWith("0")) return Numbers.digits(left) + (parts.getOrNull(1)?.let { " vírgula " + Numbers.fraction(it) } ?: "")
            val value = left.toLongOrNull()?.takeIf { it <= Numbers.LIMIT } ?: return Numbers.digits(text)
            return Numbers.cardinal(value, feminine) + (parts.getOrNull(1)?.let { " vírgula " + Numbers.fraction(it) } ?: "")
        }

        /** 1 e 1,5 pedem singular; 2, 0 e 10 pedem plural. */
        fun singular(text: String): Boolean = whole(text.substringBefore(',')).toLongOrNull().let { it == 1L || (it == 0L && ',' in text) }

        fun date(day: Int, month: Int, year: Int?): String? {
            if (month !in 1..12 || day !in 1..(if (month == 2) 29 else if (month in setOf(4, 6, 9, 11)) 30 else 31)) return null
            val d = if (day == 1) "primeiro" else Numbers.cardinal(day.toLong())
            return "$d de ${MONTHS[month - 1]}" + (year?.let { " de " + Numbers.cardinal(it.toLong()) } ?: "")
        }

        fun money(symbol: String, amount: String, scale: String?): String? {
            val (unit, cents) = MONEY[symbol] ?: return null
            if (scale != null) return "${number(amount)} $scale de ${unit.second}"
            val left = whole(amount.substringBefore(',')).toLongOrNull()?.takeIf { it <= Numbers.LIMIT } ?: return null
            val decimals = amount.substringAfter(',', "")
            if (decimals.length > 2) return "${number(amount)} ${unit.second}"
            val c = decimals.padEnd(2, '0').toInt()
            val main = Numbers.cardinal(left) + (if (left >= 1_000_000 && left % 1_000_000 == 0L) " de " else " ") + if (left == 1L) unit.first else unit.second
            val small = Numbers.cardinal(c.toLong()) + " " + if (c == 1) cents.first else cents.second
            return if (c == 0) main else if (left == 0L) small else "$main e $small"
        }

        fun spell(letters: String): String = letters.map { LETTERS.getValue(it) }.joinToString(" ")

        /** Texto inteiro em maiúsculas é grito, não sigla. */
        fun shouted(text: String): Boolean {
            val words = Regex("\\p{L}{2,}").findAll(text).map { it.value }.toList()
            return words.size > 1 && words.count { w -> w.all { it.isUpperCase() } } * 2 > words.size
        }

        fun acronym(word: String, text: String): String? = when {
            word in SPELLED -> spell(word)
            word in WORDS || shouted(text) -> null
            word == "OK" -> "oquei"
            word.none { it in "AEIOU" } || word.length <= 3 -> spell(word)
            else -> null
        }

        val COMMON: List<Rule> = listOf(
            // Endereços e e-mails ficam como estão: ler símbolo por símbolo atrapalha mais.
            Rule(Regex("(?:https?://|www\\.)\\S+|[\\w.+-]+@[\\w-]+\\.[\\w.]+")) { m, _ -> m.value },
            Rule(Regex("(US\\$|R\\$|€)\\s?($NUMBER)(?:\\s(mil|milhão|milhões|bilhão|bilhões|trilhões))?$END")) { m, _ ->
                money(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { null })
            },
            Rule(Regex("$START(\\d{4})-(\\d{2})-(\\d{2})(?![\\d-])")) { m, _ -> m.destructured.let { (y, mo, d) -> date(d.toInt(), mo.toInt(), y.toInt()) } },
            Rule(Regex("(?<![\\p{N}.,/])(\\d{1,2})/(\\d{1,2})/(\\d{4}|\\d{2})(?![\\d/])")) { m, _ ->
                m.destructured.let { (d, mo, y) -> date(d.toInt(), mo.toInt(), if (y.length == 2) 2000 + y.toInt() else y.toInt()) }
            },
            Rule(Regex("(?<![\\p{N}.,/])(\\d{1,2})/(\\d{1,2})(?![\\d/])")) { m, text ->
                val (a, b) = m.destructured
                val dated = b.length == 2 || Regex("(?:dia|dias|em|até|desde|de)\\s$", RegexOption.IGNORE_CASE).containsMatchIn(text.substring(0, m.range.first))
                val said = if (dated) date(a.toInt(), b.toInt(), null) else mapOf("1/2" to if (feminineAfter(text, m.range.last + 1)) "meia" else "meio", "1/3" to "um terço", "2/3" to "dois terços", "1/4" to "um quarto", "3/4" to "três quartos")[m.value]
                said ?: "${number(a)} barra ${number(b)}"
            },
            Rule(Regex("$START([01]?\\d|2[0-3]):([0-5]\\d)(?::([0-5]\\d))?(?![\\d:])")) { m, _ ->
                val (h, min, s) = m.destructured
                val hour = Numbers.cardinal(h.toLong(), feminine = true)
                val minutes = if (min == "00") "" else " e " + Numbers.cardinal(min.toLong())
                val named = if (h.toInt() == 1) "$hour hora" else if (h.toInt() == 0) "zero hora" else "$hour horas"
                if (s.isNotEmpty() && s != "00") "$named$minutes${if (minutes.isEmpty()) "" else if (min == "01") " minuto" else " minutos"} e ${Numbers.cardinal(s.toLong())} ${if (s == "01") "segundo" else "segundos"}"
                else if (minutes.isEmpty() || h.toInt() == 0) named + minutes else hour + minutes
            },
            Rule(Regex("$START(\\d{1,3})\\s?h(?:([0-5]\\d)(?:\\s?min)?)?$END")) { m, _ ->
                val (h, min) = m.destructured
                val named = Numbers.cardinal(h.toLong(), feminine = true) + if (h.toInt() <= 1) " hora" else " horas"
                if (min.isEmpty() || min == "00") named else "$named e ${Numbers.cardinal(min.toLong())}"
            },
            Rule(Regex("(?<![\\p{L}\\p{N}])(-|−)?($NUMBER)\\s?°\\s?(C|F)?$END")) { m, _ ->
                val (minus, n, scale) = m.destructured
                (if (minus.isEmpty()) "" else "menos ") + number(n) + (if (singular(n)) " grau" else " graus") + when (scale) { "C" -> " Celsius"; "F" -> " Fahrenheit"; else -> "" }
            },
            Rule(Regex("$START($NUMBER)\\s?%")) { m, _ -> number(m.groupValues[1]) + " por cento" },
            Rule(Regex("$START($NUMBER)\\s?(${UNITS.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }})(?![\\p{L}\\p{N}/²])")) { m, _ ->
                val unit = UNITS.getValue(m.groupValues[2]) as Unit
                val n = m.groupValues[1]
                number(n, unit.feminine) + " " + if (singular(n)) unit.one else unit.many
            },
            Rule(Regex("$START(\\d{1,2})\\s?([ºª])")) { m, _ -> Numbers.ordinal(m.groupValues[1].toInt(), m.groupValues[2] == "ª") },
            Rule(Regex("(?<![\\p{N}])(?:\\(?(\\d{2})\\)?\\s)?(9?\\d{4})-(\\d{4})(?![\\d-])")) { m, _ -> m.groupValues.drop(1).filter { it.isNotEmpty() }.joinToString(", ") { Numbers.digits(it) } },
            Rule(Regex("(?<![\\p{N}.,])\\d+(?:\\.\\d+){2,}(?![\\d,])")) { m, _ ->
                if (Regex("\\d{1,3}(\\.\\d{3})+").matches(m.value)) null else m.value.split('.').joinToString(" ponto ") { number(it) ?: Numbers.digits(it) }
            },
            Rule(Regex("(?<![\\p{N}.,])(\\d+)\\.(\\d{1,2}|\\d{4,})(?![\\d.,]*\\d)")) { m, _ -> "${number(m.groupValues[1])} ponto ${Numbers.fraction(m.groupValues[2])}" },
            Rule(Regex("(?<![\\p{L}\\p{N}])(\\d+)([GK])$END")) { m, _ -> "${number(m.groupValues[1])} ${LETTERS.getValue(m.groupValues[2][0])}" },
            Rule(Regex("(?:(?<=\\s|^)([-−]))?$START($NUMBER)")) { m, text ->
                val n = m.groupValues[2]
                (if (m.groupValues[1].isEmpty()) "" else "menos ") + number(n, feminineAfter(text, m.range.last + 1))
            },
            Rule(Regex("(?<![\\p{L}\\p{N}])(?:n[º°]|nº)\\s?(?=\\d)")) { _, _ -> "número " },
            Rule(Regex("(?<![\\p{L}\\p{N}])(${SHORT.keys.sortedByDescending { it.length }.joinToString("|")})\\.(?=\\s\\p{Lu}|\\s\\d|:)", RegexOption.IGNORE_CASE)) { m, _ ->
                val said = SHORT.getValue(m.groupValues[1].lowercase(BRAZIL))
                if (m.value[0].isUpperCase()) said.replaceFirstChar { it.uppercase(BRAZIL) } else said
            },
            Rule(Regex("(?<=\\s)&(?=\\s)")) { _, _ -> "e" },
            Rule(Regex("(?<![\\p{L}\\p{N}])[A-Z]{2,5}(?![\\p{L}])")) { m, text -> acronym(m.value, text) },
        )
    }
}
