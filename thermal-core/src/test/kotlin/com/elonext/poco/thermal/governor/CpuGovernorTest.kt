@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal.governor

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.HintSession
import com.elonext.poco.thermal.contracts.ThermalCapabilities
import com.elonext.poco.thermal.contracts.ThermalPlatform
import com.elonext.poco.thermal.contracts.ThermalRisk
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CpuGovernorTest {
    private var level = ThermalRisk.NORMAL
    private val governor = CpuGovernor { ThermalProfile.of(NeuralProfile.F).limits(level) }

    private class Session(val fail: Boolean = false) : HintSession {
        val calls = mutableListOf<String>()
        private fun log(text: String) { calls += text; if (fail) error("recusado") }
        override fun target(ns: Long) = log("target $ns")
        override fun report(actualNs: Long) = log("report $actualNs")
        override fun preferEfficiency(enabled: Boolean) = log("efficiency $enabled")
        override fun close() = log("close")
    }

    private class Platform(val create: () -> HintSession?) : ThermalPlatform {
        override fun capabilities() = ThermalCapabilities(sdk = 35)
        override fun status() = ThermalState.UNKNOWN
        override fun listen(listener: (ThermalState) -> Unit): AutoCloseable? = null
        override fun headroom(forecastSeconds: Int): Float? = null
        override fun headroomThresholds(): Map<ThermalState, Float> = emptyMap()
        override fun battery(): BatteryHeat? = null
        override fun hints(threadIds: IntArray, targetNs: Long): HintSession? = create()
    }

    private val ordered = ThermalRisk.entries.filter { it != ThermalRisk.UNKNOWN }

    @Test fun `threads e concorrencia caem com o nivel sem passar do pedido`() {
        assertEquals(listOf(4, 3, 2, 1, 1, 1), ordered.map { level = it; governor.threads(16) })
        assertEquals(listOf(8, 6, 4, 2, 1, 1), ordered.map { level = it; governor.concurrency(16) })
        level = ThermalRisk.NORMAL
        assertEquals(2, governor.threads(2))
        assertEquals(1, governor.threads(0))
    }

    @Test fun `pausa cresce com o risco e pode ser cancelada`() = runTest {
        val pauses = ordered.map {
            level = it
            val start = currentTime
            governor.pause()
            currentTime - start
        }
        assertEquals(listOf(0L, 10L, 50L, 150L, 500L, 1_000L), pauses)
        var finished = false
        val job = launch { governor.pause(); finished = true }
        runCurrent()
        job.cancel()
        job.join()
        assertTrue(!finished)
    }

    @Test fun `sem sessao do Android nao ha dica`() {
        assertNull(governor.hints(Platform { null }, intArrayOf(1), 1_000))
        assertNull(governor.hints(Platform { error("recusado") }, intArrayOf(1), 1_000))
        assertNull(governor.hints(Platform { Session() }, intArrayOf(), 1_000))
        assertNull(governor.hints(Platform { Session() }, intArrayOf(1), 0))
    }

    @Test fun `sessao fecha uma vez e ignora chamadas depois`() {
        level = ThermalRisk.MODERATE
        val session = Session()
        val hints = governor.hints(Platform { session }, intArrayOf(1), 1_000)!!
        hints.target(5)
        hints.report(7)
        hints.report(0)
        hints.close()
        hints.close()
        hints.report(8)
        assertEquals(listOf("efficiency true", "target 5", "report 7", "close"), session.calls)
    }

    @Test fun `falha na dica nao chega ao trabalho`() {
        level = ThermalRisk.ELEVATED
        val hints = governor.hints(Platform { Session(fail = true) }, intArrayOf(1), 1_000)
        assertNotNull(hints)
        hints!!.report(1)
        hints.close()
    }
}
