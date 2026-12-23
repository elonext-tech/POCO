package com.elonext.poco.instant.intent

import com.elonext.poco.instant.contracts.AppMatch
import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.Parameter
import com.elonext.poco.instant.contracts.ParameterProblem
import com.elonext.poco.instant.contracts.ParameterType
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.language.LanguageNormalizer
import com.elonext.poco.instant.language.NormalizedText
import com.elonext.poco.instant.registry.CommandRegistry
import com.elonext.poco.instant.registry.Fillers

/** Uma leitura completa da frase. Mais palavras fixas ganham; depois, menos correção e menos sobra. */
internal class Candidate(
    val command: CommandDefinition,
    val values: Map<String, Parameter>,
    val problem: Pair<String, ParameterProblem>?,
    val literals: Int,
    val skipped: Int,
    val cost: Int,
    val corrected: Int,
    val loss: Float,
    val unknownApp: Boolean,
) {
    fun beats(other: Candidate): Boolean = compareTo(other) > 0

    fun compareTo(other: Candidate): Int = when {
        // Valor válido vence leitura quebrada com o mesmo número de palavras fixas.
        literals != other.literals -> literals.compareTo(other.literals)
        (problem == null) != (other.problem == null) -> if (problem == null) 1 else -1
        corrected != other.corrected -> other.corrected.compareTo(corrected)
        else -> other.cost.compareTo(cost)
    }
}

/** Trabalho permitido em um pedido, somado em todas as leituras da frase. */
internal class Effort(private var left: Int = LIMIT) {
    val exhausted: Boolean get() = left <= 0

    /** false quando acabou. */
    fun spend(amount: Int = 1): Boolean { left -= amount; return left > 0 }

    private companion object {
        const val LIMIT = 60_000
    }
}

/** Percorre o grafo sobre um trecho da frase. Descartável: uma instância por consulta. */
internal class PhraseMatcher(private val registry: CommandRegistry, private val graph: PhraseGraph, private val names: AppNames, private val text: NormalizedText, private val effort: Effort) {
    private val tokens = text.tokens
    private val fixes = arrayOfNulls<PhraseGraph.Close>(tokens.size)
    private var fixed = false
    private var end = 0
    private var fuzzy = false
    private val found = ArrayList<Candidate>(4)
    private val apps = HashMap<String, List<AppMatch>>(4)

    private val capturedEdges = arrayOfNulls<PhraseGraph.Edge>(MAX_VALUES)
    private val captured = arrayOfNulls<Parameter>(MAX_VALUES)
    private val problems = arrayOfNulls<ParameterProblem>(MAX_VALUES)

    /** A mesma busca de nome se repete em várias leituras da frase. */
    fun find(name: String): List<AppMatch> = apps.getOrPut(name) { names.find(name) }

    /** Melhores leituras de [from] até [to]; mais de uma quando comandos diferentes empatam. */
    fun match(from: Int, to: Int, exactOnly: Boolean = false): List<Candidate> {
        if (from >= to) return emptyList()
        val exact = search(from, to, false)
        val top = exact.firstOrNull()
        if (top != null && !top.unknownApp && top.problem == null) return exact
        if (exactOnly || interjection(from, to) || to - from > MAX_FUZZY_WORDS || !fix() || (from until to).any { sensitive(tokens[it].text) || fixes[it]?.let { fix -> graph.isGuarded(fix.word) } == true }) return exact
        val close = search(from, to, true)
        val near = close.firstOrNull() ?: return exact
        return if (top == null || near.literals > top.literals && near.problem == null) close else exact
    }

    /** "esqueci, ...", "tá quase, ...": uma palavra solta ao lado de outra oração não é corrigida para virar comando. */
    private fun interjection(from: Int, to: Int): Boolean = to - from < tokens.size && (from until to).count { tokens[it].text !in Fillers.ALL } <= 1

    /** Palavra de comando protegido; "zap" também é nome de aplicativo e não conta. */
    fun sensitive(word: String): Boolean = graph.isGuarded(word) && find(word).none { it.exact }

