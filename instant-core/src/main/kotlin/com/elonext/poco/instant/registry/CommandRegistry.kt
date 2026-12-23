package com.elonext.poco.instant.registry

import com.elonext.poco.instant.contracts.CommandDefinition
import com.elonext.poco.instant.contracts.CommandPack
import com.elonext.poco.instant.contracts.ExecutorKind
import com.elonext.poco.instant.contracts.RiskLevel
import kotlinx.serialization.json.Json

/** Catálogo validado e imutável de comandos. */
public class CommandRegistry private constructor(
    public val words: Map<String, List<String>>,
    commands: List<CommandDefinition>,
    private val external: Set<String> = emptySet(),
) {
    public val version: Int get() = VERSION
    private val byId: Map<String, CommandDefinition>
    public val commands: List<CommandDefinition> = commands.toList()

    init {
        val index = LinkedHashMap<String, CommandDefinition>(commands.size * 2)
        commands.forEach { command ->
            require(index.put(command.id, command) == null) { "comando repetido: ${command.id}" }
            validate(command)
        }
        byId = index
    }

    public operator fun get(id: String): CommandDefinition? = byId[id]

    /** Acrescenta um pacote externo; o que já existe não pode ser redefinido. */
    public fun with(pack: CommandPack): CommandRegistry {
        requireVersion(pack)
        pack.commands.forEach { require(it.id !in byId) { "o pacote não pode redefinir o comando ${it.id}" } }
        pack.words.keys.forEach { require(it !in words) { "o pacote não pode redefinir a classe <$it>" } }
        // Uma frase igual roubaria ou tornaria ambíguo um comando de fábrica.
        val taken = commands.flatMapTo(HashSet()) { it.phrases }
        pack.commands.forEach { command ->
            command.phrases.forEach { require(it !in taken) { "${command.id}: a frase \"$it\" já pertence a outro comando" } }
        }
        val all = words + pack.words
        val result = CommandRegistry(all, commands + pack.commands, external + pack.commands.map { it.id })
        val guard = PhraseOverlap(all, commands.filter { it.risk != RiskLevel.SIMPLE }.flatMap(::parts))
        pack.commands.filter { it.risk == RiskLevel.SIMPLE }.forEach { command ->
            command.phrases.forEach { phrase ->
                val parts = Phrase.parse(command.id, phrase)
                val word = parts.flatMap { wordsOf(it, all) }.firstOrNull { it in protectedWords && it !in Fillers.ALL }
                require(word == null) { "${command.id}: \"$word\" é palavra de comando protegido" }
                require(!guard.captures(parts)) { "${command.id}: a frase \"$phrase\" captura um comando protegido" }
            }
        }
        return result
    }

    internal fun isExternal(id: String): Boolean = id in external

    /** Palavras que só aparecem em comandos protegidos. */
    internal val protectedWords: Set<String> by lazy {
        val (simple, guarded) = commands.partition { it.risk == RiskLevel.SIMPLE }
        vocabulary(guarded) - vocabulary(simple)
    }

    internal fun vocabulary(of: List<CommandDefinition> = commands): Set<String> =
        of.flatMap(::parts).flatMapTo(HashSet()) { phrase -> phrase.flatMap { wordsOf(it, words) } }

    private fun parts(command: CommandDefinition): List<List<Part>> = command.phrases.map { Phrase.parse(command.id, it) }

    private fun wordsOf(part: Part, classes: Map<String, List<String>>): List<String> = when (part) {
        is Part.Literal -> listOf(part.word)
        is Part.Words -> classes.getValue(part.name).flatMap { it.split(' ') }
        is Part.Value, is Part.Rest -> emptyList()
    }

    private fun validate(command: CommandDefinition) {
        val id = command.id
        require(ID.matches(id)) { "id inválido: \"$id\"" }
        require(command.phrases.isNotEmpty()) { "$id: sem frases" }
        require(command.minSdk >= 1) { "$id: minSdk inválido" }
        require(command.risk != RiskLevel.SIMPLE || command.executor !in GUARDED) { "$id: ${command.executor} não pode ter risco SIMPLE" }
        // Mensagem sai do aparelho: não pode ser disfarçada de link comum.
        require(command.executor != ExecutorKind.LINK || command.arguments["target"]?.endsWith("_message") != true || command.risk != RiskLevel.SIMPLE) {
            "$id: link de mensagem não pode ter risco SIMPLE"
        }
        val names = HashSet<String>()
        command.parameters.forEach {
            require(names.add(it.name)) { "$id: parâmetro repetido: ${it.name}" }
            val min = it.min
            val max = it.max
            require(min == null || max == null || min <= max) { "$id: faixa inválida em ${it.name}" }
        }
        command.phrases.forEach { phrase ->
            val parts = Phrase.parse(id, phrase)
            parts.forEach { part ->
                when (part) {
                    is Part.Words -> require(part.name in words) { "$id: classe inexistente <${part.name}>" }
                    is Part.Value -> require(part.name in names) { "$id: parâmetro não declarado {${part.name}}" }
                    is Part.Literal -> Unit
                    is Part.Rest -> require(command.risk != RiskLevel.SIMPLE) { "$id: \"*\" só é aceito em comando protegido" }
                }
            }
        }
    }

    public companion object {
        public const val VERSION: Int = 1
        private val ID = Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+")
        private val GUARDED = setOf(ExecutorKind.NONE, ExecutorKind.MESSAGE)
        private val json = Json

        public fun parse(json: String): CommandRegistry {
            // SerializationException já é IllegalArgumentException.
            val pack = this.json.decodeFromString(CommandPack.serializer(), json)
            requireVersion(pack)
            require(pack.commands.isNotEmpty()) { "catálogo sem comandos" }
            return CommandRegistry(pack.words, pack.commands)
        }

        public fun bundled(): CommandRegistry = parse(resource("commands.json"))

        internal fun resource(name: String): String =
            requireNotNull(CommandRegistry::class.java.getResourceAsStream("/instant/$name")) { "recurso ausente: $name" }
                .use { it.readBytes().toString(Charsets.UTF_8) }

        private fun requireVersion(pack: CommandPack) =
            require(pack.version == VERSION) { "versão ${pack.version} do catálogo não é suportada (esperada $VERSION)" }
    }
}
