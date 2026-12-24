package com.elonext.poco.voice.language

import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.contracts.InstalledApp
import com.elonext.poco.instant.language.AliasDictionary
import com.elonext.poco.voice.contracts.ContextPhrase
import kotlinx.serialization.Serializable

@Serializable
public enum class VocabularySource { COMMAND, APP, SHORT_NAME, OWN_NAME, PREFERENCE, PERSON }

/**
 * Palavras que a pessoa provavelmente dirá neste aparelho. O reconhecedor recebe isto como preferência, nunca como certeza, e o
 * vocabulário só contém o que existe: aplicativo desinstalado sai na atualização seguinte.
 */
public class ContextualVocabulary(private val dictionary: AliasDictionary = AliasDictionary.bundled(), private val limit: Int = DEFAULT_LIMIT) {
    private val names: AppNames = dictionary
    private val lock = Any()
    private var apps: List<InstalledApp> = emptyList()
    private var own: List<String> = emptyList()
    private var preferences: List<String> = emptyList()
    private var people: List<String> = emptyList()
    private var peopleAllowed = false

    init { require(limit in 1..MAX_LIMIT) { "limit=$limit" } }

    public fun apps(installed: List<InstalledApp>): Unit = synchronized(lock) { apps = installed.filter { it.enabled } }
    public fun ownNames(names: List<Pronunciation>): Unit = synchronized(lock) { own = names.map { it.name } }

    /** Palavras que o proprietário escolheu, da mais à menos importante. */
    public fun preferences(words: List<String>): Unit = synchronized(lock) { preferences = words }

    /** Sem autorização os nomes são recusados; retirar a autorização apaga os que já estavam. */
    public fun allowPeople(allowed: Boolean): Unit = synchronized(lock) { peopleAllowed = allowed; if (!allowed) people = emptyList() }

    /** Falso quando não há autorização: nada é guardado. */
    public fun people(names: List<String>): Boolean = synchronized(lock) { if (peopleAllowed) people = names; peopleAllowed }

    /** Fontes em ordem de importância; o excesso é cortado do fim. */
    public fun entries(): List<Pair<String, VocabularySource>> = synchronized(lock) {
        val packages = apps.mapTo(HashSet()) { it.packageName }
        val short = dictionary.apps.filter { app -> app.packages.any { it in packages } }.flatMap { app -> listOf(app.name) + SHORT[app.id].orEmpty() }
        val all = COMMANDS.map { it to VocabularySource.COMMAND } + short.map { it to VocabularySource.SHORT_NAME } + own.map { it to VocabularySource.OWN_NAME } +
            preferences.map { it to VocabularySource.PREFERENCE } + apps.map { it.label to VocabularySource.APP } + people.map { it to VocabularySource.PERSON }
        all.filter { (text, _) -> text.isNotBlank() && text.length <= MAX_LENGTH }.distinctBy { Words.plainPhrase(it.first) }.take(limit)
    }

    public fun phrases(): List<ContextPhrase> = entries().map { (text, source) -> ContextPhrase(text, BOOST.getValue(source)) }

    /** O nome pertence a algo que existe aqui? Usado para o contexto nunca inventar aplicativo. */
    public fun exists(name: String): Boolean = synchronized(lock) {
        val plain = Words.plainPhrase(name)
        apps.any { Words.plainPhrase(it.label) == plain } || names.find(plain).any { match -> match.exact && match.app.packages.any { p -> apps.any { it.packageName == p } } }
    }

    public companion object {
        public const val DEFAULT_LIMIT: Int = 120
        public const val MAX_LIMIT: Int = 400
        private const val MAX_LENGTH = 40

        /** Formas curtas que as pessoas dizem e os modelos não conhecem. */
        private val SHORT = mapOf(
            "whatsapp" to listOf("zap", "whats"), "free_fire" to listOf("efe efe", "FF"), "free_fire_max" to listOf("efe efe", "FF Max"), "instagram" to listOf("insta"), "tiktok" to listOf("tik tok"),
        )
        private val COMMANDS = listOf("abre o", "aumenta o volume", "abaixa o volume", "liga a lanterna", "desliga a lanterna", "que horas são")
        private val BOOST = mapOf(
            VocabularySource.COMMAND to 1f, VocabularySource.SHORT_NAME to 2f, VocabularySource.OWN_NAME to 2f, VocabularySource.PREFERENCE to 1.5f, VocabularySource.APP to 1.5f, VocabularySource.PERSON to 1f,
        )
    }
}
