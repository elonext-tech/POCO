@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.Operation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalHostTest {
    private fun command() = WorkRequest("instant:1", WorkPriority.CRITICAL, 1)
    private fun work(heavy: Boolean = true, priority: WorkPriority = WorkPriority.USER_VISIBLE, memoryMb: Int = 10) = WorkRequest("neural:m", priority, memoryMb, heavy)

    @Test
    fun `comando rapido e admitido em todos os niveis`() = runTest {
        val platform = Bench()
        controller(platform).use { thermal ->
            thermal.start()
            val host = thermal.guard(GovernedHost())
            ThermalState.entries.forEach { state ->
                platform.emit(state)
                val admission = host.admit(command())
                assertTrue("$state", admission is Admission.Granted)
                (admission as Admission.Granted).close()
            }
        }
    }

    @Test
    fun `sobra vaga para o comando rapido com o trabalho pesado no maximo`() = runTest {
        controller(Bench()).use { thermal ->
            thermal.start()
            advanceToFull(thermal)
            val base = GovernedHost()
            val host = thermal.guard(base)
            val held = generateSequence { host.admit(work(heavy = false, memoryMb = 0)) as? Admission.Granted }.take(20).toList()
            assertEquals(3, held.size)
            assertTrue(host.admit(command()) is Admission.Granted)
            held.forEach { it.close() }
        }
    }

    @Test
    fun `sondagem nao deixa vaga presa`() = runTest {
        controller(Bench()).use { thermal ->
            thermal.start()
            advanceToFull(thermal)
            val base = GovernedHost()
            val host = thermal.guard(base)
            repeat(50) { (host.admit(work()) as? Admission.Granted)?.close() }
            // O governador do pilar 01 volta inteiro: as 4 vagas e toda a memória.
            assertEquals(4, List(5) { base.admit(work(heavy = false, memoryMb = 256)) }.count { it is Admission.Granted })
        }
    }

    @Test
    fun `calor recusa trabalho pesado sem tocar no governador e devolve a politica depois`() = runTest {
        val platform = Bench()
        controller(platform).use { thermal ->
            thermal.start()
            val base = GovernedHost()
            val host = thermal.guard(base)
            platform.emit(ThermalState.CRITICAL)
            assertTrue(host.admit(work()) is Admission.Refused)
            assertTrue(host.admit(work(heavy = false)) is Admission.Refused)
            assertFalse(Backend.GPU in host.policy.value.backendPreference || Backend.NPU_QUALCOMM in host.policy.value.backendPreference)
            assertTrue(Backend.CPU_BASIC in host.policy.value.backendPreference)
            platform.emit(ThermalState.NONE)
            advanceToFull(thermal)
            assertTrue(host.admit(work()) is Admission.Granted)
        }
    }

    @Test
    fun `escolha do pilar 01 perde o acelerador suspenso e continua na CPU`() = runTest {
        val platform = Bench()
        controller(platform).use { thermal ->
            thermal.start()
            advanceToFull(thermal)
            val host = thermal.guard(GovernedHost())
            assertEquals(Backend.GPU, host.select(Operation("x")).selected)
            thermal.suspendGpu(5_000)
            val cpu = host.select(Operation("x"))
            assertEquals(Backend.CPU_BASIC, cpu.selected)
            assertTrue(cpu.rejected.any { it.backend == Backend.GPU })
            assertEquals(Backend.CPU_BASIC, thermal.diagnostics.report().backend)
            testScheduler.advanceTimeBy(6_000)
            testScheduler.runCurrent()
            assertEquals(Backend.GPU, host.select(Operation("x")).selected)
        }
    }
}
