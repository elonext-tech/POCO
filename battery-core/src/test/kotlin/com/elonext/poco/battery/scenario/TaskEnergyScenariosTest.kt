package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.contracts.*
import com.elonext.poco.battery.meter.*
import com.elonext.poco.core.runtime.Backend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cenário 6: energia por tarefa e ordem dos motores (BI-09, BI-15). */
class TaskEnergyScenariosTest {
    private val rich: FakeBattery.() -> Unit = { percent = 90; chargeUah = 4_500_000 }
    private fun Lab.task(uah: Long, workload: String = "resumo", backend: Backend = Backend.CPU_BASIC, units: Int = 1): TaskEnergy {
        val measurement = controller.ledger.begin(workload, backend)
        advance(MINUTE); phone.chargeUah = checkNotNull(phone.chargeUah) - uah
        return checkNotNull(measurement.finish(units))
    }

    // 10 mAh a 4,000 V = 40 mWh.
    @Test fun `energia de uma tarefa confere com a conta feita a mao`() = scenario(rich) { lab ->
        val e = lab.task(10_000, units = 4)
        assertEquals("$e", 40.0, checkNotNull(e.milliwattHours), 0.01)
        assertEquals(10.0, checkNotNull(e.perUnit), 0.01)
        assertEquals(MINUTE, e.durationMs); assertNull(e.gap); assertEquals(MeterSource.CHARGE_COUNTER, e.source)
        assertEquals(listOf(e), lab.controller.ledger.records())
    }

    @Test fun `tarefas simultaneas sao marcadas e ficam fora da media`() = scenario(rich) { lab ->
        val ledger = lab.controller.ledger
        repeat(3) { lab.task(10_000) }
        assertEquals(40.0, checkNotNull(ledger.medianPerUnit("resumo", Backend.CPU_BASIC)), 0.01)
        repeat(5) {
            val a = ledger.begin("resumo", Backend.CPU_BASIC); lab.advance(MINUTE)
            val b = ledger.begin("traducao", Backend.CPU_BASIC); lab.advance(MINUTE)
            lab.phone.chargeUah = checkNotNull(lab.phone.chargeUah) - 90_000
            assertEquals(TaskGap.SHARED, checkNotNull(a.finish(1)).gap)
            lab.advance(MINUTE); lab.phone.chargeUah = checkNotNull(lab.phone.chargeUah) - 10_000
            val late = checkNotNull(b.finish(1))
            assertEquals("terminou sozinha, mas começou acompanhada", TaskGap.SHARED, late.gap); assertNull(late.milliwattHours)
        }
        assertEquals(40.0, checkNotNull(ledger.medianPerUnit("resumo", Backend.CPU_BASIC)), 0.01)
        assertNull(ledger.medianPerUnit("traducao", Backend.CPU_BASIC))
        // Uma vizinha descartada também gastou energia no meio.
        val c = ledger.begin("resumo", Backend.CPU_BASIC); ledger.begin("outra", Backend.CPU_BASIC).close()
        lab.advance(MINUTE); lab.phone.chargeUah = checkNotNull(lab.phone.chargeUah) - 10_000
        assertEquals(TaskGap.SHARED, checkNotNull(c.finish(1)).gap)
        assertNull("depois disso volta a medir sozinha", lab.task(10_000).gap)
    }

    @Test fun `sem tres medicoes nao ha media`() = scenario(rich) { lab ->
        repeat(2) { lab.task(10_000); assertNull(lab.controller.ledger.medianPerUnit("resumo", Backend.CPU_BASIC)) }
        lab.task(10_000)
        assertNotNull(lab.controller.ledger.medianPerUnit("resumo", Backend.CPU_BASIC))
        assertNull("outro motor", lab.controller.ledger.medianPerUnit("resumo", Backend.GPU))
        assertNull("outra carga", lab.controller.ledger.medianPerUnit("voz", Backend.CPU_BASIC))
    }

    @Test fun `tarefa sem medida valida registra o motivo`() {
        scenario(rich) { lab ->
            val short = lab.controller.ledger.begin("curta", Backend.CPU_BASIC); lab.advance(5 * SECOND); lab.phone.chargeUah = 4_490_000
            assertEquals(TaskGap.SHORT, checkNotNull(short.finish(1)).gap)
            assertEquals(TaskGap.NO_CHANGE, lab.task(0).gap)
            val charged = lab.controller.ledger.begin("carregou", Backend.CPU_BASIC)
            lab.advance(MINUTE); lab.change { plugged() }; lab.advance(MINUTE); lab.change { unplugged(); chargeUah = 4_400_000 }; lab.advance(MINUTE)
            val e = checkNotNull(charged.finish(1))
            assertEquals("o carregador entrou e saiu no meio", TaskGap.NOT_ON_BATTERY, e.gap); assertNull(e.milliwattHours)
            lab.phone.chargeUah = null
            assertEquals(TaskGap.NO_COUNTER, lab.controller.ledger.begin("sem", Backend.CPU_BASIC).let { lab.advance(MINUTE); checkNotNull(it.finish(1)) }.gap)
        }
        scenario({ rich(); capabilities = capabilities.copy(virtual = true) }) { lab -> assertEquals(TaskGap.VIRTUAL_DEVICE, lab.task(10_000).gap) }
    }

