package com.elonext.poco.voice.governor

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.AgentOrchestratorHost
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.policy.VoiceMemoryPolicy
import com.elonext.poco.memory.policy.VoiceRole
import com.elonext.poco.voice.contracts.ModelGap
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelRole
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

public sealed interface ModelUse<out T> {
    public data class Done<T>(val value: T) : ModelUse<T>
    public data class Missing(val gap: ModelGap, val detail: String) : ModelUse<Nothing>
}

/**
 * Único lugar que carrega e solta modelos de voz. Cada uso pede vaga ao POCO Engine e memória ao Smart RAM antes de carregar, e só um
 * modelo pesado fica carregado quando o plano não permite dois. Dois reconhecedores nunca ficam juntos. Depois do uso o modelo espera [VoicePlan.keepWarmMs] e sai em
 * [expire]; [release] solta na hora tudo o que não estiver em uso.
 */
public class VoiceModels(private val host: AgentOrchestratorHost, private val memory: VoiceMemoryPolicy, private val clock: EngineClock = EngineClock.System) : AutoCloseable {
    private class Loaded(val model: VoiceModel, val threads: Int, val engine: AutoCloseable, val lease: MemoryGrant.Lease?) {
        var users = 0
        var idleSince = 0L
        var keepMs = 0L
        var doomed = false
        fun free() { try { engine.close() } finally { lease?.close() } }
    }

    private val lock = Any()
    private val loaded = HashMap<VoiceModelRole, Loaded>()
    /** Um carregamento por vez: dois modelos grandes nunca entram juntos por corrida. */
    private val loading = Mutex()
    private var closed = false
    private var releaseGeneration = 0L

    public val active: Set<VoiceModelRole> get() = synchronized(lock) { loaded.keys.toSet() }

    /** Memória já reservada por modelos de voz carregados. */
    public val heldBytes: Long get() = synchronized(lock) { loaded.values.sumOf { it.model.memoryBytes } }

    /**
     * Carrega se preciso, usa e devolve. Com [exclusive], os outros modelos pesados ociosos saem antes, e se um deles estiver em uso o
     * pedido é recusado em vez de somar os dois.
     */
    public suspend fun <E : AutoCloseable, T> use(model: VoiceModel, threads: Int, keepWarmMs: Long, exclusive: Boolean, load: () -> E, block: suspend (E) -> T): ModelUse<T> {
        val heavy = model.role == VoiceModelRole.CAREFUL_RECOGNIZER || model.role == VoiceModelRole.SYNTHESIZER
        // Entender um comando curto continua valendo sob calor ou pouca memória; a segunda etapa e a voz neural não.
        // A memória é reservada uma vez só, no Smart RAM, e vale enquanto o modelo estiver carregado, não só durante o uso.
        val slot = when (val admission = host.admit(WorkRequest("voice:${model.role}", if (heavy) WorkPriority.USER_VISIBLE else WorkPriority.CRITICAL, 0, heavy))) {
            is Admission.Refused -> return ModelUse.Missing(ModelGap.NOT_ADMITTED, admission.reason)
            is Admission.Granted -> admission
        }
        try {
            val held = when (val ready = ready(model, threads, exclusive, load)) {
                is ModelUse.Missing -> return ready
                is ModelUse.Done -> ready.value
            }
            try {
                @Suppress("UNCHECKED_CAST")
                return ModelUse.Done(block(held.engine as E))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                // Um motor que falhou não é reaproveitado no próximo pedido.
                synchronized(lock) { held.doomed = true }
                throw e
            } finally { giveBack(held, keepWarmMs) }
        } finally { slot.close() }
    }

