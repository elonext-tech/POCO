package com.elonext.poco.instant.language

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NamesTest {
    private val names = AliasDictionary.bundled()

    @Test fun `semelhança é limitada e fonética`() {
        assertEquals(1f, FuzzyMatcher.of("abre", "abre"), 0f)
        assertTrue(FuzzyMatcher.of("configurasoes", "configuracoes") > 0.9f)
        assertTrue(FuzzyMatcher.of("instagram", "instagran") > 0.8f)
        assertEquals(FuzzyMatcher.of("volume", "voluem"), FuzzyMatcher.of("voluem", "volume"), 0f)
        listOf("pix" to "fix", "som" to "sim", "s23" to "s24", "lanterna" to "whatsapp", "" to "zap").forEach { (a, b) -> assertEquals("$a/$b", 0f, FuzzyMatcher.of(a, b), 0f) }
    }

    @Test fun `apelidos levam ao aplicativo certo`() {
        mapOf(
            "zap" to "whatsapp", "zapzap" to "whatsapp", "uatizap" to "whatsapp", "whats" to "whatsapp", "zap business" to "whatsapp_business", "ff" to "free_fire", "efe efe" to "free_fire", "frifaire" to "free_fire",
            "fri faier" to "free_fire", "free fire max" to "free_fire_max", "insta" to "instagram", "yt" to "youtube", "iutubi" to "youtube", "you tube" to "youtube", "instagran" to "instagram", "netflics" to "netflix",
        ).forEach { (alias, id) -> assertEquals(alias, id, names.find(alias).first().app.id) }
        assertTrue(names.find("zap").single().exact)
        assertTrue(names.find("inexistente").isEmpty())
        assertTrue(!names.find("spotifyy").first().exact || names.find("spotifyy").first().app.id == "spotify")
    }

    @Test fun `apelido do usuário vence e exige aplicativo conhecido`() {
        assertEquals("telegram", names.withCustom("Zap", "telegram").find("zap").single().app.id)
        assertThrows(IllegalArgumentException::class.java) { names.withCustom("trem", "nao_existe") }
        assertThrows(IllegalArgumentException::class.java) { names.withCustom("😀", "telegram") }
    }

    @Test fun `ids e pacotes não se repetem`() {
        val packages = names.apps.flatMap { it.packages }
        assertEquals(packages.size, packages.toSet().size)
        assertTrue(names.apps.all { it.packages.isNotEmpty() })
    }
}
