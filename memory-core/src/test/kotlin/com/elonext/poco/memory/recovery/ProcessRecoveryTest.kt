package com.elonext.poco.memory.recovery

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.memory.contracts.ExitCause
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.ProcessExit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessRecoveryTest {
    private class Store(var bytes: ByteArray? = null, var error: Exception? = null) : StateStore {
        override fun load(): ByteArray? { error?.let { throw it }; return bytes }
        override fun save(bytes: ByteArray) { error?.let { throw it }; this.bytes = bytes }
        override fun clear() { error?.let { throw it }; bytes = null }
    }

    private var now = 10_000_000L
    private val clock = object : EngineClock {
        override fun wallMs() = now
        override fun monotonicNs() = 0L
    }
    private val store = Store()
    private val recovery = ProcessRecovery(store, clock, 1_000)

    @Test fun `estado volta como sugestao`() {
        assertTrue(recovery.save(MemoryLevel.ELEVATED, listOf("voz-1", "chat.q4"), cleanStop = false))
        now += 1_000
        assertEquals(RestoredState(MemoryLevel.ELEVATED, listOf("voz-1", "chat.q4"), false, 0, 0, null), recovery.restore(emptyList()))
    }

    @Test fun `primeiro inicio nao tem estado nem motivo de descarte`() =
        assertEquals(RestoredState(null, emptyList(), null, 0, 0, null), recovery.restore(emptyList()))

    @Test fun `so ids validos sem repeticao e no maximo oito`() {
        recovery.save(MemoryLevel.NORMAL, listOf("minha frase", "../x", "A", "", "a".repeat(65), "m0", "m0") + (1..9).map { "m$it" }, true)
        assertEquals((0..7).map { "m$it" }, recovery.restore(emptyList()).suggestedModels)
        assertEquals(setOf("schemaVersion", "savedWallMs", "level", "lastModelIds", "cleanStop"), Json.parseToJsonElement(store.bytes!!.decodeToString()).jsonObject.keys)
    }

    @Test fun `estado ruim e descartado e apagado`() {
        fun state(version: String = "1", at: Long = now, ids: String = "[]") =
            """{"schemaVersion":$version,"savedWallMs":$at,"level":"NORMAL","lastModelIds":$ids,"cleanStop":true}"""
        val bad = mapOf(
            "" to "corrompido", "{" to "corrompido", "[]" to "corrompido", "{}" to "corrompido", state(ids = """["../x"]""") to "corrompido",
            state(ids = (1..9).joinToString(",", "[", "]") { "\"m$it\"" }) to "corrompido", state("2") to "outra versão", state("\"x\"") to "corrompido",
            """{"schemaVersion":2,"novo":1}""" to "outra versão", state(at = now + 1) to "futura", state(at = now - 1_001) to "antigo",
            state(at = Long.MIN_VALUE) to "antigo", " ".repeat(4097) to "acima", "[".repeat(4000) to "corrompido",
        )
        for ((text, reason) in bad) {
            store.bytes = text.encodeToByteArray()
            val restored = recovery.restore(emptyList())
            assertTrue("$reason: ${restored.discarded}", restored.discarded.orEmpty().contains(reason))
            assertTrue(restored.suggestedModels.isEmpty())
            assertNull(restored.previousLevel)
            assertNull("apagado", store.bytes)
        }
        store.bytes = byteArrayOf(-1, -2)
        assertNotNull(recovery.restore(emptyList()).discarded)
    }

    @Test fun `falha do armazenamento nunca lanca`() {
        store.error = IllegalStateException("disco")
        assertFalse(recovery.save(MemoryLevel.NORMAL, emptyList(), true))
        assertFalse(recovery.clear())
        assertEquals("Estado ilegível", recovery.restore(emptyList()).discarded)
    }

    @Test fun `conta so encerramentos recentes por memoria e sinaliza os incertos`() {
        val exits = listOf(
            ProcessExit(ExitCause.LOW_MEMORY, now, null), ProcessExit(ExitCause.SIGNALED, now - 1_000, null), ProcessExit(ExitCause.CRASH, now, null),
            ProcessExit(ExitCause.LOW_MEMORY, now - 1_001, null), ProcessExit(ExitCause.LOW_MEMORY, now + 1, null),
        )
        val restored = recovery.restore(exits)
        assertEquals(2, restored.lowMemoryKills)
        assertEquals(1, restored.uncertainKills)
    }
}
