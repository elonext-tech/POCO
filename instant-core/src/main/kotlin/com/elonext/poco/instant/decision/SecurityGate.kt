package com.elonext.poco.instant.decision

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.RiskLevel
import java.util.UUID

public sealed interface Authorization {
    public data object Granted : Authorization
    public data object ConfirmationRequired : Authorization
    public data object Forbidden : Authorization
}

/**
 * Política por categoria. A confirmação vale para um pedido, uma vez e por prazo curto; não existe
 * "sempre permitir" para o que é sensível nem forma de liberar o que é proibido.
 */
public class SecurityGate<T : Any>(private val validityMs: Long, private val clock: EngineClock = EngineClock.System) {
    private class Pending<T>(val token: String, val value: T, val expiresNs: Long)

    private var pending: Pending<T>? = null

    public fun authorize(command: CommandDefinition): Authorization = when (command.risk) {
        RiskLevel.SIMPLE -> Authorization.Granted
        RiskLevel.SENSITIVE -> Authorization.ConfirmationRequired
        RiskLevel.FORBIDDEN -> Authorization.Forbidden
    }

    /** Um pedido novo descarta o anterior: só o último pode ser confirmado. */
    @Synchronized
    public fun hold(value: T): String {
        val token = UUID.randomUUID().toString()
        pending = Pending(token, value, clock.monotonicNs() + validityMs * 1_000_000)
        return token
    }

    /** Devolve o pedido uma única vez; null se o código é outro, já foi usado ou venceu. */
    @Synchronized
    public fun redeem(token: String): T? {
        val held = pending?.takeIf { it.token == token } ?: return null
        pending = null
        return held.value.takeIf { clock.monotonicNs() < held.expiresNs }
    }

    /** Código do pedido que ainda espera resposta. */
    @Synchronized
    public fun waiting(): String? = pending?.takeIf { clock.monotonicNs() < it.expiresNs }?.token

    @Synchronized
    public fun drop(): Boolean = (waiting() != null).also { pending = null }
}
