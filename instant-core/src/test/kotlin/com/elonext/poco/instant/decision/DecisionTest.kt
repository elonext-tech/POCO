package com.elonext.poco.instant.decision

import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.instant.FakeClock
import com.elonext.poco.instant.InstantConfig
import com.elonext.poco.instant.InstantLimits
import com.elonext.poco.instant.contracts.Interpretation
import com.elonext.poco.instant.contracts.MatchKind
import com.elonext.poco.instant.contracts.RiskLevel
import com.elonext.poco.instant.registry.CommandRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionTest {
    private val engine = ConfidenceEngine()
    private fun command(confidence: Float, match: MatchKind = MatchKind.EXACT) = Interpretation.Command("x.y", emptyMap(), confidence, match)

    @Test
    fun `tres faixas de certeza`() {
        assertEquals(Certainty.HIGH, engine.classify(command(0.85f), RiskLevel.SIMPLE))
        assertEquals(Certainty.MEDIUM, engine.classify(command(0.84f), RiskLevel.SIMPLE))
        assertEquals(Certainty.LOW, engine.classify(command(0.59f), RiskLevel.SIMPLE))
        assertEquals(Certainty.LOW, engine.classify(command(Float.NaN), RiskLevel.SIMPLE))
        assertEquals("a transcrição ruim limita a frase", Certainty.LOW, engine.classify(command(1f), RiskLevel.SIMPLE, 0.3f))
        assertThrows(IllegalArgumentException::class.java) { InstantConfig(highConfidence = 0.5f, lowConfidence = 0.6f) }
    }

    @Test
    fun `texto parecido nunca basta para o que e sensivel`() {
        for (risk in listOf(RiskLevel.SENSITIVE, RiskLevel.FORBIDDEN)) assertEquals(Certainty.LOW, engine.classify(command(1f, MatchKind.FUZZY), risk))
        assertEquals(Certainty.HIGH, engine.classify(command(1f, MatchKind.FUZZY), RiskLevel.SIMPLE))
    }

    @Test
    fun `todo comando do catalogo recebe a autorizacao da sua categoria`() {
        val gate = SecurityGate<String>(1_000)
        val commands = CommandRegistry.bundled().commands
        assertEquals(setOf("system.unlock", "system.password", "system.shell", "system.disable_protection"), commands.filter { gate.authorize(it) == Authorization.Forbidden }.map { it.id }.toSet())
        assertEquals(setOf("message.send", "pay.transfer", "data.delete", "app.uninstall", "app.buy"), commands.filter { gate.authorize(it) == Authorization.ConfirmationRequired }.map { it.id }.toSet())
    }

    @Test
    fun `confirmacao vale uma vez so para o ultimo pedido e por prazo curto`() {
        val clock = FakeClock()
        val gate = SecurityGate<String>(1_000, clock)
        val first = gate.hold("a")
        val second = gate.hold("b")
        assertNull(gate.redeem(first))
        assertNull(gate.redeem("inventado"))
        assertEquals("b", gate.redeem(second))
        assertNull(gate.redeem(second))
        val late = gate.hold("c")
        clock.advance(1_001)
        assertNull(gate.waiting())
        assertNull(gate.redeem(late))
        gate.hold("d")
        assertTrue(gate.drop())
        assertFalse(gate.drop())
    }

    @Test
    fun `limites seguem a politica e nunca passam dela`() {
        val base = ResourcePolicy.CONSERVATIVE
        val limits = PerformanceProfile.entries.map { InstantLimits.of(base.copy(profile = it, maxConcurrency = 8, backendPreference = listOf(Backend.CPU_BASIC))) }
        assertEquals(limits.sortedBy { it.cacheEntries }, limits)
        assertEquals(1, limits.first().concurrency)
        assertTrue(limits.all { it.concurrency in 1..3 && it.queue <= 4 })
        assertEquals(1, InstantLimits.of(base.copy(profile = PerformanceProfile.ULTRA, maxConcurrency = 1)).concurrency)
    }
}
