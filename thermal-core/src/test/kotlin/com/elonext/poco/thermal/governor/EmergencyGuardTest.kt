package com.elonext.poco.thermal.governor

import com.elonext.poco.neural.budget.NeuralProfile
import com.elonext.poco.thermal.contracts.ThermalRisk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmergencyGuardTest {
    private var level = ThermalRisk.NORMAL
    private val profile = ThermalProfile.of(NeuralProfile.F)
    private val guard = EmergencyGuard { profile.limits(level) }
    private val cancelled = mutableListOf<String>()
    private fun change(risk: ThermalRisk) { level = risk; guard.onLevel(risk) }

    @Test fun `cancela uma vez por tarefa`() {
        guard.register("a") { cancelled += "a" }
        change(ThermalRisk.ELEVATED)
        assertTrue(cancelled.isEmpty())
        change(ThermalRisk.CRITICAL)
        change(ThermalRisk.EMERGENCY)
        change(ThermalRisk.NORMAL)
        change(ThermalRisk.CRITICAL)
        assertEquals(listOf("a"), cancelled)
    }

    @Test fun `erro em um cancelamento nao impede os demais`() {
        guard.register("a") { error("falhou") }
        guard.register("b") { cancelled += "b" }
        change(ThermalRisk.CRITICAL)
        assertEquals(listOf("b"), cancelled)
        assertEquals(listOf("a", "b"), guard.stuck())
    }

    @Test fun `tarefa conta ate fechar`() {
        val task = guard.register("a") { }!!
        assertEquals(listOf("a"), guard.running())
        assertTrue(guard.stuck().isEmpty())
        change(ThermalRisk.CRITICAL)
        assertEquals(listOf("a"), guard.running())
        assertEquals(listOf("a"), guard.stuck())
        task.close()
        task.close()
        assertTrue(guard.running().isEmpty() && guard.stuck().isEmpty())
    }

    @Test fun `recusa nova tarefa pesada durante a condicao`() {
        change(ThermalRisk.CRITICAL)
        assertNull(guard.register("a") { })
        change(ThermalRisk.ELEVATED)
        assertNotNull(guard.register("a") { })
    }

    @Test fun `nivel que sobe durante o registro tambem recusa`() {
        lateinit var racing: EmergencyGuard
        racing = EmergencyGuard { racing.onLevel(ThermalRisk.CRITICAL); profile.limits(ThermalRisk.NORMAL) }
        assertNull(racing.register("a") { })
    }

    @Test fun `cancelamento pode fechar o proprio registro e consultar o guarda`() {
        var task: AutoCloseable? = null
        task = guard.register("a") { guard.running(); task?.close() }
        change(ThermalRisk.CRITICAL)
        assertTrue(guard.running().isEmpty())
    }
}
