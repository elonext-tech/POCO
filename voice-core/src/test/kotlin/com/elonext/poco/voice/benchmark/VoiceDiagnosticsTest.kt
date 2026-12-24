package com.elonext.poco.voice.benchmark

import com.elonext.poco.voice.TurnMetrics
import com.elonext.poco.voice.VoiceTurn
import com.elonext.poco.voice.command.VoiceOutcome
import com.elonext.poco.voice.command.VoiceReason
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceDiagnosticsTest {
    private fun turn(i: Int) = VoiceTurn("t$i", VoiceOutcome.Unavailable(VoiceReason.MICROPHONE, "resposta secreta"), "senha do banco", TurnMetrics(processCpuMs = 2L * i, reservedModelBytes = 100L * i, finalMs = i.toLong(), captureAttempts = 2, recognitionAttempts = 1, lostSamples = 5))

    @Test fun `resume sem audio nem texto e com o ambiente`() {
        val diagnostics = VoiceDiagnostics(MeasuredOn.COMPUTER, "x86", size = 100)
        repeat(150) { diagnostics.record(turn(it + 1)) }
        val report = diagnostics.report()
        assertEquals(100, report.turns)
        assertEquals(listOf(100.0, 145.0, 149.0), listOf(report.finalMs.p50, report.finalMs.p95, report.finalMs.p99))
        assertEquals(listOf(200.0, 290.0, 298.0), listOf(report.processCpuMs.p50, report.processCpuMs.p95, report.processCpuMs.p99))
        assertEquals(14_900.0, report.reservedModelBytes.p99)
        assertEquals(2.0, report.failedAttempts.p50)
        assertEquals(100, report.retries); assertEquals(500L, report.lostSamples)
        assertEquals(mapOf(VoiceReason.MICROPHONE to 100), report.reasons)
        assertNull(report.actionMs.p50)
        val json = Json.encodeToString(VoiceReport.serializer(), report)
        assertFalse("senha" in json || "secreta" in json)
        assertTrue("COMPUTER" in json)
        assertFalse("senha" in turn(1).toString())
        diagnostics.clear()
        assertEquals(0, diagnostics.report().turns)
    }
}
