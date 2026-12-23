package com.elonext.poco.instant.deeplink

import com.elonext.poco.instant.contracts.SafeLink
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder

/** Única origem de [SafeLink]: destinos próprios com parâmetros codificados ou links externos de uma lista fechada. */
public object DeepLinks {
    private const val YOUTUBE = "com.google.android.youtube"
    private const val MAPS = "com.google.android.apps.maps"
    private const val STORE = "com.android.vending"
    private const val WHATSAPP = "com.whatsapp"
    private const val MAX_URI = 2048
    private const val MAX_QUERY = 200
    private const val MAX_MESSAGE = 1000

    private class Host(val packageName: String, path: String) { val path = Regex(path) }

    /** O caminho também é fechado: /redirect e /url levariam a qualquer outro site. */
    private val youtube = Host(YOUTUBE, "/?|/(results|watch|playlist)|/(shorts|live)/[\\w-]+")
    private val hosts = mapOf(
        "www.youtube.com" to youtube,
        "youtube.com" to youtube,
        "m.youtube.com" to youtube,
        "youtu.be" to Host(YOUTUBE, "/[\\w-]{11}"),
        "www.google.com" to Host(MAPS, "/maps(/(search|dir|place|@)[\\w@.,+%/-]*)?/?"),
        "play.google.com" to Host(STORE, "/store/(search|apps/details)"),
        "wa.me" to Host(WHATSAPP, "/\\d{0,15}"),
    )
    private val ENCODED_CONTROL = Regex("%([01][0-9A-Fa-f]|7[Ff])")
    private val PATH_TRICK = Regex("\\.\\.|//|%2[EeFf]|%5[Cc]")

    /** null quando o destino é desconhecido, o texto está vazio ou é longo demais. As mensagens só abrem a composição. */
    public fun build(target: String, query: String): SafeLink? {
        val text = query.map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
        val limit = if (target.endsWith("_message")) MAX_MESSAGE else MAX_QUERY
        if (text.isEmpty() || text.length > limit) return null
        // URLEncoder codifica para formulário; fora dele, "+" seria lido literalmente.
        val encoded = URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        return when (target) {
            "youtube_search" -> SafeLink("https://www.youtube.com/results?search_query=$encoded", YOUTUBE)
            "maps_search" -> SafeLink("https://www.google.com/maps/search/?api=1&query=$encoded", MAPS)
            "store_search" -> SafeLink("https://play.google.com/store/search?q=$encoded&c=apps", STORE)
            "whatsapp_message" -> SafeLink("https://wa.me/?text=$encoded", WHATSAPP)
            "sms_message" -> SafeLink("smsto:?body=$encoded", null)
            else -> null
        }
    }

    /** Aceita só https, de um host e caminho conhecidos; na dúvida, recusa. */
    public fun validate(uri: String): SafeLink? {
        // Só ASCII visível: elimina controle, espaço, inversão de direção e letras de outro alfabeto.
        if (uri.length > MAX_URI || uri.any { it.code !in 0x21..0x7E }) return null
        val parsed = try { URI(uri) } catch (_: URISyntaxException) { return null }
        if (!parsed.scheme.equals("https", ignoreCase = true) || parsed.rawFragment != null) return null
        // A autoridade inteira precisa ser o host: usuário, porta e punycode ficam de fora.
        val host = hosts[parsed.rawAuthority] ?: return null
        val path = parsed.rawPath.orEmpty()
        if (PATH_TRICK.containsMatchIn(path) || ENCODED_CONTROL.containsMatchIn(uri) || !host.path.matches(path)) return null
        return SafeLink(uri, host.packageName)
    }
}
