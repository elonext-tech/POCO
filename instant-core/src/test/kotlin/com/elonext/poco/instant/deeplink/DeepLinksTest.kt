package com.elonext.poco.instant.deeplink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeepLinksTest {
    @Test fun `parametros sao sempre codificados`() {
        assertEquals(
            "https://www.youtube.com/results?search_query=gols%20%26%20lances%23%3D%2B",
            DeepLinks.build("youtube_search", "gols & lances#=+")!!.uri,
        )
        assertEquals("smsto:?body=ol%C3%A1%26to%3D190", DeepLinks.build("sms_message", "olá&to=190")!!.uri)
        assertEquals("https://wa.me/?text=oi%20tudo%20bem", DeepLinks.build("whatsapp_message", "oi\ntudo\u0000bem")!!.uri)
    }

    @Test fun `cada destino aponta para o aplicativo certo`() {
        val packages = mapOf(
            "youtube_search" to "com.google.android.youtube", "maps_search" to "com.google.android.apps.maps",
            "store_search" to "com.android.vending", "whatsapp_message" to "com.whatsapp", "sms_message" to null,
        )
        packages.forEach { (target, expected) -> assertEquals(target, expected, DeepLinks.build(target, "farmácia")!!.packageName) }
        packages.keys.filter { it != "sms_message" }.forEach {
            val link = DeepLinks.build(it, "intent://x#Intent;end")!!
            assertEquals("o próprio link passa na validação", link, DeepLinks.validate(link.uri))
        }
    }

    @Test fun `destino desconhecido vazio ou longo e recusado`() {
        assertNull(DeepLinks.build("browser", "x"))
        assertNull(DeepLinks.build("maps_search", " \n "))
        assertNull(DeepLinks.build("maps_search", "a".repeat(201)))
        assertNull(DeepLinks.build("sms_message", "a".repeat(1001)))
    }

    @Test fun `links externos conhecidos`() {
        listOf(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ", "https://youtu.be/dQw4w9WgXcQ", "https://www.google.com/maps/search/?api=1&query=praia",
            "https://play.google.com/store/apps/details?id=com.whatsapp", "https://wa.me/5511999999999",
        ).forEach { assertNotNull(it, DeepLinks.validate(it)) }
    }

    @Test fun `links perigosos ou desconhecidos`() {
        val rejected = listOf(
            "", "   ", "youtube.com/watch", "http://www.youtube.com/watch?v=1", "intent://www.youtube.com/watch#Intent;scheme=https;end",
            "file:///sdcard/a", "content://sms/inbox", "javascript:alert(1)", "data:text/html,x", "smsto:190?body=x", "tel:190",
            "https://example.com/", "https://www.youtube.com.evil.com/watch", "https://evil.com/www.youtube.com",
            "https://www.youtube.com@evil.com/watch", "https://user:pw@www.youtube.com/watch", "https://www.youtube.com:8443/watch",
            "https://www.youtube.com:/watch", "https://www.youtube.com/watch?v=1#Intent;end", "https://www.youtube.com/redirect?q=https://evil.com",
            "https://www.google.com/url?q=https://evil.com", "https://www.google.com/maps/../url?q=x", "https://www.google.com/maps/%2e%2e/url",
            "https://www.google.com/mapsevil", "https://www.y\u043Eutube.com/watch", "https://xn--yutube-wqf.com/watch",
            "https://www.youtube.com/watch?v=1%0d%0aX", "https://www.youtube.com/watch?v=\n1", "https://www.youtube.com\\@evil.com/watch",
            "https://www.youtube.com/watch?v=\u202Etxt", "https:www.youtube.com/watch", "https:///watch",
            "https://www.youtube.com/watch?v=" + "a".repeat(2048),
        )
        rejected.forEach { assertNull(it, DeepLinks.validate(it)) }
        assertTrue(rejected.size > 25)
    }
}
