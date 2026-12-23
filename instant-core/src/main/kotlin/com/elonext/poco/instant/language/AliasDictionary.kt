package com.elonext.poco.instant.language

import com.elonext.poco.instant.contracts.AppMatch
import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.contracts.KnownApp
import com.elonext.poco.instant.registry.CommandRegistry
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Nomes e apelidos de aplicativos. [custom] liga um apelido do usuário ao id do aplicativo e vence os de fábrica. */
public class AliasDictionary(public val apps: List<KnownApp>, private val custom: Map<String, String> = emptyMap()) : AppNames {
    private class Entry(val app: KnownApp, val length: Int, val sound: String)

    private val byId = apps.associateBy { it.id }
    private val exact = HashMap<String, LinkedHashSet<KnownApp>>()
    private val personal = HashMap<String, KnownApp>()
    private val entries = ArrayList<Entry>()

    init {
        require(byId.size == apps.size) { "aplicativo repetido no dicionário" }
        apps.forEach { app ->
            (app.aliases + app.name).forEach { alias ->
                val key = key(alias)
                require(key.isNotEmpty()) { "${app.id}: apelido vazio" }
                exact.getOrPut(key) { LinkedHashSet() } += app
                entries += Entry(app, key.length, FuzzyMatcher.phonetic(key))
            }
        }
        custom.forEach { (alias, id) ->
            val key = key(alias)
            require(key.isNotEmpty()) { "apelido vazio" }
            personal[key] = requireNotNull(byId[id]) { "aplicativo desconhecido: $id" }
        }
    }

    public fun withCustom(alias: String, appId: String): AliasDictionary = AliasDictionary(apps, custom + (alias to appId))

    /** Do mais provável ao menos provável; vazio quando ninguém se parece com [name]. */
    override fun find(name: String): List<AppMatch> {
        if (name.length > MAX_NAME) return emptyList()
        val key = key(name)
        personal[key]?.let { return listOf(AppMatch(it, exact = true)) }
        exact[key]?.let { found -> return found.map { AppMatch(it, exact = true) } }
        if (key.isEmpty()) return emptyList()
        // "zapi zapi": o nome dito duas vezes.
        val half = name.length / 2
        if (name.length % 2 == 1 && name[half] == ' ' && name.regionMatches(0, name, half + 1, half)) return find(name.substring(0, half))
        val sound = FuzzyMatcher.phonetic(key)
        val best = HashMap<KnownApp, Float>()
        for (entry in entries) {
            val value = FuzzyMatcher.ofKeys(sound, entry.sound, minOf(key.length, entry.length))
            if (value >= THRESHOLD && value > (best[entry.app] ?: 0f)) best[entry.app] = value
        }
        val top = best.values.maxOrNull() ?: return emptyList()
        // Só empates técnicos sobrevivem: "whatsap" não deve trazer a variante Business.
        return best.entries.filter { it.value >= top - TIE }.sortedByDescending { it.value }
            .map { AppMatch(it.key, exact = false, similarity = it.value) }
    }

    public companion object {
        private const val THRESHOLD = 0.75f
        private const val TIE = 0.03f
        private const val MAX_NAME = 64

        /** Compara sem espaços: "you tube" e "youtube" são o mesmo nome. */
        private fun key(name: String): String = LanguageNormalizer.fold(name)

        public fun bundled(): AliasDictionary =
            AliasDictionary(Json.decodeFromString(ListSerializer(KnownApp.serializer()), CommandRegistry.resource("aliases.json")))
    }
}
