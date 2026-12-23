package com.elonext.poco.core.fallback

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.EngineError
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.Outcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

/**
 * Interrompe tentativas depois de [failureThreshold] falhas seguidas. Após [cooldownMs] libera uma
 * única tentativa de teste. Depois de [maxTrips] aberturas o circuito fica aberto até o fim da sessão:
 * não há laço infinito de recuperação.
 */
public class CircuitBreaker(
    private val clock: EngineClock = EngineClock.System,
    private val failureThreshold: Int = 2,
    private val cooldownMs: Long = 30_000,
    private val maxTrips: Int = 3,
) {
    public enum class State { CLOSED, OPEN, HALF_OPEN, DISABLED }

    private var failures = 0
    private var trips = 0
    private var openedAtNs = 0L
    private var probing = false

    init { require(failureThreshold > 0 && cooldownMs >= 0 && maxTrips > 0) }

    @get:Synchronized
    public var state: State = State.CLOSED
        get() {
            if (field == State.OPEN && clock.monotonicNs() - openedAtNs >= cooldownMs * 1_000_000) field = State.HALF_OPEN
            return field
        }
        private set

    /** Reserva o direito de tentar. Em HALF_OPEN só um chamador recebe true. */
    @Synchronized
    public fun tryAcquire(): Boolean = when (state) {
        State.CLOSED -> true
        State.HALF_OPEN -> if (probing) false else { probing = true; true }
        State.OPEN, State.DISABLED -> false
    }

    @Synchronized
    public fun success() {
        if (state == State.DISABLED) return
        failures = 0
        probing = false
        state = State.CLOSED
    }

    @Synchronized
    public fun failure() {
        // Falhas de chamadas que já estavam em curso quando o circuito abriu pertencem à mesma ocorrência.
        if (state == State.DISABLED || state == State.OPEN) return
        val wasProbe = probing
        probing = false
        failures++
        if (wasProbe || failures >= failureThreshold) {
            trips++
            failures = 0
            openedAtNs = clock.monotonicNs()
            state = if (trips >= maxTrips) State.DISABLED else State.OPEN
        }
    }

    /** Devolve a reserva sem contar como falha (cancelamento pelo chamador). */
    @Synchronized
    public fun release() { probing = false }

    @Synchronized
    public fun disable() { state = State.DISABLED }

    /** Volta ao início depois de uma nova comprovação pedida pelo usuário. */
    @Synchronized
    public fun reset() { failures = 0; trips = 0; probing = false; state = State.CLOSED }
}

/** Componente operando em modo degradado, com a causa. */
@Serializable
public data class Degradation(val component: String, val error: EngineError, val fallback: String)

/**
 * Executa trabalho bloqueante com tempo limite, tentativas limitadas e erros tipados.
 * O trabalho preso em código nativo não pode ser interrompido; ele é abandonado e o chamador segue.
 */
public class SafeRunner(
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxAttempts: Int = 1,
) {
    init { require(maxAttempts in 1..5) { "maxAttempts=$maxAttempts" } }

    public suspend fun <T> run(code: ErrorCode, timeoutMs: Long, fallback: (() -> T)? = null, block: () -> T): Outcome<T> {
        require(timeoutMs > 0) { "timeoutMs=$timeoutMs" }
        var error = EngineError(code)
        for (attempt in 1..maxAttempts) {
            when (val result = attempt(code, timeoutMs, block)) {
                is Outcome.Ok -> return result
                is Outcome.Degraded -> return result
                is Outcome.Failed -> error = result.error
            }
            // Repetir após falta de memória ou travamento só agravaria o problema.
            if (error.code == ErrorCode.MEMORY_EXHAUSTED || error.code == ErrorCode.TIMEOUT) break
        }
        return if (fallback == null) Outcome.Failed(error) else Outcome.Degraded(fallback(), error)
    }

    private suspend fun <T> attempt(code: ErrorCode, timeoutMs: Long, block: () -> T): Outcome<T> {
        // Escopo próprio: um bloco preso não segura o escopo do chamador.
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val job = scope.async {
            try {
                capture(code, block)
            } catch (e: CancellationException) {
                // Lançada pelo próprio provider: é falha dele. O cancelamento do chamador se propaga pelo await.
                ensureActive()
                Outcome.Failed(EngineError.of(code, e))
            }
        }
        try {
            return withTimeoutOrNull(timeoutMs) { job.await() }
                ?: Outcome.Failed(EngineError(ErrorCode.TIMEOUT, "${code.component.id} acima de $timeoutMs ms"))
        } finally {
            job.cancel()
        }
    }

    public companion object {
        /** Converte qualquer falha recuperável em erro tipado. Cancelamento sempre se propaga. */
        public inline fun <T> capture(code: ErrorCode, block: () -> T): Outcome<T> = try {
            Outcome.Ok(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: OutOfMemoryError) {
            Outcome.Failed(EngineError.of(ErrorCode.MEMORY_EXHAUSTED, e))
        } catch (e: LinkageError) { // inclui UnsatisfiedLinkError e NoSuchMethodError
            Outcome.Failed(EngineError.of(if (e is UnsatisfiedLinkError) ErrorCode.NATIVE_LIBRARY_UNAVAILABLE else ErrorCode.ANDROID_API_MISSING, e))
        } catch (e: Throwable) { // inclui StackOverflowError de um provider
            Outcome.Failed(EngineError.of(if (e is SecurityException) ErrorCode.PERMISSION_DENIED else code, e))
        }
    }
}
