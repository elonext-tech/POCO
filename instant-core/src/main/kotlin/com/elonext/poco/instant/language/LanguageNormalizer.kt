package com.elonext.poco.instant.language

import java.text.Normalizer

/** Português falado e digitado para uma forma única: sem acento, abreviação, cortesia nem número por extenso. */
public object LanguageNormalizer {
    public const val MAX_LENGTH: Int = 256
    private const val MAX_SCANNED = 4 * MAX_LENGTH

    private val WORDS = mapOf(
        "fas" to "faz", "volumen" to "volume", "quato" to "quatro", "deiz" to "dez", "corenta" to "quarenta", "sincoenta" to "cinquenta", "trez" to "tres", "vinti" to "vinte", "redijir" to "redigir", "volumi" to "volume", "volumem" to "volume", "desistala" to "desinstala", "disinstala" to "desinstala", "desinstal" to "desinstala", "pics" to "pix", "piks" to "pix", "piquis" to "pix", "pixi" to "pix", "pfavor" to "favor", "oque" to "que", "eskece" to "esquece", "di" to "de", "nu" to "em",
        "vc" to "voce", "vcs" to "voce", "ce" to "voce", "oce" to "voce", "tu" to "voce", "pra" to "para", "pro" to "para", "pras" to "para", "pros" to "para", "p" to "para",
        "prum" to "para", "pruma" to "para", "q" to "que", "oq" to "que", "tb" to "tambem", "tbm" to "tambem", "hj" to "hoje", "qto" to "quanto", "qnt" to "quanto", "qnto" to "quanto",
        "qts" to "quantos", "qtos" to "quantos", "msg" to "mensagem", "msgs" to "mensagens", "mensage" to "mensagem", "config" to "configuracoes", "configs" to "configuracoes",
        "cfg" to "configuracoes", "conf" to "configuracoes", "vol" to "volume", "naum" to "nao", "n" to "nao", "nn" to "nao", "hrs" to "horas", "hr" to "horas", "bt" to "bluetooth",
        "blutufe" to "bluetooth", "blutuf" to "bluetooth", "blututi" to "bluetooth", "bluetuf" to "bluetooth", "blutufi" to "bluetooth", "blututh" to "bluetooth", "blututi" to "bluetooth", "blututu" to "bluetooth", "blutooth" to "bluetooth", "bluetufi" to "bluetooth", "bluetufe" to "bluetooth", "bluetu" to "bluetooth", "blututufi" to "bluetooth", "blutut" to "bluetooth", "uaifai" to "wifi", "waifai" to "wifi", "uifi" to "wifi", "ta" to "esta", "tah" to "esta",
        "amanhan" to "amanha", "numa" to "em", "pq" to "porque", "dps" to "depois", "agr" to "agora", "cam" to "camera", "tel" to "telefone",
        "foninho" to "telefone", "cel" to "celular", "celu" to "celular", "pfv" to "favor", "pfvr" to "favor", "pf" to "favor", "tampo" to "tempo", "maximu" to "maximo", "d" to "de",
        "deis" to "dez", "veis" to "vezes", "favo" to "favor", "porfavor" to "favor", "pofavor" to "favor", "pufavor" to "favor", "obrigad" to "obrigado", "brigado" to "obrigado", "brigada" to "obrigada", "musga" to "musica", "musgas" to "musicas", "gugou" to "google", "gugol" to "google", "gugle" to "google", "tava" to "estava", "mi" to "me", "i" to "e", "blutufi" to "bluetooth", "blututh" to "bluetooth", "manhan" to "manha", "simbora" to "bora", "vamo" to "vamos", "mininmo" to "minimo", "adiciona" to "coloca", "desligae" to "desliga",
    )

    /** Só depois de número: "5 min", "30s", "7h". */
    private val UNITS = mapOf(
        "h" to "horas", "hs" to "horas", "hr" to "horas", "hrs" to "horas", "min" to "minutos", "mins" to "minutos", "minuto" to "minuto", "seg" to "segundos", "segs" to "segundos", "s" to "segundos",
        "m" to "m", "km" to "km", "cm" to "cm", "mm" to "mm", "kg" to "kg", "g" to "g", "mg" to "mg", "l" to "l", "ml" to "ml", "gb" to "gb", "mb" to "mb", "kb" to "kb", "tb" to "tb", "x" to "x", "c" to "c", "f" to "f",
    )

