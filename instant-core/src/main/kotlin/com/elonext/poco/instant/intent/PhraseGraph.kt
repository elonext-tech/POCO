package com.elonext.poco.instant.intent

import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.ParameterSpec
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.contracts.Similarity
import com.elonext.poco.instant.language.FuzzyMatcher
import com.elonext.poco.instant.registry.CommandRegistry
import com.elonext.poco.instant.registry.Part
import com.elonext.poco.instant.registry.Phrase

/** Todas as frases do catálogo em um único grafo de prefixos: a consulta percorre palavras, não frases. */
internal class PhraseGraph(private val registry: CommandRegistry, private val similarity: Similarity) {
    class Node {
        var words: HashMap<String, MutableList<Node>>? = null
        var values: MutableList<Edge>? = null
        var rest: Node? = null
        var ends: MutableList<CommandDefinition>? = null
        internal var parts: HashMap<Part, Node>? = null
    }

    class Edge(val command: CommandDefinition, val spec: ParameterSpec, val known: Boolean, val fixed: Double?, val next: Node)

    class Close(val word: String, val similarity: Float)
    private class Word(val text: String, val sound: String)

    val root = Node()
    private val simple = HashSet<String>()
    private val guarded = HashSet<String>()
    private val vocabulary: List<Word>
    private val known: Set<String>

    init {
        registry.commands.forEach { command ->
            command.phrases.forEach { add(root, command, Phrase.parse(command.id, it), 0) }
        }
        known = simple + guarded
        vocabulary = known.filter { it.length > 3 }.map { Word(it, FuzzyMatcher.phonetic(it)) }
    }

    /** Palavra que só aparece em comando protegido: a presença dela veta qualquer aproximação. */
    fun isGuarded(word: String): Boolean = word in guarded && word !in simple

    fun knows(word: String): Boolean = word in known

    fun starts(word: String): Boolean = root.words?.containsKey(word) == true

    /** Palavra do catálogo mais parecida com [word], ou null quando nenhuma chega perto. */
    fun closest(word: String): Close? {
        val sound = FuzzyMatcher.phonetic(word)
        var best: Close? = null
        for (candidate in vocabulary) {
            // As chaves prontas evitam refazer a fonética de todo o catálogo a cada palavra.
            val value = if (similarity === FuzzyMatcher) FuzzyMatcher.ofKeys(sound, candidate.sound, minOf(word.length, candidate.text.length))
            else similarity.of(word, candidate.text)
            if (value >= THRESHOLD && value > (best?.similarity ?: 0f)) best = Close(candidate.text, value)
        }
        return best
    }

    private fun add(node: Node, command: CommandDefinition, parts: List<Part>, at: Int) {
        if (at == parts.size) {
            val ends = node.ends ?: ArrayList<CommandDefinition>(1).also { node.ends = it }
            if (ends.none { it.id == command.id }) ends += command
            return
        }
        val part = parts[at]
        if (part.optional) add(node, command, parts, at + 1)
        when (part) {
            is Part.Literal -> add(child(node, Part.Literal(part.word, false)) { learn(command, part.word); listOf(part.word) }, command, parts, at + 1)
            is Part.Words -> {
                val words = registry.words.getValue(part.name)
                words.forEach { learn(command, it) }
                add(child(node, Part.Words(part.name, false)) { words }, command, parts, at + 1)
            }
            is Part.Value -> {
                val next = Node()
                val edges = node.values ?: ArrayList<Edge>(2).also { node.values = it }
                // O mesmo parâmetro do mesmo comando continua no mesmo ramo.
                val same = edges.firstOrNull { it.command === command && it.spec.name == part.name && it.known == part.known && it.fixed == part.fixed }
                if (same == null) edges += Edge(command, command.parameters.first { it.name == part.name }, part.known, part.fixed, next)
                add(same?.next ?: next, command, parts, at + 1)
            }
            is Part.Rest -> add(node.rest ?: Node().also { node.rest = it }, command, parts, at + 1)
        }
    }

    private fun learn(command: CommandDefinition, words: String) {
        val target = if (command.risk == RiskLevel.SIMPLE) simple else guarded
        words.split(' ').forEach { target += it }
    }

    private inline fun child(node: Node, key: Part, words: () -> List<String>): Node {
        val accepted = words()
        val parts = node.parts ?: HashMap<Part, Node>().also { node.parts = it }
        return parts[key] ?: Node().also { target ->
            parts[key] = target
            accepted.forEach { connect(node, it.split(' '), target) }
        }
    }

    private fun connect(from: Node, words: List<String>, target: Node) {
        var node = from
        words.forEachIndexed { i, word ->
            val next = if (i == words.lastIndex) target else Node()
            val edges = node.words ?: HashMap<String, MutableList<Node>>().also { node.words = it }
            edges.getOrPut(word) { ArrayList(1) } += next
            node = next
        }
    }

    private companion object { const val THRESHOLD = 0.7f }
}