    private fun search(from: Int, to: Int, fuzzy: Boolean): List<Candidate> {
        end = to
        this.fuzzy = fuzzy
        found.clear()
        walk(graph.root, from, 0, 0, 0, 0, 0f, 0, false)
        val best = found.reduceOrNull { a, b -> if (b.beats(a)) b else a } ?: return emptyList()
        // Um pacote externo nunca passa na frente de um comando protegido.
        if (registry.isExternal(best.command.id) && best.command.risk == RiskLevel.SIMPLE) {
            found.filter { it.command.risk != RiskLevel.SIMPLE }.reduceOrNull { a, b -> if (b.beats(a)) b else a }?.let { return listOf(it) }
        }
        // Na dúvida entre recusar e agir com a mesma evidência, recusar.
        val refused = found.filter { it.command.executor == ExecutorKind.NONE && it.literals >= best.literals }
        if (refused.isNotEmpty()) return listOf(refused.reduce { a, b -> if (b.beats(a)) b else a })
        return found.filter { it.compareTo(best) == 0 }.distinctBy { it.command.id }
    }

    /** Correção das palavras fora do catálogo; calculada só quando a leitura exata falha. */
    private fun fix(): Boolean {
        if (!fixed) {
            fixed = true
            for (i in tokens.indices) {
                val word = tokens[i].text
                if (word.length > 3 && !graph.knows(word) && word !in REAL_WORDS && PAST.none(word::endsWith) && !(word.length > 4 && word.endsWith("ei"))) fixes[i] = graph.closest(word)
            }
        }
        return fixes.any { it != null }
    }

    private fun walk(node: PhraseGraph.Node, at: Int, literals: Int, skipped: Int, cost: Int, corrected: Int, loss: Float, values: Int, closed: Boolean) {
        if (!effort.spend()) return
        node.values?.forEach { if (it.fixed != null && values < MAX_VALUES) {
            capturedEdges[values] = it
            captured[values] = Parameter.Percent(it.fixed)
            problems[values] = null
            walk(it.next, at, literals, skipped, cost, corrected, loss, values + 1, false)
        } }
        node.rest?.ends?.forEach { finish(it, literals, skipped, cost + 2 * (end - at), corrected, loss, values) }
        if (at == end) {
            node.ends?.forEach { finish(it, literals, skipped, cost, corrected, loss, values) }
            return
        }
        node.rest?.let { rest -> if (rest.words != null) for (next in at + 1 until end) walk(rest, next, literals, skipped, cost + 2 * (next - at), corrected, loss, values, true) }
        val word = tokens[at].text
        node.words?.let { words ->
            words[word]?.forEach { walk(it, at + 1, literals + 1, skipped, cost, corrected, loss, values, false) }
            if (fuzzy) fixes[at]?.let { fix ->
                words[fix.word]?.forEach { walk(it, at + 1, literals + 1, skipped, cost, corrected + 1, loss + 1f - fix.similarity, values, false) }
            }
        }
        node.values?.forEach { if (it.fixed == null && values < MAX_VALUES) capture(it, at, literals, skipped, cost, corrected, loss, values) }
        if (!closed && word in Fillers.ALL) walk(node, at + 1, literals, skipped + (if (word in Fillers.ARTICLES) 0 else 1), cost + 3, corrected, loss, values, false)
    }

    private fun capture(edge: PhraseGraph.Edge, at: Int, literals: Int, skipped: Int, cost: Int, corrected: Int, loss: Float, values: Int) {
        fun go(read: Read, cost: Int, closed: Boolean) {
            capturedEdges[values] = edge
            captured[values] = read.value
            problems[values] = read.problem ?: outOfRange(edge, read.value)
            walk(edge.next, read.end, literals, skipped, cost, corrected, loss, values + 1, closed)
        }
        // "aumenta o volume às 7": hora marcada, não quantidade.
        if (at > 0 && tokens[at - 1].text == "as" && (edge.spec.type == ParameterType.NUMBER || edge.spec.type == ParameterType.PERCENT)) return
        val read = when (edge.spec.type) {
            ParameterType.TEXT -> {
                if (at > 0 && tokens[at].text in OPEN_ENDS && edge.command.executor == ExecutorKind.APP) return
                // Nome conhecido custa menos que texto livre: em "manda sms", "sms" é o meio e não a mensagem.
                val price = if (edge.known && edge.command.executor == ExecutorKind.APP) 3 else if (edge.command.executor != ExecutorKind.MESSAGE) 4 else if (edge.known) 1 else 2
                for (stop in at + 1..minOf(end, at + if (edge.known) MAX_KNOWN_WORDS else if (edge.command.executor == ExecutorKind.APP) MAX_APP_WORDS else MAX_TEXT_WORDS)) {
                    val value = textValue(edge, at, stop) ?: continue
                    go(Read(stop, value.value, value.problem), cost + (stop - at) * price, closed = edge.command.executor != ExecutorKind.APP)
                }
                return
            }
            ParameterType.STREAM -> ValueParser.stream(tokens, at)
            // "aumenta 2" são níveis e "aumenta 2%" é porcentagem; sem níveis no comando, o número puro já é porcentagem.
            ParameterType.PERCENT -> ValueParser.number(tokens, at, percent = true, bare = edge.command.parameters.none { it.type == ParameterType.NUMBER })
            ParameterType.NUMBER -> ValueParser.number(tokens, at, percent = false, bare = true)
            ParameterType.DURATION -> ValueParser.duration(tokens, at, end)
            ParameterType.CLOCK -> ValueParser.clock(tokens, at, end)
        }
        if (read != null && read.end <= end) go(read, cost, closed = false)
    }

