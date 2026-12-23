package com.elonext.poco.instant.intent

import com.elonext.poco.instant.language.SpokenNumbers

/** Formato mínimo do texto livre que alimenta contas, conversões, datas e o discador. */
internal object TextRules {
    private val OPERATORS = setOf("mais", "menos", "vezes", "dividido", "dividida", "multiplicado", "multiplicada", "por", "sobre", "elevado", "x", "+", "-", "*", "/", "^", "raiz", "metade", "dobro", "triplo", "quadrado", "cubo", "somado")
    private val CALC_LINKS = setOf("de", "do", "da", "a", "ao", "o", "quadrada", "com", "(", ")")
    private val MONTHS = setOf("janeiro", "fevereiro", "marco", "abril", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro")
    private val DAYS = setOf("natal", "ano novo", "reveillon", "dia das criancas", "hoje", "amanha", "depois de amanha", "ontem", "anteontem")
    private val WEEK = setOf("segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo")
    private val UNITS = HashSet<String>().apply {
        ("mm,milimetro,cm,centimetro,m,metro,km,quilometro,kilometro,pol,polegada,milha,mi,pe,mg,miligrama,g,grama,kg,quilo,kilo,quilograma,t,tonelada,lb,libra,oz,onca,ml,mililitro,l,litro,s,segundo,min,minuto,h,hora,dia,semana,kb,kilobyte,quilobyte,mb,mega,megabyte,gb,giga,gigabyte,tb,tera,terabyte,ha,hectare,m2,mph").split(',')
            .forEach { add(it); add(it + "s") }
        addAll(("metros quadrados,metro quadrado,metros cubicos,metro cubico,quilometros por hora,km por hora,metros por segundo,milhas p" +
            "or hora,celsius,graus celsius,graus,c,f,fahrenheit,graus fahrenheit,kelvin").split(','))
    }
    private val NUMERIC_DATE = Regex("""\d{1,2}[/\-.]\d{1,2}([/\-.](\d{4}|\d{2}))?""")
    private val WRITTEN_DATE = Regex("""(\d{1,2}|primeiro) de ([a-z]+)( (de |do ano )?\d{4})?""")

    /** Precisa de um número e de uma operação; qualquer palavra estranha descarta. */
    fun isCalculation(text: String): Boolean {
        var number = false
        var operation = false
        for (word in text.split(' ')) when {
            SpokenNumbers.isNumber(word) -> { if (':' in word) return false; number = true; if (word.endsWith('%')) operation = true }
            word in OPERATORS -> operation = true
            word !in CALC_LINKS -> return false
        }
        return number && operation
    }

    fun isUnit(text: String): Boolean = text in UNITS

    /** Data na forma que o calendário entende, ou null. */
    fun date(text: String): String? {
        val plain = text.removePrefix("o ").removePrefix("a ").removePrefix("dia ").let { if (it.startsWith("das ")) "dia $it" else it }
            .replace(" / ", "/").replace(" - ", "/")
        val known = plain in DAYS || plain.substringBefore(' ') in WEEK && plain.count { it == ' ' } <= 1 ||
            NUMERIC_DATE.matches(plain) || WRITTEN_DATE.matchEntire(plain)?.let { it.groupValues[2] in MONTHS } == true
        return plain.takeIf { known }
    }

    /** Algarismos do telefone; null quando há qualquer outra coisa. */
    fun phone(text: String): String? {
        val digits = StringBuilder()
        for (c in text) when (c) { in '0'..'9' -> digits.append(c); ' ', '-', '(', ')', '+', '.' -> Unit; else -> return null }
        return digits.toString().takeIf { it.length in 3..15 }
    }
}
