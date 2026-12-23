package com.elonext.poco.instant.memory

import com.elonext.poco.instant.contracts.AppResolution
import com.elonext.poco.instant.contracts.Interpretation

/** O que já foi resolvido há pouco. Só memória; quem grava informa a geração lida antes de calcular. */
public class InstantCache(private val limit: () -> Int) {
    public class Entry(public val interpretation: Interpretation.Command, public val app: AppResolution.Found?)

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private var generation = 0

    public val size: Int @Synchronized get() = entries.size

    @Synchronized public fun generation(): Int = generation

    @Synchronized public fun get(text: String): Entry? = entries[text]

    /** Ignorado se algo mudou desde [generation]: o resultado pode ter sido calculado com dados velhos. */
    @Synchronized
    public fun put(text: String, entry: Entry, generation: Int) {
        if (generation != this.generation || text.length > MAX_KEY) return
        entries[text] = entry
        while (entries.size > limit().coerceAtLeast(0)) entries.remove(entries.keys.first())
    }

    @Synchronized
    public fun invalidate() {
        generation++
        entries.clear()
    }

    private companion object { const val MAX_KEY = 64 }
}
