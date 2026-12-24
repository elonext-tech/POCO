package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.contracts.*
import com.elonext.poco.battery.governor.*
import com.elonext.poco.core.policy.WorkPriority
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cenário 4: economia, sono e restrições do Android (BI-12, BI-13). */
class RestrictionScenariosTest {
    private val holds = mapOf(
        "sono profundo" to PowerConditions(deviceIdle = true), "sono leve" to PowerConditions(lightIdle = true),
        "uso raro" to PowerConditions(bucket = StandbyBucket.RARE), "restrito" to PowerConditions(bucket = StandbyBucket.RESTRICTED),
        "segundo plano restrito" to PowerConditions(backgroundRestricted = true),
    )

    @Test fun `economia de bateria leva ao menos ao nivel baixo com qualquer carga`() {
        for (percent in listOf(100, 60, 31, 16)) for (charging in listOf(false, true)) scenario({ if (charging) plugged(percent = percent) else unplugged(percent) }) { lab ->
            lab.change { conditions = PowerConditions(powerSave = true) }
            assertTrue("$percent% $charging: ${lab.level}", lab.level.severity >= EnergyLevel.LOW.severity)
            assertTrue(EnergyReason.POWER_SAVE in lab.snapshot.reasons)
            lab.advance(10 * MINUTE); lab.emit()
            assertTrue("$percent% $charging depois: ${lab.level}", lab.level.severity >= EnergyLevel.LOW.severity)
        }
        scenario({ percent = 4; conditions = PowerConditions(powerSave = true) }) { lab -> assertEquals("não melhora o crítico", EnergyLevel.CRITICAL, lab.level) }
    }

    @Test fun `desligar a economia volta por etapas`() = scenario({ percent = 90; conditions = PowerConditions(powerSave = true) }) { lab ->
        assertEquals(EnergyLevel.LOW, lab.level)
        lab.change { conditions = PowerConditions(powerSave = false) }
        assertEquals(EnergyLevel.LOW, lab.level)
        lab.advance(31 * SECOND); assertEquals(EnergyLevel.ATTENTION, lab.level)
        lab.advance(31 * SECOND); assertEquals(EnergyLevel.NORMAL, lab.level)
    }

    @Test fun `aparelho dormindo ou aplicativo restrito segura o segundo plano e solta depois`() {
        for ((name, condition) in holds) for (need in EnergyNeed.entries) scenario({ plugged(percent = 90) }) { lab ->
            lab.change { conditions = condition }
            var ran = 0
            val scheduling = lab.controller.scheduler.submit("fundo", need, heavy = false) { ran++ }
            assertTrue("$name: $scheduling", scheduling is Scheduling.Deferred && scheduling.reason.isNotBlank())
            lab.advance(MINUTE); assertEquals(name, 0, ran)
            lab.change { conditions = PowerConditions(deviceIdle = false, lightIdle = false, bucket = StandbyBucket.ACTIVE, backgroundRestricted = false) }
            lab.advance(MINUTE)
            assertEquals("$name: deveria voltar sozinho, uma vez", 1, ran)
        }
    }

    @Test fun `pedido da pessoa e comando rapido passam com o aparelho restrito`() {
        for ((name, condition) in holds) scenario({ percent = 90; conditions = condition }) { lab ->
            val base = FakeHost()
            val host = lab.controller.guard(base)
            lab.settle()
            host.admit(ask()).granted(name).close()
            host.admit(ask(heavy = true)).granted("$name pesado").close()
            host.admit(ask(WorkPriority.CRITICAL)).granted(name).close()
            base.assertFree(name)
            assertEquals("$name não é falta de carga", EnergyLevel.NORMAL, lab.level)
        }
    }

    @Test fun `classes de uso comuns e campos ausentes nao seguram`() {
        for (bucket in listOf(StandbyBucket.EXEMPTED, StandbyBucket.ACTIVE, StandbyBucket.WORKING_SET, StandbyBucket.FREQUENT)) assertNull("$bucket", PowerConditions(bucket = bucket).backgroundHold)
        assertNull(PowerConditions().backgroundHold)
        scenario { lab -> assertEquals(Scheduling.Started, lab.controller.scheduler.submit("fundo", EnergyNeed.BATTERY_OK, heavy = false) {}) }
    }

    @Test fun `falha ao ler as condicoes nao vira conclusao de que esta tudo liberado`() = scenario({ percent = 90; conditions = PowerConditions(powerSave = true) }) { lab ->
        lab.change { failConditions = true }
        lab.advance(MINUTE)
        assertTrue("${lab.level}", lab.level.severity >= EnergyLevel.LOW.severity)
    }
}
