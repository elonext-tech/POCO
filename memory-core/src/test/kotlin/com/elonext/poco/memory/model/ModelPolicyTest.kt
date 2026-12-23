package com.elonext.poco.memory.model

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.memory.contracts.MemoryLevel
import com.elonext.poco.memory.contracts.TaskClass
import com.elonext.poco.neural.contracts.Precision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPolicyTest {
    private val base = IdleModel("m", 10 * MB, 10_000, TaskClass.CONVERSATION, 1.0, 100)
    private fun first(a: IdleModel, b: IdleModel, level: MemoryLevel = MemoryLevel.NORMAL) = ModelUnloader.order(listOf(a, b), level).first()
        .also { assertEquals("a ordem de entrada não importa", it, ModelUnloader.order(listOf(b, a), level).first()) }

    @Test fun `cada fator da escolha pesa sozinho`() {
        val other = base.copy(id = "z")
        for (level in listOf(MemoryLevel.NORMAL, MemoryLevel.CRITICAL)) {
            assertEquals("z", first(base, other.copy(priority = TaskClass.BACKGROUND), level))
            assertEquals("z", first(base, other.copy(idleMs = 20_000), level))
            assertEquals("z", first(base, other.copy(demand = 0.5), level))
            assertEquals("z", first(base, other.copy(reloadMs = 50), level))
            assertEquals("empate resolvido pelo id", "m", first(base, other, level))
        }
    }

    @Test fun `pressao poe a prioridade antes de tudo e prefere soltar os maiores`() {
        val voice = base.copy(id = "voz", priority = TaskClass.VOICE, demand = 0.0, idleMs = 500_000, reloadMs = 0)
        val busy = base.copy(id = "conversa", demand = 50.0, reloadMs = 9_000)
        assertEquals("voz", first(voice, busy))
        assertEquals("conversa", first(voice, busy, MemoryLevel.ELEVATED))
        val big = base.copy(id = "z-grande", bytes = 500 * MB)
        assertEquals("m", first(base, big))
        assertEquals("z-grande", first(base, big, MemoryLevel.ELEVATED))
    }

    @Test fun `prazo vencido e nivel critico`() {
        val young = base.copy(id = "novo", idleMs = 1)
        assertEquals(listOf("m"), ModelUnloader.expired(listOf(young, base), 10_000, MemoryLevel.NORMAL))
        assertEquals(emptyList<String>(), ModelUnloader.expired(listOf(young, base), 10_001, MemoryLevel.ELEVATED))
        assertEquals(setOf("m", "novo"), ModelUnloader.expired(listOf(young, base), 10_001, MemoryLevel.CRITICAL).toSet())
        assertEquals(1.0, ModelUnloader.decay(2.0, ModelUnloader.DEMAND_HALF_LIFE_MS), 1e-9)
    }

    private val origin = entry("f", estimated = 40 * MB, quality = 0.95f)
    private val int8 = entry("q", estimated = 10 * MB, precision = Precision.INT8, quality = 0.94f, baseline = "f")
    private val cpu = setOf(Backend.CPU_BASIC)
    private fun chosen(vararg c: ModelEntry, budget: Long = 100 * MB, latency: Map<String, Long> = emptyMap(), drop: Float = 0.02f) =
        (VariantSelector.select(c.toList(), budget, cpu, drop, latency) as? VariantChoice.Chosen)?.entry?.id

    @Test fun `variante cabe no orcamento e tem backend`() {
        assertEquals("q", chosen(origin, int8))
        assertEquals("q", chosen(origin, int8, budget = 10 * MB))
        assertEquals(null, chosen(origin, int8, budget = 10 * MB - 1))
        assertEquals("o pico medido manda", null, chosen(origin, int8.copy(measuredPeakBytes = 11 * MB), budget = 10 * MB))
        assertEquals("f", chosen(origin, int8.copy(backends = setOf(Backend.GPU))))
        assertTrue(VariantSelector.select(emptyList(), 1, cpu, 0f).reasons.isNotEmpty())
    }

    @Test fun `variante sem medicao comparavel ou com perda acima do limite nunca e escolhida`() {
        assertEquals("f", chosen(origin, int8, drop = 0.005f))
        val bad = listOf(
            int8.copy(quality = null), entry("q", precision = Precision.INT8, quality = 0.94f, baseline = null),
            entry("q", precision = Precision.INT8, quality = 0.94f, baseline = "f", samples = 99),
            entry("q", precision = Precision.INT8, quality = 0.94f, baseline = "f", dataset = "outro"),
            entry("q", precision = Precision.INT8, quality = 0.94f, baseline = "f", metric = "f1"),
            entry("q", precision = Precision.INT8, quality = Float.NaN, baseline = "f"),
        )
        bad.forEach { assertEquals(it.toString(), "f", chosen(origin, it)) }
        assertEquals("origem fora da lista", null, chosen(int8))
        assertEquals("origem sem medição", "f", chosen(origin.copy(quality = null), int8))
    }

    @Test fun `latencia so pesa quando todas foram medidas e a falta e informada`() {
        assertEquals("f", chosen(origin, int8, latency = mapOf("f" to 5, "q" to 9)))
        assertEquals("q", chosen(origin, int8, latency = mapOf("f" to 5)))
        val reasons = VariantSelector.select(listOf(origin, int8), 100 * MB, cpu, 0.02f, mapOf("f" to 5)).reasons
        assertTrue(reasons.toString(), reasons.any { "latência não medida" in it && "q" in it })
    }
}
