package com.elonext.poco.instant.intent

import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.language.NormalizedText
import com.elonext.poco.instant.language.SpokenNumbers
import com.elonext.poco.instant.language.Token
import com.elonext.poco.instant.registry.CommandRegistry
import com.elonext.poco.instant.registry.Fillers

/**
 * Lê a estrutura do pedido, ação + objeto + valor, quando nenhuma frase do catálogo coube nele.
 *
 * O verbo vale em qualquer flexão de pedido e o resto da oração não precisa estar previsto. Isso alarga o que é entendido,
 * não o que é autorizado: só gera comando simples, e qualquer palavra que ele não conhece baixa a certeza para o nível em que
 * o motor pergunta antes. Condição, relato, adiamento, negação e outro sujeito descartam a leitura.
 */
internal class FrameReader(private val registry: CommandRegistry, private val names: AppNames, private val resolve: (String, List<Token>) -> Interpretation?) {
    private enum class Act(vararg stems: String) {
        OFF("deslig", "apag", "desativ", "desabilit"), ON("lig", "acend", "ativ", "habilit", "alumi", "ilumin", "clarei", "clare"),
        UP("aument", "sub", "sob", "levant", "elev"), DOWN("diminu", "abaix", "baix", "reduz", "desc"),
        MUTE("silenci", "mut", "cal"), PAUSE("paus", "par", "interromp", "congel"), PLAY("toc", "ouv", "escut", "reproduz", "continu", "retom", "despaus", "solt"),
        NEXT("pul", "avanc", "pass"), BACK("volt", "retroced", "retorn"), REMOVE("tir", "sai", "remov"),
        OPEN("abr", "abert", "mostr", "entr", "acess", "confer", "exib", "inici", "olh", "chec", "consult", "visualiz"),
        ADJUST("mex", "mud", "troc", "ajust", "configur", "regul", "conect", "pare", "escolh", "alter", "control", "gerenci"),
        PUT("coloc", "bot", "deix", "pon", "met", "tac"), CALL("disc", "telefon", "lig"), SEARCH("procur", "busc", "pesquis", "ach", "encontr", "baix", "instal"),
        SHOOT("fotograf", "film", "grav", "registr"), COUNT("cronometr", "cont", "marc", "program");

        val form = Regex("(${stems.joinToString("|")})$ENDING")
    }

    private enum class Thing(vararg val words: String) {
        LIGHT("lanterna", "lanterninha", "flash", "luz", "luzinha"), VOLUME("volume", "som", "audio", "barulho"), SILENT("mudo", "silencioso", "silencio"),
        MUSIC("musica", "musicas", "faixa", "cancao", "reproducao", "playlist", "podcast"), WIFI("wifi", "wi-fi", "wi", "internet"), BLUETOOTH("bluetooth"),
        BRIGHTNESS("brilho", "luminosidade"), BATTERY("bateria", "carga"), SETTINGS("configuracoes", "configuracao", "ajustes", "configs", "definicoes", "preferencias"),
        CAMERA("camera", "foto", "fotos", "selfie", "retrato"), ALARM("alarme", "alarmes", "despertador", "despertadores"), TIMER("timer", "temporizador", "cronometro", "contagem"), DIALER("discador", "ligacao", "chamada", "numero"),
    }

    private class Heard(val command: Interpretation.Command, val sure: Boolean)

