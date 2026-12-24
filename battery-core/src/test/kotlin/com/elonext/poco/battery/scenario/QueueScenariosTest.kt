package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.BatteryConfig
import com.elonext.poco.battery.contracts.*
import com.elonext.poco.battery.governor.*
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cenário 9: fila de segundo plano (BI-16, BI-17.4). */
class QueueScenariosTest {
    private val asleep = PowerConditions(deviceIdle = true)
    private fun Lab.submit(id: String, need: EnergyNeed = EnergyNeed.BATTERY_OK, heavy: Boolean = false, block: suspend () -> Unit) = controller.scheduler.submit(id, need, heavy, block).also { settle() }

    @Test fun `quem espera o carregador nao segura os outros`() = scenario { lab ->
        val ran = events()
        assertTrue(lab.submit("treino", EnergyNeed.CHARGING) { ran += "treino" } is Scheduling.Deferred)
        assertEquals(Scheduling.Started, lab.submit("indice") { ran += "indice" })
        assertEquals(listOf("indice"), ran.toList()); assertEquals(listOf("treino"), lab.controller.scheduler.pending())
        lab.change { plugged() }; lab.advance(MINUTE)
        assertEquals(listOf("indice", "treino"), ran.toList())
    }

    @Test fun `na fila, item do carregador na frente nao segura os de tras`() = scenario({ conditions = asleep }) { lab ->
        val ran = events()
        lab.submit("treino", EnergyNeed.CHARGING) { ran += "treino" }
        for (i in 1..3) lab.submit("leve$i") { ran += "leve$i" }
        assertEquals(4, lab.controller.scheduler.pending().size)
        lab.change { conditions = PowerConditions() }; lab.advance(MINUTE)
        assertEquals(listOf("leve1", "leve2", "leve3"), ran.toList())
    }

    @Test fun `respeita a ordem de chegada e a fila esvazia sozinha`() = scenario({ conditions = asleep }) { lab ->
        val ran = events()
        val names = List(12) { "t$it" }
        names.forEach { id -> lab.submit(id) { ran += id; delay(SECOND) } }
        assertEquals(names, lab.controller.scheduler.pending())
        lab.change { conditions = PowerConditions() }; lab.advance(5 * MINUTE)
        assertEquals(names, ran.toList())
        assertEquals(emptyList<String>(), lab.controller.scheduler.pending() + lab.controller.scheduler.running())
        assertEquals(0, lab.waits)
    }

    @Test fun `fila cheia recusa com motivo`() = scenario({ conditions = asleep }, config = BatteryConfig(maxQueue = 3)) { lab ->
        repeat(3) { assertTrue(lab.submit("t$it") {} is Scheduling.Deferred) }
        val extra = lab.submit("t3") { error("não deveria rodar") }
        assertTrue("$extra", extra is Scheduling.Refused && extra.reason.isNotBlank())
        assertTrue(lab.controller.scheduler.cancel("t0")); assertTrue(lab.submit("t4") {} is Scheduling.Deferred)
        lab.change { conditions = PowerConditions() }; lab.advance(MINUTE)
        assertEquals(0, lab.controller.scheduler.failureCount)
    }

    @Test fun `cancelar antes e depois de comecar nao deixa residuo`() = scenario({ conditions = asleep }) { lab ->
        val s = lab.controller.scheduler; val seen = events()
        lab.submit("antes") { seen += "antes" }
        assertTrue(s.cancel("antes")); assertFalse(s.cancel("antes")); assertFalse(s.cancel("nunca existiu"))
        lab.change { conditions = PowerConditions() }; lab.advance(MINUTE)
        // Aceito, mas cancelado antes de a corrotina rodar.
        assertEquals(Scheduling.Started, s.submit("aceito", EnergyNeed.BATTERY_OK, false) { seen += "aceito" })
        s.cancel("aceito"); lab.settle()
        lab.submit("depois") { seen += "entrou"; try { awaitCancellation() } finally { seen += "saiu" } }
        assertEquals(listOf("depois"), s.running())
        assertTrue(s.cancel("depois")); lab.settle()
        assertEquals(listOf("entrou", "saiu"), seen.toList())
        assertEquals(emptyList<String>(), s.pending() + s.running())
        assertEquals("cancelar não é falha", 0, s.failureCount)
        assertEquals(Scheduling.Started, lab.submit("novo") { seen += "novo" }); assertEquals("novo", seen.last())
    }

    @Test fun `cancelar quem esta rodando libera o proximo da fila`() = scenario({ conditions = asleep }) { lab ->
        val ran = events()
        repeat(8) { i -> lab.submit("t$i") { ran += "t$i"; awaitCancellation() } }
        lab.change { conditions = PowerConditions() }
        repeat(8) { lab.controller.scheduler.running().forEach(lab.controller.scheduler::cancel); lab.settle() }
        assertEquals(List(8) { "t$it" }, ran.toList())
    }

