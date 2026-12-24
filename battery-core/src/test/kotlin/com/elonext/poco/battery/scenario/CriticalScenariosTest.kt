package com.elonext.poco.battery.scenario

import com.elonext.poco.battery.EnergyOutcome
import com.elonext.poco.battery.contracts.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Cenário 10, parte determinística: proteção no nível crítico (BI-23). */
class CriticalScenariosTest {
    @Test fun `cancelamento e pedido uma unica vez`() = scenario { lab ->
        var asked = 0
        val task = checkNotNull(lab.controller.critical.register("modelo") { asked++ })
        lab.percent(10); assertEquals("nível baixo não interrompe o que já roda", 0, asked)
        lab.percent(4); assertEquals(1, asked)
        repeat(10) { lab.percent(4 - it % 4); lab.controller.refresh(); lab.advance(MINUTE) }
        lab.percent(90); lab.advance(5 * MINUTE); lab.percent(3)
        assertEquals("nem ao voltar ao crítico", 1, asked)
        assertEquals(listOf("modelo"), lab.controller.critical.stuck())
        task.close(); task.close()
        assertEquals(emptyList<String>(), lab.controller.critical.stuck() + lab.controller.critical.running())
    }

    @Test fun `tarefa que nao para continua visivel e falha ao cancelar nao impede as demais`() = scenario { lab ->
        val asked = events()
        val tasks = listOf("a", "b", "c").map { id -> checkNotNull(lab.controller.critical.register(id) { asked += id; if (id != "c") throw IllegalStateException("não paro") }) }
        lab.percent(2)
        assertEquals(listOf("a", "b", "c"), asked.sorted())
        tasks[2].close()
        lab.advance(HOUR)
        assertEquals(listOf("a", "b"), lab.controller.critical.stuck().sorted())
        tasks.forEach { it.close() }
    }

    @Test fun `nenhuma tarefa pesada nova comeca no nivel critico nem no baixo`() {
        for (percent in listOf(3, 10)) scenario({ this.percent = percent }) { lab ->
            var ran = false
            val outcome = lab.controller.heavy("nova") { ran = true }
            assertTrue("$percent%: $outcome", outcome is EnergyOutcome.Refused && outcome.reason.isNotBlank()); assertTrue(!ran)
            if (percent == 3) assertNull(lab.controller.critical.register("nova") {})
            assertEquals(emptyList<String>(), lab.controller.critical.running())
        }
    }

    @Test fun `leitura velha nao deixa comecar tarefa pesada com bateria critica`() = scenario({ percent = 80 }) { lab ->
        lab.advance(5 * MINUTE); lab.phone.percent = 2
        assertTrue(lab.controller.heavy("nova") {} is EnergyOutcome.Refused)
    }

    @Test fun `tarefa interrompida so devolve depois de parar e nao recomeca`() = scenario { lab ->
        val seen = events(); val finish = CompletableDeferred<Unit>()
        val result = async { lab.controller.heavy("modelo") { seen += "começou"; try { awaitCancellation() } finally { withContext(NonCancellable) { finish.await() }; seen += "parou" } } }
        lab.settle()
        lab.percent(3); lab.advance(MINUTE)
        assertTrue("ainda não parou", result.isActive); assertEquals(listOf("modelo"), lab.controller.critical.stuck())
        finish.complete(Unit); lab.settle()
        assertEquals(EnergyOutcome.Interrupted, result.await())
        assertEquals(emptyList<String>(), lab.controller.critical.running())
        lab.percent(100)
        val levels = mutableListOf(lab.level)
        repeat(200) { lab.advance(SECOND); if (levels.last() != lab.level) levels += lab.level }
        assertEquals("limites voltam por etapas", WORSENING.reversed(), levels)
        assertEquals("nada recomeça", listOf("começou", "parou"), seen.toList())
        assertEquals(EnergyOutcome.Done(7), lab.controller.heavy("outra") { 7 })
    }

    @Test fun `erro e cancelamento de fora nao viram interrupcao por bateria`() = scenario { lab ->
        val failure = runCatching { lab.controller.heavy<Unit>("falha") { throw IllegalArgumentException("erro próprio") } }.exceptionOrNull()
        assertTrue("$failure", failure is IllegalArgumentException)
        var outcome: Any? = null
        val job = launch { outcome = lab.controller.heavy("cancelada") { awaitCancellation() } }
        lab.settle(); assertEquals(1, lab.waits); job.cancelAndJoin(); lab.settle()
        assertNull(outcome)
        assertEquals(emptyList<String>(), lab.controller.critical.running())
        lab.advance(5 * MINUTE); assertEquals("a leitura periódica para", 0, lab.waits)
    }

    @Test fun `bloco que ignora o cancelamento com outro erro ainda conta como interrupcao`() = scenario { lab ->
        val result = async { lab.controller.heavy<Unit>("motor") { try { awaitCancellation() } catch (e: Exception) { throw IllegalStateException("sessão fechada") } } }
        lab.settle(); lab.percent(3)
        assertEquals(EnergyOutcome.Interrupted, result.await())
    }

    @Test fun `quem observa pode chamar o controlador por dentro sem travar`() = scenario { lab ->
        val host = lab.controller.guard(FakeHost()); var calls = 0
        val watcher = launch(kotlinx.coroutines.Dispatchers.Unconfined) { lab.controller.state.collect { calls++; if (calls < 50) { lab.controller.refresh(); host.admit(ask()).let { a -> (a as? AutoCloseable)?.close() }; lab.controller.guard(host) } } }
        lab.percent(3); lab.percent(50); lab.advance(5 * MINUTE)
        assertTrue(calls > 1); assertNotNull(lab.snapshot.sample)
        assertEquals(EnergyLevel.NORMAL, lab.level)
        watcher.cancelAndJoin()
    }
}
