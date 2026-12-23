package com.elonext.poco.core.runtime

import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.EngineError
import com.elonext.poco.core.contracts.EngineProvider
import com.elonext.poco.core.contracts.ErrorCode
import com.elonext.poco.core.contracts.Outcome
import com.elonext.poco.core.fallback.CircuitBreaker
import com.elonext.poco.core.fallback.SafeRunner
import com.elonext.poco.core.policy.ResourcePolicy
import kotlinx.serialization.Serializable

@Serializable
public enum class Backend { CPU_BASIC, CPU_OPTIMIZED, GPU, NPU_QUALCOMM, NPU_MEDIATEK, EXTERNAL }

/** Identificador estável da operação; a compatibilidade é avaliada por operação, não por backend. */
@Serializable
public data class Operation(
    val id: String,
    val memoryMb: Int = 1,
    /** ABIs em que a operação existe; vazio = qualquer uma. */
    val abis: Set<String> = emptySet(),
    /** O processamento externo exige autorização explícita do chamador. */
    val allowExternal: Boolean = false,
) {
    public companion object {
        /** Produto escalar int8 de 64 elementos usado como operação de diagnóstico. */
        public val DOT_I8: Operation = Operation("dot-i8")
    }
}

/** Entrada e saída da operação de diagnóstico; pilares futuros definem os próprios tipos. */
public interface RuntimeProvider : EngineProvider {
    public val backend: Backend
    public fun supports(operation: Operation): Boolean

    /** Lança em caso de falha; o chamador aplica tempo limite, circuito e alternativa. */
    public fun dotI8(a: ByteArray, b: ByteArray): Int
}

public object RuntimeCapabilities {
    /** Capacidade que comprova uma operação em um backend, ex.: runtime.gpu.dot-i8. */
    public fun id(backend: Backend, operation: Operation): String =
        "runtime.${backend.name.lowercase().replace('_', '-')}.${operation.id}"
}

@Serializable
public data class Rejection(val backend: Backend, val reason: String)

@Serializable
public data class Selection(
    /** Ordem de tentativa; vazio quando nada é compatível. */
    val order: List<Backend>,
    val rejected: List<Rejection>,
    val reason: String,
) {
    val selected: Backend? get() = order.firstOrNull()
}

public data class SelectionContext(
    val capabilities: CapabilitySnapshot,
    val policy: ResourcePolicy,
    val abi: String?,
    val availableMemoryMb: Long?,
    /** Mediana medida neste aparelho, em ns, por backend. Só entra aqui o que foi medido de fato. */
    val measuredMedianNs: Map<Backend, Long> = emptyMap(),
)

/** Função pura: as mesmas entradas produzem sempre a mesma ordem. */
public object RuntimeSelector {
    internal const val DISABLED = "Desativado após falhas"

    public fun select(
        operation: Operation,
        providers: Collection<RuntimeProvider>,
        context: SelectionContext,
        available: (Backend) -> Boolean = { true },
    ): Selection {
        val offered = providers.associateBy { it.backend }
        val rejected = mutableListOf<Rejection>()
        val candidates = Backend.entries.filter { backend ->
            val reason = rejection(backend, offered[backend], operation, context, available)
            if (reason != null) rejected += Rejection(backend, reason)
            reason == null
        }
        val preference = context.policy.backendPreference
        fun rank(b: Backend) = preference.indexOf(b).takeIf { it >= 0 } ?: Int.MAX_VALUE
        // Medições só ordenam quando existem para todos os candidatos; dado parcial não vira vantagem.
        val measured = candidates.size > 1 && candidates.all { it in context.measuredMedianNs }
        val speed = compareBy<Backend>({ if (measured) context.measuredMedianNs.getValue(it) else 0 }, ::rank)
        // Processamento fora do aparelho é sempre a última opção, mesmo que seja mais rápido.
        val order = candidates.sortedWith(compareBy<Backend> { it == Backend.EXTERNAL }.then(speed))
        val reason = when {
            order.isEmpty() -> "Nenhum backend compatível"
            measured -> "Menor mediana medida neste aparelho"
            else -> "Preferência da política ${context.policy.profile}"
        }
        return Selection(order, rejected, reason)
    }