    private suspend fun ready(model: VoiceModel, threads: Int, exclusive: Boolean, load: () -> AutoCloseable): ModelUse<Loaded> = loading.withLock {
        val out = ArrayList<Loaded>()
        val generation: Long
        val current = synchronized(lock) {
            if (closed) return ModelUse.Missing(ModelGap.NOT_ADMITTED, "Voz encerrada")
            generation = releaseGeneration
            val reusable = loaded[model.role]?.takeIf { it.model == model && it.threads == threads && !it.doomed }
            // A exclusividade vale também quando o modelo pedido já está em memória.
            loaded.values.filterTo(out) {
                it !== reusable && (ROLES[it.model.role] == ROLES[model.role] || exclusive && it.model.role in LARGE)
            }
            if (out.any { it.users > 0 }) return ModelUse.Missing(ModelGap.NOT_ADMITTED, "Outro modelo de voz está em uso")
            out.forEach { loaded -= it.model.role }
            reusable?.also { it.users++ }
        }
        try {
            freeAll(out)
        } catch (failure: Throwable) {
            if (current != null) giveBack(current, 0)
            throw failure
        }
        if (current != null) return ModelUse.Done(current)
        val lease = when (val grant = memory.open(ROLES.getValue(model.role), model.memoryBytes)) {
            is MemoryGrant.Lease -> grant
            is MemoryGrant.Refused -> return ModelUse.Missing(if (grant.reason == RefusalReason.CLOSED) ModelGap.NOT_ADMITTED else ModelGap.NOT_ENOUGH_RAM, grant.detail)
        }
        var kept = false
        try {
            val engine = try { load() } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                return ModelUse.Missing(ModelGap.LOAD_FAILED, e.javaClass.simpleName)
            }
            lease.commit()
            val fresh = Loaded(model, threads, engine, lease).also { it.users = 1 }
            kept = synchronized(lock) {
                // A pressão pode chegar durante a abertura do arquivo. Termine o uso sem manter o modelo ocioso.
                fresh.doomed = generation != releaseGeneration
                if (!closed) loaded[model.role] = fresh
                !closed
            }
            if (kept) return ModelUse.Done(fresh)
            engine.close()
            return ModelUse.Missing(ModelGap.NOT_ADMITTED, "Voz encerrada")
        } finally { if (!kept) lease.close() }
    }

    private fun freeAll(models: List<Loaded>) {
        var failure: Throwable? = null
        for (model in models) {
            try {
                model.free()
            } catch (error: Throwable) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    private fun giveBack(held: Loaded, keepWarmMs: Long) {
        val drop = synchronized(lock) {
            held.users--
            held.idleSince = clock.monotonicNs()
            held.keepMs = keepWarmMs
            val gone = held.users == 0 && (keepWarmMs == 0L || held.doomed || closed)
            if (gone && loaded[held.model.role] === held) loaded -= held.model.role
            gone
        }
        if (drop) held.free()
    }

    /** Solta o que passou do prazo; devolve quantos ms faltam para o próximo, ou null sem nada à espera. */
    public fun expire(): Long? {
        val now = clock.monotonicNs()
        var next: Long? = null
        val out = synchronized(lock) {
            val idle = loaded.values.filter { it.users == 0 }
            val gone = idle.filter { now - it.idleSince >= it.keepMs * 1_000_000 }
            gone.forEach { loaded -= it.model.role }
            next = (idle - gone.toSet()).minOfOrNull { it.keepMs - (now - it.idleSince) / 1_000_000 }?.coerceAtLeast(1)
            gone
        }
        freeAll(out)
        return next
    }

    /** Pressão de memória, calor ou bateria: o ocioso sai agora e o que está em uso sai ao terminar, sem cortar o comando em curso. Devolve os bytes soltos. */
    public fun release(): Long {
        val out = synchronized(lock) {
            releaseGeneration++
            loaded.values.forEach { it.doomed = true }
            loaded.values.filter { it.users == 0 }.also { free -> free.forEach { loaded -= it.model.role } }
        }
        freeAll(out)
        return out.sumOf { it.model.memoryBytes }
    }

    override fun close() {
        synchronized(lock) { closed = true }
        release()
    }

    private companion object {
        val LARGE = setOf(VoiceModelRole.FAST_RECOGNIZER, VoiceModelRole.CAREFUL_RECOGNIZER, VoiceModelRole.SYNTHESIZER)
        val ROLES = mapOf(
            VoiceModelRole.VOICE_DETECTOR to VoiceRole.WAKE_WORD, VoiceModelRole.FAST_RECOGNIZER to VoiceRole.RECOGNITION, VoiceModelRole.CAREFUL_RECOGNIZER to VoiceRole.RECOGNITION,
            VoiceModelRole.SPEAKER to VoiceRole.SPEAKER_ID, VoiceModelRole.SYNTHESIZER to VoiceRole.SPEECH,
        )
    }
}
