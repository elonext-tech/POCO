package com.elonext.poco.instant.apps

import com.elonext.poco.instant.contracts.AppCatalog
import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.contracts.AppResolution
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.contracts.KnownApp
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.Similarity
import java.text.Normalizer
import java.util.concurrent.atomic.AtomicLong

/**
 * Do nome falado ao aplicativo instalado. O dicionário vale mais que o rótulo, porque qualquer aplicativo pode
 * escolher o próprio rótulo. Só passa a ouvir o catálogo na primeira consulta.
 */
public class AppResolver(
    private val catalog: AppCatalog,
    private val names: AppNames,
    private val similarity: Similarity,
    /** Avisado depois que a lista em memória já foi descartada. */
    private val onChange: () -> Unit = {},
) : AutoCloseable {
    private class Entry(val app: InstalledApp, val label: String)
    private class Snapshot(val generation: Long, val entries: List<Entry>)

    private val generation = AtomicLong()
    @Volatile private var snapshot: Snapshot? = null
    private var subscription: AutoCloseable? = null

    /** [raw] é o trecho como foi escrito: preserva a variante que a normalização possa ter perdido. */
    public suspend fun resolve(name: String, raw: String): AppResolution {
        val spoken = setOf(plain(raw), plain(name)) - ""
        if (spoken.isEmpty()) return AppResolution.NotInstalled(null)
        val entries = entries()
        val matches = names.find(name)

        val exact = matches.filter { it.exact }.map { it.app }
        if (exact.isNotEmpty()) {
            // "Free Fire" é o nome completo de um deles; só a sigla, comum aos dois, precisa de escolha.
            val named = exact.filter { plain(it.name) in spoken && it.packages.any { name -> entries.any { e -> e.app.packageName == name && e.app.enabled } } }
            return known(named.ifEmpty { exact }, entries, spoken) { if (plain(it.name) in spoken) MatchKind.EXACT else MatchKind.ALIAS }
        }

        val sameLabel = entries.filter { it.label in spoken }
        if (sameLabel.isNotEmpty()) return choose(sameLabel.map { it.app }, MatchKind.EXACT)

        val best = matches.maxOfOrNull { it.similarity }
        if (best != null) {
            return known(matches.filter { it.similarity == best }.map { it.app }, entries, spoken) { MatchKind.FUZZY }
        }

        val scored = entries.map { entry -> entry to spoken.maxOf { similarity.of(it, entry.label) } }.filter { it.second >= LABEL_THRESHOLD }
        val top = scored.maxOfOrNull { it.second } ?: return AppResolution.NotInstalled(null)
        return choose(scored.filter { top - it.second < TIE }.map { it.first.app }, MatchKind.FUZZY)
    }

    /** Verdadeiro se algum aplicativo instalado tem exatamente esse nome. */
    public suspend fun hasLabel(name: String, raw: String): Boolean = setOf(plain(raw), plain(name)).let { spoken -> entries().any { it.label in spoken } }

    /** Outra variante de [app]: a do mesmo verbete ou a da mesma família de pacote com o rótulo estendido. */
    public suspend fun other(app: InstalledApp): AppResolution {
        val label = plain(app.label)
        val siblings = names.find(label).filter { it.exact }.flatMap { it.app.packages }.toSet()
        val variants = entries().filter { it.app.packageName != app.packageName }.filter {
            it.app.packageName in siblings || (family(it.app.packageName) == family(app.packageName) && extends(it.label, label))
        }
        return if (variants.isEmpty()) AppResolution.NotInstalled(null) else choose(variants.map { it.app }, MatchKind.CONTEXT)
    }

    public fun invalidate() { generation.incrementAndGet() }

    /** Deixa de ouvir o catálogo; uma nova consulta volta a ouvir. */
    override fun close() {
        synchronized(this) { subscription.also { subscription = null } }?.close()
        invalidate()
        snapshot = null
    }

    private fun known(apps: List<KnownApp>, entries: List<Entry>, spoken: Set<String>, kind: (KnownApp) -> MatchKind): AppResolution {
        val installed = entries.associateBy { it.app.packageName }
        val choices = apps.distinctBy { it.id }.mapNotNull { app ->
            val present = app.packages.mapNotNull(installed::get)
            val chosen = spoken.firstNotNullOfOrNull { words -> present.firstOrNull { it.label == words } } ?: present.firstOrNull { it.app.enabled } ?: present.firstOrNull()
            chosen?.let { app to it.app }
        }
        if (choices.isEmpty()) return AppResolution.NotInstalled(apps.first().name)
        val options = choices.map { it.second }
        val usable = options.filter { it.enabled }.ifEmpty { options }
        return choose(usable, kind(choices.first { it.second == usable.first() }.first))
    }

    private fun choose(candidates: List<InstalledApp>, kind: MatchKind): AppResolution {
        val enabled = candidates.filter { it.enabled }.distinctBy { it.packageName }
        return when (enabled.size) {
            0 -> AppResolution.Disabled(candidates.first())
            1 -> AppResolution.Found(enabled.single(), kind)
            else -> AppResolution.Several(enabled)
        }
    }

    /** A leitura leva a geração de quando começou: um aviso que chegue no meio dela a torna vencida. */
    private suspend fun entries(): List<Entry> {
        synchronized(this) { if (subscription == null) subscription = catalog.observe { invalidate(); onChange() } }
        var entries = emptyList<Entry>()
        repeat(MAX_READS) {
            val current = generation.get()
            snapshot?.takeIf { it.generation == current }?.let { return it.entries }
            entries = catalog.installed().map { Entry(it, plain(it.label)) }
            snapshot = Snapshot(current, entries)
            if (generation.get() == current) return entries
        }
        return entries
    }

    private companion object {
        const val LABEL_THRESHOLD = 0.88f
        const val TIE = 0.02f
        const val MAX_READS = 3
        val MARKS = Regex("\\p{M}+")
        val SEPARATORS = Regex("[^\\p{L}\\p{N}+]+")

        fun plain(text: String): String =
            Normalizer.normalize(text, Normalizer.Form.NFKD).replace(MARKS, "").lowercase().replace(SEPARATORS, " ").trim()

        fun family(packageName: String): String = packageName.split('.').take(2).joinToString(".")

        fun extends(a: String, b: String): Boolean =
            a.isNotEmpty() && b.isNotEmpty() && (a == b || a.startsWith("$b ") || b.startsWith("$a "))
    }
}
