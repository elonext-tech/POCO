package com.elonext.poco.instant.intent

import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.contracts.ComplexKind
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.IntentEngine
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.Similarity
import com.elonext.poco.instant.language.FuzzyMatcher
import com.elonext.poco.instant.language.LanguageNormalizer
import com.elonext.poco.instant.language.NormalizedText
import com.elonext.poco.instant.registry.CommandRegistry

/**
 * Interpreta um comando em português sem modelo de linguagem. O grafo de frases é montado na primeira consulta.
 *
 * Confiança = 1 - 0,03 (apelido) - 0,01 por palavra sobrando (até 0,05) - 0,8 x a diferença de cada correção
 * - 0,05 (aplicativo desconhecido) - 0,05 (comando no meio de outra fala), nunca abaixo de 0,5.
 */
public class FastIntentEngine(
    registry: CommandRegistry,
    private val names: AppNames,
    private val similarity: Similarity = FuzzyMatcher,
) : IntentEngine {
    private val graph by lazy { PhraseGraph(registry, similarity) }

    override fun interpret(text: String): Interpretation {
        val normalized = LanguageNormalizer.normalize(text)
        if (normalized.overlong || normalized.tokens.isEmpty()) return Interpretation.Unknown
        return Reading(normalized).resolve(0, normalized.tokens.size, 0) ?: Interpretation.Unknown
    }

    private inner class Reading(private val text: NormalizedText) {
        private val tokens = text.tokens
        private val matcher = PhraseMatcher(graph, names, text)

        /** null quando nada foi reconhecido e a frase também não é pergunta nem pedido de criação. */
        fun resolve(from: Int, to: Int, depth: Int): Interpretation? {
            if (from >= to || depth > MAX_DEPTH) return null
            val negation = (from until to).firstOrNull { tokens[it].text in NEGATIONS } ?: -1
            // "não, abre o zap" corrige o que veio antes; sem a pausa escrita, continua sendo negação.
            if (negation == from && from + 1 < to && tokens[from + 1].breakBefore) {
                val rest = resolve(from + 1, to, depth + 1)
                return if (rest is Interpretation.Command) lower(rest, 0.05f) else rest
            }
            val whole = matcher.match(from, to)
            several(from, to, whole, depth)?.let { return it }
            if (negation >= 0 && whole.none { freeText(it) }) negated(from, to, negation, depth)?.let { return it }
            if (whole.isNotEmpty()) return if (negation >= 0 && whole.none { freeText(it) }) null else outcome(whole)
            aside(from, to, depth)?.let { return it }
            // Esgotar o orçamento de busca nunca vira palpite.
            return if (matcher.exhausted) null else complex(from, to)
        }

        /** Dois pedidos na mesma frase: devolve os dois, nunca executa só um. */
        private fun several(from: Int, to: Int, whole: List<Candidate>, depth: Int): Interpretation? {
            val loose = (whole.isEmpty() || whole.first().unknownApp) && to - from <= MAX_LOOSE_WORDS
            for (cut in from + 1 until to) {
                val connector = tokens[cut].text in CONNECTORS
                if (!loose && !connector && !tokens[cut].breakBefore) continue
                var next = cut
                while (next < to && tokens[next].text in CONNECTORS) next++
                if (next == to) continue
                val left = matcher.match(from, cut).firstOrNull() ?: continue
                if (left.unknownApp && !connector && !tokens[cut].breakBefore) continue
                val right = resolve(next, to, depth + 1)
                val ids = when (right) {
                    is Interpretation.Command -> listOf(right.commandId)
                    is Interpretation.Incomplete -> listOf(right.commandId)
                    is Interpretation.Ambiguous -> right.commandIds
                    is Interpretation.Negated -> listOfNotNull(right.commandId)
                    else -> if (connector && sameVerb(left, next, to)) listOf(left.command.id) else emptyList()
                }
                if (ids.isNotEmpty()) return Interpretation.Ambiguous(listOf(left.command.id) + ids)
            }
            return null
        }

        /** "abre o zap e o youtube": o segundo nome usa o mesmo verbo. */
        private fun sameVerb(left: Candidate, from: Int, to: Int): Boolean {
            if (left.command.executor != ExecutorKind.APP || left.unknownApp) return false
            val start = if (tokens[from].text in ARTICLES && from + 1 < to) from + 1 else from
            return names.find(text.value(start, to)).any { it.exact }
        }

        private fun negated(from: Int, to: Int, at: Int, depth: Int): Interpretation? {
            // "não consigo ouvir, aumenta o volume": a negação ficou na outra oração.
            val pause = (at + 1 until to).lastOrNull { tokens[it].breakBefore }
            if (pause != null) {
                val request = resolve(pause, to, depth + 1)
                if (request is Interpretation.Command) {
                    val refused = suffix(at + 1, pause)
                    return if (refused == null) lower(request, 0.05f) else Interpretation.Ambiguous(listOf(refused, request.commandId))
                }
            }
            suffix(at + 1, to)?.let { return Interpretation.Negated(it) }
            // "abre o zap não"
            matcher.match(from, at).firstOrNull()?.let { return Interpretation.Negated(it.command.id) }
            return null
        }

        /** Primeiro comando que começa em qualquer palavra depois da negação. */
        private fun suffix(from: Int, to: Int): String? =
            (from until to).firstNotNullOfOrNull { matcher.match(it, to).firstOrNull()?.command?.id }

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

        private fun plain(from: Int, to: Int): Boolean = (from until to).none { graph.isGuarded(tokens[it].text) || tokens[it].text in NEGATIONS }

        private fun outcome(best: List<Candidate>): Interpretation? {
            val top = best.firstOrNull() ?: return null
            if (best.size > 1) return Interpretation.Ambiguous(best.map { it.command.id })
            top.problem?.let { (name, problem) -> return Interpretation.Incomplete(top.command.id, name, problem) }
            var kind = if (top.corrected > 0) MatchKind.FUZZY else MatchKind.EXACT
            var confidence = 1f - minOf(top.skipped * 0.01f, 0.05f) - top.loss * 0.8f
            val app = (top.values["app"] as? Parameter.Text)?.value
            if (app != null && top.command.executor == ExecutorKind.APP) {
                val match = names.find(app).firstOrNull()
                when {
                    match == null -> confidence -= 0.05f
                    !match.exact -> { kind = MatchKind.FUZZY; confidence -= (1f - match.similarity) * 0.8f }
                    LanguageNormalizer.fold(match.app.name) != LanguageNormalizer.fold(app) -> { confidence -= 0.03f; if (kind == MatchKind.EXACT) kind = MatchKind.ALIAS }
                }
            }
            return Interpretation.Command(top.command.id, top.values, confidence.coerceIn(FLOOR, 1f), kind)
        }

        private fun complex(from: Int, to: Int): Interpretation? {
            var at = from
            while (at < to - 1 && tokens[at].text in FILLERS) at++
            val word = tokens[at].text
            return when {
                word in CREATION || (word in MAKING && (at + 1 until to).any { tokens[it].text in WORKS }) -> Interpretation.Complex(ComplexKind.INFERENCE)
                word == "que" && at + 2 < to && tokens[at + 1].text == "voce" -> Interpretation.Complex(ComplexKind.INFERENCE)
                word in QUESTIONS && to - at > 1 -> Interpretation.Complex(ComplexKind.KNOWLEDGE)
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
        const val MAX_LOOSE_WORDS = 14
        val NEGATIONS = setOf("nao", "nunca", "nem", "jamais")
        val ARTICLES = setOf("o", "a", "os", "as")
        val CONNECTORS = setOf("e", "depois", "mas", "tambem", "entao")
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
