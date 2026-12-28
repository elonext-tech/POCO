package com.elonext.poco.voice.language

import com.elonext.poco.instant.contracts.AppNames
import com.elonext.poco.instant.language.AliasDictionary
import com.elonext.poco.instant.language.LanguageNormalizer
import com.elonext.poco.instant.utility.CalculationException
import com.elonext.poco.instant.utility.Calculator
import kotlinx.serialization.Serializable

@Serializable
public enum class CorrectionKind {
    /** "abreofef": palavras coladas pelo reconhecedor. */
    GLUED_WORDS,
    /** "abra o EF", "abre o What's": grafia de nome que o modelo não conhece. */
    APP_SPELLING,
    /** "abaixo volume", "abriu o zap": conjugação trocada no começo de um comando. */
    VERB_FORM,
    /** "Tá, bora abrir…": a vírgula de uma pausa antes do pedido não separa duas ideias. */
    PAUSE,
    /** "que dia é?", "vá para a Play Store": jeito falado de um pedido conhecido. */
    SPOKEN_FORM,
    /** Dicionário de pronúncia do proprietário. */
    CUSTOM,
}

/** Transcrição pronta para interpretar. [original] nunca é perdido. */
public class SpokenPhrase(
    public val original: String,
    public val text: String,
    public val corrections: List<CorrectionKind>,
    /** Quanto a correção enfraquece a certeza: 1 quando não há dúvida. */
    public val trust: Float,
) {
    override fun toString(): String = "SpokenPhrase(${original.length} letras, $corrections)"
}

/**
 * Corrige erros conhecidos do reconhecedor em português. Só age no começo de um pedido ("abre", "abaixa", "liga") e só quando o
 * complemento é conhecido; qualquer outra frase volta igual. As regras saíram de transcrições reais.
 */
public class SpokenLanguage(private val names: AppNames = AliasDictionary.bundled(), private val dictionary: () -> PronunciationDictionary? = { null }) {

    public fun prepare(text: String): SpokenPhrase {
        val fixes = ArrayList<CorrectionKind>()
        var trust = 1f
        var words = Words.split(text)
        if (words.firstOrNull()?.plain == "tabora") { words = listOf(Word("tá", "ta"), Word("bora", "bora")) + words.drop(1); fixes += CorrectionKind.GLUED_WORDS }
        dictionary()?.let { own -> own.apply(words)?.let { words = it; fixes += CorrectionKind.CUSTOM } }
        sum(words)?.let { words = it; fixes += CorrectionKind.PAUSE }
        spokenForm(words)?.let { words = it; fixes += CorrectionKind.SPOKEN_FORM }
        val start = commandStart(words)
        if (start < words.size) {
            pause(words, start)?.let { words = it; fixes += CorrectionKind.PAUSE }
            unglue(words, start)?.let { words = it; fixes += CorrectionKind.GLUED_WORDS }
            verb(words, start)?.let { (fixed, certainty) -> words = fixed; trust = certainty; fixes += CorrectionKind.VERB_FORM }
            app(words, start)?.let { words = it; fixes += CorrectionKind.APP_SPELLING }
        }
        return SpokenPhrase(text, if (fixes.isEmpty()) text else Words.join(words), fixes, trust)
    }