    /** Números, unidades e perguntas de mesmo som: "sinco", "por sento", "qe oras", "quilometrus". */
    private val HEARD: Map<String, String> by lazy {
        val words = SpokenNumbers.spoken + setOf(
            "que", "de", "som", "natal", "hoje", "amanha", "quanto", "quantos", "quantas", "qual", "quais", "quem", "celular", "camera", "bateria", "hora", "horas", "minuto", "minutos", "segundo", "segundos", "vezes", "dividido", "por", "metro", "metros",
            "quilometro", "quilometros", "centimetro", "centimetros", "grama", "gramas", "quilo", "quilos", "litro", "litros", "mililitros", "milha", "milhas", "celsius", "fahrenheit", "dias", "semana", "semanas", "meses",
            "segunda", "terca", "quarta", "quinta", "sexta", "sabado", "domingo", "marco", "maio", "junho", "julho", "agosto", "setembro", "outubro", "novembro", "dezembro", "janeiro", "fevereiro",
        )
        words.associateBy(FuzzyMatcher::phonetic)
    }

    /** Palavras corretas com o mesmo som de uma das anteriores. */
    private val HOMOPHONES = setOf("sem", "cede", "sede", "sesta", "cesta", "marca", "quinto", "quarto", "cinto", "sinto", "conta", "ce", "ke")

    private fun heard(word: String): String? =
        if (word.length < 2 || word[0] in '0'..'9' || word in HOMOPHONES || word in SpokenNumbers.spoken) null else HEARD[FuzzyMatcher.phonetic(word)]

    private val NOT_WISHES = setOf("classe", "interesse", "repasse", "impasse", "trespasse", "estresse")

    /** "queria que apagasse": o desejo vira o pedido "apaga"; a condição "se apagasse" continua com o seu "se". */
    private fun wished(word: String): String? =
        if (word.length > 5 && word !in NOT_WISHES && (word.endsWith("asse") || word.endsWith("esse") || word.endsWith("isse"))) word.dropLast(3) else null

    private fun sequences(vararg phrases: String) = phrases.map { it.split(' ') }.sortedByDescending { it.size }

    private val LEADING = sequences(
        "por favor", "por gentileza", "favor", "oi", "ola", "opa", "ei", "hey", "ae", "eai", "e ai", "e", "o elonext", "elonext", "mano", "cara", "velho", "veio", "meu", "parca", "parceiro", "amigo", "amiga",
        "irmao", "bicho", "galera", "bom dia", "boa tarde", "boa noite", "voce pode", "voce consegue", "voce poderia", "pode", "poderia", "podia", "consegue", "voce", "da para voce", "da para", "daria para", "tem como voce",
        "tem como", "teria como", "eu quero que voce", "quero que voce", "eu queria que voce", "queria que voce", "eu quero que", "quero que", "eu gostaria de", "gostaria de", "gostaria que voce", "eu quero", "quero",
        "eu queria", "queria", "eu preciso que voce", "preciso que voce", "preciso que", "faz favor de", "faz favor", "faz o favor de", "sera que voce", "sera que", "sera que da para", "entao", "tipo", "olha", "bom", "beleza", "ok", "sim", "agora", "ja",
        "me ajuda a", "me faz um favor", "me faz o favor de", "me faz favor", "rapidinho", "ah", "eh", "hum", "hmm", "ne", "aqui", "please", "vai la e", "vai la", "tambem", "com licenca", "licenca", "meu filho", "minha filha", "filho", "filha", "menino", "menina", "moco", "moca", "querido", "querida", "meu bem", "meu rei", "minha rainha", "amor", "rapaz", "homi", "homem", "tio", "tia",
        "senhor", "senhora", "o senhor", "a senhora", "voce faria", "voce faria o favor de", "voce poderia fazer o favor de", "poderia fazer o favor de", "faca o favor de", "faca a gentileza de", "faria a gentileza de", "faria o favor de", "faz a gentileza de", "fazer a gentileza de", "fazer o favor de",
        "teria a bondade de", "tenha a bondade de", "gostaria que", "queria que", "eu gostaria que", "eu gostaria que voce", "e para", "ta na hora de", "esta na hora de", "e so", "trata de", "trate de", "deixa eu", "deixe eu", "me deixa", "so", "rapido", "depressa", "eu",
    )

