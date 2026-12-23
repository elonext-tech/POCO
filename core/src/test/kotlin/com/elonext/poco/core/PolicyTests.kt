package com.elonext.poco.core

import com.elonext.poco.core.capabilities.*
import com.elonext.poco.core.contracts.*
import com.elonext.poco.core.policy.*
import com.elonext.poco.core.runtime.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test
import com.elonext.poco.core.policy.PerformanceProfile.*

private fun throwsIae(block: () -> Unit) { assertThrows(IllegalArgumentException::class.java) { block() } }

/** Perfis SIMULADOS representativos. */
object Tiers {
    val entry = hardware(Builds.c3, cpu(OLD_FEATURES), mem(1.85), disk(20.0))
    val entry32 = hardware(Builds.c3.copy(abis = listOf("armeabi-v7a")), cpu(OLD_FEATURES, CpuArch.ARM32), mem(3.62), disk(20.0))
    val mid = hardware(Builds.m5, cpu(MID_FEATURES), mem(5.45))
    val upper = hardware(Builds.f5, memory = mem(7.4), gpu = verifiedGpu)
    val flagship = hardware(Builds.f5, memory = mem(15.1), gpu = verifiedGpu, neural = listOf(npuVerified))
    val unknown = hardware(BuildInfo(), cpu(null, CpuArch.UNKNOWN, null), mem(null), disk(null, null), GpuReading(gfx(GraphicsStage.UNKNOWN), gfx(GraphicsStage.UNKNOWN)), packaged = emptyList())
    val all = listOf(entry, entry32, mid, upper, flagship, unknown)
}

class AdaptiveConfigurationTest {
    @Test fun `tabela por classe de aparelho simulado`() {
        val table = listOf(Tiers.entry to ULTRA_LITE, Tiers.entry32 to LITE, Tiers.mid to BALANCED, Tiers.upper to PERFORMANCE, Tiers.flagship to ULTRA)
        for ((i, row) in table.withIndex()) assertEquals("linha $i", row.second, decide(row.first).profile)
        assertTrue(decide(Tiers.unknown, SystemState()).profile <= LITE)
    }

    @Test fun `mesmas entradas, mesma decisao, sempre explicada`() {
        for (hw in Tiers.all) { val d = decide(hw); repeat(5) { assertEquals(d, decide(hw)) }
            assertTrue(d.limitedBy.isNotEmpty()); assertTrue(d.ceilings.all { d.profile <= it.max && it.reason.isNotBlank() })
            assertEquals((ConfigInput.entries - ConfigInput.HYSTERESIS - ConfigInput.FAIL_SAFE).toSet(), d.ceilings.map { it.input }.toSet()) }
    }

    @Test fun `RAM sozinha nao promove`() {
        for (base in listOf(cpu(OLD_FEATURES), cpu(MID_FEATURES), cpu(cores = 2), cpu(null, CpuArch.UNKNOWN, null))) {
            val p = decide(hardware(Builds.m5, base, mem(15.1))).profile; assertTrue("$p", p <= PERFORMANCE)
            if (CpuFeature.DOTPROD !in base.hwcapFeatures.orEmpty()) assertTrue(p <= BALANCED)
        }
        assertTrue(decide(hardware(Builds.future, memory = mem(23.0), gpu = verifiedGpu, neural = listOf(npuVerified))).profile <= BALANCED)
    }

    @Test fun `NPU anunciada nao chega ao topo`() = assertTrue(decide(hardware(memory = mem(15.1), gpu = verifiedGpu)).profile < ULTRA)

    @Test fun `preferencia so reduz`() {
        for (hw in Tiers.all) for (max in PerformanceProfile.entries) { val d = decide(hw, pref = UserPreference(max)); assertTrue(d.profile <= max && d.profile <= decide(hw).profile) }
    }

