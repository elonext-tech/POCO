package com.elonext.poco.instant.intent

import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.language.Token
import com.elonext.poco.instant.registry.CommandRegistry
import com.elonext.poco.instant.registry.Fillers
import com.elonext.poco.instant.registry.Part
import com.elonext.poco.instant.registry.Phrase

/**
 * Segunda chance para comandos simples e sem valor: as partes de uma frase do catálogo em qualquer ordem, com conversa
 * em volta. Só conversa conhecida mantém a certeza alta; palavra estranha faz perguntar e sinal de relato descarta.
 */
internal class ConceptReader(private val registry: CommandRegistry, private val graph: PhraseGraph) {
    private class Signature(val command: CommandDefinition, val parts: List<Part>)

    private val signatures = ArrayList<Signature>()
    private val byWord = HashMap<String, MutableSet<Part>>()
    private val byCommand = HashMap<String, MutableSet<String>>()

    init {
        registry.commands.filter { command -> command.risk == RiskLevel.SIMPLE && !registry.isExternal(command.id) && command.parameters.none { it.required } }.forEach { command ->
            val own = byCommand.getOrPut(command.id) { HashSet() }
            command.phrases.map { Phrase.parse(command.id, it) }.forEach { phrase ->
                val fixed = phrase.filter { it is Part.Words || it is Part.Literal }
                fixed.forEach { part -> forms(part).forEach { own += it.split(' ') } }
                val needed = fixed.filterNot { it.optional }.map { if (it is Part.Words) Part.Words(it.name, false) else it }
                if (phrase.all { it in fixed } && needed.size >= 2) {
                    signatures += Signature(command, needed)
                    needed.forEach { part -> forms(part).forEach { byWord.getOrPut(it) { HashSet() } += part } }
                }
            }
        }
    }

    private fun forms(part: Part): List<String> = when (part) {
        is Part.Words -> registry.words.getValue(part.name)
        is Part.Literal -> listOf(part.word)
        is Part.Value, is Part.Rest -> emptyList()
    }

    /** [strange]: palavra de comando protegido, que veta a leitura. */
    fun read(tokens: List<Token>, from: Int, to: Int, strange: (String) -> Boolean): Interpretation? {
        if (to - from > MAX_WORDS || (from until to).any { vetoes(tokens[it].text) || strange(tokens[it].text) }) return null
        if ((from until to - 1).any { tokens[it].text in CEASING && tokens[it + 1].text == "de" }) return null
        val places = HashMap<Part, MutableList<IntRange>>()
        for (start in from until to) for (length in 1..minOf(MAX_FORM, to - start)) {
            val form = if (length == 1) tokens[start].text else (start until start + length).joinToString(" ") { tokens[it].text }
            byWord[form]?.forEach { places.getOrPut(it) { ArrayList(1) } += start until start + length }
        }
        if (places.size < 2) return null
        var size = 0
        val best = LinkedHashMap<String, Set<Int>>()
        for (signature in signatures) {
            if (signature.parts.size < size || signature.parts.any { it !in places }) continue
            val used = place(signature.parts, places) ?: continue
            if (used.size > size) { best.clear(); size = used.size }
            if (used.size == size) best.putIfAbsent(signature.command.id, used)
        }
        val rated = best.mapNotNull { (id, used) -> rate(id, used, tokens, from, to)?.let { id to it } }
        return when {
            rated.isEmpty() -> null
            rated.size > 1 -> Interpretation.Ambiguous(rated.map { it.first })
            else -> Interpretation.Command(rated[0].first, emptyMap(), rated[0].second, MatchKind.EXACT)
        }
    }

    /** Cada parte ocupa palavras próprias: "liga" sozinha não vale por ação e objeto. */
    private fun place(parts: List<Part>, places: Map<Part, List<IntRange>>): Set<Int>? {
        val used = HashSet<Int>()
        for (part in parts) {
            val spot = places.getValue(part).firstOrNull { range -> range.none { it in used } } ?: return null
            used += spot
        }
        return used
    }