    /** Chamam a atenção só quando há pausa depois: "escuta, liga a lanterna", mas "escuta música". */
    private val OPENINGS = sequences(
        "escuta", "escuta aqui", "ouve", "ouve aqui", "olha so", "olha aqui", "presta atencao", "seguinte", "e o seguinte", "fala", "fala ai", "alo", "atencao", "certo", "legal", "show", "tranquilo", "me ajuda", "me ajuda aqui",
        "ajuda aqui", "urgente", "desculpa", "desculpe", "vem ca", "vamos la", "pronto", "perfeito", "otimo", "maravilha", "assim", "bem", "pois e", "pois", "e urgente", "tenho pressa", "estou com pressa",
    )
    private val TRAILING = sequences(
        "de onde parou", "de onde parei", "de onde eu parei", "de onde estava", "para nos", "para gente", "para a gente", "para eu ver", "para eu olhar", "para nos ver", "para gente ver",
        "por favor", "por gentileza", "favor", "mano", "cara", "velho", "veio", "parca", "parceiro", "amigo", "amiga", "irmao", "bicho", "elonext", "ei elonext", "para mim", "para eu", "agora", "ja", "aqui", "la", "rapidinho",
        "rapido", "logo", "viu", "ta", "esta", "esta bom", "ok", "beleza", "valeu", "obrigado", "obrigada", "hein", "em", "ein", "hem", "ne", "please", "tambem", "agora mesmo", "se puder", "se der", "quando puder", "faz favor", "faz esse favor", "voce pode", "pode ser", "um pouquinho so", "ainda", "que esta tocando", "que esta tocando agora", "sem demora", "entao", "mesmo", "vai", "so", "vamos", "bora", "meu filho", "minha filha", "filho", "filha", "menino", "menina", "moco", "moca", "querido", "querida", "meu bem", "meu rei", "amor", "rapaz", "homi", "homem", "tio", "tia", "senhor", "senhora",
        "muito obrigado", "muito obrigada", "agradeco", "agradecido", "agradecida", "desde ja agradeco", "rapidao", "bem rapidao", "bem rapido", "ligeiro", "bem ligeiro", "ligeirinho", "por gentil", "anda", "anda logo", "depressa", "ja ja", "de uma vez", "tudo bem", "esta bem", "pode", "tipo", "por enquanto", "por agora", "por ora", "por hora", "no momento", "nesse momento", "neste momento", "dessa vez", "desta vez", "so dessa vez", "nesse instante", "neste instante", "imediatamente", "urgente", "com urgencia", "o quanto antes", "pelo amor de deus", "eu", "me", "um instante",
    )
    private val ANYWHERE = sequences("ai", "ae", "por favor", "por gentileza", "para mim", "por obsequio", "fazendo favor", "fazendo o favor", "se nao for incomodo", "se nao for incomodar", "se nao for pedir muito", "se nao se importar", "se nao se importa", "se possivel", "se for possivel", "se puder", "quando puder", "se der",
        "tche", "bah", "oxe", "oxente", "visse", "vixe", "uai", "eita", "arre", "barbaridade", "guri", "guria", "macho", "hein", "ne", "viu", "tipo assim", "e e", "hum", "hmm", "ahn", "eh")

    /** Depois destas palavras, o que vem é nome ou complemento, não cortesia: "o jogo do cara", "abre o já". */
    private val LINKS = setOf("o", "a", "os", "as", "de", "do", "da", "dos", "das", "um", "uma", "em", "no", "na", "para", "com", "que", "e", "por", "meu", "minha")

    public fun normalize(text: String): NormalizedText {
        val lexed = ArrayList<Token>()
        if (!lex(text, lexed)) return NormalizedText(text, emptyList(), overlong = true)
        var tokens = agree(unstutter(expand(text, lexed)))
        tokens = trim(tokens)
        return NormalizedText(text, trim(SpokenNumbers.rewrite(tokens)))
    }

