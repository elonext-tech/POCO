package com.elonext.poco.instant.utility

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode

/** Conta impossível ou texto fora da gramática. A mensagem é a que o usuário ouve. */
public class CalculationException(message: String) : RuntimeException(message)

/**
 * Gramática fechada sobre texto normalizado: números, + - * / ^, %, parênteses, raiz, metade, dobro, triplo.
 * Nada é executado como código: o que não é da gramática é recusado.
 */
public object Calculator {
    private const val MAX_TEXT = 200
    private const val MAX_DEPTH = 24
    private val LIMIT = BigDecimal.TEN.pow(30)
    private val PRECISION = MathContext.DECIMAL128
    private val HUNDRED = BigDecimal(100)
    private const val MAX_ZEROS = 100
    private const val ROOT_DIGITS = 90

    /** Método de Newton em inteiros: `BigDecimal.sqrt` só existe a partir do Android 13. */
    private fun root(value: BigDecimal): BigDecimal {
        if (value.signum() == 0) return BigDecimal.ZERO
        val n = value.movePointRight(2 * ROOT_DIGITS).toBigInteger()
        var x = BigInteger.ONE.shiftLeft((n.bitLength() + 1) / 2)
        while (true) {
            val next = (x + n / x).shiftRight(1)
            if (next >= x) return BigDecimal(x, ROOT_DIGITS).round(PRECISION)
            x = next
        }
    }

    private val PHRASES = listOf(
        "dividido por" to "/", "dividida por" to "/", "sobre" to "/", "multiplicado por" to "*", "multiplicada por" to "*", "vezes" to "*",
        "elevado a" to "^", "elevado ao" to "^", "ao quadrado" to "^2", "ao cubo" to "^3", "raiz quadrada de" to "raiz", "raiz de" to "raiz",
        "por cento" to "%", "mais" to "+", "menos" to "-", "somado com" to "+", "×" to "*", "÷" to "/", "por" to "/",
        "a metade de" to "metade", "metade de" to "metade", "o dobro de" to "dobro", "dobro de" to "dobro", "o triplo de" to "triplo", "triplo de" to "triplo",
    ).map { (phrase, symbol) -> (if (phrase[0].isLetter()) Regex("\\b$phrase\\b") else Regex(Regex.escape(phrase))) to " $symbol " }
    private val TOKEN = Regex("""\s*(\d+(?:[.,]\d+)*|raiz|metade|dobro|triplo|de|do|da|x|[-+*/^%()])""")

    public fun evaluate(expression: String): BigDecimal {
        if (expression.length > MAX_TEXT) throw CalculationException("Essa conta é longa demais.")
        val text = PHRASES.fold(expression.lowercase()) { t, (pattern, symbol) -> pattern.replace(t, symbol) }
        val tokens = ArrayList<String>()
        var at = 0
        val source = text.trimEnd()
        while (at < source.length) {
            val match = TOKEN.matchAt(source, at) ?: throw malformed()
            tokens += match.groupValues[1].let { if (it == "x") "*" else if (it == "do" || it == "da") "de" else it }
            at = match.range.last + 1
        }
        return try { Parser(tokens).parse() } catch (_: ArithmeticException) { throw CalculationException("Não consigo fazer essa conta.") }
    }

    /** Aceita "1.234,5", "1234.5" e "1.000" (milhar). */
    internal fun number(text: String): BigDecimal {
        val comma = text.lastIndexOf(',')
        val plain = when {
            comma >= 0 && text.indexOf(',') == comma && '.' !in text.substring(comma) -> text.replace(".", "").replace(',', '.')
            comma >= 0 -> throw malformed()
            Regex("""[1-9]\d{0,2}(\.\d{3})+""").matches(text) -> text.replace(".", "")
            else -> text
        }
        return plain.toBigDecimalOrNull() ?: throw malformed()
    }

    private fun malformed() = CalculationException("Não entendi essa conta.")

    private class Parser(private val tokens: List<String>) {
        private var at = 0
        private var depth = 0

        /** [percent] só importa enquanto a porcentagem ainda pode se aplicar ao valor à esquerda, como em 200 + 10%. */
        private class Value(val number: BigDecimal, val percent: Boolean = false)