    /** null quando o trecho não serve para o parâmetro, e a frase não casa. */
    private fun textValue(edge: PhraseGraph.Edge, first: Int, to: Int): Read? {
        // "para o Rafael": o artigo não faz parte do nome da pessoa.
        val from = if (edge.spec.name == "to" && edge.command.executor == ExecutorKind.MESSAGE && first + 1 < to && tokens[first].text in Fillers.ARTICLES) first + 1 else first
        val executor = edge.command.executor
        val value = text.value(from, to)
        if (executor == ExecutorKind.APP && (from until to).all { tokens[it].text in Fillers.ARTICLES }) return null
        // "abre o zap, sobe a foto": nome de aplicativo não atravessa uma pausa.
        if (executor == ExecutorKind.APP && (from + 1 until to).any { tokens[it].breakBefore } && find(value).none { it.exact }) return null
        // "entra no yotube": nome quase igual vale para abrir aplicativo; [outcome] desconta a diferença.
        if (edge.known && executor != ExecutorKind.DIAL && !(executor == ExecutorKind.MESSAGE && value in CHANNELS) && find(value).none { it.exact || executor == ExecutorKind.APP && value.length >= NEAR_LENGTH && it.similarity >= NEAR && !graph.knows(value) && value !in REAL_WORDS }) return null
        val checked = when (executor) {
            ExecutorKind.DIAL -> TextRules.phone(value) ?: return if (edge.known) null else Read(to, null, ParameterProblem.INVALID)
            ExecutorKind.UTILITY -> when (edge.command.arguments["op"]) {
                "calc" -> value.takeIf(TextRules::isCalculation) ?: return null
                "convert" -> value.takeIf(TextRules::isUnit) ?: return null
                "days_until", "days_between" -> TextRules.date(value) ?: return Read(to, null, ParameterProblem.INVALID)
                else -> value
            }
            ExecutorKind.LINK -> if (value in VAGUE) return Read(to, null, ParameterProblem.MISSING) else LanguageNormalizer.asSaid(text.raw(from, to)).ifEmpty { value }
            else -> value
        }
        return Read(to, Parameter.Text(checked, text.raw(from, to)))
    }

    private fun outOfRange(edge: PhraseGraph.Edge, value: Parameter?): ParameterProblem? {
        val number = when (value) {
            is Parameter.Number -> value.value
            is Parameter.Percent -> value.value
            is Parameter.Duration -> value.seconds.toDouble()
            else -> return null
        }
        val min = edge.spec.min
        val max = edge.spec.max
        return when {
            (min != null && number < min) || (max != null && number > max) -> ParameterProblem.OUT_OF_RANGE
            edge.command.executor == ExecutorKind.VOLUME && value is Parameter.Number && number % 1.0 != 0.0 -> ParameterProblem.INVALID
            else -> null
        }
    }

