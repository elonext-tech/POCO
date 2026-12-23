package com.elonext.poco.thermal.governor

import com.elonext.poco.thermal.contracts.ThermalLimits
import java.util.concurrent.atomic.AtomicLong

/**
 * Lê os limites fora da trava e decide dentro dela. Se eles mudarem no meio, a decisão é refeita: ninguém entra na espera
 * depois do aviso que o liberaria, nem recebe recurso por um limite que já caiu.
 */
internal class LimitsGate(private val limits: () -> ThermalLimits) {
    private val lock = Any()
    private val epoch = AtomicLong()

    fun changed() { epoch.incrementAndGet() }

    fun <T> locked(block: () -> T): T = synchronized(lock) { block() }

    fun <T : Any> decide(block: (ThermalLimits) -> T): T {
        while (true) {
            val seen = epoch.get()
            val current = limits()
            synchronized(lock) { if (epoch.get() == seen) block(current) else null }?.let { return it }
        }
    }
}