        fun parse(): BigDecimal {
            if (tokens.isEmpty()) throw malformed()
            val value = sum().number
            if (at != tokens.size) throw malformed()
            return value.stripTrailingZeros()
        }

        private fun sum(): Value = nested {
            var left = product()
            while (peek("+") || peek("-")) {
                val plus = tokens[at++] == "+"
                val right = product()
                val amount = if (right.percent && !left.percent) left.number.multiply(right.number, PRECISION) else right.number
                left = Value(check(if (plus) left.number.add(amount, PRECISION) else left.number.subtract(amount, PRECISION)), left.percent && right.percent)
            }
            left
        }

        private fun product(): Value {
            var left = power()
            while (peek("*") || peek("/")) {
                val times = tokens[at++] == "*"
                val right = power().number
                if (!times && right.signum() == 0) throw CalculationException("Não dá para dividir por zero.")
                left = Value(check(if (times) left.number.multiply(right, PRECISION) else left.number.divide(right, PRECISION)))
            }
            return left
        }

        private fun power(): Value {
            val base = unary()
            if (!take("^")) return base
            val exponent = unary().number
            val whole = try { exponent.intValueExact() } catch (_: ArithmeticException) { throw CalculationException("Só calculo potência com expoente inteiro.") }
            if (whole !in 0..100) throw CalculationException("Esse expoente é grande demais.")
            return Value(check(base.number.pow(whole, PRECISION)))
        }

        private fun unary(): Value = when {
            take("-") -> nested { unary().let { Value(it.number.negate(), it.percent) } }
            take("+") -> nested { unary() }
            else -> primary()
        }

        private fun primary(): Value {
            val token = tokens.getOrNull(at++) ?: throw malformed()
            val value = when (token) {
                "(" -> sum().also { if (!take(")")) throw malformed() }.number
                "raiz" -> nested { unary().number }.let { if (it.signum() < 0) throw CalculationException("Não existe raiz real de número negativo.") else root(it) }
                "metade" -> nested { unary().number }.divide(BigDecimal(2), PRECISION)
                "dobro" -> nested { unary().number }.multiply(BigDecimal(2), PRECISION)
                "triplo" -> nested { unary().number }.multiply(BigDecimal(3), PRECISION)
                else -> if (token[0].isDigit()) check(number(token)) else throw malformed()
            }
            if (!take("%")) return Value(value)
            val fraction = value.divide(HUNDRED, PRECISION)
            return if (take("de")) Value(check(fraction.multiply(nested { unary().number }, PRECISION))) else Value(fraction, percent = true)
        }

        private fun peek(token: String) = tokens.getOrNull(at) == token
        private fun take(token: String) = peek(token).also { if (it) at++ }
        private fun check(value: BigDecimal): BigDecimal = value.also {
            // O zero também acumula casas: 0,0^100 tem cem.
            if (it.signum() == 0) return BigDecimal.ZERO
            if (it.abs() > LIMIT) throw CalculationException("Esse resultado é grande demais.")
            // Sem este piso, potências de números minúsculos criariam milhões de casas decimais.
            if (it.scale().toLong() - it.precision() > MAX_ZEROS) throw CalculationException("Esse resultado é pequeno demais.")
        }
        private fun <T> nested(block: () -> T): T {
            if (++depth > MAX_DEPTH) throw CalculationException("Essa conta é complicada demais.")
            return block().also { depth-- }
        }
    }

    /** Vírgula decimal, ponto de milhar e no máximo seis casas. */
    public fun format(value: BigDecimal): String {
        val rounded = value.setScale(6, RoundingMode.HALF_UP).stripTrailingZeros()
        if (rounded.signum() == 0 && value.signum() != 0) return "quase zero"
        val plain = rounded.abs().toPlainString()
        val whole = plain.substringBefore('.').reversed().chunked(3).joinToString(".").reversed()
        val decimals = plain.substringAfter('.', "")
        return (if (rounded.signum() < 0) "-" else "") + whole + if (decimals.isEmpty()) "" else ",$decimals"
    }
}