    fun read(text: NormalizedText): Interpretation? {
        // "sobe ele": o pronome depois do verbo repete o objeto já dito.
        val tokens = text.tokens.filterIndexed { i, token -> !(token.text in ECHO && i > 0 && acts(text.tokens[i - 1].text).isNotEmpty()) }
        if (tokens.size > MAX_WORDS || tokens.any { it.text in STOP } || tokens.zipWithNext().any { (a, b) -> a.text == "mais" && b.text == "tarde" || a.text == "assim" && b.text == "que" }) return null
        // "como desliga a lanterna" pergunta; "tem como desligar a lanterna" pede.
        if (tokens.indices.any { tokens[it].text == "como" && tokens.getOrNull(it - 1)?.text != "tem" }) return null
        val clauses = ArrayList<List<Token>>()
        var start = 0
        for (i in 1..tokens.size) {
            if (i < tokens.size && !tokens[i].breakBefore && !(tokens[i].text in REASONS && tokens[i - 1].text !in ASKING)) continue
            clauses += tokens.subList(start, i)
            start = i
        }
        val frames = clauses.map { frame(text.original, it) }
        // "abre o zap, sobe a foto": outra ordem, que não foi entendida, não pode sumir.
        if (clauses.size > 1 && frames.any { it != null } && clauses.indices.any { frames[it] == null && ordered(clauses[it]) }) return null
        val heard = frames.filterNotNull().ifEmpty { listOfNotNull(pointing(text.original, clauses) ?: valued(text.original, clauses)) }
        val ids = heard.map { it.command.commandId }.distinct()
        if (ids.size > 1) return Interpretation.Ambiguous(ids)
        val best = heard.firstOrNull() ?: return null
        if (heard.any { it.command.parameters != best.command.parameters }) return null
        // Outra oração só acompanha o pedido; se ela não é conversa conhecida, o motor pergunta.
        val alone = clauses.size == 1
        return best.command.copy(confidence = if (best.sure && alone) SURE else ASK, match = MatchKind.EXACT)
    }

    /** "a bateria tá acabando rápido, mostra aí": a oração do verbo não tem objeto e usa o da anterior. */
    private fun pointing(original: String, clauses: List<List<Token>>): Heard? {
        if (clauses.size < 2) return null
        val last = clauses.last()
        val first = clauses.dropLast(1).flatten()
        val verbs = last.filter { word -> acts(word.text).isNotEmpty() }
        if (verbs.size != 1 || last.any { it !in verbs && it.text !in Fillers.ALL && it.text !in TALK && it.text !in POLITE }) return null
        val thing = app(first)?.let { first.slice(it) } ?: first.filter { word -> Thing.entries.any { word.text in it.words } }.ifEmpty { return null }
        return frame(original, verbs + thing)?.let { Heard(it.command, false) }
    }

    /** A oração começa com uma ordem e tem um objeto. "abre lá" e "pode ser" não contam. */
    private fun ordered(clause: List<Token>): Boolean {
        val words = clause.map { it.text }.filter { it !in Fillers.ALL && it !in POLITE && it !in REASONS && it !in ECHO && it != "deles" && it != "delas" }
        return words.size > 1 && acts(words[0]).isNotEmpty() && !words[0].endsWith("r") && words.drop(1).any { it !in TALK }
    }

    /** "coloca o arroz no timer, 15 minutos": o valor veio depois da pausa. */
    private fun valued(original: String, clauses: List<List<Token>>): Heard? {
        val last = clauses.last().map { it.text }
        if (clauses.size != 2 || span(last)?.count() != last.size) return null
        return frame(original, clauses.flatten())?.let { Heard(it.command, false) }
    }

    private fun acts(word: String): Set<Act> = Act.entries.filterTo(HashSet()) { it.form.matches(word) }