    @Test fun `estado ruim nunca melhora o perfil`() {
        for (hw in Tiers.all) { val best = decide(hw).profile
            for (s in listOf(healthyState.copy(thermal = ThermalState.SEVERE), healthyState.copy(powerSave = true), healthyState.copy(batteryPercent = 10), healthyState.copy(pressure = MemoryPressure.LOW))) assertTrue(decide(hw, s).profile <= minOf(best, LITE))
            assertEquals(ULTRA_LITE, decide(hw, healthyState.copy(thermal = ThermalState.CRITICAL)).profile)
            assertEquals(ULTRA_LITE, decide(hw, healthyState.copy(pressure = MemoryPressure.CRITICAL)).profile) }
        assertEquals(ULTRA, decide(Tiers.flagship, healthyState.copy(batteryPercent = 10, charging = true)).profile)
    }

    @Test fun `disco sem escrita ou driver com falha derrubam o perfil`() {
        assertEquals(ULTRA_LITE, decide(hardware(storage = disk(writable = false))).profile)
        assertTrue(decide(hardware(memory = mem(15.1), gpu = verifiedGpu.copy(vulkan = gfx(GraphicsStage.DRIVER_FAILURE)))).profile <= BALANCED)
    }

    @Test fun `reducao e imediata e elevacao sobe um nivel por janela`() {
        val clock = VirtualClock(); val c = AdaptiveConfigurator(clock, 60_000); val hot = healthyState.copy(thermal = ThermalState.CRITICAL)
        fun now() = c.evaluate(caps(Tiers.flagship), healthyState).profile
        assertEquals(ULTRA, now()); assertEquals(ULTRA_LITE, c.evaluate(caps(Tiers.flagship), hot).profile)
        assertEquals(ULTRA_LITE, now()); clock.advanceMs(59_999); assertEquals(ULTRA_LITE, now()); clock.advanceMs(1); assertEquals(LITE, now())
        for (next in listOf(BALANCED, PERFORMANCE, PRO, ULTRA)) { assertNotEquals(next, now()); clock.advanceMs(60_000); assertEquals(next, now()) }
        clock.advanceMs(600_000); assertEquals(ULTRA, now())
    }

    @Test fun `ausencia longa sobe um unico nivel`() {
        val clock = VirtualClock(); val c = AdaptiveConfigurator(clock, 60_000)
        c.evaluate(caps(Tiers.flagship), healthyState.copy(thermal = ThermalState.CRITICAL)); c.evaluate(caps(Tiers.flagship), healthyState); clock.advanceMs(86_400_000)
        assertEquals(LITE, c.evaluate(caps(Tiers.flagship), healthyState).profile)
    }

    @Test fun `oscilacao nao faz o perfil ir e voltar`() {
        val clock = VirtualClock(); val c = AdaptiveConfigurator(clock, 60_000); val hot = healthyState.copy(thermal = ThermalState.SEVERE)
        c.evaluate(caps(Tiers.flagship), hot); val seen = mutableSetOf<PerformanceProfile>()
        repeat(200) { clock.advanceMs(20_000); seen += c.evaluate(caps(Tiers.flagship), if (it % 2 == 0) healthyState else hot).profile }
        assertEquals(setOf(LITE), seen)
    }
}

class ResourcePolicyTest {
    private fun bounded(p: ResourcePolicy) { assertTrue(p.memoryBudgetMb in 1..4096 && p.maxConcurrency in 1..8 && p.maxHeavyOperations in 0..p.maxConcurrency && p.operationTimeoutMs in 1..60_000L); assertTrue(Backend.CPU_BASIC in p.backendPreference) }

    @Test fun `todas as combinacoes de temperatura, memoria e perfil geram politica limitada`() {
        for (hw in Tiers.all) for (t in ThermalState.entries) for (m in MemoryPressure.entries) for (max in PerformanceProfile.entries) for (avail in listOf(null, 0L, 100 * MIB, 4 * GIB)) {
            val s = healthyState.copy(thermal = t, pressure = m, availableMemoryBytes = avail); val d = decide(hw, s, UserPreference(max)); val p = ResourcePolicyEngine.derive(d, caps(hw), s)
            bounded(p); assertTrue(p.profile <= d.profile)
            hw.memory.physicalBytes.value?.let { assertTrue(p.memoryBudgetMb * MIB <= it / 4) }
            if (t >= ThermalState.SEVERE || m >= MemoryPressure.LOW) assertEquals(0, p.maxHeavyOperations)
        }
    }