    /** "quanto é dois, mais dois?": a vírgula entre o número e a operação é só respiração. */
    private fun sum(words: List<Word>): List<Word>? {
        if (words.firstOrNull()?.plain != "quanto") return null
        val fixed = words.mapIndexed { i, word -> if (word.raw.endsWith(',') && words.getOrNull(i + 1)?.plain in OPERATIONS) Word(word.raw.trimEnd(','), word.plain) else word }
        // Às vezes o ASR completa a conta com a resposta. Só retira um inteiro falado
        // depois de vírgula se o próprio calculador confirmar a igualdade exata.
        if (fixed.size >= 6 && fixed[1].plain == "e" && fixed[fixed.lastIndex - 1].raw.endsWith(',') &&
            fixed.last().raw.all { it.isLetter() } && fixed.any { it.plain in OPERATIONS }) {
            val expression = LanguageNormalizer.normalize(Words.join(fixed.drop(2).dropLast(1)).dropLast(1)).text
            val answer = LanguageNormalizer.normalize(fixed.last().raw).text.toLongOrNull()
            if (answer != null) {
                val value = try { Calculator.evaluate(expression) } catch (_: CalculationException) { null }
                if (value != null && value.compareTo(answer.toBigDecimal()) == 0) {
                    val last = fixed[fixed.lastIndex - 1]
                    return fixed.dropLast(2) + Word(last.raw.dropLast(1), last.plain)
                }
            }
        }
        return fixed.takeIf { new -> new.indices.any { new[it].raw != words[it].raw } }
    }

    private fun spokenForm(words: List<Word>): List<Word>? {
        val plain = words.map { it.plain }
        if (plain == listOf("que", "dia", "e")) return words.take(2) + Word("é", "e") + Word("hoje?", "hoje")
        // "vá para a Play Store" abre; "vá para casa" fica como está.
        if (plain.size in 3..6 && plain[0] in GO && plain[1] in TO) {
            val name = words.drop(2).dropWhile { it.plain in ARTICLES }
            if (name.isNotEmpty() && names.find(name.joinToString(" ") { it.plain }).any { it.exact }) return listOf(Word("abre", "abre")) + words.drop(2)
        }
        return null
    }

    /** Pula o que costuma vir antes do pedido: "tá, bora abrir…", "por favor, abre…", "não abre…". */
    private fun commandStart(words: List<Word>): Int {
        var i = 0
        while (i < words.size && i < MAX_LEAD && words[i].plain in LEAD) i++
        return i
    }

    /** "abreofef" e "abraozap": só separa quando o que sobra é um nome conhecido. */
    private fun unglue(words: List<Word>, start: Int): List<Word>? {
        val match = GLUED.matchEntire(words[start].plain) ?: return null
        val (verb, article, rest) = match.destructured
        if (!isFreeFire(rest) && names.find(rest).none { it.exact }) return null
        return words.take(start) + listOf(verb, article, rest).map { Word(it, it) } + words.drop(start + 1)
    }

    /** Só antes de um comando, e nunca depois de "não": "não, abre o zap" pede para abrir. */
    private fun pause(words: List<Word>, start: Int): List<Word>? {
        if (words[start].plain !in OPEN + OPENED + ADJUST.keys + SWITCH.keys + DIRECT) return null
        if ((0 until start).none { words[it].plain in FILLERS && words[it].raw.last() == ',' }) return null
        return words.mapIndexed { i, word -> if (i < start && word.plain in FILLERS) Word(word.raw.trimEnd(','), word.plain) else word }
    }

    private fun verb(words: List<Word>, start: Int): Pair<List<Word>, Float>? {
        val said = words[start].plain
        val rest = words.drop(start + 1).filter { it.plain !in ARTICLES }
        val target = rest.firstOrNull()?.plain ?: return null
        val (fixed, certainty) = when {
            // "abaixo volume" e "aumento o volume" não são frases; o comando é certo.
            target in ADJUSTABLE && said in ADJUST -> ADJUST.getValue(said) to 1f
            target in SWITCHED && said in SWITCH -> SWITCH.getValue(said) to 1f
            // "abriu o zap" pode ser relato: vale como pedido, mas com menos certeza.
            said in OPENED && known(rest) -> if (start > 0 && words[start - 1].plain in INVITES) "abrir" to 1f else "abre" to UNSURE
            else -> return null
        }
        return words.take(start) + Word(fixed, fixed) + words.drop(start + 1) to certainty
    }