    /** null quando a sobra indica outro pedido, um sujeito ("minha mãe liga...") ou conversa demais. */
    private fun rate(id: String, used: Set<Int>, tokens: List<Token>, from: Int, to: Int): Float? {
        val own = byCommand.getValue(id)
        val action = (from until to).firstOrNull { it in used && graph.isVerb(tokens[it].text) } ?: return null
        // "abre o X pra eu ouvir um som": o que vem na finalidade não é o objeto do pedido.
        val purpose = (action until to - 2).firstOrNull { tokens[it].text == "para" && tokens[it + 1].text in DOER && tokens[it + 2].text.endsWith("r") }
        if (purpose != null && used.any { it > purpose }) return null
        var clause = action
        while (clause > from && !tokens[clause].breakBefore) clause--
        // "essa música toca muito" descreve; "preciso da lanterna acende aí" pede.
        if ((clause until action).any { it in used } && (clause until action).none { tokens[it].text in NEEDS }) return null
        var strange = 0
        var state = 0
        for (i in from until to) {
            val word = tokens[i].text
            if (word == "esta" || word == "ficou" || word == "ficando") { state = STATE_REACH; continue }
            val described = state > 0
            state--
            // "tá muito alto": o que vem depois de "tá" descreve a situação, não pede nada.
            if (i in used || word in Fillers.ALL || word in TALK || described && !graph.isVerb(word)) continue
            if (graph.isVerb(word) || graph.knows(word) && word !in own) return null
            // "tira a música da playlist": em mídia, o segundo objeto muda o pedido.
            if (word in own && registry[id]?.executor != ExecutorKind.MEDIA) continue
            if (i in clause until action) return null
            strange++
        }
        return when {
            strange == 0 -> 0.87f
            strange <= MAX_STRANGE -> 0.7f
            else -> null
        }
    }

    private fun vetoes(word: String) = word in VETO || word[0] in '0'..'9' || PAST.any { word.length > 3 && word.endsWith(it) }

    companion object {
        private const val MAX_WORDS = 14
        private val DOER = setOf("eu", "mim", "nos", "gente", "a")
        private const val MAX_FORM = 3
        private const val MAX_STRANGE = 2
        private const val STATE_REACH = 3
        val CEASING = setOf("para", "pare", "parar", "deixa", "deixe", "chega", "nada")
        private val NEEDS = setOf("preciso", "precisando", "queria", "gostaria")
        private val PAST = listOf("ou", "iu", "ei", "ava", "avam", "aram", "iram", "eram", "aria", "eria", "iria", "asse", "esse", "isse")

        /** Negação, condição, relato, pergunta, terceira pessoa e valores que esta leitura não sabe extrair. */
        private val VETO = setOf(
            "nao", "nunca", "nem", "jamais", "nenhum", "nenhuma", "sem", "se", "caso", "quando", "enquanto", "antes", "senao", "ele", "ela", "eles", "elas", "dele", "dela", "deles", "delas", "alguem", "ninguem",
            "ontem", "anteontem", "era", "foi", "fui", "disse", "falou", "diz", "dizem", "acho", "parece", "porque", "como", "qual", "quais", "quem", "quanto", "quantos", "quantas", "onde", "sobre", "amanha", "sempre", "ou",
            "maximo", "minimo", "metade", "talo", "todo", "toda", "tudo", "zero", "depois", "mas", "seu", "sua", "gosto", "odeio", "historia", "significa", "serve", "funciona", "sozinho", "sozinha", "outro", "outra",
        )

        /** Conversa que acompanha um pedido sem mudar o que ele é. */
        private val TALK = setOf(
            "que", "e", "para", "com", "preciso", "precisando", "precisamos", "queria", "gostaria", "casa", "escuro", "escura", "escuridao", "breu", "claro", "clara", "muito", "muita", "demais", "tao", "meio", "mais",
            "alto", "alta", "baixo", "baixa", "forte", "fraco", "urgente", "pressa", "correndo", "entao", "mesmo", "vai", "viu", "ne", "visse", "favorzinho", "filho", "filha", "gente", "nos", "tocando", "ver", "enxergar", "usar", "ouvir", "escutar", "dormir", "barulho",
            "por", "tenho", "temos", "tiver", "isso", "aquilo", "coisa", "negocio", "trem", "treco", "bagulho", "danado", "danada", "bendito", "bendita", "querido", "querida", "assim", "ali", "bom", "boa", "eh", "ah", "vez", "instante", "minutinho", "momento", "momentinho", "jeito",
        )
    }
}