    @Test fun `condicao critica so deixa passar trabalho critico, mesmo sem dados de memoria`() {
        for (hw in listOf(Tiers.flagship, Tiers.unknown)) for (s in listOf(healthyState.copy(thermal = ThermalState.CRITICAL), healthyState.copy(pressure = MemoryPressure.CRITICAL)))
            assertEquals(setOf(WorkPriority.CRITICAL), ResourcePolicyEngine.derive(decide(hw, s), caps(hw), s).allowedPriorities)
    }

    @Test fun `sem dados essenciais a politica e a conservadora`() {
        assertEquals(ULTRA_LITE, ResourcePolicyEngine.derive(decide(Tiers.unknown), caps(Tiers.unknown), SystemState()).profile)
        assertEquals(1, ResourcePolicy.CONSERVATIVE.maxConcurrency); assertEquals(0, ResourcePolicy.CONSERVATIVE.maxHeavyOperations)
    }

    @Test fun `construtor recusa politica ilimitada`() {
        val p = ResourcePolicy.CONSERVATIVE
        for (f in listOf<() -> Unit>({ p.copy(memoryBudgetMb = Int.MAX_VALUE) }, { p.copy(memoryBudgetMb = 0) }, { p.copy(maxConcurrency = 0) }, { p.copy(maxConcurrency = Int.MAX_VALUE) }, { p.copy(maxHeavyOperations = 2) }, { p.copy(maxHeavyOperations = -1) },
            { p.copy(operationTimeoutMs = 0) }, { p.copy(operationTimeoutMs = Long.MAX_VALUE) }, { p.copy(backendPreference = emptyList()) }, { p.copy(backendPreference = listOf(Backend.GPU)) })) throwsIae(f)
    }

    private fun random(r: Random): ResourcePolicy { val c = r.nextInt(1, 9)
        return ResourcePolicy(PerformanceProfile.entries.random(r), r.nextInt(1, 4097), c, r.nextInt(0, c + 1), r.nextLong(1, 60_001), (Backend.entries.filter { r.nextBoolean() } + Backend.CPU_BASIC).distinct().shuffled(r),
            WorkPriority.entries.filter { r.nextBoolean() }.toSet(), PolicyCondition.entries.filter { r.nextBoolean() }.toSet(), PolicyCondition.entries.filter { r.nextBoolean() }.toSet(), listOf("r${r.nextInt(3)}")) }

    @Test fun `restrict nunca amplia a politica`() {
        val r = Random(42)
        repeat(3_000) { val a = random(r); val b = random(r); val c = a.restrict(b); bounded(c)
            assertTrue(c.profile <= minOf(a.profile, b.profile) && c.memoryBudgetMb <= minOf(a.memoryBudgetMb, b.memoryBudgetMb) && c.maxConcurrency <= minOf(a.maxConcurrency, b.maxConcurrency))
            assertTrue(c.maxHeavyOperations <= minOf(a.maxHeavyOperations, b.maxHeavyOperations) && c.operationTimeoutMs <= minOf(a.operationTimeoutMs, b.operationTimeoutMs))
            assertTrue(a.backendPreference.containsAll(c.backendPreference)); assertTrue(a.allowedPriorities.containsAll(c.allowedPriorities) && b.allowedPriorities.containsAll(c.allowedPriorities))
            assertTrue(c.suspendWhen.containsAll(a.suspendWhen + b.suspendWhen) && c.degradeWhen.containsAll(a.degradeWhen + b.degradeWhen) && c.restrictions.containsAll(a.restrictions + b.restrictions)) }
    }

    private val open = ResourcePolicy.CONSERVATIVE.copy(maxConcurrency = 4, maxHeavyOperations = 2, memoryBudgetMb = 100, allowedPriorities = WorkPriority.entries.toSet())

