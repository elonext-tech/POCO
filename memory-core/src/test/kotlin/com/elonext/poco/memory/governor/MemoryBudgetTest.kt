package com.elonext.poco.memory.governor

import com.elonext.poco.memory.MB
import com.elonext.poco.memory.PHYSICAL_MB
import com.elonext.poco.memory.PROFILE
import com.elonext.poco.memory.THRESHOLD_MB
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.MemorySample
import com.elonext.poco.memory.contracts.TaskClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryBudgetTest {
    private fun sample(availableMb: Long, atMs: Long = 0) = MemorySample(atMs * 1_000_000, PHYSICAL_MB * MB, availableMb * MB, THRESHOLD_MB * MB, false, false)

    @Test
    fun `orcamento encolhe com nivel, modo, recuperacao e teto, nunca cresce`() {
        fun budget(level: MemoryLevel = MemoryLevel.NORMAL, mode: ForegroundMode = ForegroundMode.NORMAL, recovery: Int = 100, ceiling: Long? = null) =
            MemoryBudget.limits(PROFILE, level, sample(5_000), 1_000 * MB, 0, ceiling, mode, recovery)
        val full = budget()
        MemoryLevel.entries.sortedBy { it.severity }.zipWithNext { a, b -> assertTrue("$b", budget(b).budgetBytes <= budget(a).budgetBytes && budget(b).tasks.all { it in budget(a).tasks }) }
        ForegroundMode.entries.forEach { assertTrue("$it", budget(mode = it).budgetBytes <= full.budgetBytes && budget(mode = it).level == MemoryLevel.NORMAL) }
        assertTrue(budget(recovery = 40).budgetBytes < full.budgetBytes)
        assertEquals(7 * MB, budget(ceiling = 7 * MB).budgetBytes)
        assertEquals(full.budgetBytes, budget(ceiling = Long.MAX_VALUE).budgetBytes)
        val game = budget(mode = ForegroundMode.GAME)
        assertEquals(0, game.maxHeavy)
        assertTrue(TaskClass.LOCAL_COMMAND in game.tasks && TaskClass.VISION !in game.tasks)
    }

    @Test
    fun `RAM total alta com pouca memoria livre nao libera orcamento`() {
        val tight = MemoryBudget.limits(PROFILE, MemoryLevel.NORMAL, sample(1_050), 1_000 * MB)
        assertEquals(50 * MB, tight.budgetBytes)
        assertEquals(0L, MemoryBudget.limits(PROFILE, MemoryLevel.NORMAL, sample(900), 1_000 * MB).budgetBytes)
        assertEquals("o que já é da IA continua dela", 250 * MB, MemoryBudget.limits(PROFILE, MemoryLevel.NORMAL, sample(1_050), 1_000 * MB, heldBytes = 200 * MB).budgetBytes)
    }

    @Test
    fun `sem leitura vale o teto conservador e a memoria livre fica desconhecida`() {
        val blind = MemoryBudget.limits(PROFILE, MemoryLevel.UNKNOWN, null, 0)
        assertTrue(blind.budgetBytes in 1..32 * MB)
        assertEquals(null, blind.freeBytes)
        assertFalse(TaskClass.BACKGROUND in blind.tasks)
    }

    @Test
    fun `reserva parte do limite do Android e cresce com quedas, com teto`() {
        val reserve = SystemReserve(PROFILE, windowMs = 60_000)
        reserve.observe(sample(5_000, 0))
        val calm = reserve.bytes(sample(5_000))
        assertTrue(calm >= THRESHOLD_MB * MB)
        reserve.observe(sample(4_700, 1_000)); reserve.observe(sample(4_900, 2_000))
        assertEquals(300 * MB, reserve.largestDrop())
        assertEquals(calm + 300 * MB, reserve.bytes(sample(4_900)))
        reserve.observe(sample(1_000, 3_000))
        assertEquals("teto de 10%", calm + PHYSICAL_MB * MB / 100 * 10, reserve.bytes(sample(1_000)))
        reserve.observe(sample(1_000, 70_000))
        assertEquals("a queda sai da janela", calm, reserve.bytes(sample(1_000)))
        assertTrue(reserve.bytes(sample(1_000), ForegroundMode.GAME) > reserve.bytes(sample(1_000), ForegroundMode.CAMERA))
        assertEquals("sem dado, nada é inventado", 0L, reserve.bytes(null))
    }
}
