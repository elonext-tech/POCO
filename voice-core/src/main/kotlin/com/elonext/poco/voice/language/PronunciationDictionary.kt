package com.elonext.poco.voice.language

import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.language.AliasDictionary
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Um nome do proprietário, como ele pode soar e como deve ser falado. */
@Serializable
public data class Pronunciation(
    val name: String,
    /** O que o reconhecedor costuma escrever quando ouve [name]. */
    val heardAs: Set<String>,
    /** Como a voz deve dizer; null fala o próprio nome. */
    val sayAs: String? = null,
)

@Serializable
public enum class PronunciationProblem { EMPTY, TOO_LONG, COMMON_WORD, COMMAND_WORD, EXISTING_APP, OTHER_NAME, FULL }

public sealed interface PronunciationChange {
    public data object Saved : PronunciationChange

    /** Nada mudou. [detail] explica ao proprietário. */
    public data class Refused(val problem: PronunciationProblem, val detail: String) : PronunciationChange
}

/** Guarda pequena e local; ver `FileVoiceStorage`. */
public interface VoiceStorage {
    public fun read(key: String): ByteArray?
    public fun write(key: String, bytes: ByteArray)
    public fun delete(key: String)
}

/**
 * Nomes e apelidos escolhidos pelo proprietário. Sobrevive ao fechamento quando há [storage]; arquivo ilegível volta ao padrão e fica
 * registrado em [recovered].
 */
public class PronunciationDictionary(private val storage: VoiceStorage? = null, private val apps: AppNames = AliasDictionary.bundled()) {
    private val lock = Any()
    @Volatile private var entries: Map<String, Pronunciation>

    /** Verdadeiro quando o arquivo salvo não pôde ser lido e o padrão assumiu. */
    public val recovered: Boolean

    init {
        val saved = storage?.read(KEY)
        val read = saved?.let { bytes -> runCatching { JSON.decodeFromString<List<Pronunciation>>(bytes.decodeToString()) }.getOrNull() }
        // Também recusa regras antigas que apagam negações ou inserem comandos.
        val safe = read?.filterNot { entry ->
            protectedWords(Words.plainPhrase(entry.name)) || entry.heardAs.any { protectedWords(Words.plainPhrase(it)) }
        }
        recovered = saved != null && (read == null || safe?.size != read.size)
        entries = (safe ?: DEFAULTS).associateBy { Words.plainPhrase(it.name) }
    }

    public val all: List<Pronunciation> get() = entries.values.toList()

    /** Cadastra ou substitui. Recusa o que mudaria o sentido de um comando, de um aplicativo ou de uma palavra comum. */
    public fun save(entry: Pronunciation): PronunciationChange = synchronized(lock) {
        val key = Words.plainPhrase(entry.name)
        val heard = entry.heardAs.map(Words::plainPhrase).filter { it.isNotEmpty() && it != key }.toSet()
        problem(key, heard)?.let { return it }
        store(entries + (key to entry.copy(heardAs = heard)))
        PronunciationChange.Saved
    }

    public fun remove(name: String): Boolean = synchronized(lock) {
        val key = Words.plainPhrase(name)
        if (key !in entries) return false
        store(entries - key)
        true
    }

    /** Volta aos nomes de fábrica e apaga o arquivo. */
    public fun reset(): Unit = synchronized(lock) { storage?.delete(KEY); entries = DEFAULTS.associateBy { Words.plainPhrase(it.name) } }

    /** Como a voz deve dizer cada nome. */
    public fun spoken(): Map<String, String> = entries.values.mapNotNull { e -> e.sayAs?.let { e.name to it } }.toMap()

    private fun store(next: Map<String, Pronunciation>) {
        // Grava antes de valer: uma falha de disco não deixa a memória diferente do arquivo.
        storage?.write(KEY, JSON.encodeToString(next.values.toList()).encodeToByteArray())
        entries = next
    }

