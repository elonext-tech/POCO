package com.elonext.poco.memory.policy

import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryKind
import com.elonext.poco.memory.contracts.MemoryRequest
import com.elonext.poco.memory.contracts.RefusalReason
import com.elonext.poco.memory.contracts.TaskClass

/** O que um motor de voz pode manter em memória. Só [essential] resiste à pressão elevada. */
public enum class VoiceRole(public val essential: Boolean) { WAKE_WORD(true), RECOGNITION(true), SPEECH(false), SPEAKER_ID(false) }

/**
 * Contrato de memória para o futuro pilar 07. Aqui não há motor, modelo, permissão nem captura de áudio: só quem pode reservar
 * o quê. Cada função tem no máximo um modelo por vez.
 */
public class VoiceMemoryPolicy(private val broker: MemoryBroker) : AutoCloseable {
    private val lock = Any()
    private val held = HashMap<VoiceRole, MemoryGrant.Lease?>()
    private var closed = false

    public val active: Set<VoiceRole> get() = synchronized(lock) { held.keys.toSet() }

    /** Reserva o modelo de uma função. A segunda reserva da mesma função é recusada enquanto a primeira existir. */
    public fun open(role: VoiceRole, bytes: Long): MemoryGrant {
        synchronized(lock) {
            if (closed) return MemoryGrant.Refused(RefusalReason.CLOSED, "Política de voz encerrada")
            if (role in held) return MemoryGrant.Refused(RefusalReason.REDUNDANT, "Já existe um modelo para $role")
            // Marca antes de reservar: dois pedidos simultâneos não passam juntos.
            held[role] = null
        }
        var kept = false
        try {
            val grant = broker.tryReserve(MemoryRequest("voice:$role", bytes, if (role.essential) TaskClass.VOICE else TaskClass.CONVERSATION, MemoryKind.MODEL))
            if (grant !is MemoryGrant.Lease) return grant
            val lease = RoleLease(role, grant)
            kept = synchronized(lock) { (!closed).also { if (it) held[role] = lease } }
            if (kept) return lease
            grant.close()
            return MemoryGrant.Refused(RefusalReason.CLOSED, "Política de voz encerrada")
        } finally {
            if (!kept) synchronized(lock) { held -= role }
        }
    }

    /** Sob pressão, solta o que não é essencial para continuar ouvindo. */
    public fun keepEssential(): Unit = closeAll { !it.essential }

    /** Fim da escuta: nada de voz continua reservado. */
    override fun close() {
        synchronized(lock) { closed = true }
        closeAll { true }
    }

    private fun closeAll(which: (VoiceRole) -> Boolean) = synchronized(lock) { held.filterKeys(which).values.filterNotNull() }.forEach { it.close() }

    private inner class RoleLease(private val role: VoiceRole, private val lease: MemoryGrant.Lease) : MemoryGrant.Lease by lease {
        override fun close() {
            synchronized(lock) { if (held[role] === this) held -= role }
            lease.close()
        }
    }
}
