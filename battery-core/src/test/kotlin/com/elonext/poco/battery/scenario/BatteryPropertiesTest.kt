package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.contracts.*
import com.elonext.poco.battery.governor.*
import com.elonext.poco.battery.policy.*
import com.elonext.poco.core.contracts.Connectivity
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.policy.*
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.thermal.contracts.InferenceKnob
import com.elonext.poco.thermal.contracts.InferenceTuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Cenário 7: propriedades com sementes fixas (BI-01.3, 01.4, 10.4, 11, 14, 18 a 21). */
class BatteryPropertiesTest {
    private fun Random.policy(): ResourcePolicy {
        val concurrency = nextInt(1, 9)
        return ResourcePolicy(
            PerformanceProfile.entries.random(this), nextInt(1, 4_097), concurrency, nextInt(0, concurrency + 1), nextLong(1, 60_001),
            (Backend.entries.filter { nextBoolean() } + Backend.CPU_BASIC).distinct().shuffled(this), WorkPriority.entries.filter { nextBoolean() }.toSet(),
            PolicyCondition.entries.filter { nextBoolean() }.toSet(), PolicyCondition.entries.filter { nextBoolean() }.toSet(),
        )
    }

    private fun assertWithin(message: String, out: ResourcePolicy, base: ResourcePolicy) {
        assertUp("$message memória", base.memoryBudgetMb, out.memoryBudgetMb)
        assertUp("$message vagas", base.maxConcurrency, out.maxConcurrency)
        assertUp("$message pesado", base.maxHeavyOperations, out.maxHeavyOperations)
        assertTrue("$message prazo", out.operationTimeoutMs <= base.operationTimeoutMs)
        assertTrue("$message motores ${out.backendPreference} de ${base.backendPreference}", base.backendPreference.containsAll(out.backendPreference))
        assertEquals("$message ordem dos motores", base.backendPreference.filter { it in out.backendPreference }, out.backendPreference)
        assertTrue("$message prioridades", base.allowedPriorities.containsAll(out.allowedPriorities))
        assertTrue("$message suspensão", out.suspendWhen.containsAll(base.suspendWhen))
    }

    @Test fun `a politica devolvida nunca amplia a recebida e o pior nivel nunca permite mais`() {
        for (seed in 1..600) {
            val base = Random(seed).policy()
            for (profile in PROFILES) {
                val out = EnergyLevel.entries.associateWith { EnergyBudget.apply(base, profile.of(it)) }
                out.forEach { (level, policy) -> assertWithin("semente $seed ${profile.size} $level", policy, base) }
                for (a in EnergyLevel.entries) for (b in EnergyLevel.entries) if (a.severity <= b.severity) assertWithin("semente $seed ${profile.size} $b sobre $a", out.getValue(b), out.getValue(a))
                assertEquals("bateria normal não muda nada", base.copy(restrictions = emptyList()), out.getValue(EnergyLevel.NORMAL).copy(restrictions = emptyList()))
            }
        }
    }

    @Test fun `controlador inteiro nunca amplia com estados sorteados`() {
        for (seed in 1..40) {
            val random = Random(seed)
            scenario({ mutate(random) }, PROFILES.random(random)) { lab ->
                repeat(25) {
                    lab.change { mutate(random) }; lab.advance(random.nextLong(0, 90) * SECOND)
                    val base = random.policy()
                    assertWithin("semente $seed", lab.controller.restrict(base), base)
                    assertWithin("semente $seed", lab.controller.control.adjust(base, SystemState()), base)
                }
            }
        }
    }

    @Test fun `limites declarados pioram com o nivel em todos os perfis`() {
        for (profile in PROFILES) for (a in EnergyLevel.entries) for (b in EnergyLevel.entries) if (a.severity <= b.severity) {
            val better = profile.of(a); val worse = profile.of(b); val m = "${profile.size} $a -> $b"
            assertUp("$m memória", better.memoryPercent, worse.memoryPercent); assertUp("$m vagas", better.maxConcurrency, worse.maxConcurrency)
            assertUp("$m pesado", better.maxHeavy, worse.maxHeavy); assertUp("$m threads", better.maxThreads, worse.maxThreads)
            assertUp("$m lote", better.maxBatch, worse.maxBatch); assertUp("$m contexto", better.contextPercent, worse.contextPercent)
            assertUp("$m geração", better.generationPercent, worse.generationPercent)
            assertTrue(m, better.minWakeMs <= worse.minWakeMs && better.priorities.containsAll(worse.priorities) && (better.acceleratorsAllowed || !worse.acceleratorsAllowed))
            if (b.severity >= EnergyLevel.LOW.severity) assertTrue(m, !worse.acceleratorsAllowed && worse.maxHeavy == 0)
        }
    }