    private fun finish(command: CommandDefinition, literals: Int, skipped: Int, cost: Int, corrected: Int, loss: Float, count: Int) {
        // Comando protegido nunca nasce de aproximação.
        if (corrected > 0 && command.risk != RiskLevel.SIMPLE) return
        var values: LinkedHashMap<String, Parameter>? = null
        var problem: Pair<String, ParameterProblem>? = null
        for (i in 0 until count) {
            val edge = capturedEdges[i]!!
            if (edge.command.id != command.id) return
            problems[i]?.let { if (problem == null) problem = edge.spec.name to it }
            captured[i]?.let { value -> (values ?: LinkedHashMap<String, Parameter>().also { values = it })[edge.spec.name] = value }
        }
        val present: Map<String, Parameter> = values ?: emptyMap()
        if (problem == null) command.parameters.firstOrNull { it.required && it.name !in present }?.let { problem = it.name to ParameterProblem.MISSING }
        val app = (present["app"] as? Parameter.Text)?.value
        val unknownApp = command.executor == ExecutorKind.APP && app != null && find(app).isEmpty()
        // "abri o zap ontem", "abre o que eu falei": relato ou referência, não nome de aplicativo.
        if (unknownApp && app.split(' ').let { words -> words.size > MAX_UNKNOWN_WORDS || words.any { it in NARRATIVE } }) return
        // Verbo corrigido e aplicativo desconhecido seriam dois palpites seguidos.
        if (unknownApp && corrected > 0) return
        found += Candidate(command, present, problem, literals, skipped, cost, corrected, loss, unknownApp)
    }

    private companion object {
        const val MAX_VALUES = 4
        const val NEAR = 0.85f
        const val NEAR_LENGTH = 6
        const val MAX_APP_WORDS = 7
        const val MAX_UNKNOWN_WORDS = 4
        const val MAX_KNOWN_WORDS = 4
        const val MAX_TEXT_WORDS = 40
        const val MAX_FUZZY_WORDS = 14
        /** Meios de mensagem que não são aplicativos do dicionário. */
        val CHANNELS = setOf("sms", "torpedo", "email")
        /** Procura sem dizer o quê. */
        val VAGUE = setOf("coisa", "negocio", "uma coisa", "1 coisa", "umas coisas", "algo", "alguma coisa", "um negocio", "1 negocio", "um trem", "um treco", "coisas")
        val NARRATIVE = setOf("ontem", "anteontem", "que", "eu", "ele", "ela", "eles", "porque", "outro", "outra", "aquele", "aquela", "aquilo", "isso", "e", "ou", "mas", "depois", "entao", "nao", "amanha", "daqui", "quando", "se", "pois", "senao", "dele", "dela", "deles", "delas")
        val OPEN_ENDS = setOf("para", "e", "mais")
        val PAST = listOf("ou", "iu", "ava", "avam", "aram", "iram", "eram", "ando", "endo", "indo")

        /** Palavras comuns que se parecem com as do catálogo; corrigi-las mudaria o sentido. */
        val REAL_WORDS = setOf(
            "sobre", "sobra", "cobre", "cobra", "pobre", "livro", "ligeiro", "diga", "siga", "viga", "briga", "amiga", "boca", "foca", "loca", "louca", "roca", "oca", "bola", "bolo", "cola", "cara", "caro", "carta", "carteira",
            "porta", "parte", "parque", "perto", "certo", "prato", "preto", "tempo", "templo", "campo", "corpo", "morte", "sorte", "forte", "fonte", "ponte", "conde", "onde", "quando", "tudo", "nada", "cada", "casa", "coisa", "causa",
            "pausado", "passado", "volante", "valente", "volumoso", "lenda", "linda", "lanche", "canela", "janela", "panela", "camisa", "cama", "gente", "mente", "sente", "tente", "dente", "vento", "santo", "tanto", "canto",
            "dessa", "desse", "nessa", "nesse", "disso", "mudou", "muito", "minha", "nunca", "jamais", "nenhum", "tarde", "noite", "manha", "ontem", "homem", "mulher", "menino", "pessoa", "mundo", "brasil", "barata", "batata", "bateu", "beber", "comer", "correr", "saber", "poder",
            "esqueci", "quase", "poesia", "poema", "historia", "receita", "resumo", "resume", "traduz", "traduza", "explica", "explique", "significa", "criou", "inventou", "descobriu", "quem", "qual", "como", "quanto", "porque", "serve", "sirva", "segue",
            "sangue", "sala", "mala", "bala", "vaca", "saca", "maca", "praia", "chuva", "clima", "carro", "barro", "bairro", "terra", "serra", "guerra", "perna", "caverna", "taverna", "luva", "lula", "lado", "dado", "gado",
        )
    }
}
