package com.elonext.poco.neural.store

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.model.ModelValidator
import com.elonext.poco.neural.model.ReferenceSets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** Carrega sob demanda, uma vez por modelo, e esquece quando a última sessão fecha ou, sem sessão, quando fica parado. */
public class ModelLoader(private val repository: ModelRepository, private val clock: EngineClock = EngineClock.System) {
    private val loaded = ConcurrentHashMap<String, LoadedModel>()
    private val locks = ConcurrentHashMap<String, Any>()
    private val touched = ConcurrentHashMap<String, Long>()
    private val loads = AtomicLong()

    /** Cargas feitas desde o início; zero logo após a criação do engine. */
    public val loadCount: Long get() = loads.get()
    public val loadedIds: Set<String> get() = loaded.keys.toSet()

    public fun manifests(): List<ModelManifest> = repository.manifests()

    public fun cached(manifest: ModelManifest): LoadedModel? = loaded[manifest.id]?.takeIf { it.manifest == manifest }?.also { touched[manifest.id] = clock.monotonicNs() }

    public fun load(manifest: ModelManifest): LoadedModel = cached(manifest) ?: synchronized(locks.getOrPut(manifest.id) { Any() }) {
        cached(manifest) ?: run {
            val bytes = repository.model(manifest)
            val graph = ModelValidator.validate(manifest, bytes)
            val references = ReferenceSets.parse(repository.references(manifest), graph)
            loads.incrementAndGet()
            LoadedModel(manifest, bytes, graph, references).also { touched[manifest.id] = clock.monotonicNs(); loaded[manifest.id] = it }
        }
    }

    /** A sessão de [model] abriu depois de ele ter sido esquecido: sem isto o próximo pedido leria outra cópia. */
    public fun keep(model: LoadedModel) { loaded.putIfAbsent(model.manifest.id, model) }

    public fun forget(modelId: String) { loaded.remove(modelId); touched.remove(modelId) }

    /** Esquece os modelos fora de [inUse] parados há [idleMs]. Devolve em quantos ms vence o próximo, ou null. */
    public fun forgetIdle(inUse: Set<String>, idleMs: Long): Long? {
        val now = clock.monotonicNs()
        var next: Long? = null
        for (id in loaded.keys - inUse) {
            val left = idleMs - (now - (touched[id] ?: now)) / 1_000_000
            if (left <= 0) forget(id) else next = minOf(next ?: left, left)
        }
        return next
    }
}