    /** Só letras e algarismos, minúsculos e sem acento; é a chave dos nomes de aplicativo. */
    internal fun fold(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) { val letter = letter(c); if (letter != NONE && letter != IGNORED) out.append(letter) else if (c == '+') out.append(c) }
        return out.toString()
    }

    private const val NONE = '\u0000'
    private const val IGNORED = '\u0001'

    /** Letra ou algarismo simples; [IGNORED] para marcas invisíveis dentro da palavra; [NONE] para o resto. */
    private fun letter(c: Char): Char = when (c) {
        in 'a'..'z', in '0'..'9' -> c
        in 'A'..'Z' -> c + 32
        in '\u0000'..'\u007f' -> NONE
        'ª', 'º', '\u200b', '\u200c', '\u200d', '\u2060', '\ufeff', '\u00ad' -> IGNORED
        'á', 'à', 'â', 'ã', 'ä', 'Á', 'À', 'Â', 'Ã', 'Ä' -> 'a'
        'é', 'è', 'ê', 'ë', 'É', 'È', 'Ê', 'Ë' -> 'e'
        'í', 'ì', 'î', 'ï', 'Í', 'Ì', 'Î', 'Ï' -> 'i'
        'ó', 'ò', 'ô', 'õ', 'ö', 'Ó', 'Ò', 'Ô', 'Õ', 'Ö' -> 'o'
        'ú', 'ù', 'û', 'ü', 'Ú', 'Ù', 'Û', 'Ü' -> 'u'
        'ç', 'Ç' -> 'c'
        'ñ', 'Ñ' -> 'n'
        else -> when {
            Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> IGNORED
            // Largura cheia e afins; o que não vira letra latina fica como está.
            c.isLetterOrDigit() -> Normalizer.normalize(c.toString(), Normalizer.Form.NFKD)[0].lowercaseChar()
            else -> NONE
        }
    }

    /** false quando a entrada passa do limite; nunca lê mais que [MAX_SCANNED] caracteres. */
    private fun lex(text: String, out: MutableList<Token>): Boolean {
        val word = StringBuilder()
        var start = 0
        var useful = 0
        var broken = false
        var i = 0
        fun flush(end: Int) {
            if (word.isEmpty()) return
            emit(word.toString(), start, end, broken, out)
            word.setLength(0)
            broken = false
        }
        while (i < text.length) {
            if (i >= MAX_SCANNED) return text.substring(i, minOf(text.length, i + MAX_SCANNED)).isBlank() && text.length < 2 * MAX_SCANNED
            val c = text[i]
            val letter = letter(c)
            when {
                letter == IGNORED -> Unit
                letter != NONE -> {
                    if (++useful > MAX_LENGTH) return false
                    if (word.isEmpty()) start = i
                    word.append(letter)
                }
                // "7:30", "1.500", "2,5": o sinal faz parte do número.
                (c == ':' || c == '.' || c == ',') && word.isNotEmpty() && word.all { it in "0123456789:.," } && text.getOrNull(i + 1) in '0'..'9' -> word.append(c)
                else -> {
                    flush(i)
                    val symbol = when (c) { '%' -> "%"; '×' -> "x"; '÷' -> "/"; '+', '-', '*', '/', '^', '(', ')' -> c.toString(); '−', '–' -> "-"; else -> null }
                    when {
                        symbol != null && (symbol == "%" || numeric(text, i)) -> { out += Token(symbol, i, i + 1, broken); broken = false }
                        c == ',' || c == ':' && text.getOrNull(i + 1) == ' ' || c == ';' || c == '.' || c == '!' || c == '?' || c == '\n' || c == '…' -> broken = out.isNotEmpty()
                    }
                }
            }
            i++
        }
        flush(text.length)
        return true
    }

    private operator fun ClosedRange<Char>.contains(c: Char?): Boolean = c != null && c >= start && c <= endInclusive

    /** Sinal de conta só vale perto de número: o "-" de "wi-fi" e o "/" de um caminho não contam. */
    private fun numeric(text: String, at: Int): Boolean {
        var before = at - 1
        while (before >= 0 && text[before] == ' ') before--
        var after = at + 1
        while (after < text.length && text[after] == ' ') after++
        return (before >= 0 && (text[before] in "0123456789%)²")) || (after < text.length && text[after] in "0123456789(")
    }

    private fun emit(word: String, start: Int, end: Int, broken: Boolean, out: MutableList<Token>) {
        val digits = word.indexOfFirst { it !in "0123456789:.," }
        if (digits < 0 || word.length == 1) { out += Token(word, start, end, broken); return }
        if (digits == 0) { out += Token(squeeze(word), start, end, broken); return }
        // "19h30", "5min", "25x12", "3km"
        var suffix = digits
        while (suffix < word.length && word[suffix] in 'a'..'z') suffix++
        val unit = UNITS[word.substring(digits, suffix)]
        val rest = word.substring(suffix)
        if (unit == null || !(rest.isEmpty() || rest[0] in '0'..'9')) { out += Token(word, start, end, broken); return }
        val middle = minOf(start + digits, end - 1)
        out += Token(word.substring(0, digits), start, middle, broken)
        out += Token(unit, middle, maxOf(middle + 1, end - rest.length))
        if (rest.isNotEmpty()) emit(rest, end - rest.length, end, false, out)
    }

    /** "abreee" -> "abre"; duas letras iguais podem ser grafia correta e ficam. */
    private fun squeeze(word: String): String {
        var run = 1
        if ((1 until word.length).none { i -> run = if (word[i] == word[i - 1]) run + 1 else 1; run >= 3 }) return word
        val out = StringBuilder(word.length)
        var i = 0
        while (i < word.length) {
            var j = i
            while (j < word.length && word[j] == word[i]) j++
            out.append(word[i])
            if (j - i == 2 || word[i] in '0'..'9') repeat(j - i - 1) { out.append(word[i]) }
            i = j
        }
        return out.toString()
    }

    /** "cancela cancela", "abre o zap abre o zap": a voz repetiu. Números repetidos são informação e ficam. */
    private fun unstutter(tokens: List<Token>): List<Token> {
        val half = tokens.size / 2
        if (half > 1 && tokens.size % 2 == 0 && (0 until half).all { tokens[it].text == tokens[it + half].text && !counts(tokens[it].text) }) return tokens.subList(0, half)
        if ((1 until tokens.size).none { tokens[it].text == tokens[it - 1].text }) return tokens
        val out = ArrayList<Token>(tokens.size)
        for (token in tokens) {
            val last = out.lastOrNull()
            if (last != null && last.text == token.text && token.text.length > 1 && token.text != "efe" && token.text != "efi" && !counts(token.text)) out[out.size - 1] = Token(last.text, last.start, token.end, last.breakBefore)
            else out += token
        }
        return out
    }

    private fun counts(word: String) = word[0] !in 'a'..'z' || word in SpokenNumbers.spoken

    /** "quantos dia faltam": o plural que a fala engole. */
    private fun agree(tokens: List<Token>): List<Token> = tokens.mapIndexed { i, token ->
        val quantity = i > 0 && (tokens[i - 1].text == "quantos" || tokens[i - 1].text == "quantas")
        if (quantity && (token.text == "dia" || HEARD[FuzzyMatcher.phonetic(token.text + "s")] == token.text + "s")) Token(token.text + "s", token.start, token.end, token.breakBefore) else token
    }

    /** O texto como foi dito, só sem acento, maiúscula e pontuação: é o que se procura em outro aplicativo. */
    internal fun asSaid(text: String): String {
        val out = StringBuilder(text.length)
        for (c in text) { val letter = letter(c); if (letter != NONE) { if (letter != IGNORED) out.append(letter) } else if (out.isNotEmpty() && out.last() != ' ') out.append(' ') }
        return out.toString().trim()
    }

    private fun expand(original: String, tokens: List<Token>): List<Token> {
        val out = ArrayList<Token>(tokens.size)
        var i = 0
        while (i < tokens.size) {
            val token = tokens[i]
            val next = tokens.getOrNull(i + 1)
            if (next != null && ((token.text == "wi" || token.text == "uai" || token.text == "wai" || token.text == "uifi" || token.text == "ui") && (next.text == "fi" || next.text == "fai") || token.text == "blue" && next.text == "tooth")) {
                out += Token(if (token.text == "blue") "bluetooth" else "wifi", token.start, next.end, token.breakBefore)
                i += 2
                continue
            }
            // "blu tuf", "blue tufi": o nome estrangeiro partido em dois.
            if (next != null && !next.breakBefore && token.text in SPLIT_HEADS && WORDS[token.text + next.text] == "bluetooth") {
                out += Token("bluetooth", token.start, next.end, token.breakBefore)
                i += 2
                continue
            }
            if (token.text == "denovo" || token.text == "dinovo") {
                out += Token("de", token.start, token.start + 2, token.breakBefore)
                out += Token("novo", token.start + 2, token.end)
                i++
                continue
            }
            if (token.text == "e" && next?.text == "mail") {
                out += Token("email", token.start, next.end, token.breakBefore)
                i += 2
                continue
            }
            val afterNumber = out.lastOrNull()?.text?.let { SpokenNumbers.isNumber(it) || it in SPOKEN } == true
            // "pra min": o som nasal de "mim".
            if (token.text == "min" && out.lastOrNull()?.text == "para") {
                out += Token("mim", token.start, token.end, token.breakBefore)
                i++
                continue
            }
            val text = (if (afterNumber) UNITS[token.text] else null)
                // "ô Elonext" chama alguém; "o Elonext" é o nome do aplicativo.
                ?: (if (token.text == "o" && original[token.start] in "ôÔóÓ") "ei" else WORDS[token.text] ?: heard(token.text) ?: wished(token.text))
            out += if (text == null || text == token.text) token else Token(text, token.start, token.end, token.breakBefore)
            i++
        }
        return out
    }

    private val SPLIT_HEADS = setOf("blu", "blue", "blut", "blutu", "bluto")

    private val SPOKEN = setOf("dois", "duas", "tres", "quatro", "cinco", "seis", "sete", "oito", "nove", "dez", "quinze", "vinte", "trinta", "quarenta", "cinquenta", "sessenta", "noventa", "cem")

    private fun trim(tokens: List<Token>): List<Token> {
        var from = 0
        var to = tokens.size
        while (true) {
            val used = OPENINGS.firstOrNull { startsAt(tokens, from, to, it) && to - from > it.size && tokens[from + it.size].breakBefore }?.size
                ?: LEADING.firstOrNull { startsAt(tokens, from, to, it) && to - from > it.size && !told(tokens, from + it.size - 1) }?.size
                ?: invitation(tokens, from, to) ?: break
            from += used
        }
        while (true) {
            val used = TRAILING.firstOrNull { words ->
                val at = to - words.size
                at > from && startsAt(tokens, at, to, words) && (tokens[at].breakBefore || tokens[at - 1].text !in LINKS)
            }?.size ?: break
            to -= used
        }
        val out = ArrayList<Token>(to - from)
        var pending = false
        var i = from
        while (i < to) {
            val used = if (i > from || to - from > 1) ANYWHERE.firstOrNull { startsAt(tokens, i, to, it) && !conditional(tokens, i, to, it) && to - from > it.size && (i == 0 || tokens[i - 1].text !in ARTICLES) }?.size ?: 0 else 0
            if (used == 0) {
                val token = tokens[i++]
                out += if (pending && !token.breakBefore && out.isNotEmpty()) Token(token.text, token.start, token.end, true) else token
                pending = false
            } else {
                for (j in i until i + used) pending = pending || tokens[j].breakBefore
                i += used
            }
        }
        return out
    }

    /** "se der, abre o zap" é cortesia; "se der meia-noite, abre o zap" é condição. */
    private fun conditional(tokens: List<Token>, at: Int, to: Int, words: List<String>): Boolean =
        words == SE_DER && at + 2 < to && !tokens[at + 2].breakBefore

    private val SE_DER = listOf("se", "der")

    /** "eu abri o zap", "já abri o zap": o relato perde o sentido sem a primeira palavra. */
    private fun told(tokens: List<Token>, at: Int): Boolean = (tokens[at].text == "eu" || tokens[at].text == "ja") &&
        (at + 1..minOf(at + 2, tokens.size - 1)).any { tokens[it].text == "abri" || tokens[it].text.length > 4 && tokens[it].text.endsWith("ei") }

    private val INVITING = setOf("bora", "vamos", "vai", "preciso", "precisava", "precisamos")
    private val ASKING = sequences("me diz", "me diga", "me fala", "me fale", "me informa", "me responde", "sabe me dizer", "sabe dizer", "sabe", "saber", "diz", "me ve", "ve", "confere", "descobre", "quero saber", "queria saber", "gostaria de saber", "me lembra", "lembra", "me dizer", "dizer", "me falar", "me informar")
    private val QUESTIONS = setOf("que", "qual", "quais", "quanto", "quantos", "quantas", "quem", "onde", "quando")

    /** "bora aumentar o volume", "me diz quantos dias faltam": a abertura não muda o pedido. */
    private fun invitation(tokens: List<Token>, from: Int, to: Int): Int? {
        val next = tokens.getOrNull(from + 1)?.takeIf { from + 1 < to }?.text ?: return null
        if (tokens[from].text in INVITING && next.length > 3 && next.last() == 'r') return 1
        return ASKING.firstOrNull { startsAt(tokens, from, to, it) && from + it.size < to && (tokens[from + it.size].text in QUESTIONS || tokens[from + it.size].text == "em" && from + it.size + 1 < to && tokens[from + it.size + 1].text in QUESTIONS) }?.size
    }

    private val ARTICLES = setOf("o", "a", "do", "da", "um", "uma")

    private fun startsAt(tokens: List<Token>, at: Int, end: Int, words: List<String>): Boolean {
        if (at + words.size > end) return false
        for (k in words.indices) if (tokens[at + k].text != words[k]) return false
        return true
    }
}
