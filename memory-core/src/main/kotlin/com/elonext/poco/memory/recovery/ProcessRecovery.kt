package com.elonext.poco.memory.recovery

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.ExitCause
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.ProcessExit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Guarda poucos bytes entre execuções. [save] precisa ser atômico; falha é exceção, e quem chama a contém. */
public interface StateStore {
    public fun load(): ByteArray?
    public fun save(bytes: ByteArray)
    public fun clear()
}

/** Tudo o que sobrevive ao processo: nível, ids de modelo e hora. Nunca texto, imagem nem dado pessoal. */
@Serializable
public data class RecoveryState(
    val schemaVersion: Int,
    val savedWallMs: Long,
    val level: MemoryLevel,
    val lastModelIds: List<String>,
    val cleanStop: Boolean,
) {
    init {
        require(lastModelIds.size <= MAX_MODELS && lastModelIds.all(::validId)) { "Ids de modelo inválidos" }
    }

    public companion object {
        public const val SCHEMA_VERSION: Int = 1
        public const val MAX_MODELS: Int = 8
        private val ID = Regex("[a-z0-9][a-z0-9._-]{0,63}")

        internal fun validId(id: String): Boolean = ID.matches(id)
    }
}

/** Informação para decidir com cuidado; nenhum campo dispara carga. */
public data class RestoredState(
    /** Nível de antes do encerramento, só informativo: o atual vem de leitura nova. */
    val previousLevel: MemoryLevel?,
    val suggestedModels: List<String>,
    /** null quando não há estado aproveitável. */
    val cleanStop: Boolean?,
    /** Encerramentos recentes por falta de memória, incluindo os [uncertainKills]. */
    val lowMemoryKills: Int,
    /** Parte de [lowMemoryKills] em que o Android só informou um sinal, que pode ter outra causa. */
    val uncertainKills: Int,
    /** Por que o estado salvo foi ignorado; null quando foi aproveitado ou quando não existia. */
    val discarded: String?,
)

/** Recupera o mínimo depois de um encerramento. Defeito no estado salvo nunca impede o início. */
public class ProcessRecovery(private val store: StateStore, private val clock: EngineClock, private val maxAgeMs: Long = 24 * 60 * 60 * 1000L) {
    init { require(maxAgeMs > 0) { "maxAgeMs=$maxAgeMs" } }

    public fun restore(exits: List<ProcessExit>): RestoredState {
        val now = clock.wallMs()
        val recent = exits.filter { it.wallMs <= now && now - it.wallMs <= maxAgeMs }
        val uncertain = recent.count { it.cause == ExitCause.SIGNALED }
        val kills = uncertain + recent.count { it.cause == ExitCause.LOW_MEMORY }
        val (state, discarded) = read(now)
        if (discarded != null) clear()
        return RestoredState(state?.level, state?.lastModelIds.orEmpty(), state?.cleanStop, kills, uncertain, discarded)
    }

    /** false quando o armazenamento falhou; perder a sugestão não justifica derrubar o aplicativo. Id inválido é ignorado. */
    public fun save(level: MemoryLevel, modelIds: List<String>, cleanStop: Boolean): Boolean {
        val ids = modelIds.filter(RecoveryState::validId).distinct().take(RecoveryState.MAX_MODELS)
        val state = RecoveryState(RecoveryState.SCHEMA_VERSION, clock.wallMs(), level, ids, cleanStop)
        return contained { store.save(json.encodeToString(RecoveryState.serializer(), state).encodeToByteArray()) }
    }

    public fun clear(): Boolean = contained(store::clear)

    private fun read(now: Long): Pair<RecoveryState?, String?> {
        val bytes = try {
            store.load() ?: return null to null
        } catch (_: Exception) {
            return null to "Estado ilegível"
        }
        if (bytes.size > MAX_BYTES) return null to "Estado acima de $MAX_BYTES bytes"
        return try {
            val tree = json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)).jsonObject
            val version = tree.getValue("schemaVersion").jsonPrimitive.int
            if (version != RecoveryState.SCHEMA_VERSION) return null to "Estado de outra versão: $version"
            val state = json.decodeFromJsonElement(RecoveryState.serializer(), tree)
            when {
                state.savedWallMs > now -> null to "Estado com data futura"
                state.savedWallMs < now - maxAgeMs -> null to "Estado antigo"
                else -> state to null
            }
        } catch (_: Exception) {
            null to "Estado corrompido"
        }
    }

    private inline fun contained(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (_: Exception) {
        false
    }

    public companion object {
        public const val MAX_BYTES: Int = 4096
        private val json = Json
    }
}