    private fun known(rest: List<Word>): Boolean =
        rest.isNotEmpty() && (1..minOf(3, rest.size)).any { size -> rest.take(size).joinToString(" ") { it.plain }.let { name -> isFreeFire(name.replace(" ", "")) || names.find(name).any { it.exact } } }

    /** Só mexe no complemento de "abre", nunca em palavra solta. */
    private fun app(words: List<Word>, start: Int): List<Word>? {
        if (words[start].plain !in OPEN) return null
        var from = start + 1
        while (from < words.size && words[from].plain in ARTICLES + CONTAINERS) from++
        var to = words.size
        while (to > from && words[to - 1].plain in COURTESY) to--
        if (from >= to) return null
        val name = words.subList(from, to).joinToString("") { it.plain }
        val fixed = when {
            // Continua "FF": com Free Fire e Free Fire MAX instalados, quem decide é a pessoa.
            isFreeFire(name) -> "FF"
            FREE_CUT.matches(name) -> "Free Fire"
            name == "whatsapp" && to - from > 1 -> "WhatsApp"
            name == "zap" && to - from > 1 -> "zap"
            name == "freefire" && to - from > 1 -> "Free Fire"
            name == "whats" && words[from].raw.any { it == '\'' || it == '’' } -> "Whats"
            else -> return null
        }
        val original = words.subList(from, to).joinToString(" ") { it.plain }
        if (original == "efe efe" || original == "whats app" || original == Words.plainPhrase(fixed) && fixed != "Whats") return null
        return words.take(from) + Words.split(fixed) + words.drop(to)
    }

    /** Todas as grafias observadas de "FF" e "efe efe": F, EF, IFF, Fif, Fef, efefe. "fé" e "fio" ficam de fora. */
    private fun isFreeFire(name: String): Boolean = FF.matches(name)

    private companion object {
        const val MAX_LEAD = 8
        const val UNSURE = 0.5f
        val FF = Regex("([eih]?f+|[eih]?f+[ei]?[eih]?f+[ei]?)s?|efe")
        val FREE_CUT = Regex("(free|fri|fre)(f|fi|fe|fai|fir)")
        val GLUED = Regex("(abre|abra|abri)(o|a)(.{1,14})")
        val LEAD = setOf(
            "ta", "to", "estou", "com", "pressa", "bora", "vamos", "entao", "por", "favor", "nao", "oi", "ei", "elonext", "ce", "voce", "pode", "poderia", "consegue", "me", "ai", "quero", "que", "agora",
        )
        val OPERATIONS = setOf("mais", "menos", "vezes", "dividido")
        val GO = setOf("va", "vai")
        val TO = setOf("para", "pra", "pro")
        val FILLERS = setOf("ta", "bora", "entao", "oi", "ei", "vamos", "pressa", "agora")
        val DIRECT = setOf("liga", "ligar", "desliga", "desligar", "aumenta", "aumentar", "abaixa", "abaixar", "diminui", "diminuir")
        val INVITES = setOf("bora", "vamos")
        val OPEN = setOf("abre", "abra", "abri", "abrir", "inicia", "inicie", "roda", "rode")
        val OPENED = setOf("abriu", "abro", "abrou", "abrah", "abreiro")
        val ADJUST = mapOf("abaixo" to "abaixa", "aumento" to "aumenta", "abaixou" to "abaixa", "aumentou" to "aumenta", "diminuo" to "diminui")
        val ADJUSTABLE = setOf("volume", "som", "musica", "brilho")
        val SWITCH = mapOf("ligo" to "liga", "desligo" to "desliga")
        val SWITCHED = setOf("lanterna", "luz")
        val ARTICLES = setOf("o", "a", "no", "na", "um", "uma", "meu")
        val CONTAINERS = setOf("jogo", "aplicativo", "app")
        val COURTESY = setOf("ai", "ae", "por", "favor", "agora", "para", "pra", "mim", "logo", "ja")
    }
}
