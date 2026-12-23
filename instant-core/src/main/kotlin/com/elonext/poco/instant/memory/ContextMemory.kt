package com.elonext.poco.instant.memory

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.InstalledApp

/** O último comando simples e as opções oferecidas, por pouco tempo e só em memória. Não é a memória pessoal do pilar 15. */
public class ContextMemory(private val validityMs: Long, private val clock: EngineClock = EngineClock.System) {
    private class Timed<T>(val value: T, val expiresNs: Long)

    private var command: Timed<Interpretation.Command>? = null
    private var app: Timed<InstalledApp>? = null
    private var options: Timed<List<InstalledApp>>? = null

    @Synchronized
    public fun remember(command: Interpretation.Command, app: InstalledApp?) {
        this.command = timed(command)
        if (app != null) this.app = timed(app)
        options = null
    }

    @Synchronized public fun offer(apps: List<InstalledApp>) { options = timed(apps) }

    @Synchronized public fun lastCommand(): Interpretation.Command? = command.valid()

    @Synchronized public fun lastApp(): InstalledApp? = app.valid()

    @Synchronized public fun options(): List<InstalledApp> = options.valid().orEmpty()

    @Synchronized public fun clear() { command = null; app = null; options = null }

    private fun <T> timed(value: T) = Timed(value, clock.monotonicNs() + validityMs * 1_000_000)
    private fun <T> Timed<T>?.valid(): T? = this?.takeIf { clock.monotonicNs() < it.expiresNs }?.value
}
