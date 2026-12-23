package com.elonext.poco.instant.memory

import com.elonext.poco.instant.FREE_FIRE
import com.elonext.poco.instant.FakeClock
import com.elonext.poco.instant.WHATSAPP
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTest {
    private val command = Interpretation.Command("app.open", emptyMap(), 1f, MatchKind.EXACT)
    private val entry = InstantCache.Entry(command, null)

    @Test
    fun `cache descarta o menos usado e acompanha o limite`() {
        var limit = 2
        val cache = InstantCache { limit }
        cache.put("a", entry, 0); cache.put("b", entry, 0)
        cache.get("a")
        cache.put("c", entry, 0)
        assertNotNull(cache.get("a")); assertNull(cache.get("b")); assertNotNull(cache.get("c"))
        limit = 0
        cache.put("d", entry, 0)
        assertEquals(0, cache.size)
        limit = 2
        cache.put("x".repeat(65), entry, 0)
        assertEquals("frase longa não é guardada", 0, cache.size)
    }

    @Test
    fun `resultado calculado antes de uma mudanca nao entra`() {
        val cache = InstantCache { 8 }
        val before = cache.generation()
        cache.invalidate()
        cache.put("a", entry, before)
        assertNull(cache.get("a"))
        cache.put("a", entry, cache.generation())
        assertNotNull(cache.get("a"))
    }

    @Test
    fun `contexto vence some ao ser limpo e a escolha feita encerra as opcoes`() {
        val clock = FakeClock()
        val context = ContextMemory(1_000, clock)
        context.offer(listOf(WHATSAPP, FREE_FIRE))
        assertEquals(2, context.options().size)
        context.remember(command, WHATSAPP)
        assertTrue(context.options().isEmpty())
        context.remember(command, null)
        assertEquals("o último aplicativo continua valendo", WHATSAPP, context.lastApp())
        clock.advance(1_001)
        assertNull(context.lastCommand()); assertNull(context.lastApp())
        context.remember(command, WHATSAPP); context.clear()
        assertNull(context.lastCommand())
    }
}
