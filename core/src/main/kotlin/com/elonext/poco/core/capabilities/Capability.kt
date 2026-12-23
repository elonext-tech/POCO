package com.elonext.poco.core.capabilities

import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.EngineProvider
import com.elonext.poco.core.contracts.FactState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.serialization.Serializable

@Serializable
public enum class CapabilityCategory {
    DEVICE, CPU, GPU, NEURAL, MEMORY, STORAGE, DISPLAY, AUDIO, CAMERA, SENSOR, CONNECTIVITY, SYSTEM, PERMISSION, RUNTIME
}

@Serializable
public data class Capability(
    val id: String,
    val name: String,
    val category: CapabilityCategory,
    val state: FactState,
    val source: String,
    val confidence: Confidence = Confidence.NONE,
    val evidence: String = "",
    val version: String? = null,
    val lastCheckedMs: Long = 0,
    val restrictions: List<String> = emptyList(),
    val fallback: String? = null,
    /** Valor numérico lido (bytes, núcleos), para que as regras usem o registro e não o perfil. */
    val amount: Long? = null,
) {
    init {
        require(ID.matches(id)) { "Identificador inválido: $id" }
        require(state.carriesValue || confidence == Confidence.NONE) { "$id: $state não admite confiança" }
        require(state != FactState.VERIFIED || evidence.isNotBlank()) { "$id: VERIFIED exige evidência" }
    }

    /** Só capacidades detectadas ou comprovadas podem ser usadas; REPORTED é apenas indício. */
    val usable: Boolean get() = state == FactState.DETECTED || state == FactState.VERIFIED

    private companion object {
        val ID = Regex("[a-z0-9]+([._-][a-z0-9]+)*")
    }
}

@Serializable
public data class CapabilitySnapshot(
    val schemaVersion: Int = SCHEMA_VERSION,
    val revision: Long = 0,
    val items: Map<String, Capability> = emptyMap(),
) {
    public operator fun get(id: String): Capability? = items[id]
    public fun state(id: String): FactState = items[id]?.state ?: FactState.UNKNOWN
    public fun usable(id: String): Boolean = items[id]?.usable == true
    public fun verified(id: String): Boolean = state(id) == FactState.VERIFIED
    public fun amount(id: String): Long? = items[id]?.amount
    /** Texto lido, somente quando a capacidade carrega um valor. */
    public fun text(id: String): String? = items[id]?.takeIf { it.state.carriesValue }?.evidence
    public fun byCategory(category: CapabilityCategory): List<Capability> =
        items.values.filter { it.category == category }

    public companion object {
        public const val SCHEMA_VERSION: Int = 1
    }
}

public interface CapabilityRegistry : EngineProvider {
    public val snapshots: StateFlow<CapabilitySnapshot>
    public val current: CapabilitySnapshot get() = snapshots.value

    /** Publica todas as mudanças em uma única revisão; leitores nunca veem estado parcial. */
    public fun publish(capabilities: Collection<Capability>): CapabilitySnapshot

    /** Como [publish], mas o que não estiver em [capabilities] deixa de existir. Usado a cada nova detecção. */
    public fun replaceAll(capabilities: Collection<Capability>): CapabilitySnapshot
    public fun restore(snapshot: CapabilitySnapshot)
}

public class InMemoryCapabilityRegistry : CapabilityRegistry {
    private val state = MutableStateFlow(CapabilitySnapshot())
    override val snapshots: StateFlow<CapabilitySnapshot> = state.asStateFlow()

    override fun publish(capabilities: Collection<Capability>): CapabilitySnapshot {
        val changes = index(capabilities)
        return state.updateAndGet { CapabilitySnapshot(revision = it.revision + 1, items = frozen(it.items + changes)) }
    }

    override fun replaceAll(capabilities: Collection<Capability>): CapabilitySnapshot {
        val items = index(capabilities)
        return state.updateAndGet { CapabilitySnapshot(revision = it.revision + 1, items = items) }
    }

    /** Cópia somente leitura: nem código Java consegue alterar um snapshot publicado. */
    private fun frozen(items: Map<String, Capability>): Map<String, Capability> =
        java.util.Collections.unmodifiableMap(items.mapValuesTo(LinkedHashMap()) { (_, c) ->
            c.copy(restrictions = java.util.Collections.unmodifiableList(ArrayList(c.restrictions)))
        })

    private fun index(capabilities: Collection<Capability>): Map<String, Capability> {
        val items = capabilities.associateBy { it.id }
        require(items.size == capabilities.size) { "Capacidades duplicadas na mesma publicação" }
        return frozen(items)
    }

    override fun restore(snapshot: CapabilitySnapshot) {
        require(snapshot.schemaVersion == CapabilitySnapshot.SCHEMA_VERSION) { "Schema ${snapshot.schemaVersion}" }
        val items = frozen(snapshot.items)
        state.updateAndGet { snapshot.copy(items = items, revision = maxOf(it.revision, snapshot.revision) + 1) }
    }
}
