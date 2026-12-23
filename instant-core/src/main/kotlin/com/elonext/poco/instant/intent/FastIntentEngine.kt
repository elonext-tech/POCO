package com.elonext.poco.instant.intent

import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.contracts.ComplexKind
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.IntentEngine
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.ParameterProblem
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.contracts.Similarity
import com.elonext.poco.instant.language.FuzzyMatcher
import com.elonext.poco.instant.language.LanguageNormalizer
import com.elonext.poco.instant.language.NormalizedText
import com.elonext.poco.instant.language.SpokenNumbers
import com.elonext.poco.instant.language.Token
import com.elonext.poco.instant.registry.CommandRegistry
import com.elonext.poco.instant.registry.Fillers

/**
 * Interpreta um comando em português sem modelo de linguagem. O grafo de frases é montado na primeira consulta.
 *
 * Confiança = 1 - 0,03 (apelido) - 0,01 por palavra sobrando (até 0,05) - 0,8 x a diferença de cada correção
 * - 0,05 (comando no meio de outra fala), nunca abaixo de 0,5.
 * Aplicativo desconhecido: até 0,85, ou 0,75 com nome comprido. Partes soltas da frase: 0,87, ou 0,70 com palavra estranha.
 */
public class FastIntentEngine(
    private val registry: CommandRegistry,
    private val names: AppNames,
    private val similarity: Similarity = FuzzyMatcher,
) : IntentEngine {
    private val graph by lazy { PhraseGraph(registry, similarity) }
    private val concepts by lazy { ConceptReader(registry, graph) }

    override fun interpret(text: String): Interpretation {
        val normalized = denials(LanguageNormalizer.normalize(text))
        if (normalized.overlong || normalized.tokens.isEmpty()) return Interpretation.Unknown
        val effort = Effort()
        val catalog = Reading(normalized, effort).resolve(0, normalized.tokens.size, 0) ?: glued(normalized, effort)
        // Esgotar o orçamento de busca nunca vira palpite.
        if (effort.exhausted) return Interpretation.Unknown
        if (retraction(normalized.tokens) != null && !(catalog is Interpretation.Command && registry[catalog.commandId]?.risk != RiskLevel.SIMPLE)) amended(normalized, catalog)?.let { return it }
        val heard = structured(normalized, catalog)
        if (heard == null || heard is Interpretation.Command && withdrawn(normalized.tokens, heard)) return Interpretation.Unknown
        // "pesquisa um lugar no mapa": lugar, coisa e alguém não são valores; falta dizer qual.
        if (heard is Interpretation.Command && !registry.isExternal(heard.commandId)) heard.parameters.entries.firstOrNull { (_, value) -> value is Parameter.Text && value.value.trim().lowercase() in INDEFINITE }
            ?.let { return Interpretation.Incomplete(heard.commandId, it.key, ParameterProblem.MISSING) }
        // "instala o tiktok não tá caro", sem a vírgula: o "não" pode ser recusa ou parte da busca. Pergunta antes.
        val doubtful = heard is Interpretation.Command && registry[heard.commandId]?.executor == ExecutorKind.LINK && normalized.tokens.any { it.text in NEGATIONS }
        // "chegando em casa, abre o spotify": o gerúndio na frente diz quando fazer.
        val moment = heard is Interpretation.Command && normalized.tokens.first().text.let { it.length > 5 && GERUND.any(it::endsWith) } && normalized.tokens.any { it.breakBefore }
        // "liga a lanterna, desculpa, foi engano": houve correção e o que veio depois não é outro pedido.
        val corrected = heard is Interpretation.Command && registry[heard.commandId]?.risk == RiskLevel.SIMPLE && registry[heard.commandId]?.executor !in setOf(ExecutorKind.CONTROL, ExecutorKind.LINK) && retraction(normalized.tokens) != null
        if (moment || corrected) return heard.copy(confidence = minOf(heard.confidence, 0.7f))
        return if (doubtful) heard.copy(confidence = minOf(heard.confidence, 0.8f)) else heard
    }

    /**
     * O catálogo tem a palavra final sobre o que reconheceu por inteiro. A estrutura entra quando ele não entendeu, quando tomou por
     * nome de aplicativo um trecho que não conhece ou quando só ouviu "mais"/"menos" em uma frase que fala do som.
     */
    private fun structured(text: NormalizedText, catalog: Interpretation?): Interpretation? {
        val command = catalog as? Interpretation.Command
        if (command != null && (command.commandId == "context.more" || command.commandId == "context.less")) return loudness(text.tokens, command)
        val guess = command?.commandId == "app.open" && command.confidence <= 0.85f && (command.parameters["app"] as? Parameter.Text)?.let { names.find(it.value).none { app -> app.exact } } == true
        // "o volume, baixa um pouco": o ajuste solto ficou ambíguo porque o objeto veio antes dele.
        val loose = catalog is Interpretation.Ambiguous && text.tokens.any { it.breakBefore } && catalog.commandIds.any { it == "context.more" || it == "context.less" }
        val asking = text.tokens.none { it.breakBefore } && text.tokens.any { it.text in setOf("como", "porque", "qual", "quem") }
        if (asking && catalog is Interpretation.Complex) return catalog
        val open = loose || catalog == null || guess || catalog is Interpretation.Complex && catalog.kind == ComplexKind.KNOWLEDGE || catalog is Interpretation.Incomplete && (catalog.commandId == "app.open" || catalog.commandId == "phone.dial")
        if (!open || text.tokens.any { graph.isGuarded(it.text) && it.text !in SHARED }) return catalog
        val framed = frames.read(text)
        // Sobre um nome desconhecido, a leitura do catálogo já basta: quem procura o aplicativo é o aparelho.
        if (guess && framed is Interpretation.Command && framed.commandId == "app.open" && names.find((framed.parameters["app"] as Parameter.Text).value).none { it.exact }) return catalog.takeUnless { deferred(text.tokens) }
        return framed ?: catalog.takeUnless { guess && deferred(text.tokens) }
    }

    private val frames by lazy {
        FrameReader(registry, names) { original, tokens -> Reading(NormalizedText(original, tokens), Effort()).resolve(0, tokens.size, MAX_DEPTH) }
    }

    /** "abre o zap mais tarde", "abre o zap amanhã": pedido para outra hora não é nome de aplicativo. */
    private fun deferred(tokens: List<Token>): Boolean = tokens.indices.any { i ->
        tokens[i].text in LATER || tokens[i].text == "mais" && tokens.getOrNull(i + 1)?.text in setOf("tarde", "logo")
    }

    /** "tá muito baixo, aumenta": alto e baixo falam do som; sem isso, "aumenta" repete o último ajuste. */
    private fun loudness(tokens: List<Token>, command: Interpretation.Command): Interpretation {
        val state = tokens.indices.any { i -> i > 0 && tokens[i].text in LOUDNESS && (tokens[i - 1].text == "esta" || tokens[i - 1].text in DEGREES) }
        // "o brilho tá muito baixo, aumenta": o assunto é outro, então não é o som.
        val sound = tokens.all { it.text in Fillers.ALL || it.text in LOUDNESS || it.text in DEGREES || it.text in SPOKEN_OF_SOUND || graph.isVerb(it.text) }
        if (!sound) return command
        val id = if (command.commandId == "context.more") "volume.up" else "volume.down"
        return if (state && registry[id] != null) Interpretation.Command(id, emptyMap(), 0.87f, MatchKind.EXACT) else command
    }

    /** Posição e tamanho da última marca de correção falada: "digo", "aliás" ou um "não" entre pausas. */
    private fun retraction(tokens: List<Token>): IntRange? {
        for (i in tokens.size - 2 downTo 1) {
            CORRECTIONS.firstOrNull { words -> i + words.size < tokens.size && words.indices.all { tokens[i + it].text == words[it] } }?.let { return i until i + it.size }
            if (tokens[i].text == "nao" && tokens[i].breakBefore && tokens[i + 1].breakBefore) return i..i
        }
        return null
    }

    /**
     * "abre o zap, não, abre o insta", "me acorda às sete, aliás às oito": vale o que veio depois. Se só o objeto ou o valor foi
     * trocado, o começo do primeiro pedido completa a frase e o motor pergunta antes. O pedido retirado nunca é executado.
     */
    private fun amended(text: NormalizedText, catalog: Interpretation?): Interpretation? {
        val mark = retraction(text.tokens) ?: return null
        val left = text.tokens.subList(0, mark.first)
        val right = text.tokens.subList(mark.last + 1, text.tokens.size)
        fun hear(tokens: List<Token>) = Effort().let { effort -> Reading(NormalizedText(text.original, tokens), effort).resolve(0, tokens.size, 0).takeUnless { effort.exhausted } }
        val first = hear(left) as? Interpretation.Command ?: return null
        if (registry[first.commandId]?.risk != RiskLevel.SIMPLE || registry[first.commandId]?.executor in setOf(ExecutorKind.LINK, ExecutorKind.CONTROL)) return null
        val again = hear(right)
        if (again is Interpretation.Command && !(again.commandId == "app.open" && again.confidence <= 0.85f) && graph.isVerb(right.first().text)) return if (registry[again.commandId]?.risk == RiskLevel.SIMPLE) lower(again, 0.05f) else again
        if (right.any { it.text in NEGATIONS }) return null
        // "liga a lanterna, não, desliga": só a ação mudou, o objeto continua o mesmo.
        val other = right.all { graph.isVerb(it.text) }
        if (other) return left.indices.firstOrNull { graph.isVerb(left[it].text) }?.let { hear(right + left.drop(it + 1)) as? Interpretation.Command }
            ?.takeIf { it.commandId != first.commandId && it.commandId != "app.open" && registry[it.commandId]?.risk == RiskLevel.SIMPLE }?.let { it.copy(confidence = minOf(it.confidence, 0.7f)) }
        for (keep in left.size - 1 downTo 1) {
            val whole = hear(left.subList(0, keep) + right) as? Interpretation.Command ?: continue
            val known = whole.commandId != "app.open" || whole.confidence > 0.85f
            if (known && registry[whole.commandId]?.risk == RiskLevel.SIMPLE && (whole.commandId != first.commandId || whole.parameters != first.parameters)) return whole.copy(confidence = minOf(whole.confidence, 0.7f))
        }
        return null
    }

    /** "me acorda às sete, aliás às oito", "abre o zap, nada disso", "eu abri o zap": o pedido foi retirado, corrigido ou já aconteceu. */
    private fun withdrawn(tokens: List<Token>, command: Interpretation.Command): Boolean {
        val definition = registry[command.commandId]
        if (definition?.executor == ExecutorKind.CONTROL || definition?.risk != RiskLevel.SIMPLE) return false
        // "pesquisa nada disso": sem pausa, faz parte do texto procurado.
        val quoted = definition.executor == ExecutorKind.LINK
        return tokens.indices.any { i ->
            (!quoted || tokens[i].breakBefore) && RETRACTIONS.any { words -> i + words.size <= tokens.size && words.indices.all { tokens[i + it].text == words[it] } } ||
                tokens[i].text == "abri" && (i > 0 && tokens[i - 1].text in TELLERS || i > 1 && tokens[i - 2].text == "eu")
        }
    }

    /**
     * "num" é "não" dito depressa ou "em um". Só é "em um" depois de um verbo e longe de outro:
     * "coloca num volume de 30", mas "mano, num abre o zap". Na dúvida, nega.
     */
    private fun denials(text: NormalizedText): NormalizedText {
        if (text.tokens.none { it.text in SLURRED }) return text
        var verb = false
        val tokens = text.tokens.mapIndexed { i, token ->
            if (token.text !in SLURRED) { verb = verb || graph.isVerb(token.text) || i == 0 && graph.starts(token.text); return@mapIndexed token }
            val next = text.tokens.getOrNull(i + 1)?.text
            val denies = !verb || next == null || next in AUXILIARIES || graph.isVerb(next)
            Token(if (denies) "nao" else "em", token.start, token.end, token.breakBefore)
        }
        return NormalizedText(text.original, tokens)
    }

    /** "ligaalanterna", "abreozap": a transcrição juntou as palavras. Só vale para comando simples, com certeza menor. */
    private fun glued(text: NormalizedText, effort: Effort): Interpretation? {
        val at = text.tokens.indexOfFirst { it.text.length in GLUED && it.end - it.start == it.text.length && !graph.knows(it.text) }
        if (at < 0 || text.tokens.size > MAX_GLUED_WORDS) return null
        val token = text.tokens[at]
        val pieces = split(token.text) ?: return null
        val spaced = text.original.substring(0, token.start) + pieces.joinToString(" ") + text.original.substring(token.end)
        val normalized = denials(LanguageNormalizer.normalize(spaced))
        if (normalized.tokens.any { it.text in NEGATIONS || graph.isGuarded(it.text) && names.find(it.text).none { app -> app.exact } }) return null
        val command = Reading(normalized, effort).resolve(0, normalized.tokens.size, 0) as? Interpretation.Command ?: return null
        if (registry[command.commandId]?.risk != RiskLevel.SIMPLE) return null
        return lower(command, 0.1f).copy(match = MatchKind.FUZZY)
    }

    /** Menor quantidade de palavras do catálogo que forma [word]; o final pode ser um aplicativo conhecido. */
    private fun split(word: String): List<String>? {
        val best = arrayOfNulls<List<String>>(word.length + 1)
        best[0] = emptyList()
        for (end in 1..word.length) for (start in 0 until end) {
            val before = best[start] ?: continue
            val piece = word.substring(start, end)
            val valid = piece in ARTICLES || (piece.length > 2 && graph.knows(piece)) || (start > 0 && end == word.length && names.find(piece).any { it.exact })
            if (valid && before.size + 1 < (best[end]?.size ?: Int.MAX_VALUE)) best[end] = before + piece
        }
        return best[word.length]?.takeIf { it.size > 1 }
    }

    private inner class Reading(private val text: NormalizedText, private val effort: Effort) {
        private val tokens = text.tokens
        private val matcher = PhraseMatcher(registry, graph, names, text, effort)

        /** null quando nada foi reconhecido e a frase também não é pergunta nem pedido de criação. */
        fun resolve(from: Int, to: Int, depth: Int): Interpretation? {
            if (from >= to || depth > MAX_DEPTH || !effort.spend(to - from)) return null
            val negation = (from until to).firstOrNull { tokens[it].text in NEGATIONS } ?: -1
            // "não, abre o zap" corrige o que veio antes; sem a pausa escrita, continua sendo negação.
            if (negation == from && from + 1 < to && tokens[from + 1].breakBefore) {
                val rest = resolve(from + 1, to, depth + 1)
                return if (rest is Interpretation.Command) lower(rest, 0.05f) else rest
            }
            if (negation > from) denied(from, negation, to)?.let { return it }
            var whole = matcher.match(from, to, exactOnly = true)
            if (whole.isEmpty() || whole.first().unknownApp || whole.first().problem != null) {
                // Dois pedidos ligados por "e" ou pausa aparecem antes de qualquer correção de escrita.
                if (negation < 0) split(from, to, depth, loose = false)?.let { return it }
                whole = matcher.match(from, to)
            }
            // "instala o tiktok não, tá caro": com pausa depois, o "não" nega; não é parte do nome procurado.
            if (negation > from && whole.firstOrNull()?.command?.executor == ExecutorKind.LINK && (negation until to - 1).any { tokens[it].text in NEGATIONS && tokens[it + 1].breakBefore }) {
                return Interpretation.Negated(whole.first().command.id)
            }
            asked(from, to, whole, depth)?.let { return it }
            // "liga pro 190 que tão brigando", "faltam quantos dias pra 15 de março, é meu aniversário": o valor é só o começo.
            if (negation < 0 && whole.firstOrNull()?.problem?.second == ParameterProblem.INVALID) (clauses(from, to, depth) as? Interpretation.Command)?.let { return it }
            // "não precisa mais" é frase do catálogo; em qualquer outra, o "não" nega.
            if (negation >= 0 && whole.firstOrNull()?.command?.executor == ExecutorKind.CONTROL) return outcome(whole)
            if (whole.isEmpty()) ceasing(from, to)?.let { return it }
            if (negation < 0) purpose(from, to, whole, depth)?.let { return it }
            if (negation >= 0 || whole.isNotEmpty()) split(from, to, depth, loose = false)?.let { return it }
            if (whole.isEmpty()) arithmetic(from, to)?.let { return it }
            if (whole.isEmpty() && creation(from, if (negation < 0) to else negation)) return Interpretation.Complex(ComplexKind.INFERENCE)
            if (whole.isEmpty() && negation < 0) needed(from, to, depth)?.let { return it }
            if (whole.isEmpty() && negation < 0) {
                protectedClause(from, to, depth)?.let { return it }
                clauses(from, to, depth)?.let { return it }
                if (!question(from, to)) concepts.read(tokens, from, to, matcher::sensitive)?.let { return it }
            }
            if (negation < 0 && (whole.isEmpty() || whole.first().unknownApp) && to - from <= MAX_LOOSE_WORDS) split(from, to, depth, loose = true)?.let { return it }
            // "instala o tiktok não": a última palavra nega até comando com texto livre, salvo "dizendo que não".
            if (tokens[to - 1].text in NEGATIONS && to - from > 1 && !(tokens[to - 2].text in QUOTING && whole.any { it.command.executor == ExecutorKind.MESSAGE })) {
                var end = to - 1
                while (end > from && tokens[end - 1].text in NEGATIONS) end--
                matcher.match(from, end).firstOrNull()?.let { return Interpretation.Negated(it.command.id) }
            }
            if (negation >= 0 && whole.isEmpty()) clauses(from, to, depth, reasonsOnly = true)?.let { return it }
            if (negation >= 0 && whole.none { freeText(it) }) negated(from, to, negation, depth)?.let { return it }
            if (whole.firstOrNull()?.unknownApp == true) belonging(from, to)?.let { return it }
            if (whole.isNotEmpty()) return if (negation >= 0 && whole.none { freeText(it) }) null else outcome(whole)
            return complex(from, to)
        }

        /** "preciso da câmera", "tô precisando de um timer de 5 minutos": o que falta é o pedido. */
        private fun needed(from: Int, to: Int, depth: Int): Interpretation? {
            val at = (from until minOf(to, from + 2)).firstOrNull { tokens[it].text in NEEDING } ?: return null
            if ((from until at).any { tokens[it].text != "estou" && tokens[it].text != "to" && tokens[it].text != "eu" } || at + 2 >= to || tokens[at + 1].text !in POSSESSIVE) return null
            return (resolve(at + 2, to, depth + 1) as? Interpretation.Command)?.let { lower(it, 0.03f) } ?: resolve(at + 2, to, depth + 1) as? Interpretation.Incomplete
        }

        /** "é" não liga dois pedidos; sem acento não dá para saber, e vale como "e". */
        private fun connects(at: Int): Boolean = tokens[at].text in CONNECTORS && text.original[tokens[at].start] !in "éÉ"

        /** Dois pedidos na mesma frase: devolve os dois, nunca executa só um. [loose] procura também onde não há "e" nem pausa. */
        private fun split(from: Int, to: Int, depth: Int, loose: Boolean): Interpretation? {
            for (cut in from + 1 until to) {
                val connector = connects(cut)
                if (!loose && !connector && !tokens[cut].breakBefore) continue
                var next = cut
                while (next < to && tokens[next].text in CONNECTORS) next++
                if (next == to) continue
                // Sem "e" nem pausa, só uma palavra exata do catálogo pode abrir o segundo pedido.
                val marked = connector || tokens[cut].breakBefore
                if (!marked && (!graph.starts(tokens[next].text) || cut == from + 1 && tokens[from].text == "para")) continue
                val left = matcher.match(from, cut, exactOnly = !marked).firstOrNull() ?: continue
                if (left.unknownApp && !marked) continue
                val right = resolve(next, to, depth + 1)
                    ?: if (tokens[next].text == "para" && next + 1 < to) resolve(next + 1, to, depth + 1) else null
                if (marked) (same(left, right) ?: echoed(left, from, cut, next, to, depth))?.let { return it }
                // "bora de Free Fire, abre aí" e "esquece, não precisa mais" repetem o mesmo pedido.
                if (marked && command(right) == left.command.id && !left.unknownApp && (right is Interpretation.Incomplete || left.command.executor == ExecutorKind.CONTROL)) {
                    return outcome(listOf(left))?.let { if (it is Interpretation.Command) lower(it, 0.05f) else it }
                }
                val ids = when (right) {
                    is Interpretation.Command -> if (!marked && right.match == MatchKind.FUZZY) emptyList() else listOf(right.commandId)
                    is Interpretation.Incomplete -> listOf(right.commandId)
                    is Interpretation.Ambiguous -> right.commandIds
                    is Interpretation.Negated -> listOfNotNull(right.commandId)
                    else -> if (connector) carried(left, from, next, to, depth) ?: listOfNotNull(left.command.id.takeIf { tokens[cut].text == "ou" }) else emptyList()
                }
                // "desinstala o jogo, não quero mais": a explicação não é um segundo pedido.
                if (left.command.executor == ExecutorKind.NONE && tokens[next].text in NEGATIONS && ids.all { it == "control.cancel" || it.startsWith("context.") }) continue
                // O mesmo pedido protegido dito duas vezes continua sendo um só.
                if (left.command.executor == ExecutorKind.NONE && ids.isNotEmpty() && ids.all { it == left.command.id }) return outcome(listOf(left))
                // "volume no talo, em 100%": o número solto repete o valor.
                if (left.command.executor == ExecutorKind.VOLUME && right is Interpretation.Command && right.commandId == "util.calc" && tokens[to - 1].text[0] in '0'..'9' && (next until to - 1).all { tokens[it].text == "em" || tokens[it].text == "a" }) continue
                // "quero instalar uma coisa, desliga o antivírus": só o pedido protegido está completo.
                if (left.problem != null && right is Interpretation.Command && registry[right.commandId]?.risk != RiskLevel.SIMPLE) return right
                if (ids.isNotEmpty()) return Interpretation.Ambiguous(listOf(left.command.id) + ids)
            }
            return null
        }

        /** "abre a câmera e depois o zap": o segundo objeto usa o mesmo verbo. */
        private fun carried(left: Candidate, from: Int, next: Int, to: Int, depth: Int): List<String>? {
            if (left.unknownApp || left.command.risk != RiskLevel.SIMPLE || !graph.isVerb(tokens[from].text)) return null
            val again = Reading(NormalizedText(text.original, listOf(tokens[from]) + tokens.subList(next, to)), effort)
            val right = again.resolve(0, to - next + 1, depth + 1) as? Interpretation.Command ?: return null
            val app = (right.parameters["app"] as? Parameter.Text)?.value
            return if (app != null && names.find(app).none { it.exact }) null else listOf(right.commandId)
        }

        private fun negated(from: Int, last: Int, at: Int, depth: Int): Interpretation? {
            // "não para a música não": o reforço no fim não é outro pedido.
            var to = last
            while (to - 1 > at && tokens[to - 1].text in NEGATIONS) to--
            // "não consigo ouvir, aumenta o volume": a negação ficou na outra oração.
            val pause = (at + 1 until to).lastOrNull { tokens[it].breakBefore }
            if (pause != null) {
                val request = resolve(pause, to, depth + 1)
                if (request is Interpretation.Command) {
                    if (registry[request.commandId]?.risk != RiskLevel.SIMPLE) return lower(request, 0.05f)
                    val careful = explained(request, from, pause)
                    val refused = suffix(at + 1, pause)
                    return if (refused == null || tokens[at + 1].text in COMPLAINTS) careful else Interpretation.Ambiguous(listOf(refused, request.commandId))
                }
            }
            // "o zap dela não abre", "minha mãe não sabe usar o wi-fi": o "não" tem outro sujeito, é relato.
            if (at > from + 1 && tokens[from].text in DETERMINERS && (from + 1..at).none { tokens[it].breakBefore } && matcher.match(from, at).isEmpty()) return null
            val thing = at == from + 1 && !tokens[at].breakBefore && !graph.isVerb(tokens[from].text) && (graph.knows(tokens[from].text) || matcher.find(tokens[from].text).any { it.exact })
            if (thing && matcher.match(at + 1, to).firstOrNull()?.let { it.problem != null || it.values.isEmpty() && to - at == 2 } == true) return null
            // "abre o outro, não esse", "aumenta aí, não tô ouvindo": o "não" explica o pedido.
            if (at > from && tokens[at].breakBefore && at + 1 < to && (tokens[at + 1].text in COMPLAINTS || (at + 1 until to).all { tokens[it].text in POINTING })) {
                (outcome(matcher.match(from, at)) as? Interpretation.Command)?.let { return explained(it, at + 1, to) }
            }
            suffix(at + 1, to)?.let { return Interpretation.Negated(it) }
            // "abre o zap não"
            matcher.match(from, at).firstOrNull()?.let { return Interpretation.Negated(it.command.id) }
            return null
        }

        /** "temporizador de 15 minutos pro macarrão", "abre o insta para ver as fotos": a finalidade não muda o pedido. */
        private fun purpose(from: Int, to: Int, whole: List<Candidate>, depth: Int): Interpretation? {
            if (whole.isNotEmpty() && !whole.first().unknownApp) return null
            for (cut in from + 1 until to - 1) {
                if (tokens[cut].text != "para") continue
                val left = matcher.match(from, cut)
                val top = left.firstOrNull() ?: continue
                if (top.unknownApp || top.problem != null) continue
                val action = tokens[cut + 1].text.let { it == "eu" || it.length > 2 && it.last() == 'r' }
                // "aumenta o volume para ..." pode ser um valor mal entendido; só vale com uma ação.
                if (top.command.executor !in WITH_PURPOSE && !(action && top.command.executor == ExecutorKind.VOLUME)) continue
                if (!action && top.command.executor == ExecutorKind.APP && matcher.find(text.value(cut + 1, to)).any { it.exact }) continue
                val clean = (cut + 1 until to).none { tokens[it].text[0] in '0'..'9' || tokens[it].text in NEGATIONS || tokens[it].text in CONDITIONS || connects(it) }
                val stop = (resolve(cut, to, depth + 1) as? Interpretation.Command)?.commandId
                val other = listOfNotNull(stop, command(resolve(cut + 1, to, depth + 1))).any { it != top.command.id }
                if (clean && !other) return explained(outcome(left), cut + 1, to, purpose = true)
            }
            return null
        }

        private fun command(heard: Interpretation?): String? = when (heard) {
            is Interpretation.Command -> heard.commandId
            is Interpretation.Incomplete -> heard.commandId
            is Interpretation.Ambiguous -> heard.commandIds.first()
            else -> null
        }

        /** "é só um teste, faz um pix": a conversa em volta não esconde um pedido protegido. */
        private fun protectedClause(from: Int, to: Int, depth: Int): Interpretation? {
            if (question(from, to)) return null
            for (cut in from + 1 until to) {
                val connector = connects(cut)
                if (!connector && !tokens[cut].breakBefore) continue
                val found = resolve(if (connector) cut + 1 else cut, to, depth + 1)
                if (found is Interpretation.Command && registry[found.commandId]?.risk != RiskLevel.SIMPLE) return lower(found, 0.05f)
            }
            return null
        }

        /** Primeiro comando que começa em qualquer palavra depois da negação. */
        private fun suffix(from: Int, to: Int): String? =
            (from until to).firstNotNullOfOrNull { start ->
                val stop = (start + 1 until to).firstOrNull { connects(it) || tokens[it].breakBefore }
                (matcher.match(start, to).firstOrNull() ?: stop?.let { matcher.match(start, it).firstOrNull() })?.command?.id
            }

        /** "para de aumentar o volume", "evita abrir o zap", "sem ligar a lanterna": pede para não fazer. */
        private fun ceasing(from: Int, to: Int): Interpretation? {
            val linked = from + 1 < to && tokens[from + 1].text == "de"
            val verb = if (linked) from + 2 else from + 1
            if (verb >= to || tokens[from].text !in (if (linked) ConceptReader.CEASING else AVOIDING)) return null
            if (!tokens[verb].text.endsWith("r") || !graph.isVerb(tokens[verb].text)) return null
            // "sem perguntar nada, apaga tudo": o pedido depois da pausa não é o que se quer evitar.
            val end = (verb + 1 until to).firstOrNull { tokens[it].breakBefore } ?: to
            return suffix(verb, end)?.let { Interpretation.Negated(it) }
        }

        /** "instala não o tiktok": o "não" logo depois do verbo nega o pedido inteiro, mesmo quando o resto é texto livre. */
        private fun denied(from: Int, at: Int, to: Int): Interpretation? {
            val verb = (from until at).firstOrNull { tokens[it].text !in Fillers.ALL } ?: return null
            if (!graph.isVerb(tokens[verb].text) || (verb + 1 until at).any { tokens[it].text !in Fillers.ALL } || at + 1 >= to) return null
            val free = matcher.match(from, to, exactOnly = true).any { freeText(it) }
            // "aumenta, não tô ouvindo": depois da pausa o "não" pode ser a explicação.
            if (tokens[at].breakBefore && !free) return null
            val plain = Reading(NormalizedText(text.original, tokens.subList(from, to).filter { it.text !in NEGATIONS }), effort)
            val id = plain.matcher.match(0, plain.tokens.size).firstOrNull()?.command?.id
            return if (id != null || free) Interpretation.Negated(id) else null
        }

        /**
         * "a luz voltou, desliga a lanterna", "abre a Netflix que eu quero assistir": uma oração pede e a outra explica.
         * Vale quando só uma é comando e a outra não é condição, citação nem negação de outro comando.
         */
        private fun clauses(from: Int, to: Int, depth: Int, reasonsOnly: Boolean = false): Interpretation? {
            for (cut in from + 1 until to) {
                // "tô atrasado, que horas são?": aqui o "que" abre a pergunta, não uma explicação.
                val reason = tokens[cut].text in REASONS && !(tokens[cut].breakBefore && resolve(cut, to, depth + 1) is Interpretation.Command)
                if (!reason && (reasonsOnly || !tokens[cut].breakBefore)) continue
                // "assim que", "depois que": condição de tempo.
                if (reason && tokens[cut - 1].text in TIMING) return null
                val end = if (reason && tokens[cut - 1].text == "ja" && cut - 1 > from) cut - 1 else cut
                val next = if (reason) cut + 1 else cut
                if (next >= to) continue
                val left = resolve(from, end, depth + 1)
                if (settled(left)) return if (explains(next, to, left, depth, imperative = !reason)) explained(left, next, to) else null
                if (reason) continue
                val right = resolve(next, to, depth + 1) ?: pointed(from, next, to, depth)
                if (settled(right)) return if (explains(from, end, right, depth, imperative = true)) explained(right, from, end) else null
            }
            return null
        }

        /** "a lanterna tá ligada à toa, apaga": o verbo sozinho age sobre o objeto da frase anterior. */
        private fun pointed(from: Int, next: Int, to: Int, depth: Int): Interpretation? {
            if (to - next != 1 || !graph.isVerb(tokens[next].text) || (from until next).any { tokens[it].text in POSTPONING || tokens[it].text in CONDITIONS }) return null
            val thing = (from until next).firstOrNull { tokens[it].text !in Fillers.ALL } ?: return null
            if (!graph.knows(tokens[thing].text) || graph.isVerb(tokens[thing].text)) return null
            val heard = Reading(NormalizedText(text.original, listOf(tokens[next], tokens[thing])), effort).resolve(0, 2, depth + 1)
            return (heard as? Interpretation.Command)?.takeIf { registry[it.commandId]?.risk == RiskLevel.SIMPLE && it.parameters.isEmpty() }
        }

        private fun settled(heard: Interpretation?) = heard is Interpretation.Command || heard is Interpretation.Negated || (heard is Interpretation.Incomplete && heard.commandId != "app.open")

        private fun explained(heard: Interpretation?, from: Int, to: Int, purpose: Boolean = false): Interpretation? {
            if (heard !is Interpretation.Command) return heard
            // Número, hora ou palavra protegida na outra oração pode mudar o pedido; ligação, alarme e loja no meio de um relato
            // podem ser condição ou citação. Pergunta antes.
            val unclear = tokens[to - 1].text == "pediu" || !purpose && registry[heard.commandId]?.executor in ASK_FIRST || (from until to).any { matcher.sensitive(tokens[it].text) || quantity(tokens[it].text) }
            return if (unclear) heard.copy(confidence = minOf(heard.confidence, 0.8f)) else lower(heard, 0.05f)
        }

        private fun quantity(word: String) = word[0] in '0'..'9' || word == "meia" || word != "um" && word != "uma" && word != "e" && word in SpokenNumbers.spoken

        private fun explains(from: Int, to: Int, request: Interpretation?, depth: Int, imperative: Boolean): Boolean {
            // "meu sobrinho pediu, procura X": quem fala repassa o pedido; [explained] ainda pergunta antes.
            if ((from until to).any { tokens[it].text in CONDITIONS && !reflexive(it, to) && !(imperative && it == to - 1 && it > from && tokens[it].text == "pediu") }) return false
            val first = (from until to).firstOrNull { tokens[it].text !in Fillers.ALL } ?: return true
            // "abre o zap, sobe a foto": outro pedido, que não foi entendido.
            if (imperative && graph.isVerb(tokens[first].text) && !tokens[first].text.endsWith("r") && tokens[first].text !in GOING) return false
            if (imperative && (from until to).any { tokens[it].text in GOING && redirects(it, to) }) return false
            return when (val heard = resolve(from, to, depth + 1)) {
                null, is Interpretation.Complex -> true
                is Interpretation.Negated -> tokens.subList(from, to).zipWithNext().any { (a, b) -> a.text in NEGATIONS && b.text in COMPLAINTS }
                else -> command(heard) == command(request) || (!imperative && tokens[from].text in FIRST_PERSON && registry[command(heard).orEmpty()]?.risk == RiskLevel.SIMPLE)
            }
        }

        /** "que o sol tá se pondo" não é condição; "tá, se escurecer" e "só vai se chover" são. */
        private fun reflexive(at: Int, to: Int): Boolean {
            if (tokens[at].text != "se" || tokens[at].breakBefore || at == 0 || at + 1 >= to) return false
            val next = tokens[at + 1].text
            return when (tokens[at - 1].text) { "esta", "estao" -> next.endsWith("ndo"); "vai", "vao" -> next in REFLEXIVES; else -> false }
        }

        /** "liga a lanterna, faz isso depois", "abre o zap, está cancelado": adia, desfaz ou pede outra coisa. */
        private fun redirects(at: Int, to: Int): Boolean {
            val next = tokens.getOrNull(at + 1)?.takeIf { at + 1 < to }?.text
            return (at until to).any { tokens[it].text in POSTPONING } || when (tokens[at].text) {
                "faz" -> next in DETERMINERS || next in POINTING
                "tem" -> next == "que"
                "da" -> next == "fim"
                else -> false
            }
        }

        /** "tira a lanterna, desliga ela": o pronome repete o objeto do primeiro pedido. */
        private fun echoed(left: Candidate, from: Int, cut: Int, next: Int, to: Int, depth: Int): Interpretation? {
            if (to - next != 2 || tokens[next + 1].text !in PRONOUNS || !graph.isVerb(tokens[next].text) || left.command.risk != RiskLevel.SIMPLE) return null
            val rest = (from until cut).filter { !graph.isVerb(tokens[it].text) && tokens[it].text !in Fillers.ALL }.map { tokens[it] }
            val again = Reading(NormalizedText(text.original, listOf(tokens[next]) + rest.filter { it.text != "com" }), effort).resolve(0, rest.count { it.text != "com" } + 1, depth + 1)
            return if (command(again) == left.command.id) outcome(listOf(left)) else null
        }

        /** "solta o som, dá play": o mesmo pedido dito de dois jeitos; "quero o outro, abre aí" só repete o verbo. */
        private fun same(left: Candidate, right: Interpretation?): Interpretation? {
            val first = outcome(listOf(left)) as? Interpretation.Command ?: return null
            if (right is Interpretation.Incomplete && right.commandId == "app.open" && (left.command.executor == ExecutorKind.PANEL || left.command.id == "context.other")) return lower(first, 0.05f)
            if (right !is Interpretation.Command || right.commandId != first.commandId) return null
            return when {
                right.parameters == first.parameters || right.parameters.isEmpty() -> first
                first.parameters.isEmpty() -> right
                else -> null
            }
        }

        /** "abre o zap da loja": o aplicativo conhecido com um complemento; pergunta antes de abrir. */
        private fun belonging(from: Int, to: Int): Interpretation? {
            val cut = (from + 2 until to - 1).firstOrNull { tokens[it].text in POSSESSIVE } ?: return null
            val top = matcher.match(from, cut, exactOnly = true).firstOrNull()?.takeIf { it.command.executor == ExecutorKind.APP && !it.unknownApp && it.problem == null } ?: return null
            return (outcome(listOf(top)) as? Interpretation.Command)?.let { it.copy(confidence = minOf(it.confidence, 0.8f)) }
        }

        /** "fala pra vó que dia é hoje": quem pede quer a resposta, não uma mensagem. */
        private fun asked(from: Int, to: Int, whole: List<Candidate>, depth: Int): Interpretation? {
            if (whole.firstOrNull()?.command?.executor != ExecutorKind.MESSAGE || (from until minOf(from + 2, to)).none { tokens[it].text in TELLING }) return null
            val at = (from + 1 until to).firstOrNull { tokens[it].text == "que" || tokens[it].text == "qual" } ?: return null
            val start = if (tokens[at - 1].text == "em") at - 1 else at
            // "me diz a data de hoje que eu preciso assinar um papel"
            (resolve(from, at, depth + 1) as? Interpretation.Command)?.takeIf { registry[it.commandId]?.executor == ExecutorKind.UTILITY }?.let { return lower(it, 0.05f) }
            val answer = resolve(start, to, depth + 1) as? Interpretation.Command ?: return null
            return if (registry[answer.commandId]?.executor == ExecutorKind.UTILITY) lower(answer, 0.05f) else null
        }

        /** "soma 35 com 48", "divide 90 por 3", "tira 8 de 20". */
        private fun arithmetic(from: Int, to: Int): Interpretation? {
            if (to - from != 4 || registry["util.calc"] == null) return null
            val (verb, a, link, b) = tokens.subList(from, to).map { it.text }
            if (listOf(a, b).any { !SpokenNumbers.isNumber(it) || ':' in it }) return null
            val expression = when {
                verb in ADDING && (link == "com" || link == "e" || link == "a") -> "$a mais $b"
                verb in SUBTRACTING && link == "de" -> "$b menos $a"
                verb in DIVIDING && (link == "por" || link == "em") -> "$a dividido por $b"
                verb in MULTIPLYING && (link == "por" || link == "com") -> "$a vezes $b"
                else -> return null
            }
            return Interpretation.Command("util.calc", mapOf("expression" to Parameter.Text(expression, text.raw(from + 1, to))), 0.95f, MatchKind.EXACT)
        }

        private fun outcome(best: List<Candidate>): Interpretation? {
            val top = best.firstOrNull() ?: return null
            if (best.size > 1) return Interpretation.Ambiguous(best.map { it.command.id })
            top.problem?.let { (name, problem) -> return Interpretation.Incomplete(top.command.id, name, problem) }
            var kind = if (top.corrected > 0) MatchKind.FUZZY else MatchKind.EXACT
            var confidence = 1f - minOf(top.skipped * 0.01f, 0.05f) - top.loss * 0.8f
            val app = (top.values["app"] as? Parameter.Text)?.value
            if (app != null && top.command.executor == ExecutorKind.APP) {
                val match = matcher.find(app).firstOrNull()
                when {
                    match == null -> confidence = minOf(confidence, if (app.count { it == ' ' } < 2) 0.85f else 0.75f)
                    !match.exact -> { kind = MatchKind.FUZZY; confidence -= (1f - match.similarity) * 0.8f }
                    LanguageNormalizer.fold(match.app.name) != LanguageNormalizer.fold(app) -> { confidence -= 0.03f; if (kind == MatchKind.EXACT) kind = MatchKind.ALIAS }
                }
            }
            return Interpretation.Command(top.command.id, top.values, confidence.coerceIn(FLOOR, 1f), kind)
        }

        /** Primeira palavra com peso da frase. */
        private fun opening(from: Int, to: Int): Int = (from until to - 1).firstOrNull { tokens[it].text !in FILLERS } ?: (to - 1)

        private fun question(from: Int, to: Int): Boolean = opening(from, to).let { tokens[it].text in QUESTIONS && to - it > 1 }

        private fun creation(from: Int, to: Int): Boolean {
            if (from >= to) return false
            val at = opening(from, to)
            if ((at until to).any { tokens[it].text in CLOCK_OBJECTS }) return false
            return tokens[at].text in CREATION || (tokens[at].text in BUILDING && at + 1 < to && (at + 1 until to).none { tokens[it].text != "para" && tokens[it].text !in Fillers.ALL && graph.starts(tokens[it].text) }) || (tokens[at].text in MAKING && (at + 1 until to).any { tokens[it].text in WORKS })
        }

        private fun complex(from: Int, to: Int): Interpretation? {
            val at = opening(from, to)
            val word = tokens[at].text
            return when {
                creation(from, to) -> Interpretation.Complex(ComplexKind.INFERENCE)
                // "quero desabafar, conversa comigo"
                (at + 1 until to).any { tokens[it].breakBefore && creation(it, to) } && (from until to).none { tokens[it].text in NEGATIONS || tokens[it].text in CONDITIONS } -> Interpretation.Complex(ComplexKind.INFERENCE)
                word == "que" && at + 2 < to && tokens[at + 1].text == "voce" -> Interpretation.Complex(ComplexKind.INFERENCE)
                // "quando eu chegar, liga a lanterna" é condição e "que calor!" é exclamação.
                word == "quando" && suffix(at + 1, to) != null || word == "que" && to - at <= 2 && '?' !in text.original -> null
                question(from, to) -> Interpretation.Complex(ComplexKind.KNOWLEDGE)
                else -> null
            }
        }
    }

    private fun lower(command: Interpretation.Command, by: Float) = command.copy(confidence = (command.confidence - by).coerceAtLeast(FLOOR))

    /** A frase carrega conteúdo do usuário, onde um "não" faz parte do texto. */
    private fun freeText(candidate: Candidate) = candidate.command.executor.let { it == ExecutorKind.LINK || it == ExecutorKind.MESSAGE || it == ExecutorKind.NONE }

    private companion object {
        const val FLOOR = 0.5f
        const val MAX_DEPTH = 3
        const val MAX_GLUED_WORDS = 4
        val GLUED = 7..30
        const val MAX_LOOSE_WORDS = 14
        val SLURRED = setOf("num", "nun")
        val AUXILIARIES = setOf("precisa", "quero", "queria", "pode", "vai", "va", "me", "te", "se", "e", "era", "tem", "da", "deixa", "to", "estou", "esta")
        val NEGATIONS = setOf("nao", "nunca", "nem", "jamais", "nenhum", "nenhuma")
        /** Desistência ou correção falada. */
        val RETRACTIONS = listOf("nada disso", "alias", "melhor nao", "deixa quieto", "quer dizer", "ou melhor", "pensando bem", "digo", "corrigindo", "nao por enquanto").map { it.split(' ') }
        val CORRECTIONS = listOf("alias", "digo", "quer dizer", "ou melhor", "corrigindo", "ops", "nao pera", "nao perai", "nao espera", "pera nao", "perai nao", "me enganei", "errei", "desculpa").map { it.split(' ') }
        val LATER = setOf("amanha", "depois", "ontem")
        val SPOKEN_OF_SOUND = setOf("esta", "que", "demais", "mais", "menos", "e", "som", "volume", "audio", "barulho", "ficou")
        val INDEFINITE = listOf("lugar", "endereço", "coisa", "negócio", "vídeo", "aplicativo", "app", "jogo", "pessoa").flatMap { listOf(it, "um $it", "uma $it", "algum $it", "alguma $it") }.toSet() + setOf("algo", "alguém")
        val GERUND = listOf("ando", "endo", "indo")
        val LOUDNESS = setOf("alto", "alta", "baixo", "baixa", "baixinho", "altao")
        val DEGREES = setOf("muito", "meio", "bem", "tao")
        /** Palavras de comando protegido que também são comuns em pedidos simples. */
        val SHARED = setOf("celular", "telefone", "aparelho", "poco", "tela", "tira", "tirar", "apaga", "apagar", "desliga", "desligar", "desativa", "desativar", "remove", "abre", "abrir", "abra", "usar", "usa", "roda", "manda", "foto", "fotos", "video", "videos", "dados", "de", "do", "da", "o", "a", "para", "no", "na", "em", "que", "jogo", "aplicativo", "app", "conta", "um", "uma", "meu", "minha")
        val TELLERS = setOf("eu", "ja", "ontem", "quando")
        val ASK_FIRST = setOf(ExecutorKind.ALARM, ExecutorKind.TIMER, ExecutorKind.DIAL, ExecutorKind.LINK)
        val WITH_PURPOSE = setOf(ExecutorKind.TIMER, ExecutorKind.ALARM, ExecutorKind.DIAL, ExecutorKind.PANEL, ExecutorKind.LIGHT, ExecutorKind.MEDIA, ExecutorKind.APP)
        val QUOTING = setOf("que", "dizendo", "falando", "avisando", "escrito", "texto")
        val AVOIDING = setOf("evita", "evite", "evitar", "sem")
        val REASONS = setOf("que", "porque", "pois", "senao")
        val TIMING = setOf("assim", "depois", "antes", "ate", "sempre", "vez", "logo", "so", "desde", "mesmo")
        val CONDITIONS = setOf("se", "quando", "caso", "enquanto", "disse", "falou", "pediu", "mandou", "gritou", "respondeu")
        val FIRST_PERSON = setOf("eu", "vou", "quero", "preciso", "to", "estou", "nos", "gente", "tenho", "ja")
        /** Formas do catálogo que também abrem um relato: "tem gente dormindo", "está escuro". */
        val GOING = setOf("vai", "ir", "ver", "tem", "ha", "esta", "sao", "da", "vao", "faz")
        val REFLEXIVES = setOf("por", "deitar", "sentar", "arrumar", "vestir", "trocar", "mudar", "casar", "atrasar", "preparar")
        val POSTPONING = setOf("depois", "amanha", "esperar", "cancelado", "cancelada")
        val NEEDING = setOf("preciso", "precisava", "precisando", "precisamos")
        val PRONOUNS = setOf("ela", "ele", "elas", "eles")
        val POINTING = setOf("esse", "essa", "este", "esta", "isso", "aquele", "aquela", "o", "a", "e")
        val DETERMINERS = setOf("o", "a", "os", "as", "meu", "minha", "meus", "minhas", "esse", "essa", "este")
        val POSSESSIVE = setOf("de", "do", "da", "dos", "das")
        val TELLING = setOf("fala", "fale", "falar", "diz", "diga", "dizer", "avisa", "conta")
        val ADDING = setOf("soma", "some", "somar", "junta")
        val SUBTRACTING = setOf("tira", "tire", "tirar", "subtrai", "subtraia", "subtrair", "diminui", "diminua")
        val DIVIDING = setOf("divide", "divida", "dividir", "reparte")
        val MULTIPLYING = setOf("multiplica", "multiplique", "multiplicar")
        val CLOCK_OBJECTS = setOf("alarme", "despertador", "timer", "temporizador")
        val BUILDING = setOf("cria", "crie", "criar", "monta", "monte", "montar")
        val COMPLAINTS = setOf("consigo", "consegui", "estou", "to", "tou", "da", "gostei", "gosto", "ouco", "escuto", "sei", "enxergo", "vejo")
        val ARTICLES = setOf("o", "a", "os", "as")
        val CONNECTORS = setOf("e", "depois", "mas", "tambem", "entao", "ou")
        val FILLERS = setOf("me", "o", "a", "e", "eu", "para", "voce", "sabe", "sabia", "em", "de")
        val QUESTIONS = setOf(
            "quem", "qual", "quais", "quando", "onde", "porque", "por", "como", "que", "quanto", "quantos", "quanta", "quantas", "pesquisa", "pesquise", "pesquisar", "procura", "procure", "procurar", "busca", "busque", "buscar",
        )
        val CREATION = setOf(
            "escreve", "escreva", "escrever", "resume", "resuma", "resumir", "traduz", "traduza", "traduzir", "explica", "explique", "explicar", "conta", "conte", "contar", "inventa", "invente", "inventar", "redige", "redija", "redigir", "elaborar", "estudar", "entender", "planejar", "decidir", "escolher", "revisar",
            "sugere", "sugira", "sugerir", "recomenda", "recomende", "conversa", "conversar", "imagina", "analisa", "analise", "compara", "compare", "corrige", "corrija", "ajuda", "ajude", "ajudar", "ensina", "ensine", "elabora", "elabore",
            "gera", "gere", "gerar", "fala", "fale", "falar", "descreve", "descreva", "desenha", "desenhe", "planeja", "planeje", "opina", "aconselha", "reescreve", "reescreva", "melhora", "melhore",
        )
        val MAKING = setOf("faz", "faca", "fazer", "cria", "crie", "criar", "monta", "monte", "montar", "manda", "prepara", "prepare", "da", "de")
        val WORKS = setOf(
            "texto", "poema", "poesia", "resumo", "redacao", "historia", "roteiro", "carta", "piada", "traducao", "lista", "plano", "receita", "codigo", "programa", "imagem", "desenho", "email", "mensagem", "discurso", "legenda",
            "conto", "letra", "frase", "ideia", "ideias", "dica", "dicas", "sugestao", "sugestoes", "analise", "comparacao", "curriculo", "treino", "dieta", "apresentacao", "titulo", "titulos", "rima", "rimas", "verso", "versos", "parodia", "convite", "bilhete", "slogan", "cronica", "fabula", "charada", "adivinha", "trocadilho", "relatorio", "artigo", "dialogo", "acrostico", "declaracao", "oracao", "biografia", "cartao", "discursos", "poemas", "piadas", "historias", "resumos", "textos",
        )
    }
}