    @Test fun `encerrar duas vezes ou descartar nao duplica registro`() = scenario(rich) { lab ->
        val m = lab.controller.ledger.begin("resumo", Backend.CPU_BASIC)
        lab.advance(MINUTE); lab.phone.chargeUah = 4_490_000
        assertNotNull(m.finish(1)); assertNull(m.finish(1)); m.close()
        val dropped = lab.controller.ledger.begin("resumo", Backend.CPU_BASIC); dropped.close(); assertNull(dropped.finish(1))
        assertEquals(1, lab.controller.ledger.records().size)
        assertThrows(IllegalArgumentException::class.java) { lab.controller.ledger.begin("resumo", Backend.CPU_BASIC).finish(0) }
    }

    @Test fun `identificador com texto livre e recusado e nada fica no diagnostico`() = scenario(rich) { lab ->
        for (bad in listOf("", "qual a senha do banco?", "Resumo", "ação", "a b", "linha\nnova", "x".repeat(65), "joao@exemplo.com")) {
            assertThrows("'$bad'", IllegalArgumentException::class.java) { lab.controller.ledger.begin(bad, Backend.CPU_BASIC) }
        }
        assertEquals(0, lab.controller.ledger.records().size)
        assertNull("a recusa não deixa medição aberta", lab.task(10_000).gap)
        lab.controller.scheduler.submit("ligar para Maria", com.elonext.poco.battery.governor.EnergyNeed.CHARGING, false) { error("segredo da Maria") }
        assertFalse(lab.controller.diagnostics.export().contains("Maria"))
    }

    @Test fun `registro tem tamanho fixo e guarda os mais novos`() = scenario(rich) { lab ->
        val ledger = lab.controller.ledger
        fun fill(n: Int) = repeat(n) { ledger.begin("t$it", Backend.CPU_BASIC).finish(1) }
        fill(400); val size = ledger.records().size
        assertTrue("$size", size in 3..399)
        fill(1_000); assertEquals(size, ledger.records().size)
        assertEquals("t999", ledger.records().last().workload)
    }

    @Test fun `historico de niveis tem tamanho fixo`() = scenario(config = com.elonext.poco.battery.BatteryConfig(historySize = 8)) { lab ->
        repeat(40) { lab.change { percent = 3 }; lab.change { percent = 90 }; lab.advance(3 * MINUTE) }
        assertEquals(8, lab.controller.diagnostics.history().size)
        assertEquals(8, lab.controller.diagnostics.report().history.size)
    }

    @Test fun `motor so sobe com medicao dos dois lados e externo nunca e promovido`() = scenario(rich) { lab ->
        val engines = listOf(Backend.CPU_BASIC, Backend.GPU, Backend.EXTERNAL)
        val order = { lab.controller.accelerators.order("resumo", engines) }
        assertEquals(engines, order())
        repeat(3) { lab.task(20_000, backend = Backend.CPU_BASIC) }
        assertEquals("só um lado medido", engines, order())
        repeat(2) { lab.task(10_000, backend = Backend.GPU) }
        assertEquals("poucas medições", engines, order())
        repeat(3) { lab.task(1_000, backend = Backend.EXTERNAL) }
        assertEquals("externo parece mais barato aqui porque gasta fora", engines, order())
        lab.task(10_000, backend = Backend.GPU)
        assertEquals(listOf(Backend.GPU, Backend.CPU_BASIC, Backend.EXTERNAL), order())
        assertEquals("nenhum motor acrescentado", listOf(Backend.CPU_BASIC), lab.controller.accelerators.order("resumo", listOf(Backend.CPU_BASIC)))
        assertEquals("outra carga não herda", engines, lab.controller.accelerators.order("voz", engines))
        assertEquals(listOf(Backend.EXTERNAL, Backend.CPU_BASIC), lab.controller.accelerators.order("resumo", listOf(Backend.EXTERNAL, Backend.CPU_BASIC)))
        lab.percent(10)
        assertEquals("nível baixo tira o acelerador mesmo mais barato", listOf(Backend.CPU_BASIC, Backend.EXTERNAL), order())
    }
}
