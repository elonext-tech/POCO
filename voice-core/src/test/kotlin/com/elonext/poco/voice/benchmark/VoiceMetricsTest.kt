package com.elonext.poco.voice.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class VoiceMetricsTest {
    @Test fun `WER e CER em casos conhecidos`() {
        assertEquals(ErrorRate(0, 3), VoiceMetrics.wordErrors("Abre o Zap!", "abre o zap"))
        assertEquals(ErrorRate(1, 3), VoiceMetrics.wordErrors("abre o zap", "abre zap"))
        assertEquals(ErrorRate(2, 3), VoiceMetrics.wordErrors("abre o zap", "abra o za"))
        assertEquals(ErrorRate(2, 1), VoiceMetrics.wordErrors("oi", "oi tudo bem"))
        assertEquals(ErrorRate(1, 10), VoiceMetrics.characterErrors("abre o zap", "abra o zap"))
        assertEquals(50.0, (ErrorRate(1, 1) + ErrorRate(0, 1)).percent!!, 1e-9)
        assertNull(ErrorRate(0, 0).percent)
    }

    @Test fun `falsa aceitacao e falsa rejeicao`() {
        val score = CommandScore().add("a", "a").add("a", null).add("a", "b").add(null, null).add(null, "a")
        assertEquals(CommandScore(3, 1, 1, 2, 2), score)
        assertEquals(100.0 / 3, score.accuracyPercent!!, 1e-9)
    }

    @Test fun `percentis sao valores medidos`() {
        val hundred = Percentiles.of((1..100).map { it.toDouble() })
        assertEquals(listOf(50.0, 95.0, 99.0, 100.0), listOf(hundred.p50, hundred.p95, hundred.p99, hundred.max))
        assertEquals(7.0, Percentiles.of(listOf(7.0)).p99!!, 0.0)
        assertNull(Percentiles.of(emptyList()).p50)
        assertThrows(IllegalArgumentException::class.java) { Percentiles.of(listOf(Double.NaN)) }
    }
}
