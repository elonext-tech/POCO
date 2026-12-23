package com.elonext.poco.instant.contracts

/** Entrada única da linguagem: texto bruto para interpretação, sem tocar no aparelho. */
public fun interface IntentEngine { public fun interpret(text: String): Interpretation }

/** Serviço de outro pilar. Sem implementação instalada, o Instant Response informa a limitação. */
public interface Specialist {
    /** null quando pode atender agora; caso contrário, o motivo técnico. */
    public fun unavailable(): String?
    public suspend fun answer(text: String): String
}
