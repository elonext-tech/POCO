package com.elonext.poco.instant.utility

import com.elonext.poco.instant.contracts.Parameter
import java.math.BigDecimal
import java.time.Clock

/** Contas, conversões e datas resolvidas no aparelho, sem modelo. */
public class QuickUtilities(clock: Clock = Clock.systemDefaultZone()) {
    private val dates = Dates(clock)

    /** null quando a operação não existe. Lança [CalculationException] com a frase para o usuário. */
    public fun run(operation: String?, parameters: Map<String, Parameter>): String? = when (operation) {
        "time" -> dates.time()
        "date" -> dates.date()
        "calc" -> "Dá ${Calculator.format(Calculator.evaluate(text(parameters, "expression")))}."
        "convert" -> Units.convert(number(parameters, "value"), text(parameters, "from"), text(parameters, "to"))
        "days_until" -> dates.until(text(parameters, "date"))
        "days_between" -> dates.between(text(parameters, "from"), text(parameters, "to"))
        else -> null
    }

    private fun text(parameters: Map<String, Parameter>, name: String) =
        (parameters[name] as? Parameter.Text)?.value ?: throw CalculationException("Faltou uma informação. Pode completar?")

    private fun number(parameters: Map<String, Parameter>, name: String) =
        (parameters[name] as? Parameter.Number)?.value?.takeIf { it.isFinite() }?.let(BigDecimal::valueOf) ?: throw CalculationException("Faltou o valor.")
}