    private fun frame(original: String, whole: List<Token>): Heard? {
        // "abre o spotify pra eu ouvir um som": depois do aplicativo, a finalidade não é o objeto.
        val purpose = app(whole)?.let { named -> (named.last + 1 until whole.size - 1).firstOrNull { whole[it].text == "para" && (whole[it + 1].text in DOER || whole[it + 1].text.length > 3 && whole[it + 1].text.endsWith("r")) } }
            // "abre o X pra eu ouvir um som": vale também quando o nome não está no dicionário.
            ?: (2 until whole.size - 2).firstOrNull { whole[it].text == "para" && whole[it + 1].text in DOER && whole[it + 2].text.endsWith("r") && Act.OPEN in acts(whole[0].text) }
        val clause = if (purpose == null) whole else whole.subList(0, purpose)
        val words = clause.map { it.text }
        if (words.any { word -> word !in PRESENT && word.length > 3 && PAST.any(word::endsWith) }) return null
        val doing = LinkedHashSet<Act>()
        val spots = HashSet<Int>()
        words.forEachIndexed { i, word ->
            // "a ligada", "o toque": depois de artigo é nome, salvo "dá uma aumentada".
            val noun = i > 0 && words[i - 1] in NAMING && !(word.endsWith("da") || word.endsWith("ura"))
            if (!noun) acts(word).let { if (it.isNotEmpty()) { doing += it; spots += i } }
        }
        val wanting = words.indices.filter { words[it] in WANTING }
        // "vou ligar a lanterna", "tô ouvindo música": quem fala conta o que faz, não pede.
        if (wanting.isEmpty() && words.any { it in TELLING }) return null
        val first = (spots + wanting).minOrNull()
        // "minha irmã liga a lanterna": sujeito antes do verbo é relato.
        if (first != null && words.subList(0, first).any { it !in Fillers.ALL && it !in TALK && it !in POLITE && Thing.entries.none { thing -> it in thing.words } }) return null
        if (first != null && first > 0 && words[0] != "da" && words[0] in Fillers.ARTICLES && wanting.isEmpty() && Act.ON !in doing && Act.OFF !in doing && Act.UP !in doing && Act.DOWN !in doing) return null
        // "essa música toca muito", "o volume sobe aqui": o objeto antes do verbo é o sujeito de uma descrição.
        if (first != null && wanting.isEmpty() && words.subList(0, first).any { word -> Thing.entries.any { word in it.words } }) return null
        spots += wanting
        val app = app(clause)
        val things = LinkedHashSet<Thing>()
        words.forEachIndexed { i, word -> Thing.entries.firstOrNull { word in it.words }?.let { if (app == null || i !in app) { things += it; spots += i } } }
        val number = span(words)
        val asked = wanting.isNotEmpty()
        val id: String?
        var command: Interpretation.Command? = null
        fun say(vararg canonical: String, value: IntRange) { command = (resolve(original, canonical.map { Token(it, clause[value.first].start, clause[value.first].start, false) } + clause.slice(value).mapIndexed { i, t -> if (i == 0) Token(t.text, t.start, t.end, false) else t }) as? Interpretation.Command); spots += value }
        id = when {
            app != null && things.isEmpty() && number == null && (doing.isNotEmpty() && doing.all { it == Act.OPEN || it == Act.PUT || it == Act.ON || it == Act.PLAY || it == Act.CALL } || doing.isEmpty() && asked) -> { say("abre", value = app); "app.open" }
            Act.SEARCH in doing && STORE in words.joinToString(" ") -> { searched(clause, words)?.let { command = resolve(original, it) as? Interpretation.Command; spots += words.indices }; "link.store_search" }
            number != null && (Act.CALL in doing || "ligacao" in words || "chamada" in words) && things.all { it == Thing.DIALER } && number.all { words[it].all(Char::isDigit) } && (number.count() > 1 || "numero" in words) -> {
                // "3221 4455": o número ditado em blocos é um só.
                val digits = number.joinToString("") { words[it] }
                command = resolve(digits, listOf(Token("liga", 0, 0), Token("para", 0, 0), Token(digits, 0, digits.length))) as? Interpretation.Command
                spots += number
                "phone.dial"
            }
            number != null && Thing.TIMER in things || number != null && things.isEmpty() && (Act.COUNT in doing || Act.PUT in doing && number.any { words[it].startsWith("minut") || words[it].startsWith("segundo") }) -> { say("timer", "de", value = number); "timer.set" }
            number != null && Thing.ALARM in things -> { say("alarme", "para", "as", value = number); "alarm.set" }
            number != null && Thing.VOLUME in things && things.size == 1 && words.getOrNull(number.first - 1) != "as" -> { say("volume", "em", value = number); "volume.set" }
            number != null -> null
            // "dá uma abertura na shopee": o nome não está no dicionário, mas a estrutura diz que é um aplicativo.
            things.isEmpty() && app == null && doing == setOf(Act.OPEN) -> {
                val from = spots.max() + 1
                val name = (from until words.size).dropWhile { words[it] in Fillers.ALL }.takeWhile { words[it] !in Fillers.ALL && words[it] !in POLITE }
                val rest = if (name.isEmpty()) emptyList() else words.drop(name.last() + 1)
                if (name.isEmpty() || name.size > 2 || rest.any { it == "e" || it !in Fillers.ALL && it !in POLITE } || rest.any { it in Fillers.ARTICLES }) null else { say("abre", value = name.first()..name.last()); "app.open" }
            }
            things.isEmpty() -> null
            Thing.SETTINGS in things && things.size == 1 && ("tela" in words || "exibicao" in words) -> "panel.display".takeIf { opens(doing, asked) }
            Thing.SETTINGS in things && things.size == 1 -> "panel.settings".takeIf { opens(doing, asked) }
            Thing.SETTINGS in things && Thing.VOLUME in things -> "panel.sound"
            Thing.SILENT in things -> when { Act.REMOVE in doing || Act.OFF in doing -> "volume.unmute"; doing.isNotEmpty() || asked -> "volume.mute"; else -> null }
            Thing.BATTERY in things && Thing.LIGHT !in things -> "panel.battery".takeIf { doing.isNotEmpty() || asked }
            Thing.BRIGHTNESS in things -> "panel.display".takeIf { doing.isNotEmpty() || asked }
            Thing.WIFI in things -> "panel.wifi".takeIf { doing.isNotEmpty() || asked }
            Thing.BLUETOOTH in things -> "panel.bluetooth".takeIf { doing.isNotEmpty() || asked }
            Thing.LIGHT in things -> when { Act.OFF in doing || Act.REMOVE in doing -> "light.off"; doing.isEmpty() && asked || Act.ON in doing || Act.PUT in doing || words.first() == "da" -> "light.on"; else -> null }
            Thing.CAMERA in things -> "panel.camera".takeIf { opens(doing, asked) || Act.SHOOT in doing || Act.REMOVE in doing || Act.ON in doing }
            Thing.VOLUME in things -> when {
                Act.MUTE in doing || Act.REMOVE in doing || Act.OFF in doing -> "volume.mute"
                Act.UP in doing || "mais" in words && ("alto" in words || "alta" in words) || "menos" in words && "baixo" in words -> "volume.up"
                Act.DOWN in doing || "mais" in words && ("baixo" in words || "baixa" in words) || "menos" in words && "alto" in words -> "volume.down"
                Act.ADJUST in doing || Act.OPEN in doing -> "panel.sound"
                else -> null
            }
            Thing.MUSIC in things -> when {
                words.any { it.startsWith("proxim") || it == "seguinte" } || Act.NEXT in doing || Act.ADJUST in doing && "outra" in words -> "media.next"
                words.any { it.startsWith("anterior") } || Act.BACK in doing -> "media.previous"
                Act.PAUSE in doing -> "media.pause"
                Act.PLAY in doing -> "media.play"
                else -> null
            }
            Thing.ALARM in things -> "panel.alarms".takeIf { Act.OPEN in doing || Act.ADJUST in doing }
            Thing.DIALER in things -> "phone.dial".takeIf { "discador" in words && opens(doing, asked) }
            else -> null
        } ?: return null
        val definition = registry[id]?.takeIf { it.risk == RiskLevel.SIMPLE && !registry.isExternal(id) } ?: return null
        val found = command
        if (found == null && definition.parameters.any { it.required } || number != null && found == null || id == "app.open" && found == null) return null
        if (found != null && found.commandId != id) return null
        val strange = words.indices.count { it !in spots && words[it] !in Fillers.ALL && words[it] !in TALK && words[it] !in POLITE }
        if (strange > MAX_STRANGE) return null
        return Heard(found ?: Interpretation.Command(id, emptyMap(), ASK, MatchKind.EXACT), strange == 0 && (found == null || found.confidence > SURE))
    }