    private fun rejection(
        backend: Backend,
        provider: RuntimeProvider?,
        operation: Operation,
        context: SelectionContext,
        available: (Backend) -> Boolean,
    ): String? = when {
        provider == null -> "Sem provider instalado"
        !provider.supports(operation) -> "Operação não suportada"
        backend !in context.policy.backendPreference && !(backend == Backend.EXTERNAL && operation.allowExternal) -> "Fora da política atual"
        operation.abis.isNotEmpty() && context.abi !in operation.abis -> "ABI ${context.abi} incompatível"
        context.availableMemoryMb != null && operation.memoryMb > context.availableMemoryMb -> "Memória disponível insuficiente"
        operation.memoryMb > context.policy.memoryBudgetMb -> "Acima do orçamento de memória"
        // A rotina básica é Kotlin puro e dispensa comprovação; todo o resto precisa dela.
        backend != Backend.CPU_BASIC && !context.capabilities.verified(RuntimeCapabilities.id(backend, operation)) ->
            "Operação ainda não comprovada neste backend"
        !available(backend) -> DISABLED
        else -> null
    }
}

/** Resultado com a trilha de tentativas. */
public data class Execution(val value: Int, val backend: Backend, val failures: List<Pair<Backend, EngineError>>)

public class RuntimeExecutor(
    private val providers: List<RuntimeProvider>,
    private val runner: SafeRunner = SafeRunner(),
    clock: EngineClock = EngineClock.System,
) {
    init { require(providers.map { it.backend }.toSet().size == providers.size) { "Um provider por backend" } }

    private val breakers = Backend.entries.associateWith { CircuitBreaker(clock) }

    public fun breaker(backend: Backend): CircuitBreaker = breakers.getValue(backend)

    /** A rotina básica é a saída final da cadeia: nunca é desativada. */
    private fun usable(b: Backend) = b == Backend.CPU_BASIC ||
        breaker(b).state.let { it == CircuitBreaker.State.CLOSED || it == CircuitBreaker.State.HALF_OPEN }

    public fun select(operation: Operation, context: SelectionContext): Selection =
        RuntimeSelector.select(operation, providers, context) {
            usable(it)
        }

    /** Tenta cada backend no máximo uma vez, na ordem da seleção. */
    public suspend fun dotI8(a: ByteArray, b: ByteArray, context: SelectionContext, operation: Operation = Operation.DOT_I8): Outcome<Execution> {
        require(a.size == b.size) { "Vetores de tamanhos diferentes" }
        val failures = mutableListOf<Pair<Backend, EngineError>>()
        val selection = select(operation, context)
        selection.rejected.filter { it.reason == RuntimeSelector.DISABLED }.mapTo(failures) { it.backend to EngineError(ErrorCode.BACKEND_DISABLED, it.backend.name) }
        for (backend in selection.order) {
            val breaker = breaker(backend)
            if (backend != Backend.CPU_BASIC && !breaker.tryAcquire()) continue
            var settled = false
            try {
                val provider = providers.first { it.backend == backend }
                when (val r = runner.run(ErrorCode.BACKEND_FAILED, context.policy.operationTimeoutMs) { provider.dotI8(a, b) }) {
                    is Outcome.Ok -> {
                        breaker.success(); settled = true
                        val execution = Execution(r.value, backend, failures)
                        return failures.lastOrNull()?.let { Outcome.Degraded(execution, it.second) } ?: Outcome.Ok(execution)
                    }
                    is Outcome.Degraded -> error("sem fallback configurado")
                    is Outcome.Failed -> { breaker.failure(); settled = true; failures += backend to r.error }
                }
            } finally {
                if (!settled) breaker.release()
            }
        }
        return Outcome.Failed(failures.lastOrNull()?.second ?: EngineError(ErrorCode.BACKEND_NONE, operation.id))
    }
}

/** Rotina de referência: funciona em qualquer aparelho e define o resultado correto das demais. */
public object BasicCpuRuntime : RuntimeProvider {
    override val backend: Backend = Backend.CPU_BASIC
    override fun supports(operation: Operation): Boolean = operation.id == Operation.DOT_I8.id
    override fun dotI8(a: ByteArray, b: ByteArray): Int {
        require(a.size == b.size) { "Vetores de tamanhos diferentes" }
        var sum = 0
        for (i in a.indices) sum += a[i] * b[i]
        return sum
    }
}
