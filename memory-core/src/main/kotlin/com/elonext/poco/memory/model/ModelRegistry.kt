package com.elonext.poco.memory.model

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.MeasuredQuality
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.Precision

/** Campo medido ausente é null: a estimativa fica só em [estimatedBytes] e nunca ocupa o lugar de uma medição. */
public data class ModelEntry(
    val id: String,
    val version: String,
    val format: String,
    val sizeBytes: Long,
    val sha256: String,
    /** Memória do modelo aberto, declarada por quem o publicou. */
    val estimatedBytes: Long,
    val measuredPeakBytes: Long? = null,
    val measuredLoadMs: Long? = null,
    val backends: Set<Backend>,
    val dependencies: List<String> = emptyList(),
    val task: String,
    val precision: Precision,
    val quality: MeasuredQuality? = null,
    val baseline: String? = null,
) {
    /** Quanto reservar antes de abrir: o pico medido, ou a estimativa enquanto não houver medição. */
    val reserveBytes: Long get() = measuredPeakBytes ?: estimatedBytes
}

public enum class ModelState { UNLOADED, QUEUED, LOADING, READY, IN_USE, EVICTING, FAILED, CANCELLED }

/** Cadastro central. O estado pertence ao carregador; use um único [SmartModelLoader] por cadastro. */
public class ModelRegistry(entries: List<ModelEntry>) {
    private val lock = Any()
    private val known = LinkedHashMap<String, ModelEntry>()
    private val states = LinkedHashMap<String, ModelState>()

    init {
        for (e in entries) {
            require(ID.matches(e.id)) { "Id de modelo inválido: ${e.id.take(64)}" }
            require(SHA.matches(e.sha256)) { "${e.id}: SHA-256 malformado" }
            require(e.version.isNotBlank() && e.format.isNotBlank() && e.task.isNotBlank()) { "${e.id}: versão, formato ou tarefa em branco" }
            require(e.sizeBytes > 0 && e.estimatedBytes > 0) { "${e.id}: tamanho ou memória estimada inválidos" }
            require((e.measuredPeakBytes ?: 1) > 0 && (e.measuredLoadMs ?: 0) >= 0) { "${e.id}: medição inválida" }
            require(known.put(e.id, e) == null) { "Id repetido: ${e.id}" }
            states[e.id] = ModelState.UNLOADED
        }
        for (e in entries) for (d in e.dependencies) require(d in known) { "${e.id}: dependência ausente: $d" }
        refuseCycles()
    }

    /** Remove, a cada volta, quem já tem as dependências resolvidas; o que sobra está em ciclo ou depende de um. */
    private fun refuseCycles() {
        val pending = known.keys.toMutableSet()
        while (pending.isNotEmpty()) {
            val ready = pending.filter { id -> known.getValue(id).dependencies.none { it in pending } }
            require(ready.isNotEmpty()) { "Dependência circular entre: ${pending.sorted().take(8).joinToString()}" }
            pending -= ready.toSet()
        }
    }

    public fun entry(id: String): ModelEntry? = synchronized(lock) { known[id] }
    public fun entries(): List<ModelEntry> = synchronized(lock) { known.values.toList() }
    public fun states(): Map<String, ModelState> = synchronized(lock) { LinkedHashMap(states) }

    /** Guarda o maior pico já medido: a reserva precisa cobrir o pior caso observado. */
    public fun recordPeak(id: String, bytes: Long) {
        require(bytes > 0) { "$id: pico inválido" }
        update(id) { it.copy(measuredPeakBytes = maxOf(bytes, it.measuredPeakBytes ?: 0)) }
    }

    /** Guarda a última carga medida. */
    public fun recordLoad(id: String, ms: Long) {
        require(ms >= 0) { "$id: tempo inválido" }
        update(id) { it.copy(measuredLoadMs = ms) }
    }

    private fun update(id: String, change: (ModelEntry) -> ModelEntry) {
        synchronized(lock) { known[id] = change(requireNotNull(known[id]) { "Modelo desconhecido: ${id.take(64)}" }) }
    }

    internal fun move(id: String, to: ModelState) {
        synchronized(lock) {
            val from = states.getValue(id)
            check(to in ALLOWED.getValue(from)) { "$id: transição $from -> $to não declarada" }
            states[id] = to
        }
    }

    public companion object {
        private val ID = Regex("[a-z0-9][a-z0-9._-]{0,63}")
        private val SHA = Regex("[0-9a-f]{64}")

        /** QUEUED volta a UNLOADED quando a reserva é recusada: nada falhou, só não coube agora. */
        internal val ALLOWED: Map<ModelState, Set<ModelState>> = mapOf(
            ModelState.UNLOADED to setOf(ModelState.QUEUED),
            ModelState.QUEUED to setOf(ModelState.LOADING, ModelState.UNLOADED, ModelState.FAILED, ModelState.CANCELLED),
            ModelState.LOADING to setOf(ModelState.READY, ModelState.FAILED, ModelState.CANCELLED),
            ModelState.READY to setOf(ModelState.IN_USE, ModelState.EVICTING),
            ModelState.IN_USE to setOf(ModelState.READY),
            ModelState.EVICTING to setOf(ModelState.UNLOADED),
            ModelState.FAILED to setOf(ModelState.QUEUED),
            ModelState.CANCELLED to setOf(ModelState.QUEUED),
        )

        /** Cria o cadastro só com os manifestos do pilar 02; nenhum modelo é lido. */
        public fun from(manifests: List<ModelManifest>, backends: Set<Backend>): ModelRegistry = ModelRegistry(
            manifests.map {
                ModelEntry(
                    id = it.id, version = it.version, format = it.format, sizeBytes = it.sizeBytes, sha256 = it.sha256,
                    estimatedBytes = it.memoryMb.toLong() shl 20, backends = backends, task = it.task, precision = it.precision,
                    quality = it.quality, baseline = it.baseline,
                )
            },
        )
    }
}
