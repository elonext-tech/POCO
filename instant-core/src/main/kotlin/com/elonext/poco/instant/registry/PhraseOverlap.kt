package com.elonext.poco.instant.registry

/** Palavras sem peso, puladas entre as partes fixas de uma frase. Negação nunca entra aqui. */
internal object Fillers {
    val ARTICLES = setOf("o", "a", "os", "as", "um", "uma", "uns", "umas", "de", "do", "da", "dos", "das")

    val ALL = ARTICLES + setOf(
        "em", "no", "na", "nos", "nas", "ja", "logo", "agora", "aqui", "la", "so", "bem", "meu", "minha", "meus", "minhas", "seu", "sua", "esse", "essa", "este", "esta", "desse", "dessa", "deste", "desta", "nesse", "nessa", "neste", "nesta", "me",
        "celular", "telefone", "aparelho", "poco", "rapido", "rapidinho", "pouco", "pouquinho", "bocado", "bocadinho", "tiquinho", "tantinho", "tiquin", "tantin", "tico", "cedo", "baixinho", "cadinho", "pouquim", "mesmo", "aquele", "aquela", "vai", "favor", "tambem", "voce", "eu", "ao", "1", "novo", "depressa", "hoje", "pode", "poderia", "quero", "ainda",
    )
}

/** Diz se alguma forma de uma frase nova seria reconhecida por um comando protegido, sem gerar as combinações das classes. */
internal class PhraseOverlap(private val words: Map<String, List<String>>, protected: List<List<Part>>) {
    private class State(val end: Boolean = false) {
        val words = HashMap<String, MutableList<State>>()

        /** Aceita qualquer palavra. */
        val any = ArrayList<State>()

        /** Passagem sem consumir palavra. */
        val empty = ArrayList<State>()
    }

    private val guard = State().also { start -> protected.forEach { start.empty += build(it, repeats = true) } }

    fun captures(phrase: List<Part>): Boolean {
        val pending = ArrayDeque(listOf(build(phrase, repeats = false) to guard))
        val seen = HashSet(pending)
        fun visit(a: State, b: State) { if (seen.add(a to b)) pending += a to b }
        while (pending.isNotEmpty()) {
            val (mine, theirs) = pending.removeFirst()
            if (mine.end && theirs.end) return true
            mine.empty.forEach { visit(it, theirs) }
            theirs.empty.forEach { visit(mine, it) }
            mine.words.forEach { (word, targets) ->
                val accepted = theirs.words[word].orEmpty() + theirs.any
                targets.forEach { target ->
                    if (word in Fillers.ALL) visit(target, theirs)
                    accepted.forEach { visit(target, it) }
                }
            }
            // O valor de um parâmetro novo só cabe onde o protegido aceita texto livre.
            mine.any.forEach { target -> theirs.any.forEach { visit(target, it) } }
        }
        return false
    }

    private fun build(parts: List<Part>, repeats: Boolean): State {
        val start = State()
        var from = start
        parts.forEachIndexed { i, part ->
            val to = State(end = i == parts.lastIndex)
            if (part.optional) from.empty += to
            when (part) {
                is Part.Literal -> connect(from, part.word, to)
                is Part.Words -> words.getValue(part.name).forEach { connect(from, it, to) }
                is Part.Value -> if (part.fixed != null) from.empty += to else {
                    from.any += to
                    if (repeats) to.any += to
                }
                is Part.Rest -> { from.empty += to; to.any += to }
            }
            from = to
        }
        return start
    }

    private fun connect(from: State, text: String, to: State) {
        val parts = text.split(' ')
        var state = from
        parts.forEachIndexed { i, word ->
            val next = if (i == parts.lastIndex) to else State()
            state.words.getOrPut(word) { ArrayList(1) } += next
            state = next
        }
    }
}
