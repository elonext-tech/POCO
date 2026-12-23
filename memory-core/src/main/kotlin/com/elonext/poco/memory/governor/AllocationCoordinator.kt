package com.elonext.poco.memory.governor

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryLimits
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.TaskClass
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable

@Serializable
public data class HeldReservation(val owner: String, val kind: MemoryKind, val task: TaskClass, val bytes: Long, val ageMs: Long, val committed: Boolean)

/** Comando local de até este tamanho é sempre atendido, fora do orçamento. */
public const val LOCAL_COMMAND_MAX_BYTES: Long = 4L shl 20

/**
 * Reservas do processo, em um só lugar. Conceder e devolver são atômicos; a espera tem prazo, teto e ordem por classe e
 * chegada. Um pedido grande que não cabe não segura os menores para sempre: depois de [MAX_PASSES] ultrapassagens, é a vez dele.
 */
public class AllocationCoordinator internal constructor(
    private val limits: () -> MemoryLimits,
    private val clock: EngineClock,
    private val maxQueue: Int,
    /** Instante da leitura que originou `freeBytes`: o que foi alocado depois dela ainda não aparece no disponível. */
    private val sampledAtNs: () -> Long,
    private val javaFreeBytes: () -> Long?,
) : MemoryBroker, AutoCloseable {
    public constructor(limits: () -> MemoryLimits, clock: EngineClock, maxQueue: Int = 32) : this(limits, clock, maxQueue, { Long.MAX_VALUE }, { null })

    private val lock = Any()
    private val held = LinkedHashSet<HeldLease>()
    private val waiting = ArrayList<Waiter>()
    private var sequence = 0L
    private var closed = false
    /** Memória que o Neural Engine guarda por conta própria, entre um pedido e outro. */
    private var hostedBytes = 0L
    private var bridged = false
    /** Quanto as sessões cresceram desde [grownAtNs]: a leitura anterior a isso ainda mostra essa memória como livre. */
    private var grown = 0L
    /** Já admitido, com a sessão ainda por abrir: até [pledgeUntilNs], um valor menor do Neural Engine não apaga isto. */
    private var pledge = 0L
    private var pledgeUntilNs = 0L
    private var grownAtNs = Long.MIN_VALUE
    @Volatile private var total = 0L

    init { require(maxQueue in 1..1_024) { "maxQueue=$maxQueue" } }

    /** Tudo o que está reservado agora, sem contar duas vezes a mesma memória. */
    public val heldBytes: Long get() = total
    public val queued: Int get() = synchronized(lock) { waiting.size }

    public fun held(): List<HeldReservation> = synchronized(lock) {
        val now = clock.monotonicNs()
        held.map { HeldReservation(it.request.owner, it.request.kind, it.request.task, it.bytes, (now - it.sinceNs) / 1_000_000, it.committedNs != null) }
    }

    override fun tryReserve(request: MemoryRequest): MemoryGrant = reserveNow(request, hosted = false)

    /** Pedido vindo do hospedeiro: a sessão que ele usa pode já estar contada em [hostedHeld]. */
    internal fun reserveNow(request: MemoryRequest, hosted: Boolean): MemoryGrant = synchronized(lock) {
        grant(request, hosted, waiting).also { if (it is HeldLease && request.bytes > 0) passed(request) }
    }

    /** Quanto o Neural Engine informa ter em sessões; null quando ele deixa de ser acompanhado. */
    internal fun hostedHeld(bytes: Long?) {
        synchronized(lock) {
            bridged = bytes != null
            val now = bytes?.coerceAtLeast(0) ?: 0
            if (bytes == null || now >= pledge || clock.monotonicNs() >= pledgeUntilNs) pledge = 0
            sessions(maxOf(now, pledge))
            recount()
        }
        pump()
    }

    /** O hospedeiro recusou depois da conferência: nenhuma sessão vai abrir. */
    internal fun hostRefused(): Unit = synchronized(lock) { pledge = 0 }

    private fun sessions(now: Long) {
        if (seen(sampledAtNs())) grown = 0
        grown = (grown + now - hostedBytes).coerceAtLeast(0)
        if (now > hostedBytes) grownAtNs = clock.monotonicNs()
        hostedBytes = now
    }

    /** A sessão é registrada antes de carregar: só uma leitura bem posterior já mostra a memória dela como usada. */
    private fun seen(sampledNs: Long) = grownAtNs == Long.MIN_VALUE || sampledNs == Long.MAX_VALUE || sampledNs - grownAtNs >= SETTLE_NS

    override suspend fun reserve(request: MemoryRequest, timeoutMs: Long): MemoryGrant {
        require(timeoutMs >= 0) { "timeoutMs=$timeoutMs" }
        val waiter = Waiter(request)
        var evicted: Waiter? = null
        val first: MemoryGrant = synchronized(lock) {
            val now = grant(request, false, waiting)
            when {
                now is MemoryGrant.Lease -> { passed(request); return now }
                timeoutMs == 0L || (now as MemoryGrant.Refused).reason == RefusalReason.CLOSED -> return now
                waiting.size >= maxQueue && waiting.last().request.task <= request.task -> return full()
                else -> {
                    // Fila cheia não barra quem é mais urgente: sai o último da classe menos importante.
                    if (waiting.size >= maxQueue) evicted = waiting.removeAt(waiting.lastIndex)
                    waiter.sequence = sequence++
                    waiting += waiter
                    waiting.sortWith(ORDER)
                    now
                }
            }
        }
        var delivered = false
        try {
            evicted?.ready?.complete(full())
            val end = withTimeoutOrNull(timeoutMs) { waiter.ready.await() }
            // A concessão pode ter chegado junto com o fim do prazo: nesse caso ela vale.
            val lease = synchronized(lock) { waiter.lease.also { if (it == null) waiting -= waiter } }
            if (lease != null) { delivered = true; return lease }
            if (end != null) return end
            return MemoryGrant.Refused(RefusalReason.TIMEOUT, "Espera de $timeoutMs ms esgotada: ${(first as MemoryGrant.Refused).detail}")
        } finally {
            if (!delivered) abandon(waiter)
        }
    }

    private fun full() = MemoryGrant.Refused(RefusalReason.QUEUE_FULL, "Fila de $maxQueue pedidos cheia")

    /** Memória da IA que já saiu do disponível, para separar as quedas causadas por ela das do aparelho. */
    internal fun committedBytes(): Long = synchronized(lock) { hostedBytes + held.sumOf { if (it.hosted || it.committedNs == null) 0L else it.bytes } }

    /** Chamar quando os limites mudarem: a fila não consulta nada sozinha. */
    public fun limitsChanged(): Unit = pump()

    /** Recusa quem espera e os pedidos novos. O que já foi concedido continua contado até ser devolvido. */
    override fun close() {
        val dropped = synchronized(lock) { closed = true; waiting.toList().also { waiting.clear() } }
        dropped.forEach { it.ready.complete(MemoryGrant.Refused(RefusalReason.CLOSED, CLOSED)) }
    }

    private fun grant(request: MemoryRequest, hosted: Boolean, ahead: List<Waiter>): MemoryGrant {
        if (closed) return MemoryGrant.Refused(RefusalReason.CLOSED, CLOSED)
        val free = local(request)
        if (!free) refusal(request, hosted, limits(), ahead)?.let { return it }
        return HeldLease(request, hosted, free).also { held += it; recount() }
    }

    /** Um punhado de comandos leves ao mesmo tempo; além disso, valem as regras comuns. */
    private fun local(request: MemoryRequest) = quick(request) && held.count { it.free } < MAX_LOCAL

    private fun refusal(request: MemoryRequest, hosted: Boolean, limits: MemoryLimits, ahead: List<Waiter>): MemoryGrant.Refused? {
        fun no(reason: RefusalReason, detail: String) = MemoryGrant.Refused(reason, detail)
        if (request.task !in limits.tasks) return no(RefusalReason.TASK_SUSPENDED, "${request.task} suspensa no nível ${limits.level}")
        if (request.heavy && held.count { it.request.heavy } >= limits.maxHeavy) return no(RefusalReason.LEVEL, "Limite de ${limits.maxHeavy} modelos pesados no nível ${limits.level}")
        // Pedido hospedado: só pesa o que passar do que o Neural Engine já guarda.
        val adds = if (hosted) maxOf(hostedBytes, hostedLeases() + request.bytes) - maxOf(hostedBytes, hostedLeases()) else request.bytes
        if (adds > limits.budgetBytes - total) return no(RefusalReason.OVER_BUDGET, "$adds bytes pedidos, ${(limits.budgetBytes - total).coerceAtLeast(0)} livres no orçamento")
        limits.freeBytes?.let { free ->
            val sampled = sampledAtNs()
            fun unseen(ofHost: Boolean) = held.sumOf { if (it.hosted != ofHost || it.free || it.committedNs?.let { at -> at <= sampled } == true) 0L else it.bytes }
            // A sessão aberta e a admissão que a pediu são a mesma memória.
            val unseen = unseen(false) + maxOf(unseen(true), if (seen(sampled)) 0 else grown)
            if (adds > free - unseen) return no(RefusalReason.NO_FREE_MEMORY, "$adds bytes pedidos, ${(free - unseen).coerceAtLeast(0)} livres no aparelho")
        }
        if (request.kind == MemoryKind.JAVA_HEAP) javaFreeBytes()?.let { free ->
            if (request.bytes > free) return no(RefusalReason.NO_FREE_MEMORY, "${request.bytes} bytes pedidos, $free livres no heap Java")
        }
        return no(RefusalReason.LEVEL, AHEAD).takeIf {
            ahead.any { it.passes >= MAX_PASSES && it.request.task <= request.task && lacksOnlyRoom(it.request, limits) }
        }
    }

    /** Só segura a fila quem passaria a caber com a devolução do que está reservado. */
    private fun lacksOnlyRoom(request: MemoryRequest, limits: MemoryLimits) = request.task in limits.tasks && request.bytes <= limits.budgetBytes &&
        !(request.heavy && held.count { it.request.heavy } >= limits.maxHeavy) &&
        !(request.kind == MemoryKind.JAVA_HEAP && javaFreeBytes()?.let { request.bytes > it } == true)

    private fun passed(request: MemoryRequest) { waiting.forEach { if (it.request.task <= request.task) it.passes++ } }

    private fun hostedLeases() = held.sumOf { if (it.hosted) it.bytes else 0L }

    private fun recount() {
        total = held.sumOf { if (it.hosted || it.free) 0L else it.bytes } + maxOf(hostedBytes, hostedLeases())
    }

    /** Memória reservada fora do Neural Engine: o orçamento dele é o que sobra. */
    internal fun heldOutsideHost(): Long = synchronized(lock) { total - maxOf(hostedBytes, hostedLeases()) }

    private fun pump() {
        val ready = synchronized(lock) {
            val granted = ArrayList<Waiter>()
            val ahead = ArrayList<Waiter>()
            for (waiter in waiting) {
                val lease = grant(waiter.request, false, ahead) as? HeldLease
                if (lease == null) ahead += waiter else {
                    waiter.lease = lease
                    granted += waiter
                    ahead.forEach { it.passes++ }
                }
            }
            waiting -= granted.toSet()
            granted
        }
        // Fora da trava: retomar uma corrotina pode executar código de quem pediu.
        ready.forEach { it.ready.complete(it.lease!!) }
    }

    private fun abandon(waiter: Waiter) {
        val lease = synchronized(lock) { waiting -= waiter; waiter.lease }
        if (lease != null) lease.close() else pump()
    }

    private inner class HeldLease(override val request: MemoryRequest, val hosted: Boolean, val free: Boolean) : MemoryGrant.Lease {
        val sinceNs = clock.monotonicNs()
        var committedNs: Long? = null
        private var size = request.bytes
        private var open = true

        override val bytes: Long get() = synchronized(lock) { if (open) size else 0 }

        override fun shrink(toBytes: Long) {
            synchronized(lock) {
                if (!open) return
                require(toBytes in 0..size) { "A reserva só diminui: $size para $toBytes" }
                size = toBytes
                recount()
            }
            pump()
        }

        override fun commit(): Unit = synchronized(lock) { if (open && committedNs == null) committedNs = clock.monotonicNs() }

        override fun close() {
            synchronized(lock) {
                if (!open) return
                // A sessão continua aberta depois do pedido: segue contada até o Neural Engine informar de novo.
                if (hosted && bridged) {
                    val now = maxOf(hostedBytes, hostedLeases())
                    if (now > hostedBytes) { pledge = now; pledgeUntilNs = clock.monotonicNs() + PLEDGE_NS }
                    sessions(now)
                }
                open = false
                held -= this
                recount()
            }
            pump()
        }
    }

    private class Waiter(val request: MemoryRequest) {
        val ready = CompletableDeferred<MemoryGrant>()
        var sequence = 0L
        var passes = 0
        var lease: HeldLease? = null
    }

    /** Voz essencial não conta como pesada: continua possível em nível elevado. */

    internal companion object {
        /** Modelo e cache ficam guardados depois do comando: nunca são gratuitos. */
        private val LASTING = setOf(MemoryKind.MODEL, MemoryKind.KV_CACHE, MemoryKind.CACHE)
        fun quick(request: MemoryRequest) = request.task == TaskClass.LOCAL_COMMAND && request.bytes <= LOCAL_COMMAND_MAX_BYTES && request.kind !in LASTING

        const val MAX_LOCAL = 8
        const val SETTLE_NS = 2_000_000_000L
        const val PLEDGE_NS = 10_000_000_000L
        const val MAX_PASSES = 8
        const val CLOSED = "Smart RAM encerrado"
        private val ORDER = compareBy<Waiter>({ it.request.task }, { it.sequence })
        const val AHEAD = "Há pedido na frente"
    }
}

/** Modelo de tarefa abaixo de voz: é o que os níveis altos e o jogo suspendem. */
internal val MemoryRequest.heavy: Boolean get() = kind == MemoryKind.MODEL && task > TaskClass.VOICE