    /** "quero baixar um editor de vídeo da play store": o que está entre o verbo e a loja é a busca. */
    private fun searched(clause: List<Token>, words: List<String>): List<Token>? {
        val shop = (0 until words.size - 1).first { words[it] == "play" && words[it + 1] == "store" }
        var from = words.indexOfFirst { Act.SEARCH.form.matches(it) } + 1
        while (from < shop && words[from] in ARTICLES) from++
        var to = shop
        while (to > from && words[to - 1] in PLACES) to--
        if (from >= to) return null
        val at = clause[from].start
        return listOf(Token("procura", at, at)) + clause.subList(from, to) + clause[shop].let { listOf(Token("em", it.start, it.start), it, clause[shop + 1]) }
    }

    private fun opens(doing: Set<Act>, asked: Boolean) = Act.OPEN in doing || Act.ADJUST in doing || Act.PUT in doing || asked && doing.isEmpty()

    /** Maior trecho que é, exatamente, o nome de um aplicativo conhecido. */
    private fun app(clause: List<Token>): IntRange? {
        for (size in 3 downTo 1) for (start in 0..clause.size - size) {
            val text = clause.subList(start, start + size).joinToString(" ") { it.text }
            if (size == 1 && (text.length < 2 || text in Fillers.ALL || Thing.entries.any { text in it.words } || acts(text).isNotEmpty())) continue
            if (names.find(text).any { it.exact }) return start until start + size
        }
        return null
    }

