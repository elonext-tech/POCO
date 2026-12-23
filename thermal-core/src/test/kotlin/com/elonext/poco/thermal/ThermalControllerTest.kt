@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal

import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.thermal.benchmark.ThermalBenchmark
import com.elonext.poco.thermal.contracts.ResourceRequest
import com.elonext.poco.thermal.contracts.ThermalActivity
import com.elonext.poco.thermal.contracts.ThermalResource
import com.elonext.poco.thermal.contracts.ThermalRisk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Espera o nível normal com o orçamento cheio, sem depender de quantas etapas a recuperação tem. */
internal fun TestScope.advanceToFull(thermal: ThermalController) {
    repeat(60) {
        val state = thermal.state.value
        if (state.level == ThermalRisk.NORMAL && !state.recovery.active) return
        testScheduler.advanceTimeBy(20_000)
        testScheduler.runCurrent()
    }
    error("Não recuperou: ${thermal.state.value}")
}

class ThermalControllerTest {
    private fun heavy(id: String = "a") = ResourceRequest(id, setOf(ThermalResource.CPU_HEAVY, ThermalResource.MODEL), WorkPriority.USER_VISIBLE)

    @Test
    fun `trabalho pesado devolve o resultado e o recurso`() = runTest {
        controller(Bench()).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            assertEquals(HeavyOutcome.Done(7), thermal.heavy(heavy(), 1_000) { 7 })
            assertEquals(HeavyOutcome.Done(null), thermal.heavy(heavy(), 1_000) { null })
            assertTrue(runCatching { thermal.heavy<Int>(heavy(), 1_000) { error("falhou") } }.exceptionOrNull() is IllegalStateException)
            assertTrue(thermal.resources.inUse().values.all { it == 0 })
            assertTrue(thermal.emergency.running().isEmpty())
        }
    }

    @Test
    fun `estado critico interrompe o trabalho em curso e recusa o proximo`() = runTest {
        val platform = Bench()
        controller(platform).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val running = async { thermal.heavy<Unit>(heavy(), 1_000) { awaitCancellation() } }
            testScheduler.runCurrent()
            assertEquals(listOf("a"), thermal.emergency.running())
            platform.emit(ThermalState.CRITICAL)
            testScheduler.runCurrent()
            assertEquals(HeavyOutcome.Interrupted(ThermalRisk.CRITICAL), running.await())
            assertTrue(thermal.heavy(heavy("b"), 1_000) { 1 } is HeavyOutcome.Refused)
            assertTrue(thermal.resources.inUse().values.all { it == 0 })
        }
    }

    @Test
    fun `cancelar quem pediu cancela o trabalho e nao vira resultado`() = runTest {
        controller(Bench()).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val stopped = CompletableDeferred<Unit>()
            val job = launch { thermal.heavy<Unit>(heavy(), 1_000) { try { awaitCancellation() } finally { stopped.complete(Unit) } } }
            testScheduler.runCurrent()
            job.cancel(); job.join()
            assertTrue(stopped.isCompleted)
            assertTrue(thermal.emergency.running().isEmpty())
            assertTrue(thermal.resources.inUse().values.all { it == 0 })
        }
    }

    @Test
    fun `repouso normal nao agenda nada e trabalho retoma a amostragem`() = runTest {
        val platform = Bench()
        controller(platform).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val reads = platform.headroomReads
            testScheduler.advanceTimeBy(3_600_000)
            testScheduler.runCurrent()
            assertEquals(reads, platform.headroomReads)
            val work = thermal.begin(ThermalActivity.HEAVY)
            testScheduler.advanceTimeBy(60_000); testScheduler.runCurrent()
            assertTrue(platform.headroomReads - reads in 3..7)
            work.close(); work.close()
            val after = platform.headroomReads
            testScheduler.advanceTimeBy(600_000); testScheduler.runCurrent()
            assertTrue(platform.headroomReads - after <= 1)
        }
    }

    @Test
    fun `parar nao relaxa o nivel e fechar e definitivo`() = runTest {
        val platform = Bench()
        val thermal = controller(platform)
        thermal.start(); thermal.start()
        assertEquals(1, platform.active)
        platform.emit(ThermalState.SEVERE)
        thermal.stop()
        assertEquals(0, platform.active)
        assertEquals(ThermalRisk.ELEVATED, thermal.state.value.level)
        thermal.start()
        assertEquals(ThermalRisk.ELEVATED, thermal.state.value.level)
        thermal.close(); thermal.close()
        assertEquals(0, platform.active)
        assertFalse(thermal.state.value.running)
        assertTrue(runCatching { thermal.start() }.isFailure)
    }

    @Test
    fun `diagnostico registra causa e horario, tem limite e nao guarda o nome do trabalho`() = runTest {
        val platform = Bench()
        controller(platform).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            platform.emit(ThermalState.MODERATE)
            thermal.background.submit("mandar mensagem para Maria", heavy = true) {}
            val event = thermal.diagnostics.history().last()
            assertEquals(ThermalRisk.MODERATE, event.to)
            assertEquals(testScheduler.currentTime, event.atMs)
            assertTrue(event.reasons.isNotEmpty())
            val text = thermal.diagnostics.export()
            assertFalse(text, "Maria" in text)
            listOf("level", "reasons", "backend", "limits", "deferred", "recovery", "capabilities", "history").forEach { assertTrue(it, "\"$it\"" in text) }
            assertEquals(1, thermal.diagnostics.report().deferred)
            repeat(200) { platform.emit(ThermalState.SEVERE); testScheduler.advanceTimeBy(40_000); platform.emit(ThermalState.NONE); testScheduler.advanceTimeBy(40_000) }
            assertEquals(64, thermal.diagnostics.history().size)
            thermal.diagnostics.clear()
            assertTrue(thermal.diagnostics.history().isEmpty())
        }
    }

    @Test
    fun `medicao fora de aparelho fisico nunca traz energia nem temperatura`() = runTest {
        controller(Bench()).use { thermal ->
            thermal.start(); advanceToFull(thermal)
            val time = object : EngineClock {
                override fun wallMs() = testScheduler.currentTime
                override fun monotonicNs() = testScheduler.currentTime * 1_000_000 + System.nanoTime() % 1_000
            }
            var done = 0
            val report = ThermalBenchmark(thermal, time, MeasurementEnvironment.HOST_JVM, { 100 }, { 5.0 }).let { bench ->
                val load = async { bench.run(2_000, 2, 1_000) { done++; testScheduler.advanceTimeBy(20) } }
                load.await()
            }
            assertTrue(report.sustained.completed > 0)
            assertEquals(report.sustained.completed, done.toLong())
            assertTrue(report.sustained.maxSimultaneous >= 1)
            assertNull(report.sustained.energyMwh)
            assertNull(report.sustained.batteryCelsiusAfter)
            assertNull(report.sustained.headroomPeak)
            assertEquals(100L, report.sustained.peakMemoryKb)
            // Nunca aqueceu: não há recuperação a relatar.
            assertNull(report.recoveryMs)
        }
    }

    @Test
    fun `recuperacao medida so depois de aquecer`() = runTest {
        val platform = Bench()
        controller(platform).use { thermal ->
            thermal.start()
            val time = object : EngineClock {
                override fun wallMs() = testScheduler.currentTime
                override fun monotonicNs() = testScheduler.currentTime * 1_000_000
            }
            platform.emit(ThermalState.SEVERE); platform.emit(ThermalState.NONE)
            val measured = ThermalBenchmark(thermal, time, MeasurementEnvironment.HOST_JVM).recovery(3_600_000)
            assertNotNull(measured)
            assertTrue("$measured", measured!! >= 90_000)
        }
    }
}
