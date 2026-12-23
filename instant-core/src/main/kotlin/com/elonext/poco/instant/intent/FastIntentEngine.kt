package com.elonext.poco.instant.intent

import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.contracts.ComplexKind
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.IntentEngine
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.contracts.Similarity
import com.elonext.poco.instant.language.FuzzyMatcher
import com.elonext.poco.instant.language.LanguageNormalizer
import com.elonext.poco.instant.language.NormalizedText
import com.elonext.poco.instant.language.Token
import com.elonext.poco.instant.registry.CommandRegistry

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
        return Reading(normalized).resolve(0, normalized.tokens.size, 0) ?: glued(normalized) ?: Interpretation.Unknown
    }

    /**
     * "num" é "não" dito depressa ou "em um". Só é "em um" depois de um verbo e longe de outro:
     * "coloca num volume de 30", mas "mano, num abre o zap". Na dúvida, nega.
     */
    private fun denials(text: NormalizedText): NormalizedText {
        if (text.tokens.none { it.text in SLURRED }) return text
        var verb = false
        val tokens = text.tokens.mapIndexed { i, token ->
            if (token.text !in SLURRED) { verb = verb || graph.isVerb(token.text); return@mapIndexed token }
            val next = text.tokens.getOrNull(i + 1)?.text
            val denies = !verb || next == null || next in AUXILIARIES || graph.isVerb(next)
            Token(if (denies) "nao" else "em", token.start, token.end, token.breakBefore)
        }
        return NormalizedText(text.original, tokens)
    }

    /** "ligaalanterna", "abreozap": a transcrição juntou as palavras. Só vale para comando simples, com certeza menor. */
    private fun glued(text: NormalizedText): Interpretation? {
        val at = text.tokens.indexOfFirst { it.text.length in GLUED && it.end - it.start == it.text.length && !graph.knows(it.text) }
        if (at < 0 || text.tokens.size > MAX_GLUED_WORDS) return null
        val token = text.tokens[at]
        val pieces = split(token.text) ?: return null
        val spaced = text.original.substring(0, token.start) + pieces.joinToString(" ") + text.original.substring(token.end)
        val normalized = denials(LanguageNormalizer.normalize(spaced))
        if (normalized.tokens.any { it.text in NEGATIONS || graph.isGuarded(it.text) && names.find(it.text).none { app -> app.exact } }) return null
        val command = Reading(normalized).resolve(0, normalized.tokens.size, 0) as? Interpretation.Command ?: return null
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

    private inner class Reading(private val text: NormalizedText) {
        private val tokens = text.tokens
        private val matcher = PhraseMatcher(registry, graph, names, text)

        /** null quando nada foi reconhecido e a frase também não é pergunta nem pedido de criação. */
        fun resolve(from: Int, to: Int, depth: Int): Interpretation? {
            if (from >= to || depth > MAX_DEPTH) return null
            val negation = (from until to).firstOrNull { tokens[it].text in NEGATIONS } ?: -1
            // "não, abre o zap" corrige o que veio antes; sem a pausa escrita, continua sendo negação.
            if (negation == from && from + 1 < to && tokens[from + 1].breakBefore) {
                val rest = resolve(from + 1, to, depth + 1)
                return if (rest is Interpretation.Command) lower(rest, 0.05f) else rest
            }
            // "eu abri o zap" conta o que passou; "abri o zap" é a transcrição de "abre".
            if (from + 1 < to && tokens[from].text == "eu" && tokens[from + 1].text == "abri") return null
            val whole = matcher.match(from, to)
            // "não precisa mais" é frase do catálogo; em qualquer outra, o "não" nega.
            if (negation >= 0 && whole.firstOrNull()?.command?.executor == ExecutorKind.CONTROL) return outcome(whole)
            if (whole.isEmpty()) ceasing(from, to)?.let { return it }
            if (negation < 0) purpose(from, to, whole, depth)?.let { return it }
            split(from, to, depth, loose = false)?.let { return it }
            if (whole.isEmpty() && creation(from, if (negation < 0) to else negation)) return Interpretation.Complex(ComplexKind.INFERENCE)
            if (whole.isEmpty() && negation < 0) {
                protectedClause(from, to, depth)?.let { return it }
                aside(from, to, depth)?.let { return it }
                if (!question(from, to)) concepts.read(tokens, from, to, matcher::sensitive)?.let { return it }
            }
            if (negation < 0 && (whole.isEmpty() || whole.first().unknownApp) && to - from <= MAX_LOOSE_WORDS) split(from, to, depth, loose = true)?.let { return it }
            // "instala o tiktok não": a última palavra nega até comando com texto livre, salvo "dizendo que não".
            if (tokens[to - 1].text in NEGATIONS && to - from > 1 && !(tokens[to - 2].text in QUOTING && whole.any { it.command.executor == ExecutorKind.MESSAGE })) {
                var end = to - 1
                while (end > from && tokens[end - 1].text in NEGATIONS) end--
                matcher.match(from, end).firstOrNull()?.let { return Interpretation.Negated(it.command.id) }
            }
            if (negation >= 0 && whole.none { freeText(it) }) negated(from, to, negation, depth)?.let { return it }
            if (whole.isNotEmpty()) return if (negation >= 0 && whole.none { freeText(it) }) null else outcome(whole)
            if (negation >= 0) aside(from, to, depth)?.let { return it }
            // Esgotar o orçamento de busca nunca vira palpite.
            return if (matcher.exhausted) null else complex(from, to)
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
                // O mesmo pedido protegido dito duas vezes continua sendo um só.
                if (left.command.executor == ExecutorKind.NONE && ids.isNotEmpty() && ids.all { it == left.command.id }) return outcome(listOf(left))
                if (ids.isNotEmpty()) return Interpretation.Ambiguous(listOf(left.command.id) + ids)
            }
            return null
        }

        /** "abre a câmera e depois o zap": o segundo objeto usa o mesmo verbo. */
        private fun carried(left: Candidate, from: Int, next: Int, to: Int, depth: Int): List<String>? {
            if (left.unknownApp || left.command.risk != RiskLevel.SIMPLE || !graph.isVerb(tokens[from].text)) return null
            val again = Reading(NormalizedText(text.original, listOf(tokens[from]) + tokens.subList(next, to)))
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
                    val refused = suffix(at + 1, pause)
                    return if (refused == null || tokens[at + 1].text in COMPLAINTS) lower(request, 0.05f) else Interpretation.Ambiguous(listOf(refused, request.commandId))
                }
            }
            // "o zap dela não abre": defeito relatado, não uma ordem.
            val reported = matcher.match(at + 1, to).firstOrNull()?.let { it.problem != null || it.unknownApp } == true
            if (reported && !tokens[at].breakBefore && (from until at).any { matcher.find(tokens[it].text).any { app -> app.exact } } && matcher.match(from, at).isEmpty()) return null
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
                val clean = (cut + 1 until to).none { tokens[it].text[0] in '0'..'9' || matcher.sensitive(tokens[it].text) || tokens[it].text in NEGATIONS || connects(it) }
                val stop = (resolve(cut, to, depth + 1) as? Interpretation.Command)?.commandId
                val other = listOfNotNull(stop, command(resolve(cut + 1, to, depth + 1))).any { it != top.command.id }
                if (clean && !other) return (outcome(left) as? Interpretation.Command)?.let { lower(it, 0.05f) }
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

        /** "tá escuro, liga a lanterna": só uma das orações é comando e a outra não parece outro pedido. */
        private fun aside(from: Int, to: Int, depth: Int): Interpretation? {
            for (cut in from + 1 until to) {
                if (!tokens[cut].breakBefore) continue
                if (!graph.starts(tokens[from].text) && plain(from, cut)) {
                    (resolve(cut, to, depth + 1) as? Interpretation.Command)?.let { return lower(it, 0.05f) }
                }
                if (!graph.starts(tokens[cut].text) && plain(cut, to)) {
                    (outcome(matcher.match(from, cut)) as? Interpretation.Command)?.let { return lower(it, 0.05f) }
                }
            }
            return null
        }

        private fun plain(from: Int, to: Int): Boolean = (from until to).none { matcher.sensitive(tokens[it].text) || tokens[it].text in NEGATIONS }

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
            return tokens[at].text in CREATION || (tokens[at].text in MAKING && (at + 1 until to).any { tokens[it].text in WORKS })
        }

        private fun complex(from: Int, to: Int): Interpretation? {
            val at = opening(from, to)
            val word = tokens[at].text
            return when {
                creation(from, to) -> Interpretation.Complex(ComplexKind.INFERENCE)
                word == "que" && at + 2 < to && tokens[at + 1].text == "voce" -> Interpretation.Complex(ComplexKind.INFERENCE)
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
        val WITH_PURPOSE = setOf(ExecutorKind.TIMER, ExecutorKind.ALARM, ExecutorKind.DIAL, ExecutorKind.PANEL, ExecutorKind.LIGHT, ExecutorKind.MEDIA, ExecutorKind.APP)
        val QUOTING = setOf("que", "dizendo", "falando", "avisando", "escrito", "texto")
        val AVOIDING = setOf("evita", "evite", "evitar", "sem")
        val COMPLAINTS = setOf("consigo", "consegui", "estou", "to", "tou", "da", "gostei", "gosto", "ouco", "escuto", "sei", "enxergo", "vejo")
        val ARTICLES = setOf("o", "a", "os", "as")
        val CONNECTORS = setOf("e", "depois", "mas", "tambem", "entao", "ou")
        val FILLERS = setOf("me", "o", "a", "e", "eu", "para", "voce", "sabe", "sabia", "em", "de")
        val QUESTIONS = setOf(
            "quem", "qual", "quais", "quando", "onde", "porque", "por", "como", "que", "quanto", "quantos", "quanta", "quantas", "pesquisa", "pesquise", "pesquisar", "procura", "procure", "procurar", "busca", "busque", "buscar",
        )
        val CREATION = setOf(
            "escreve", "escreva", "escrever", "resume", "resuma", "resumir", "traduz", "traduza", "traduzir", "explica", "explique", "explicar", "conta", "conte", "contar", "inventa", "invente", "inventar", "redige", "redija",
            "sugere", "sugira", "sugerir", "recomenda", "recomende", "conversa", "conversar", "imagina", "analisa", "analise", "compara", "compare", "corrige", "corrija", "ajuda", "ajude", "ajudar", "ensina", "ensine", "elabora", "elabore",
            "gera", "gere", "gerar", "fala", "fale", "falar", "descreve", "descreva", "desenha", "desenhe", "planeja", "planeje", "opina", "aconselha", "reescreve", "reescreva", "melhora", "melhore",
        )
        val MAKING = setOf("faz", "faca", "fazer", "cria", "crie", "criar", "monta", "monte", "montar", "manda", "prepara", "prepare", "da", "de")
        val WORKS = setOf(
            "texto", "poema", "poesia", "resumo", "redacao", "historia", "roteiro", "carta", "piada", "traducao", "lista", "plano", "receita", "codigo", "programa", "imagem", "desenho", "email", "mensagem", "discurso", "legenda",
            "conto", "letra", "frase", "ideia", "ideias", "dica", "dicas", "sugestao", "sugestoes", "analise", "comparacao", "curriculo", "treino", "dieta", "apresentacao", "titulo", "titulos",
        )
    }
}
