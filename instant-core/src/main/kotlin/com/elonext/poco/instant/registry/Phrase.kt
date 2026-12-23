package com.elonext.poco.instant.registry

internal sealed interface Part {
    val optional: Boolean

    data class Literal(val word: String, override val optional: Boolean) : Part
    data class Words(val name: String, override val optional: Boolean) : Part

    /** [known]: `{app!}` só aceita valor do dicionário. [fixed]: `{percent=100}` atribui sem ler texto. */
    data class Value(val name: String, val known: Boolean, val fixed: Double?, override val optional: Boolean) : Part

    /** `*`: qualquer sobra; só em comandos que nunca executam sozinhos. */
    data object Rest : Part { override val optional: Boolean get() = false }
}

internal object Phrase {
    fun parse(id: String, phrase: String): List<Part> {
        require(phrase.isNotBlank()) { "$id: frase vazia" }
        val parts = phrase.split(' ').map { raw ->
            val optional = raw.startsWith('[') && raw.endsWith(']')
            val body = if (optional) raw.substring(1, raw.length - 1) else raw
            when {
                body == "*" -> Part.Rest
                body.length > 2 && body.startsWith('<') && body.endsWith('>') -> Part.Words(body.substring(1, body.length - 1), optional)
                body.length > 2 && body.startsWith('{') && body.endsWith('}') -> value(id, body.substring(1, body.length - 1), optional)
                body.isNotEmpty() && body.all { it in 'a'..'z' || it in '0'..'9' } -> Part.Literal(body, optional)
                else -> throw IllegalArgumentException("$id: elemento inválido \"$raw\" em \"$phrase\"")
            }
        }
        require(parts.any { !it.optional && it !is Part.Rest }) { "$id: \"$phrase\" aceitaria qualquer texto" }
        require(parts.count { it.optional } <= MAX_OPTIONAL) { "$id: opcionais demais em \"$phrase\"" }
        return parts
    }

    private fun value(id: String, body: String, optional: Boolean): Part.Value {
        val fixed = body.substringAfter('=', "")
        val name = body.substringBefore('=').removeSuffix("!")
        require(!body.contains('=') || fixed.toDoubleOrNull() != null) { "$id: valor fixo inválido em {$body}" }
        return Part.Value(name, body.endsWith('!'), fixed.toDoubleOrNull(), optional)
    }

    private const val MAX_OPTIONAL = 4
}
