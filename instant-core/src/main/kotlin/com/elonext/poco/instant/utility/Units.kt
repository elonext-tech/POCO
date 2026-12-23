package com.elonext.poco.instant.utility

import java.math.BigDecimal
import java.math.MathContext

/** Conversões de fator fixo. Moeda não entra: a cotação muda e exigiria internet. */
public object Units {
    private enum class Kind { LENGTH, MASS, VOLUME, TIME, SPEED, DATA, AREA, TEMPERATURE }
    private class Unit(val kind: Kind, val factor: BigDecimal, val symbol: String)

    private val units: Map<String, Unit> = HashMap<String, Unit>().apply {
        fun add(kind: Kind, factor: String, symbol: String, vararg names: String) {
            val unit = Unit(kind, BigDecimal(factor), symbol)
            put(symbol.lowercase(), unit)
            names.forEach { put(it, unit) }
        }
        add(Kind.LENGTH, "0.001", "mm", "milimetro", "milimetros")
        add(Kind.LENGTH, "0.01", "cm", "centimetro", "centimetros")
        add(Kind.LENGTH, "1", "m", "metro", "metros")
        add(Kind.LENGTH, "1000", "km", "quilometro", "quilometros", "kilometro", "kilometros")
        add(Kind.LENGTH, "0.0254", "pol", "polegada", "polegadas")
        add(Kind.LENGTH, "0.3048", "pés", "pe", "pes")
        add(Kind.LENGTH, "1609.344", "mi", "milha", "milhas")
        add(Kind.MASS, "0.001", "mg", "miligrama", "miligramas")
        add(Kind.MASS, "1", "g", "grama", "gramas")
        add(Kind.MASS, "1000", "kg", "quilo", "quilos", "quilograma", "quilogramas", "kilo", "kilos")
        add(Kind.MASS, "1000000", "t", "tonelada", "toneladas")
        add(Kind.MASS, "453.59237", "lb", "libra", "libras")
        add(Kind.MASS, "28.349523125", "oz", "onca", "oncas")
        add(Kind.VOLUME, "0.001", "ml", "mililitro", "mililitros")
        add(Kind.VOLUME, "1", "l", "litro", "litros")
        add(Kind.VOLUME, "1000", "m³", "metro cubico", "metros cubicos")
        add(Kind.TIME, "1", "s", "segundo", "segundos", "seg")
        add(Kind.TIME, "60", "min", "minuto", "minutos")
        add(Kind.TIME, "3600", "h", "hora", "horas")
        add(Kind.TIME, "86400", "dias", "dia")
        add(Kind.TIME, "604800", "semanas", "semana")
        add(Kind.SPEED, "1", "km/h", "quilometros por hora", "km por hora")
        add(Kind.SPEED, "3.6", "m/s", "metros por segundo")
        add(Kind.SPEED, "1.609344", "mph", "milhas por hora")
        add(Kind.DATA, "1", "KB", "kilobyte", "kilobytes", "quilobytes")
        add(Kind.DATA, "1024", "MB", "mega", "megas", "megabyte", "megabytes")
        add(Kind.DATA, "1048576", "GB", "giga", "gigas", "gigabyte", "gigabytes")
        add(Kind.DATA, "1073741824", "TB", "tera", "teras", "terabyte", "terabytes")
        add(Kind.AREA, "1", "m²", "metro quadrado", "metros quadrados", "m2")
        add(Kind.AREA, "10000", "ha", "hectare", "hectares")
        add(Kind.TEMPERATURE, "1", "°C", "celsius", "graus celsius", "c", "graus")
        add(Kind.TEMPERATURE, "1", "°F", "fahrenheit", "graus fahrenheit", "f")
        add(Kind.TEMPERATURE, "1", "K", "kelvin")
    }

    /** Resposta pronta, por exemplo "3 km são 3.000 m." */
    public fun convert(value: BigDecimal, from: String, to: String): String {
        val source = units[from.trim()] ?: throw CalculationException("Não conheço essa unidade.")
        val target = units[to.trim()] ?: throw CalculationException("Não conheço essa unidade.")
        if (source.kind != target.kind) throw CalculationException("Essas unidades medem coisas diferentes.")
        if (value.signum() < 0 && source.kind != Kind.TEMPERATURE) throw CalculationException("Essa medida não pode ser negativa.")
        val result = if (source.kind == Kind.TEMPERATURE) fromCelsius(toCelsius(value, source.symbol), target.symbol)
        else value.multiply(source.factor).divide(target.factor, MathContext.DECIMAL128)
        return "${Calculator.format(value)} ${source.symbol} são ${Calculator.format(result)} ${target.symbol}."
    }

    private val ZERO_KELVIN = BigDecimal("273.15")
    private val F_OFFSET = BigDecimal(32)
    private val F_RATIO = BigDecimal("1.8")

    private fun toCelsius(value: BigDecimal, symbol: String): BigDecimal {
        val celsius = when (symbol) {
            "°F" -> (value - F_OFFSET).divide(F_RATIO, MathContext.DECIMAL128)
            "K" -> value - ZERO_KELVIN
            else -> value
        }
        // A folga cobre só o arredondamento da divisão por 1,8.
        if (celsius < -ZERO_KELVIN - BigDecimal("1e-9")) throw CalculationException("Essa temperatura não existe.")
        return celsius
    }

    private fun fromCelsius(value: BigDecimal, symbol: String): BigDecimal = when (symbol) {
        "°F" -> value * F_RATIO + F_OFFSET
        "K" -> value + ZERO_KELVIN
        else -> value
    }
}
