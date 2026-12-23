package com.elonext.poco.thermal.governor

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.thermal.contracts.ResourceGrant
import com.elonext.poco.thermal.contracts.ResourceRequest
import com.elonext.poco.thermal.contracts.ThermalLimits
import com.elonext.poco.thermal.contracts.ThermalResource
import com.elonext.poco.thermal.contracts.ThermalRisk
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Divide modelo, câmera, GPU, NPU, CPU intensiva e agentes entre as frentes. Um pedido recebe tudo ou nada, por isso dois pedidos
 * não se travam. A espera segue prioridade e ordem de chegada. Um limite menor não toma o que já foi concedido, só barra novos.
 *
 * CRITICAL sem recurso pesado não depende de vaga de agente nem do nível; só espera a câmera se ela estiver ocupada.
 */
public class ResourceCoordinator(limits: () -> ThermalLimits) {
    private val gate = LimitsGate(limits)

    // Os três campos abaixo só são usados dentro de gate.
    private val held = mutableSetOf<HeldLease>()
    private val waiting = mutableListOf<Waiter>()
    private var sequence = 0L

    public fun tryAcquire(r: ResourceRequest): ResourceGrant = gate.decide { limits -> grant(r, limits, waiting) }

    /** Espera até [timeoutMs]. Quem recebe a concessão deve fechá-la; [use] faz isso sozinho. */
    public suspend fun acquire(r: ResourceRequest, timeoutMs: Long): ResourceGrant {
        if (timeoutMs <= 0) return tryAcquire(r)
        val waiter = Waiter(r)
        val first = gate.decide { limits ->
            grant(r, limits, waiting).also {
                if (it is ResourceGrant.Refused) {
                    waiter.sequence = sequence++
                    waiting += waiter
                    waiting.sortWith(ORDER)
                }
            }
        }
        if (first !is ResourceGrant.Refused) return first
        var delivered = false
        try {
            withTimeoutOrNull(timeoutMs) { waiter.ready.await() }
            // A concessão pode ter chegado junto com o fim do prazo: nesse caso ela vale.
            val lease = gate.locked { waiter.lease.also { if (it == null) waiting -= waiter } }
            if (lease != null) {
                delivered = true
                return lease
            }
            return ResourceGrant.Refused("Tempo de espera esgotado: ${first.reason}")
        } finally {
            if (!delivered) abandon(waiter)
        }
    }

    /** Executa [block] com os recursos e os devolve em sucesso, erro ou cancelamento. null = não concedido. */
    public suspend fun <T> use(r: ResourceRequest, timeoutMs: Long, block: suspend () -> T): T? {
        val lease = acquire(r, timeoutMs) as? ResourceGrant.Lease ?: return null
        try {
            return block()
        } finally {
            lease.close()
        }
    }

    /** Recursos em uso agora; os livres não aparecem. */
    public fun inUse(): Map<ThermalResource, Int> = gate.locked { usage() }

    /** Chamar sempre que os limites mudarem, inclusive por prazo vencido: a espera não consulta nada sozinha. */
    public fun limitsChanged() {
        gate.changed()
        pump()
    }

    private fun usage(): Map<ThermalResource, Int> = held.flatMap { it.request.resources }.groupingBy { it }.eachCount()

    private fun grant(request: ResourceRequest, limits: ThermalLimits, ahead: List<Waiter>): ResourceGrant {
        val reason = levelBlock(request, limits) ?: occupancyBlock(request, limits) ?: queueBlock(request, limits, ahead)
        return if (reason != null) ResourceGrant.Refused(reason) else HeldLease(request).also { held += it }
    }

    /** Motivos que só mudam com o nível. */
    private fun levelBlock(request: ResourceRequest, limits: ThermalLimits): String? = when {
        request.priority !in limits.priorities -> "Prioridade ${request.priority} suspensa no nível ${limits.risk}"
        request.heavy && limits.maxHeavy == 0 -> "Trabalho pesado suspenso no nível ${limits.risk}"
        ThermalResource.GPU in request.resources && !limits.gpuAllowed -> "GPU suspensa"
        ThermalResource.NPU in request.resources && !limits.npuAllowed -> "NPU suspensa"
        !combinationAllowed(request.resources, limits) -> "Combinação de recursos não permitida no nível ${limits.risk}"
        else -> null
    }

