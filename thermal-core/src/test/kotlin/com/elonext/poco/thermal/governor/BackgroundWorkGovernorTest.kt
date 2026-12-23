@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal.governor

import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.contracts.ThermalRisk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundWorkGovernorTest {
    private var level = ThermalRisk.MODERATE
    private val ran = mutableListOf<String>()

    private fun TestScope.governor(capacity: Int = 32, scope: CoroutineScope = backgroundScope) =
        BackgroundWorkGovernor({ ThermalProfile.of(NeuralProfile.F).limits(level) }, scope, capacity)
    private fun BackgroundWorkGovernor.change(risk: ThermalRisk) { level = risk; limitsChanged() }
    private fun BackgroundWorkGovernor.add(id: String, heavy: Boolean = false) = submit(id, heavy) { ran += id }

    @Test fun `roda na hora quando o nivel permite`() = runTest {
        level = ThermalRisk.NORMAL
        val governor = governor()
        assertEquals(Deferral.Started, governor.add("a", heavy = true))
        runCurrent()
        assertEquals(listOf("a"), ran)
        assertEquals(Deferral.Started, governor.add("a"))
    }

    @Test fun `adia com motivo e retoma um por vez em ordem`() = runTest {
        val governor = governor()
        val gates = List(3) { CompletableDeferred<Unit>() }
        for (i in 0..2) assertTrue((governor.submit("$i", i == 1) { ran += "$i"; gates[i].await() } as Deferral.Deferred).reason.isNotBlank())
        runCurrent()
        assertTrue(ran.isEmpty())
        governor.change(ThermalRisk.NORMAL)
        governor.limitsChanged()
        runCurrent()
        assertEquals(listOf("0"), ran)
        assertEquals(listOf("1", "2"), governor.pending())
        assertTrue(governor.add("novo") is Deferral.Deferred)
        gates[0].complete(Unit)
        runCurrent()
        assertEquals(listOf("0", "1"), ran)
        governor.change(ThermalRisk.ELEVATED)
        gates[1].complete(Unit)
        runCurrent()
        assertEquals(listOf("0", "1"), ran)
        governor.change(ThermalRisk.ATTENTION)
        gates[2].complete(Unit)
        runCurrent()
        assertEquals(listOf("0", "1", "2", "novo"), ran)
        assertTrue(governor.pending().isEmpty())
    }

    @Test fun `recusa excedente e identificador repetido`() = runTest {
        val governor = governor(capacity = 2)
        assertTrue(governor.add("a") is Deferral.Deferred)
        assertTrue(governor.add("a") is Deferral.Refused)
        assertTrue(governor.add("b") is Deferral.Deferred)
        assertTrue(governor.add("c") is Deferral.Refused)
        assertEquals(listOf("a", "b"), governor.pending())
        governor.change(ThermalRisk.NORMAL)
        advanceUntilIdle()
        runCurrent()
        assertEquals(listOf("a", "b"), ran)
    }

    @Test fun `cancelado nunca roda`() = runTest {
        val governor = governor()
        governor.add("a")
        governor.add("b")
        assertTrue(governor.cancel("a"))
        assertFalse(governor.cancel("a"))
        governor.change(ThermalRisk.NORMAL)
        runCurrent()
        assertEquals(listOf("b"), ran)
        // Iniciado, mas ainda não despachado: o cancelamento chega antes da primeira linha.
        assertEquals(Deferral.Started, governor.add("c"))
        assertTrue(governor.cancel("c"))
        runCurrent()
        assertEquals(listOf("b"), ran)
        assertEquals(0, governor.failureCount)
        assertEquals(Deferral.Started, governor.add("c"))
    }

    @Test fun `limite de pesados vale para o segundo plano`() = runTest {
        level = ThermalRisk.ATTENTION
        val governor = governor()
        val gate = CompletableDeferred<Unit>()
        repeat(2) { assertEquals(Deferral.Started, governor.submit("p$it", true) { gate.await() }) }
        assertTrue(governor.add("p2", heavy = true) is Deferral.Deferred)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("p2"), ran)
    }

    @Test fun `falha fica registrada e nao derruba os demais`() = runTest {
        val governor = governor()
        governor.submit("erro", false) { error("dado da pessoa") }
        governor.submit("prazo", false) { withTimeout(10) { delay(100) } }
        governor.add("bom")
        governor.change(ThermalRisk.NORMAL)
        delay(50)
        runCurrent()
        assertEquals(listOf("bom"), ran)
        assertEquals(2, governor.failureCount)
        assertEquals(listOf(BackgroundFailure("erro", "IllegalStateException"), BackgroundFailure("prazo", "TimeoutCancellationException")), governor.failures())
    }

    @Test fun `fechar cancela tudo e recusa novos`() = runTest {
        level = ThermalRisk.NORMAL
        val governor = governor()
        var cancelled = false
        governor.submit("a", false) { try { awaitCancellation() } finally { cancelled = true } }
        runCurrent()
        level = ThermalRisk.CRITICAL
        governor.add("b")
        governor.close()
        governor.change(ThermalRisk.NORMAL)
        runCurrent()
        assertTrue(cancelled)
        assertTrue(ran.isEmpty() && governor.pending().isEmpty())
        assertTrue(governor.add("c") is Deferral.Refused)
    }

    @Test fun `escopo encerrado recusa`() = runTest {
        level = ThermalRisk.NORMAL
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job())
        val governor = governor(scope = scope)
        scope.cancel()
        assertTrue(governor.add("a") is Deferral.Refused)
    }
}
