package com.elonext.poco.memory.contracts

import kotlinx.serialization.Serializable

/** Da mais importante à menos importante. */
@Serializable
public enum class TaskClass { LOCAL_COMMAND, VOICE, CONVERSATION, VISION, REASONING, BACKGROUND }

@Serializable
public enum class MemoryKind { MODEL, KV_CACHE, TENSOR, CACHE, NATIVE, FRAME, JAVA_HEAP }

/** [bytes] é o pico previsto; quem precisa de menos depois usa [MemoryGrant.Lease.shrink]. */
public data class MemoryRequest(val owner: String, val bytes: Long, val task: TaskClass, val kind: MemoryKind) {
    init {
        require(owner.isNotBlank() && owner.length <= 96) { "Dono inválido" }
        require(bytes >= 0) { "bytes=$bytes" }
    }
}

public enum class RefusalReason { OVER_BUDGET, NO_FREE_MEMORY, LEVEL, QUEUE_FULL, TIMEOUT, TASK_SUSPENDED, REDUNDANT, CLOSED }

public sealed interface MemoryGrant {
    /** Reserva real. Fechar devolve tudo; fechar mais de uma vez é inofensivo. */
    public interface Lease : MemoryGrant, AutoCloseable {
        public val request: MemoryRequest
        public val bytes: Long

        /** Reduz a reserva. Nunca aumenta; valor maior que o atual é recusado com [IllegalArgumentException]. */
        public fun shrink(toBytes: Long)

        /** A memória já foi alocada de fato: a próxima leitura do sistema já a inclui, e ela deixa de descontar do disponível. */
        public fun commit()
    }

    public data class Refused(val reason: RefusalReason, val detail: String) : MemoryGrant
}

/** Coordenador único de reservas do processo. */
public interface MemoryBroker {
    /** Concede na hora ou recusa. */
    public fun tryReserve(request: MemoryRequest): MemoryGrant

    /** Espera a vez até [timeoutMs]. Cancelar a corrotina sai da fila e devolve o que já tiver sido concedido. */
    public suspend fun reserve(request: MemoryRequest, timeoutMs: Long): MemoryGrant
}

/** O que o nível atual permite. Só reduz o que os pilares anteriores já permitiram. */
@Serializable
public data class MemoryLimits(
    val level: MemoryLevel,
    /** Teto de tudo o que a IA reserva ao mesmo tempo. */
    val budgetBytes: Long,
    /** Ainda livre no aparelho acima da reserva do sistema, na última leitura; null sem leitura confiável. */
    val freeBytes: Long?,
    val cacheBytes: Long,
    val maxHeavy: Int,
    val tasks: Set<TaskClass>,
    /** Prazo de inatividade de um modelo; 0 descarrega assim que fica livre. */
    val idleModelMs: Long,
    val contextPercent: Int,
) {
    init {
        require(budgetBytes >= 0 && cacheBytes in 0..budgetBytes && (freeBytes == null || freeBytes >= 0)) { "Bytes inválidos" }
        require(maxHeavy >= 0 && idleModelMs >= 0 && contextPercent in 1..100) { "Limite inválido" }
        require(TaskClass.LOCAL_COMMAND in tasks) { "Comandos locais nunca são suspensos" }
    }
}

/** Ordem em que a memória é devolvida: o mais barato de recuperar primeiro. */
public enum class ReleaseStage { CACHE, POOL, IDLE_MODEL }

/**
 * Quem guarda memória descartável. [release] solta até [bytes] (Long.MAX_VALUE = tudo o que estiver livre), nunca o que está em
 * uso, e devolve quanto soltou. É chamado fora das travas do Smart RAM e pode vir de qualquer thread.
 */
public interface MemoryConsumer {
    public val name: String
    public val stage: ReleaseStage
    public fun heldBytes(): Long
    public fun release(level: MemoryLevel, bytes: Long): Long

    /** O teto mudou; consumidores com limite próprio se ajustam. */
    public fun limits(limits: MemoryLimits) {}

    /** Chamado de tempos em tempos enquanto houver memória reservada: solte o que passou do prazo de ociosidade. */
    public fun expire() {}
}