    private fun Random.tuning(): InferenceTuning {
        fun some(max: Int) = if (nextBoolean()) nextInt(1, max) else null
        return InferenceTuning(some(17), some(65), some(32_769), some(8_193), some(8_193), some(9), if (nextBoolean()) WorkPriority.entries.random(this) else null)
    }
    private fun InferenceTuning.values(): Map<InferenceKnob, Comparable<*>?> = mapOf(
        InferenceKnob.THREADS to threads, InferenceKnob.BATCH to batch, InferenceKnob.CONTEXT to contextTokens, InferenceKnob.GENERATION to maxOutputTokens,
        InferenceKnob.MODEL_SIZE to modelMemoryMb, InferenceKnob.CONCURRENCY to concurrency, InferenceKnob.PRIORITY to priority,
    )

    @Test fun `ajuste de inferencia so reduz, so o que o motor aceita, e conta tudo`() {
        for (seed in 1..800) {
            val random = Random(seed)
            val asked = random.tuning(); val supported = InferenceKnob.entries.filter { random.nextBoolean() }.toSet()
            for (profile in PROFILES) for (level in EnergyLevel.entries) {
                val m = "semente $seed ${profile.size} $level"
                val out = EnergyOptimizer { profile.of(level) }.tune(asked, supported)
                val before = asked.values(); val after = out.tuning.values()
                val changed = before.keys.filter { before[it] != after[it] }
                assertTrue("$m: mexeu em $changed", supported.containsAll(changed))
                assertEquals(m, changed.toSet(), out.reductions.map { it.knob }.toSet()); assertEquals(m, changed.size, out.reductions.size)
                for (r in out.reductions) {
                    val from = before[r.knob]; val to = after[r.knob]
                    assertEquals(m, "$from", r.from); assertEquals(m, "$to", r.to); assertEquals(m, level, r.level)
                    if (from is Int) assertTrue("$m ${r.knob}: $from para $to", (to as Int) in 1 until from)
                    if (r.knob in setOf(InferenceKnob.CONTEXT, InferenceKnob.GENERATION, InferenceKnob.MODEL_SIZE)) assertTrue("$m ${r.knob} muda a resposta", r.changesAnswer && out.mustInform)
                    if (r.knob in setOf(InferenceKnob.THREADS, InferenceKnob.BATCH)) assertTrue("$m ${r.knob}", !r.changesAnswer)
                }
                if (level == EnergyLevel.NORMAL) assertEquals(m, asked, out.tuning)
            }
            for (profile in PROFILES) WORSENING.zipWithNext { a, b ->
                val better = EnergyOptimizer { profile.of(a) }.tune(asked, InferenceKnob.entries.toSet()).tuning.values()
                EnergyOptimizer { profile.of(b) }.tune(asked, InferenceKnob.entries.toSet()).tuning.values().forEach { (knob, v) -> if (v is Int) assertTrue("semente $seed $knob $a -> $b", v <= better[knob] as Int) }
            }
        }
    }

    private fun FakeBattery.mutate(random: Random) {
        percent = if (random.nextInt(10) == 0) null else random.nextInt(0, 101)
        status = ChargeStatus.entries.random(random); plug = PlugSource.entries.random(random)
        chargeUah = if (random.nextBoolean()) random.nextLong(100_000, 6_000_000) else null
        lowFlag = random.nextInt(8) == 0; skewMs = if (random.nextInt(8) == 0) random.nextLong(-20 * MINUTE, 20 * MINUTE) else 0
        failSample = random.nextInt(12) == 0; failConditions = random.nextInt(12) == 0
        conditions = PowerConditions(random.nextInt(6) == 0, random.nextInt(6) == 0, null, StandbyBucket.entries.random(random))
    }