    /** Trecho contínuo do número ou da medida. Dois trechos separados não se resolvem por aqui. */
    private fun span(words: List<String>): IntRange? {
        fun numeric(word: String) = word[0] in '0'..'9' && word != "1" || word != "um" && word != "uma" && word != "e" && word in SpokenNumbers.spoken
        val first = words.indices.firstOrNull { numeric(words[it]) } ?: return null
        var last = first
        while (last + 1 < words.size && (numeric(words[last + 1]) || words[last + 1] in MEASURES || words[last + 1] in LINKS && last + 2 < words.size && (numeric(words[last + 2]) || words[last + 2] in MEASURES))) last++
        return first..last
    }

    private companion object {
        const val ENDING = "(a|e|o|i|as|ar|er|ir|r|ue|que|ie|ia|ando|endo|indo|ada|ida|adinha|adona|ura)"
        const val MAX_WORDS = 18
        const val MAX_STRANGE = 3
        /** Acima do corte de certeza do motor só quando cada palavra foi reconhecida. */
        const val SURE = 0.87f
        const val ASK = 0.7f
        val DOER = setOf("eu", "mim", "nos", "gente", "a")
        const val STORE = "play store"
        val ECHO = setOf("ele", "ela", "eles", "elas")
        val ARTICLES = setOf("o", "a", "os", "as", "um", "uma", "uns", "umas", "aplicativo", "app", "jogo", "de")
        val PLACES = setOf("na", "da", "no", "do", "em", "de", "pela", "a")
        val REASONS = setOf("que", "porque", "pois")
        val ASKING = setOf("tem", "quero", "queria", "preciso", "sera", "gostaria", "o", "acho")
        val NAMING = setOf("o", "a", "um", "uma", "do", "da", "no", "na", "meu", "minha", "de")
        val TELLING = setOf("vou", "estou", "to", "estava", "tava")
        val WANTING = setOf("quero", "queria", "querendo", "fim", "preciso", "precisando", "precisava", "gostaria", "bora", "partiu", "vamos")
        val POLITE = setOf("consegue", "conseguiria", "consigo", "pode", "poderia", "podia", "tem", "como", "sera", "que", "da", "para", "pra", "deixa", "dar", "mim", "me", "olhada", "uma", "estou", "esta", "to", "faz", "fazer", "faca", "fazendo", "favor", "gentileza", "bondade", "por", "ei", "oi", "ola", "opa", "escuta", "olha", "amigo", "amiga", "mano", "cara", "assistente", "voce", "te", "peco", "vai", "vou", "ir", "eu", "e", "ai", "entao", "obrigado", "obrigada", "valeu", "ta", "bom", "so", "ver")
        val TALK = setOf("com", "mais", "menos", "muito", "demais", "alto", "alta", "baixo", "baixa", "tela", "parte", "rede", "redes", "modo", "volta", "ali", "de", "urgente", "gente", "nos", "ligado", "ligada", "ativo", "agorinha", "vez", "toda", "todo", "logo", "ne", "sim", "isso")
        val PAST = listOf("ou", "iu", "eu", "ei", "ava", "avam", "aram", "iram", "eram", "aria", "eria", "iria", "asse", "isse")
        val PRESENT = setOf("poderia", "podia", "queria", "gostaria", "conseguiria", "meu", "seu", "pareia", "liguei")
        val MEASURES = setOf("minuto", "minutos", "min", "segundo", "segundos", "hora", "horas", "h", "dia", "dias", "porcento", "%", "cento", "meia", "manha", "tarde", "noite", "metade")
        val LINKS = setOf("e", "por", "da", "de")
        /** Negação, condição, adiamento, relato e terceira pessoa em qualquer ponto da frase. */
        val STOP = setOf(
            "nao", "nunca", "nem", "jamais", "nenhum", "nenhuma", "sem", "se", "caso", "quando", "enquanto", "antes", "depois", "amanha", "ontem", "anteontem", "disse", "falou", "diz", "pediu", "mandou", "ele", "ela", "eles", "elas", "dele", "dela",
            "alguem", "porque", "cancelado", "evita", "evite", "outro", "ou", "mas", "sempre", "significa", "serve", "funciona", "melhor", "historia", "texto", "mensagem", "whatsapp business",
        )
    }
}