    @Test fun `falha de um nao derruba os demais e fica sem conteudo`() = scenario({ conditions = asleep }) { lab ->
        val ran = events()
        lab.submit("ruim") { throw IllegalStateException("mensagem privada") }
        lab.submit("erro") { throw NotImplementedError("mensagem privada") }
        lab.submit("bom") { ran += "bom" }
        lab.change { conditions = PowerConditions() }; lab.advance(MINUTE)
        assertEquals(listOf("bom"), ran.toList())
        assertEquals(2, lab.controller.scheduler.failureCount)
        assertEquals(listOf("ruim" to "IllegalStateException", "erro" to "NotImplementedError"), lab.controller.scheduler.failures().map { it.id to it.type.substringAfterLast('.') })
        assertFalse((lab.controller.scheduler.failures().toString() + lab.controller.diagnostics.export()).contains("privada"))
        assertEquals("o controlador continua vivo", EnergyLevel.LOW, lab.run { percent(10); level })
    }

    @Test fun `perder o carregador interrompe so quem dependia dele e nada volta sozinho`() = scenario({ plugged(percent = 60) }) { lab ->
        val seen = events(); val s = lab.controller.scheduler
        assertEquals(Scheduling.Started, lab.submit("livre") { seen += "livre"; delay(HOUR); seen += "livre fim" })
        lab.submit("treino", EnergyNeed.CHARGING) { seen += "treino"; try { awaitCancellation() } finally { seen += "treino saiu" } }
        assertEquals(listOf("livre", "treino"), seen.toList())
        lab.change { unplugged() }
        assertEquals("treino saiu", seen.last()); assertEquals(1, s.interruptedCount); assertEquals(listOf("livre"), s.running())
        lab.change { plugged() }; lab.advance(2 * HOUR)
        assertEquals(1, seen.count { it == "treino" }); assertTrue("livre fim" in seen); assertEquals(0, s.failureCount)
    }

    @Test fun `encerrar cancela o que roda, esvazia a fila e recusa novos`() = scenario({ percent = 80 }) { lab ->
        val seen = events(); val s = lab.controller.scheduler
        lab.submit("rodando") { try { awaitCancellation() } finally { seen += "saiu" } }
        lab.submit("fila", EnergyNeed.CHARGING) { seen += "fila" }
        lab.close(); lab.close()
        assertEquals(listOf("saiu"), seen.toList()); assertEquals(emptyList<String>(), s.pending() + s.running())
        assertTrue(lab.submit("tarde") { seen += "tarde" } is Scheduling.Refused)
        lab.change { plugged() }; lab.advance(HOUR)
        assertEquals(listOf("saiu"), seen.toList())
    }

    @Test fun `bateria baixa adia e volta quando a condicao e atendida`() = scenario({ percent = 10 }) { lab ->
        var ran = 0
        assertTrue(lab.submit("fundo") { ran++ } is Scheduling.Deferred)
        lab.advance(HOUR); assertEquals(0, ran)
        lab.percent(80); assertEquals("ainda segurado pela histerese", 0, ran)
        lab.advance(2 * MINUTE); assertEquals(1, ran)
    }

    // O Android só avisa ao ligar, desligar e cruzar os limites dele: a subida e a descida ponto a ponto são silenciosas.
    @Test fun `carga que sobe sem aviso solta a fila`() {
        for (need in EnergyNeed.entries) scenario({ percent = 3; conditions = PowerConditions(powerSave = true) }) { lab ->
            var ran = 0
            lab.submit("fundo", need) { ran++ }
            lab.change { plugged(); conditions = PowerConditions() }
            repeat(90) { lab.advance(MINUTE); lab.phone.percent = 3 + it }
            assertEquals("$need, nível ${lab.level}", 1, ran)
            lab.percent(93); lab.advance(5 * MINUTE); assertEquals("depois de recuperar, repouso", 0, lab.waits)
        }
    }

    @Test fun `carregador fraco perdendo carga sem aviso interrompe quem depende dele`() = scenario({ plugged(percent = 60) }) { lab ->
        lab.submit("treino", EnergyNeed.CHARGING) { awaitCancellation() }
        repeat(30) { lab.advance(MINUTE); lab.phone.percent = 60 - it }
        assertEquals("leituras paradas: fase ${lab.snapshot.phase}", 1, lab.controller.scheduler.interruptedCount)
    }

    @Test fun `trabalho em andamento na fila mantem a leitura periodica`() = scenario { lab ->
        lab.submit("longo", heavy = true) { delay(HOUR) }
        val reads = lab.phone.samples
        lab.advance(30 * MINUTE)
        assertTrue("${lab.phone.samples - reads} leituras em 30 min", lab.phone.samples - reads >= 15)
        lab.advance(2 * HOUR); assertEquals(0, lab.waits)
    }

    @Test fun `submeter depois de muito tempo parado usa leitura nova`() = scenario({ acceptsListener = false }) { lab ->
        lab.advance(3 * HOUR); lab.phone.percent = 3
        val scheduling = lab.submit("indice", heavy = true) {}
        assertTrue("$scheduling com 3% e leitura de 3 h atrás", scheduling !is Scheduling.Started)
    }

    @Test fun `trabalho que submete e cancela outro por dentro nao trava`() = scenario { lab ->
        val ran = events()
        lab.submit("pai") { ran += "pai"; lab.controller.scheduler.submit("filho", EnergyNeed.BATTERY_OK, false) { ran += "filho" }; lab.controller.scheduler.cancel("inexistente"); lab.controller.refresh() }
        lab.advance(MINUTE)
        assertEquals(listOf("pai", "filho"), ran.toList())
    }
}