    /** Motivos que mudam quando alguém devolve um recurso. */
    private fun occupancyBlock(request: ResourceRequest, limits: ThermalLimits): String? {
        val usage = usage()
        val full = request.resources.firstOrNull { !(it == ThermalResource.AGENT && request.free) && (usage[it] ?: 0) >= capacity(it, limits) }
        return when {
            full != null -> "$full em uso"
            request.heavy && held.count { it.request.heavy } >= limits.maxHeavy -> "Limite de ${limits.maxHeavy} trabalhos pesados"
            combinationBlocked(request, usage.keys, limits) ->
                "Combinação de recursos não permitida no nível ${limits.risk}"
            else -> null
        }
    }

    /** Quem espera há mais tempo ou com mais prioridade não perde a vez, exceto se o próprio nível o impede. */
    private fun queueBlock(request: ResourceRequest, limits: ThermalLimits, ahead: List<Waiter>): String? =
        "Há pedido na frente".takeIf {
            ahead.any { it.request.priority <= request.priority && levelBlock(it.request, limits) == null && conflicts(it.request, request, limits) }
        }

    private fun conflicts(first: ResourceRequest, second: ResourceRequest, limits: ThermalLimits): Boolean {
        val shared = (first.resources intersect second.resources).let { if (second.free) it - ThermalResource.AGENT else it }
        return shared.isNotEmpty() || (first.heavy && second.heavy) || combinationBlocked(second, first.resources, limits)
    }

    private fun capacity(resource: ThermalResource, limits: ThermalLimits): Int = when (resource) {
        ThermalResource.CPU_HEAVY -> limits.maxHeavy
        ThermalResource.AGENT -> limits.maxConcurrency
        ThermalResource.GPU, ThermalResource.NPU, ThermalResource.CAMERA, ThermalResource.MODEL -> 1
    }

    private fun combinationAllowed(resources: Set<ThermalResource>, limits: ThermalLimits): Boolean =
        limits.risk.severity <= ThermalRisk.ATTENTION.severity || COMBINATIONS.none(resources::containsAll)

    /** Só barra quem faz parte da combinação; o pedido livre nunca é barrado por ela. */
    private fun combinationBlocked(request: ResourceRequest, others: Set<ThermalResource>, limits: ThermalLimits): Boolean =
        limits.risk.severity > ThermalRisk.ATTENTION.severity && !request.free &&
            COMBINATIONS.any { (others + request.resources).containsAll(it) && it.any(request.resources::contains) }

    private fun pump() {
        val granted = gate.decide { limits ->
            val ready = mutableListOf<Waiter>()
            val ahead = mutableListOf<Waiter>()
            for (waiter in waiting) {
                val lease = grant(waiter.request, limits, ahead) as? HeldLease
                if (lease == null) ahead += waiter else {
                    waiter.lease = lease
                    ready += waiter
                }
            }
            waiting -= ready.toSet()
            ready
        }
        // Fora da trava: retomar uma corrotina pode executar código de quem pediu.
        granted.forEach { it.ready.complete(Unit) }
    }

    private fun abandon(waiter: Waiter) {
        val lease = gate.locked {
            waiting -= waiter
            waiter.lease
        }
        if (lease != null) lease.close() else pump()
    }

    private inner class HeldLease(val request: ResourceRequest) : ResourceGrant.Lease {
        private val closed = AtomicBoolean()

        override fun close() {
            if (!closed.compareAndSet(false, true)) return
            gate.locked { held -= this }
            pump()
        }
    }

    private inner class Waiter(val request: ResourceRequest) {
        val ready = CompletableDeferred<Unit>()
        var sequence = 0L
        var lease: HeldLease? = null
    }

    private val ResourceRequest.heavy: Boolean get() = resources.any { it in HEAVY }
    private val ResourceRequest.free: Boolean get() = priority == WorkPriority.CRITICAL && !heavy

    private companion object {
        val HEAVY = setOf(ThermalResource.CPU_HEAVY, ThermalResource.GPU, ThermalResource.NPU, ThermalResource.MODEL)
        val COMBINATIONS = listOf(
            setOf(ThermalResource.GPU, ThermalResource.NPU),
            setOf(ThermalResource.CAMERA, ThermalResource.GPU, ThermalResource.MODEL),
        )
        val ORDER = compareBy<ResourceCoordinator.Waiter>({ it.request.priority }, { it.sequence })
    }
}
