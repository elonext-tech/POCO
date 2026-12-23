package com.elonext.poco.thermal.governor

import com.elonext.poco.core.contracts.CpuArch
import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.PolicyCondition
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.restrict
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.neural.budget.ResourceBudget
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.thermal.contracts.Recovery
import com.elonext.poco.thermal.contracts.ThermalRisk
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThermalBudgetGovernorTest {
    private val clock = ManualClock()
    private val accelerators = AcceleratorGovernor(clock)
    private var level = ThermalRisk.NORMAL
    private var recovery = Recovery.DONE
    private fun governor(name: NeuralProfile = NeuralProfile.F) = ThermalBudgetGovernor(ThermalProfile.of(name), { level }, { recovery }, accelerators)

    private val rich = ResourcePolicy(
        PerformanceProfile.ULTRA, 4096, 8, 3, 60_000, Backend.entries, WorkPriority.entries.toSet(),
        setOf(PolicyCondition.MEMORY_CRITICAL), setOf(PolicyCondition.BATTERY_LOW), listOf("anterior"),
    )
    private val minimal = ResourcePolicy(PerformanceProfile.ULTRA_LITE, 1, 1, 0, 1, listOf(Backend.CPU_BASIC), emptySet(), emptySet(), emptySet())
    private val recoveries = listOf(Recovery.DONE) + listOf(40, 60, 80).mapIndexed { i, p -> Recovery(i + 1, 4, p, 1) }

    @Test fun `nunca amplia a politica em nenhuma combinacao`() {
        for (name in NeuralProfile.entries) for (risk in ThermalRisk.entries) for (r in recoveries) for (state in ThermalState.entries) for (policy in listOf(rich, minimal, ResourcePolicy.CONSERVATIVE)) {
            level = risk
            recovery = r
            val out = governor(name).adjust(policy, state)
            assertTrue(out.memoryBudgetMb <= policy.memoryBudgetMb && out.maxConcurrency <= policy.maxConcurrency)
            assertTrue(out.maxHeavyOperations <= policy.maxHeavyOperations && out.operationTimeoutMs <= policy.operationTimeoutMs)
            assertTrue(policy.backendPreference.containsAll(out.backendPreference) && Backend.CPU_BASIC in out.backendPreference)
            assertTrue(policy.allowedPriorities.containsAll(out.allowedPriorities))
            assertEquals(policy.suspendWhen, out.suspendWhen)
            assertEquals(policy.degradeWhen, out.degradeWhen)
            assertTrue(out.restrictions.containsAll(policy.restrictions))
            // O combinador do pilar 01 não encontra nada a cortar além do que já foi cortado.
            assertEquals(out, policy.restrict(out))
        }
    }

    @Test fun `reducao tem motivo e politica intacta volta igual`() {
        assertSame(rich, governor().adjust(rich, ThermalState.NONE))
        level = ThermalRisk.CRITICAL
        val out = governor().adjust(rich, ThermalState.NONE)
        assertEquals(listOf("anterior", "Temperatura: nível crítico"), out.restrictions)
        assertEquals(listOf(Backend.CPU_BASIC, Backend.CPU_OPTIMIZED, Backend.EXTERNAL), out.backendPreference)
        assertEquals(setOf(WorkPriority.CRITICAL), out.allowedPriorities)
        assertEquals(1024, out.memoryBudgetMb)
        assertEquals(0, out.maxHeavyOperations)
        assertSame(minimal, governor().adjust(minimal, ThermalState.EMERGENCY))
    }

    @Test fun `vale o mais severo e desconhecido do pilar 01 nao anula nivel conhecido`() {
        val governor = governor()
        assertEquals(1024, governor.adjust(rich, ThermalState.CRITICAL).memoryBudgetMb)
        assertSame(rich, governor.adjust(rich, ThermalState.UNKNOWN))
        level = ThermalRisk.UNKNOWN
        assertEquals(rich.memoryBudgetMb * 60 / 100, governor.adjust(rich, ThermalState.NONE).memoryBudgetMb)
        level = ThermalRisk.CRITICAL
        assertEquals(1024, governor.adjust(rich, ThermalState.NONE).memoryBudgetMb)
    }

    @Test fun `recuperacao reduz e nunca passa do limite do nivel`() {
        for (name in NeuralProfile.entries) for (risk in ThermalRisk.entries) {
            level = risk
            var last = governor(name).limits()
            for (r in recoveries.drop(1).reversed()) {
                recovery = r
                val now = governor(name).limits()
                assertTrue("$name $risk $r", now.within(last))
                last = now
            }
            recovery = Recovery.DONE
        }
        level = ThermalRisk.NORMAL
        recovery = recoveries[1]
        with(governor().limits()) {
            assertEquals(40, memoryPercent)
            assertEquals(3, maxConcurrency)
            assertEquals(1, maxHeavy)
            assertEquals(2, maxThreads)
        }
    }

    @Test fun `limite efetivo nunca sobe quando o risco sobe`() {
        for (seed in 0 until 40) {
            val random = Random(seed)
            val time = ManualClock()
            val machine = ThermalStateMachine(time)
            val cooldown = CooldownManager(time)
            for (name in NeuralProfile.entries) {
                val governor = ThermalBudgetGovernor(ThermalProfile.of(name), { machine.level }, cooldown::recovery, AcceleratorGovernor(time))
                repeat(300) {
                    time.seconds(random.nextLong(0, 50))
                    val before = governor.limits()
                    val step = machine.update(ThermalRisk.entries.random(random))
                    cooldown.onStep(step)
                    if (step.level.severity > step.previous.severity) assertTrue("$seed $name $step", governor.limits().within(before))
                }
            }
        }
    }

    @Test fun `suspensao temporaria aparece nos limites e termina sozinha`() {
        accelerators.suspendGpu(5_000)
        assertFalse(governor().limits().gpuAllowed)
        assertTrue(governor().limits().npuAllowed)
        assertFalse(Backend.GPU in governor().adjust(rich, ThermalState.NONE).backendPreference)
        clock.seconds(5)
        assertTrue(governor().limits().gpuAllowed)
    }

    @Test fun `orcamento do Neural Engine tambem so diminui`() {
        val hardware = NeuralHardware(arch = CpuArch.ARM64, cores = 8, physicalMemoryMb = 6_000)
        val free = ResourceBudget.derive(rich, hardware)
        for (risk in ThermalRisk.entries) {
            level = risk
            val out = ResourceBudget.derive(rich, hardware, SystemState(), controls = BudgetControls(thermal = governor()))
            assertTrue(out.memoryMb <= free.memoryMb && out.concurrency <= free.concurrency && out.threads <= free.threads)
            assertTrue(out.timeoutMs <= free.timeoutMs && free.backends.containsAll(out.backends))
        }
    }
}