    @Test fun `governador nunca passa dos limites com muitas threads`() {
        val g = ResourceGovernor(open); val run = AtomicInteger(); val heavy = AtomicInteger(); val mem = AtomicInteger(); val broken = AtomicBoolean(); val granted = AtomicInteger(); val go = CountDownLatch(1)
        val ts = List(24) { t -> thread { val r = Random(t); go.await(); repeat(2_000) {
            val req = WorkRequest("$t", WorkPriority.USER_VISIBLE, r.nextInt(60), r.nextBoolean())
            (g.admit(req) as? Admission.Granted)?.let { a -> granted.incrementAndGet()
                if (run.incrementAndGet() > 4 || mem.addAndGet(req.memoryMb) > 100 || (req.heavy && heavy.incrementAndGet() > 2)) broken.set(true)
                Thread.yield(); if (req.heavy) heavy.decrementAndGet(); mem.addAndGet(-req.memoryMb); run.decrementAndGet(); a.close(); a.close() } } } }
        go.countDown(); ts.forEach { it.join() }
        assertFalse(broken.get()); assertTrue(granted.get() > 0)
        val all = List(4) { g.admit(WorkRequest("x", WorkPriority.CRITICAL, 25)) }; assertTrue(all.all { it is Admission.Granted }); assertTrue(g.admit(WorkRequest("y", WorkPriority.CRITICAL, 0)) is Admission.Refused)
    }

    @Test fun `fechar duas vezes libera uma vez e pedidos absurdos sao recusados`() {
        val g = ResourceGovernor(open.copy(maxConcurrency = 2)); val a = g.admit(WorkRequest("a", WorkPriority.CRITICAL, 1)) as Admission.Granted; g.admit(WorkRequest("b", WorkPriority.CRITICAL, 1))
        repeat(3) { a.close() }; assertTrue(g.admit(WorkRequest("c", WorkPriority.CRITICAL, 1)) is Admission.Granted); assertTrue(g.admit(WorkRequest("d", WorkPriority.CRITICAL, 1)) is Admission.Refused)
        assertTrue(ResourceGovernor(open).admit(WorkRequest("e", WorkPriority.CRITICAL, Int.MAX_VALUE)) is Admission.Refused); throwsIae { g.admit(WorkRequest("f", WorkPriority.CRITICAL, -1)) }
    }

    @Test fun `politica reduzida vale para o proximo pedido e prioridade suspensa e recusada`() {
        val g = ResourceGovernor(open); val held = List(3) { g.admit(WorkRequest("a", WorkPriority.BACKGROUND, 30)) }; g.update(ResourcePolicy.CONSERVATIVE)
        assertTrue(g.admit(WorkRequest("b", WorkPriority.CRITICAL, 1)) is Admission.Refused); held.forEach { (it as Admission.Granted).close() }
        assertTrue(g.admit(WorkRequest("c", WorkPriority.BACKGROUND, 1)) is Admission.Refused); assertTrue(g.admit(WorkRequest("d", WorkPriority.CRITICAL, 1)) is Admission.Granted)
    }
}

class SystemStateTest {
    @Test fun `condicoes ativas por estado`() {
        fun c(s: SystemState) = ResourcePolicyEngine.activeConditions(s)
        assertEquals(emptySet<PolicyCondition>(), c(healthyState)); assertEquals(emptySet<PolicyCondition>(), c(SystemState()))
        for (t in listOf(ThermalState.CRITICAL, ThermalState.EMERGENCY, ThermalState.SHUTDOWN)) assertEquals(setOf(PolicyCondition.THERMAL_CRITICAL), c(healthyState.copy(thermal = t)))
        assertEquals(setOf(PolicyCondition.THERMAL_SEVERE), c(healthyState.copy(thermal = ThermalState.SEVERE)))
        assertEquals(setOf(PolicyCondition.BATTERY_LOW), c(healthyState.copy(batteryPercent = 5))); assertEquals(emptySet<PolicyCondition>(), c(healthyState.copy(batteryPercent = 5, charging = true)))
        assertEquals(setOf(PolicyCondition.APP_IN_BACKGROUND, PolicyCondition.POWER_SAVE), c(healthyState.copy(foreground = false, powerSave = true)))
    }

    @Test fun `segundo plano bloqueia trabalho oportunista`() { val s = healthyState.copy(foreground = false)
        assertFalse(WorkPriority.OPPORTUNISTIC in ResourcePolicyEngine.derive(decide(Tiers.upper, s), caps(Tiers.upper), s).allowedPriorities) }
}
