package com.elonext.poco.battery.governor

import com.elonext.poco.battery.STANDARD_HARDWARE
import com.elonext.poco.battery.contracts.BatterySample
import com.elonext.poco.battery.contracts.ChargePhase
import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.battery.contracts.EnergyLimits
import com.elonext.poco.battery.contracts.ProfileSize
import com.elonext.poco.battery.meter.MeterPoint
import com.elonext.poco.battery.meter.TaskEnergyLedger
import com.elonext.poco.battery.policy.NetworkEnergyPolicy
import com.elonext.poco.battery.policy.NetworkTiming
import com.elonext.poco.battery.policy.VisionEnergyPolicy
import com.elonext.poco.battery.policy.VoiceEnergyPolicy
import com.elonext.poco.battery.roomy
import com.elonext.poco.core.contracts.Connectivity
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.thermal.contracts.InferenceKnob
import com.elonext.poco.thermal.contracts.InferenceTuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GovernorTest {
    private val profile = EnergyProfiles.of(STANDARD_HARDWARE)
    private val profiles = listOf(EnergyProfiles.of(null), profile, EnergyProfiles.of(EnergyHardware(6_500, 8, 12_000)))
    private val order = listOf(EnergyLevel.NORMAL, EnergyLevel.UNKNOWN, EnergyLevel.ATTENTION, EnergyLevel.LOW, EnergyLevel.CRITICAL)

    @Test
    fun `perfil pelo porte e o mais cauteloso sem dado`() {
        assertEquals(listOf(ProfileSize.COMPACT, ProfileSize.STANDARD, ProfileSize.AMPLE), profiles.map { it.size })
        assertEquals(ProfileSize.COMPACT, EnergyProfiles.of(EnergyHardware(6_500, null, 12_000)).size)
        assertEquals(ProfileSize.COMPACT, EnergyProfiles.of(EnergyHardware(6_500, 8, 2_000)).size)
        assertTrue(profiles.none { it.calibrated })
        assertEquals(5_000, EnergyProfiles.capacityMah(50, 2_500_000))
        assertNull("com pouca carga o erro é grande", EnergyProfiles.capacityMah(19, 950_000))
        assertNull(EnergyProfiles.capacityMah(100, 100))
        assertNull(EnergyProfiles.capacityMah(null, 1))
    }

    @Test
    fun `nivel pior nunca permite mais em nenhum perfil`() {
        for (p in profiles) order.map { p.of(it) }.zipWithNext { a, b ->
            assertTrue("${p.size} ${a.level} ${b.level}", a.memoryPercent >= b.memoryPercent && a.maxConcurrency >= b.maxConcurrency && a.maxHeavy >= b.maxHeavy && a.maxThreads >= b.maxThreads &&
                (a.acceleratorsAllowed || !b.acceleratorsAllowed) && a.priorities.containsAll(b.priorities) && a.maxBatch >= b.maxBatch && a.contextPercent >= b.contextPercent &&
                a.generationPercent >= b.generationPercent && a.minWakeMs <= b.minWakeMs)
        }
    }

    @Test
    fun `orcamento reduz por nivel e normal nao muda nada`() {
        val base = roomy()
        assertEquals(base, EnergyBudget.apply(base, profile.of(EnergyLevel.NORMAL)))
        val low = EnergyBudget.apply(base, profile.of(EnergyLevel.LOW))
        assertEquals(512, low.memoryBudgetMb)
        assertEquals(2, low.maxConcurrency)
        assertEquals(0, low.maxHeavyOperations)
        assertEquals(listOf(Backend.CPU_BASIC, Backend.CPU_OPTIMIZED), low.backendPreference)
        assertEquals(setOf(WorkPriority.CRITICAL, WorkPriority.USER_VISIBLE), low.allowedPriorities)
        assertEquals(listOf("Bateria no nível LOW"), low.restrictions)
        assertEquals("quem usa o hospedeiro e o encaixe juntos não perde memória duas vezes", low, EnergyBudget.apply(low, profile.of(EnergyLevel.LOW)))
    }

    @Test
    fun `limites invalidos sao recusados`() {
        val ok = profile.of(EnergyLevel.LOW)
        val bad = listOf<() -> EnergyLimits>({ ok.copy(memoryPercent = 0) }, { ok.copy(maxHeavy = 5) }, { ok.copy(priorities = emptySet()) }, { ok.copy(minWakeMs = 0) })
        for (make in bad) try { make(); fail() } catch (_: IllegalArgumentException) { }
        for (make in listOf({ profile.copy(lowPercent = 40) }, { profile.copy(limits = emptyMap()) }, { profile.copy(limits = profile.limits + (EnergyLevel.LOW to profile.of(EnergyLevel.NORMAL))) }))
            try { make(); fail() } catch (_: IllegalArgumentException) { }
    }

    @Test
    fun `inferencia e reduzida so no que o motor aceita e com aviso`() {
        var level = EnergyLevel.CRITICAL
        val o = EnergyOptimizer { profile.of(level) }
        val asked = InferenceTuning(8, 4, 4_000, 1_000, 600, 3, WorkPriority.CRITICAL)
        val r = o.tune(asked, InferenceKnob.entries.toSet())
        assertEquals(InferenceTuning(1, 1, 2_000, 500, 150, 1, WorkPriority.USER_VISIBLE), r.tuning)
        assertEquals(7, r.reductions.size)
        assertTrue(r.mustInform)
        assertEquals("4000" to "2000", r.reductions.first { it.knob == InferenceKnob.CONTEXT }.let { it.from to it.to })
        val some = o.tune(asked.copy(contextTokens = null), setOf(InferenceKnob.THREADS))
        assertEquals(asked.copy(threads = 1, contextTokens = null), some.tuning)
        assertFalse(some.mustInform)
        level = EnergyLevel.NORMAL
        assertEquals(asked, o.tune(asked, InferenceKnob.entries.toSet()).tuning)
    }

    @Test
    fun `motor mais economico so com medicao dos dois lados e diferenca clara`() {
        var at = 0L; var charge = 4_000_000L
        val ledger = TaskEnergyLedger { MeterPoint(BatterySample(at, 50, millivolts = 4_000, chargeUah = charge), ChargePhase.ON_BATTERY, 0, false) }
        // Contador fino: quedas de 10 µAh entre leituras.
        repeat(5) { charge -= 10; ledger.observe(BatterySample(at, 50, millivolts = 4_000, chargeUah = charge)) }
        fun measure(backend: Backend, uah: Long) = repeat(3) { val m = ledger.begin("op", backend); at += 60_000_000_000; charge -= uah; m.finish(1) }
        var limits = profile.of(EnergyLevel.NORMAL)
        val g = AcceleratorEnergyGovernor({ limits }, ledger)
        val all = listOf(Backend.GPU, Backend.CPU_OPTIMIZED, Backend.EXTERNAL, Backend.CPU_BASIC)
        measure(Backend.CPU_OPTIMIZED, 500)
        assertEquals("sem medir a GPU nada muda", all, g.order("op", all))
        measure(Backend.GPU, 1_000)
        measure(Backend.EXTERNAL, 1)
        measure(Backend.NPU_QUALCOMM, 1)
        assertEquals("externo não é promovido e NPU não é acrescentada", listOf(Backend.CPU_OPTIMIZED, Backend.GPU, Backend.EXTERNAL, Backend.CPU_BASIC), g.order("op", all))
        assertEquals(all, g.order("outra", all))
        measure(Backend.CPU_BASIC, 480)
        val close = listOf(Backend.CPU_OPTIMIZED, Backend.CPU_BASIC)
        assertEquals("diferença de 4% não decide", close, g.order("op", close))
        limits = profile.of(EnergyLevel.LOW)
        assertEquals(all - Backend.GPU, g.order("op", all))
        assertEquals(emptyList<Backend>(), g.order("op", listOf(Backend.GPU)))
    }

    @Test
    fun `janela e condicoes de carga`() {
        assertEquals(WindowFit.UNKNOWN, ChargingWindow.fits(1, ChargePhase.UNKNOWN, null))
        assertEquals(WindowFit.NO, ChargingWindow.fits(1, ChargePhase.PLUGGED_NOT_CHARGING, null))
        assertEquals(EnergyConstraints(true, true, true, true), ChargingWindow.constraints(EnergyNeed.CHARGING, heavy = true, usesNetwork = true))
        assertEquals(EnergyConstraints(false, true, false, false), ChargingWindow.constraints(EnergyNeed.BATTERY_OK, heavy = true, usesNetwork = false))
    }

    @Test
    fun `despertares coincidem sem encurtar nenhum intervalo`() {
        val g = WakeupGovernor { profile.of(EnergyLevel.NORMAL) }
        val plan = g.plan(listOf(WakeRequest("a", 45_000), WakeRequest("b", 60_000), WakeRequest("c", 100_000), WakeRequest("d", 5_000)))
        assertEquals(30_000, plan.quantumMs)
        assertEquals(listOf(60_000L, 60_000L, 120_000L, 30_000L), plan.grants.map { it.intervalMs })
        assertTrue(plan.grants.all { it.intervalMs >= it.requestedMs && it.intervalMs % plan.quantumMs == 0L })
        assertEquals(896.0, plan.before, 1e-9)
        assertEquals(120.0, plan.after, 1e-9)
        assertEquals(setOf(120_000L), plan.grants.map { plan.next(it, 110_000) }.toSet())
        assertEquals(0.0, g.plan(emptyList()).after, 0.0)
    }

    @Test
    fun `contratos de voz visao e rede`() {
        order.map(VoiceEnergyPolicy::plan).also { plans -> assertTrue(plans.all { it.onDemand }) }.zipWithNext { a, b -> assertTrue(a.dutyPercent >= b.dutyPercent && (a.continuousListening || !b.continuousListening) && (a.largeModel || !b.largeModel)) }
        order.map(VisionEnergyPolicy::plan).zipWithNext { a, b -> assertTrue(a.maxFps >= b.maxFps && a.resolutionPercent >= b.resolutionPercent && (a.continuous || !b.continuous) && (a.singleShot || !b.singleShot)) }
        assertEquals(order - EnergyLevel.CRITICAL, order.filter { VisionEnergyPolicy.plan(it).singleShot })
        fun net(user: Boolean, bytes: Long, c: Connectivity, l: EnergyLevel) = NetworkEnergyPolicy.decide(user, bytes, c, l).timing
        val big = 50_000_000L
        assertTrue(order.all { net(true, big, Connectivity.METERED, it) == NetworkTiming.NOW && net(true, 1, Connectivity.NONE, it) == NetworkTiming.DEFER })
        assertEquals("Sem rede", NetworkEnergyPolicy.decide(true, 1, Connectivity.NONE, EnergyLevel.NORMAL).reason)
        assertEquals(NetworkTiming.NOW, net(false, big, Connectivity.UNMETERED, EnergyLevel.NORMAL))
        assertEquals(NetworkTiming.BATCH, net(false, big, Connectivity.UNMETERED, EnergyLevel.ATTENTION))
        assertEquals(NetworkTiming.DEFER, net(false, big, Connectivity.METERED, EnergyLevel.NORMAL))
        assertEquals(NetworkTiming.DEFER, net(false, big, Connectivity.UNKNOWN, EnergyLevel.NORMAL))
        assertEquals(NetworkTiming.BATCH, net(false, 1, Connectivity.METERED, EnergyLevel.NORMAL))
        assertEquals(NetworkTiming.DEFER, net(false, 1, Connectivity.UNMETERED, EnergyLevel.LOW))
    }

    @Test
    fun `protecao critica avisa uma vez e uma falha nao impede as demais`() {
        var level = EnergyLevel.NORMAL
        val g = CriticalBatteryGuard { level }
        val calls = ArrayList<String>()
        val a = g.register("a") { calls += "a"; error("não para") }!!
        val b = g.register("b") { calls += "b" }!!
        g.changed()
        assertEquals(emptyList<String>(), calls)
        level = EnergyLevel.CRITICAL
        g.changed(); g.changed()
        assertEquals(listOf("a", "b"), calls)
        assertNull(g.register("c") { })
        b.close()
        assertEquals(listOf("a"), g.stuck())
        a.close(); a.close()
        assertEquals(emptyList<String>(), g.running())
    }
}
