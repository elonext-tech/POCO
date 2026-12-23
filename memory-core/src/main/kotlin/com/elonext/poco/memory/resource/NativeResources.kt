package com.elonext.poco.memory.resource

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.TaskClass
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** O coordenador recusou a reserva; nada foi criado. */
public class MemoryRefusedException(public val grant: MemoryGrant.Refused) : RuntimeException("${grant.reason}: ${grant.detail}")

/** Recurso ainda aberto. Em operação normal é só um inventário; depois de encerrar o dono, é vazamento. */
public data class LeakReport(val owner: String, val bytes: Long, val ageMs: Long, val inUse: Boolean)

public data class DestroyFailure(val owner: String, val bytes: Long, val detail: String)

/**
 * Dono único dos recursos C++, JNI e buffers nativos. Cada um é destruído exatamente uma vez, em qualquer caminho de saída.
 * Nada depende do coletor de lixo: um recurso esquecido continua em [leaks] e sai em [close].
 */
public class NativeResources(
    private val broker: MemoryBroker,
    private val maxTracked: Int = 256,
    private val clock: EngineClock = EngineClock.System,
    private val timeoutMs: Long = 5_000,
) : AutoCloseable {
    private val lock = Any()
    private val tracked = LinkedHashSet<NativeHandle<*>>()
    private val failed = ArrayDeque<DestroyFailure>()
    private var opening = 0
    private var closed = false

    init { require(maxTracked > 0 && timeoutMs >= 0) { "Limites inválidos" } }

    /** Destruições que lançaram, as mais recentes. Não são repetidas: chamar free duas vezes é pior do que vazar. */
    public val failures: List<DestroyFailure> get() = synchronized(lock) { failed.toList() }

    /**
     * Reserva, cria e passa a controlar o recurso. Lança [MemoryRefusedException] sem reserva e repassa a falha de [create],
     * que deve desfazer o que criou pela metade.
     */
    public suspend fun <R> open(owner: String, bytes: Long, task: TaskClass, create: () -> R, destroy: (R) -> Unit): NativeHandle<R> {
        val request = MemoryRequest(owner, bytes, task, MemoryKind.NATIVE)
        synchronized(lock) {
            check(!closed) { "Recursos nativos encerrados" }
            if (tracked.size + opening >= maxTracked) throw MemoryRefusedException(MemoryGrant.Refused(RefusalReason.QUEUE_FULL, "$maxTracked recursos nativos abertos"))
            opening++
        }
        var handle: NativeHandle<R>? = null
        var grant: MemoryGrant.Lease? = null
        try {
            when (val answer = broker.reserve(request, timeoutMs)) {
                is MemoryGrant.Refused -> throw MemoryRefusedException(answer)
                is MemoryGrant.Lease -> grant = answer
            }
            currentCoroutineContext().ensureActive()
            val made = NativeHandle(this, owner, bytes, clock.monotonicNs(), create(), destroy, grant)
            handle = made
            grant.commit()
            currentCoroutineContext().ensureActive()
            synchronized(lock) {
                check(!closed) { "Recursos nativos encerrados durante a abertura" }
                tracked += made
            }
            return made
        } catch (e: Throwable) {
            // A partir da criação, quem devolve a reserva é o próprio recurso.
            if (handle != null) handle.close() else grant?.close()
            throw e
        } finally {
            synchronized(lock) { opening-- }
        }
    }

    internal fun ended(handle: NativeHandle<*>, failure: Throwable?) {
        synchronized(lock) {
            tracked -= handle
            if (failure != null) {
                if (failed.size == MAX_FAILURES) failed.removeFirst()
                failed.addLast(DestroyFailure(handle.owner, handle.bytes, failure.javaClass.simpleName))
            }
        }
    }

    internal fun ageMs(sinceNs: Long): Long = ((clock.monotonicNs() - sinceNs) / 1_000_000).coerceAtLeast(0)

    /** Tudo o que segue aberto há pelo menos [minAgeMs], do mais antigo ao mais novo. */
    public fun leaks(minAgeMs: Long = 0): List<LeakReport> =
        synchronized(lock) { tracked.toList() }.map { it.report() }.filter { it.ageMs >= minAgeMs }

    /** Fecha tudo; o que estiver em uso é destruído quando o último uso terminar. */
    override fun close() {
        val all = synchronized(lock) { closed = true; tracked.toList() }
        all.forEach { it.close() }
    }

    private companion object { const val MAX_FAILURES = 32 }
}

/** Recurso nativo com contagem de usos. */
public class NativeHandle<R> internal constructor(
    private val owners: NativeResources,
    public val owner: String,
    public val bytes: Long,
    private val sinceNs: Long,
    private val resource: R,
    private val destroy: (R) -> Unit,
    private val grant: MemoryGrant.Lease,
) : AutoCloseable {
    private var uses = 0
    private var closing = false

    public val isClosed: Boolean get() = synchronized(this) { closing }

    /**
     * Protege o recurso durante [block]. Diferente do use da biblioteca padrão, não fecha ao terminar. O recurso não pode
     * escapar do bloco. Lança [IllegalStateException] depois do fechamento.
     */
    public fun <T> use(block: (R) -> T): T {
        synchronized(this) {
            check(!closing) { "$owner: recurso nativo usado depois do fechamento" }
            uses++
        }
        try {
            return block(resource)
        } finally {
            if (synchronized(this) { --uses == 0 && closing }) end()
        }
    }

    /** Recusa novos usos já; a destruição espera os usos em curso. Repetir não tem efeito. */
    override fun close() {
        val now = synchronized(this) {
            if (closing) return
            closing = true
            uses == 0
        }
        if (now) end()
    }

    /** Alcançado uma única vez: por quem fecha sem usos ou pelo último uso depois do fechamento. */
    private fun end() {
        var failure: Throwable? = null
        try {
            destroy(resource)
        } catch (e: Throwable) {
            failure = e
        }
        try {
            grant.close()
        } finally {
            owners.ended(this, failure)
        }
    }

    internal fun report() = LeakReport(owner, bytes, owners.ageMs(sinceNs), synchronized(this) { uses > 0 })
}

/**
 * Lugar para um único recurso, por exemplo o modelo ativo em um backend. A troca fecha o anterior antes de reservar o novo.
 * Se o anterior ainda estiver em uso, os dois existem até esse uso terminar, e as duas reservas contam no orçamento. Se o novo
 * falhar, o lugar fica vazio.
 */
public class NativeSlot<R>(private val resources: NativeResources) : AutoCloseable {
    private val replacing = Mutex()
    private val lock = Any()
    private var current: NativeHandle<R>? = null
    private var closed = false

    public val handle: NativeHandle<R>? get() = synchronized(lock) { current }

    public suspend fun replace(owner: String, bytes: Long, task: TaskClass, create: () -> R, destroy: (R) -> Unit): NativeHandle<R> = replacing.withLock {
        take { check(!closed) { "Lugar já encerrado" } }?.close()
        val next = resources.open(owner, bytes, task, create, destroy)
        val late = synchronized(lock) {
            if (!closed) current = next
            closed
        }
        if (late) {
            next.close()
            error("Lugar encerrado durante a troca")
        }
        next
    }

    private inline fun take(before: () -> Unit): NativeHandle<R>? = synchronized(lock) {
        before()
        current.also { current = null }
    }

    override fun close() { take { closed = true }?.close() }
}
