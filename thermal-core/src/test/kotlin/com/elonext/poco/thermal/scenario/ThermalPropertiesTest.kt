@file:OptIn(ExperimentalCoroutinesApi::class)

package com.elonext.poco.thermal.scenario

import com.elonext.poco.core.contracts.ThermalState
import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.contracts.BatteryHeat
import com.elonext.poco.thermal.contracts.ThermalActivity
import com.elonext.poco.thermal.contracts.ThermalRisk
import com.elonext.poco.thermal.governor.ThermalProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class ThermalPropertiesTest {
    @Test fun `o orcamento nunca cresce com a severidade em nenhum perfil`() {
        for (hardware in HARDWARE.values + null) {
            val profile = ThermalProfile.of(hardware)
            for (cool in ThermalRisk.entries) for (hot in ThermalRisk.entries) {
                if (hot.severity > cool.severity) assertNoWider("${profile.name} $cool -> $hot", profile.limits(cool), profile.limits(hot))
            }
        }
        assertEquals(NeuralProfile.C, ThermalProfile.of(null).name)
    }

    @Test fun `o limite efetivo do controlador nunca cresce enquanto o calor sobe`() {
        for (profile in NeuralProfile.entries) scenario(profile) {
            var previous = controller.limits()
            for ((state, risk) in RISING) { heat(state); assertNoWider("$profile $risk", previous, controller.limits()); previous = controller.limits() }
        }
    }

    /** Mil passos sorteados com semente fixa, sem nada real no caminho. */
    private fun trace(seed: Int): List<String> = Lab(TestCoroutineScheduler()).use { lab ->
        val random = Random(seed)
        val works = ArrayDeque<AutoCloseable>()
        lab.start()
        List(1_000) {
            when (random.nextInt(8)) {
                0, 1 -> lab.heat(ThermalState.entries[random.nextInt(ThermalState.entries.size)])
                2 -> lab.platform.margin = listOf(null, Float.NaN, random.nextFloat() * 1.5f, random.nextFloat())[random.nextInt(4)]
                3 -> lab.platform.heat = BatteryHeat(20 + random.nextDouble() * 30, random.nextInt(10) == 0)
                4 -> lab.refresh()
                5 -> if (works.size < 4) works.addLast(lab.controller.begin(ThermalActivity.entries[random.nextInt(3)])) else works.removeFirst().close()
                6 -> lab.platform.failHeadroom = random.nextInt(4) == 0
                else -> lab.advance(random.nextLong(60_000))
            }
            lab.settle()
            val state = lab.platform.state
            if (state != ThermalState.UNKNOWN) assertAtLeast(ThermalRisk.of(state), lab.level)
            "${lab.level} ${lab.snapshot.assessment} ${lab.snapshot.recovery} ${lab.controller.limits()} ${lab.snapshot.sampling}"
        }.also { assertSpaced(lab.platform.headroomAt) }
    }

    private fun assertSpaced(times: List<Long>) = times.zipWithNext { a, b -> assertTrue("consultas em $a e $b ms", b - a >= 10_000) }

    @Test fun `a mesma sequencia de sinais produz sempre os mesmos estados`() {
        for (seed in listOf(4, 2026, 1223)) {
            val first = trace(seed)
            assertEquals("semente $seed", first, trace(seed))
            assertTrue("a sequência precisa passar por vários níveis", first.map { it.substringBefore(' ') }.distinct().size > 3)
        }
    }

    @Test fun `a margem nunca e consultada em menos de dez segundos mesmo com mil pedidos`() = scenario {
        controller.begin(ThermalActivity.HEAVY).use {
            repeat(1_000) { refresh() }
            assertTrue("${platform.headroomAt.size} consultas no mesmo instante", platform.headroomAt.size <= 1)
            for (state in listOf(ThermalState.NONE, ThermalState.SEVERE, ThermalState.EMERGENCY)) {
                heat(state)
                repeat(1_000) { refresh(); advance(137) }
            }
        }
        assertTrue("a margem precisa ser lida durante o trabalho", platform.headroomAt.size > 5)
        assertSpaced(platform.headroomAt)
    }

    @Test fun `parar e iniciar nao fura o intervalo minimo da margem`() = scenario {
        controller.begin(ThermalActivity.HEAVY)
        repeat(100) { controller.stop(); settle(); controller.start(); settle(); refresh(); advance(700) }
        assertSpaced(platform.headroomAt)
    }

    @Test fun `em repouso e normal nada e consultado durante uma hora`() = scenario {
        val before = platform.queries
        advance(3_600_000)
        assertEquals(before, platform.queries)
        assertEquals(null, snapshot.sampling.headroomMs)
        assertEquals(null, snapshot.sampling.batteryMs)
    }

    @Test fun `a consulta comeca com o trabalho e para quando ele termina`() = scenario {
        val idle = platform.headroomAt.size
        controller.begin(ThermalActivity.HEAVY).use { advance(120_000) }
        settle()
        assertTrue(platform.headroomAt.size > idle)
        advance(120_000)
        val after = platform.queries
        advance(3_600_000)
        assertEquals(after, platform.queries)
    }

    @Test fun `sem leitura confiavel o nivel nunca e normal`() {
        for (margin in listOf(null, Float.NaN)) for (listener in listOf(true, false)) scenario(setup = {
            silently(ThermalState.UNKNOWN); this.margin = margin; acceptsListener = listener; heat = BatteryHeat(22.0, false)
        }) {
            controller.begin(ThermalActivity.HEAVY).use {
                repeat(60) { advance(11_000); refresh(); assertNotEquals("margem $margin, ouvinte $listener", ThermalRisk.NORMAL, level) }
            }
        }
    }

    @Test fun `antes de iniciar o nivel tambem nao e normal`() {
        Lab(TestCoroutineScheduler()).use { assertNotEquals(ThermalRisk.NORMAL, it.level); assertEquals(0, it.platform.queries) }
    }
}