    private fun problem(key: String, heard: Set<String>): PronunciationChange.Refused? {
        fun no(problem: PronunciationProblem, detail: String) = PronunciationChange.Refused(problem, detail)
        if (key.isEmpty()) return no(PronunciationProblem.EMPTY, "O nome precisa ter letras")
        if (key.length > MAX_LENGTH || heard.any { it.length > MAX_LENGTH } || heard.size > MAX_VARIANTS) return no(PronunciationProblem.TOO_LONG, "Use até $MAX_LENGTH letras e $MAX_VARIANTS variações")
        if (key !in entries && entries.size >= MAX_ENTRIES) return no(PronunciationProblem.FULL, "O dicionário aceita até $MAX_ENTRIES nomes")
        if (protectedWords(key)) return no(PronunciationProblem.COMMAND_WORD, "O nome contém palavra de comando")
        for (said in heard) {
            if (said in COMMON) return no(PronunciationProblem.COMMON_WORD, "\"$said\" é palavra comum e seria trocada em outras frases")
            if (protectedWords(said)) return no(PronunciationProblem.COMMAND_WORD, "\"$said\" contém palavra de comando")
            if (apps.find(said).any { it.exact }) return no(PronunciationProblem.EXISTING_APP, "\"$said\" já é nome de aplicativo")
            entries.values.firstOrNull { other -> Words.plainPhrase(other.name).let { it != key && (it == said || said in other.heardAs) } }
                ?.let { return no(PronunciationProblem.OTHER_NAME, "\"$said\" já pertence a ${it.name}") }
        }
        return null
    }

    /** Troca as variações pelo nome, da mais longa à mais curta; null quando nada mudou. */
    internal fun apply(words: List<Word>): List<Word>? {
        val variants = entries.values.flatMap { e -> e.heardAs.map { it.split(' ') to e.name } }.sortedByDescending { it.first.size }
        val out = ArrayList<Word>(words.size)
        var changed = false
        var i = 0
        while (i < words.size) {
            val hit = variants.firstOrNull { (said, _) -> i + said.size <= words.size && said.indices.all { words[i + it].plain == said[it] } }
            if (hit == null) { out += words[i]; i++; continue }
            val tail = words[i + hit.first.size - 1].raw.takeLastWhile { !it.isLetterOrDigit() }
            out += Word(hit.second + tail, Words.plain(hit.second))
            i += hit.first.size
            changed = true
        }
        return out.takeIf { changed }
    }

    public companion object {
        private const val KEY = "pronuncias"
        public const val MAX_ENTRIES: Int = 100
        public const val MAX_VARIANTS: Int = 12
        public const val MAX_LENGTH: Int = 40
        private val JSON = Json { ignoreUnknownKeys = true }

        /** "it" sozinho nunca é trocado: pode ser palavra de outro nome. IT só vale pelas letras ditas uma a uma. */
        public val DEFAULTS: List<Pronunciation> = listOf(
            Pronunciation("ELONEXT", setOf("elo next", "elo nexti", "elo nex", "elonex", "elonexti", "elo necst", "elo nekst", "e lo next", "elo neste"), "élo néquist"),
            Pronunciation("IT", setOf("ai ti", "i t", "ai t"), "ai ti"),
        )
        private val COMMON = (
            "o a os as um uma de do da em no na e ou que se eu tu ele ela nos eles voce me te lhe meu seu isso isto este esse aquele aqui ali la ja nao sim por para com sem mais menos muito pouco " +
                "bem mal hoje ontem amanha agora depois antes quando onde como quem qual porque ser estar ter fazer ir vir ver dar dizer casa dia hora tempo vida ano mundo homem mulher filho filha amigo amiga pai mae it ti ai i t"
            ).split(' ').toSet()
        private fun protectedWords(text: String): Boolean = text.split(' ').any { it in COMMANDS || it in DENIALS || it in CONFIRMATIONS }
        private val CONFIRMATIONS = setOf("sim", "confirmo", "confirma", "pode", "isso", "ok", "claro")
        private val DENIALS = setOf("nenhum", "nenhuma", "nao", "n", "nn", "naum", "num", "nun", "nem", "nunca", "jamais", "deixa", "esquece")
        private val COMMANDS = "inicia inicie roda rode abre abra abrir abri liga ligue ligar desliga desligue desligar aumenta aumente aumentar abaixa abaixe abaixar diminui diminuir toca toque pausa volume lanterna horas alarme cancela cancelar para pare".split(' ').toSet()
    }
}

/**
 * Contrato para a palavra de ativação do pilar 08. Aqui não há implementação nem escuta permanente: o Voice Engine só ouve depois de um
 * pedido explícito.
 */
public interface WakeWordDetector : AutoCloseable {
    public val word: Pronunciation

    /** Verdadeiro quando a palavra terminou neste quadro. */
    public fun heard(samples: FloatArray): Boolean
}