    private fun history(seed: Int): List<Any> {
        val seen = mutableListOf<Any>(); val random = Random(seed)
        scenario({ mutate(random) }, profile = null) { lab ->
            var last = -1L
            repeat(60) {
                when (random.nextInt(6)) {
                    0 -> lab.controller.refresh()
                    1 -> { lab.controller.stop(); lab.controller.start(); lab.settle() }
                    else -> lab.change { mutate(random) }
                }
                lab.advance(random.nextLong(0, 120) * SECOND)
                val s = lab.snapshot
                assertTrue("semente $seed: ordem ${s.sequence} depois de $last", s.sequence >= last); last = s.sequence
                assertTrue("semente $seed: ${lab.waits} esperas", lab.waits <= 1)
                assertTrue(lab.phone.listeners <= 1)
                assertEquals(s.level, s.limits.level)
                seen += s
            }
            seen.add(lab.phone.samples); seen.add(lab.controller.diagnostics.history())
        }
        return seen
    }

    @Test fun `a mesma sequencia da as mesmas decisoes com no maximo uma espera`() {
        for (seed in 1..150) assertEquals("semente $seed", history(seed), history(seed))
    }

    @Test fun `despertares coincidem e nunca ficam mais curtos que o pedido ou o minimo`() {
        for (seed in 1..400) {
            val random = Random(seed)
            val asked = List(random.nextInt(1, 9)) { WakeRequest("c$it", random.nextLong(1_000, 4 * HOUR)) }
            for (profile in PROFILES) for (level in EnergyLevel.entries) {
                val m = "semente $seed ${profile.size} $level"
                val plan = WakeupGovernor { profile.of(level) }.plan(asked)
                assertEquals(m, asked.map { it.name to it.intervalMs }, plan.grants.map { it.name to it.requestedMs })
                for (g in plan.grants) {
                    assertTrue("$m: $g", g.intervalMs >= g.requestedMs && g.intervalMs >= profile.of(level).minWakeMs)
                    assertEquals("$m: $g fora do instante comum", 0L, g.intervalMs % plan.quantumMs)
                    val now = random.nextLong(0, 1_000 * HOUR); val next = plan.next(g, now)
                    assertTrue(m, next > now && next - now <= g.intervalMs && next % plan.quantumMs == 0L)
                }
                assertEquals(m, asked.sumOf { HOUR.toDouble() / it.intervalMs }, plan.before, 1e-6)
                assertTrue("$m: ${plan.before} -> ${plan.after}", plan.after <= plan.before + 1e-6)
                // Conta independente: instantes distintos em que alguém acorda, por hora.
                val span = plan.grants.maxOf { it.intervalMs } * 4
                if (span / plan.quantumMs < 20_000) {
                    val instants = plan.grants.flatMap { g -> (g.intervalMs..span step g.intervalMs).toList() }.toSet().size * HOUR.toDouble() / span
                    assertEquals("$m: informado ${plan.after}, contado $instants", instants, plan.after, instants * 0.02 + 0.01)
                }
            }
        }
        assertTrue(WakeupGovernor { STANDARD.of(EnergyLevel.LOW) }.plan(emptyList()).grants.isEmpty())
    }

    @Test fun `voz, visao e rede pioram ou se mantem e atendem a pessoa`() {
        for (a in EnergyLevel.entries) for (b in EnergyLevel.entries) if (a.severity <= b.severity) {
            val v1 = VoiceEnergyPolicy.plan(a); val v2 = VoiceEnergyPolicy.plan(b)
            assertTrue("voz $a $b", v2.dutyPercent <= v1.dutyPercent && (v1.continuousListening || !v2.continuousListening) && (v1.largeModel || !v2.largeModel) && v2.onDemand)
            val c1 = VisionEnergyPolicy.plan(a); val c2 = VisionEnergyPolicy.plan(b)
            assertTrue("visão $a $b", c2.maxFps <= c1.maxFps && c2.resolutionPercent <= c1.resolutionPercent && (c1.continuous || !c2.continuous) && (c1.singleShot || !c2.singleShot))
            assertTrue("captura única em $b", c2.singleShot || b == EnergyLevel.CRITICAL)
            for (net in Connectivity.entries) for (bytes in listOf(0L, 1_000L, 50_000_000L, Long.MAX_VALUE)) {
                val n1 = NetworkEnergyPolicy.decide(false, bytes, net, a); val n2 = NetworkEnergyPolicy.decide(false, bytes, net, b)
                assertTrue("rede $net $bytes $a $b", n2.timing >= n1.timing && n2.reason.isNotBlank())
                assertEquals(if (net == Connectivity.NONE) NetworkTiming.DEFER else NetworkTiming.NOW, NetworkEnergyPolicy.decide(true, bytes, net, b).timing)
                if (bytes > 1_000_000 && net != Connectivity.UNMETERED) assertEquals("$net $b", NetworkTiming.DEFER, n2.timing)
            }
        }
    }
}
