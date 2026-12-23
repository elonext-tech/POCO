package com.elonext.poco.memory.model

import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.MeasuredQuality
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.Tolerance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal const val MB = 1L shl 20

internal fun entry(
    id: String, estimated: Long = 10 * MB, peak: Long? = null, dependencies: List<String> = emptyList(), sha256: String = "a".repeat(64),
    precision: Precision = Precision.FLOAT32, quality: Float? = null, baseline: String? = null, backends: Set<Backend> = setOf(Backend.CPU_BASIC),
    samples: Int = 100, dataset: String = "d", metric: String = "top1",
) = ModelEntry(
    id, "1.0", "tflite", 1_000, sha256, estimated, peak, null, backends, dependencies, "t", precision,
    quality?.let { MeasuredQuality(metric, it, samples, dataset) }, baseline,
)

class ModelRegistryTest {
    private fun refusal(vararg entries: ModelEntry) = assertThrows(IllegalArgumentException::class.java) { ModelRegistry(entries.toList()) }.message!!

    @Test fun `id repetido hash malformado e dependencia ausente ou circular sao recusados com motivo`() {
        assertTrue("repetido" in refusal(entry("a"), entry("a")))
        assertTrue("SHA-256" in refusal(entry("a", sha256 = "A".repeat(64))))
        assertTrue("SHA-256" in refusal(entry("a", sha256 = "a".repeat(63))))
        assertTrue("ausente" in refusal(entry("a", dependencies = listOf("b"))))
        assertTrue("circular" in refusal(entry("a", dependencies = listOf("a"))))
        assertTrue("circular" in refusal(entry("a", dependencies = listOf("b")), entry("b", dependencies = listOf("c")), entry("c", dependencies = listOf("a"))))
        assertTrue("inválido" in refusal(entry("../a")))
        ModelRegistry(listOf(entry("a", dependencies = listOf("b", "c")), entry("b", dependencies = listOf("c")), entry("c")))
    }

    @Test fun `medicao ausente continua ausente e a medida guarda o maior pico`() {
        val registry = ModelRegistry(listOf(entry("a")))
        assertNull(registry.entry("a")!!.measuredPeakBytes)
        assertNull(registry.entry("a")!!.measuredLoadMs)
        assertEquals(10 * MB, registry.entry("a")!!.reserveBytes)
        registry.recordPeak("a", 30 * MB)
        registry.recordPeak("a", 20 * MB)
        registry.recordLoad("a", 7)
        assertEquals(30 * MB, registry.entry("a")!!.reserveBytes)
        assertEquals(7L, registry.entry("a")!!.measuredLoadMs)
        assertEquals(10 * MB, registry.entry("a")!!.estimatedBytes)
        assertThrows(IllegalArgumentException::class.java) { registry.recordPeak("x", 1) }
    }

    @Test fun `cadastro nasce dos manifestos do pilar 02`() {
        val m = ModelManifest(
            "m", "1.2", "digit", Precision.INT8, "tflite", "m.tflite", 123, "b".repeat(64), "m.ref", "c".repeat(64), "MIT", "teste",
            baseline = "f", memoryMb = 3, tolerance = Tolerance(0f, 0f, 1f),
        )
        val e = ModelRegistry.from(listOf(m), setOf(Backend.GPU)).entry("m")!!
        assertEquals(listOf("m", "1.2", "tflite", 123L, "b".repeat(64), 3 * MB, setOf(Backend.GPU), "digit", "f"),
            listOf(e.id, e.version, e.format, e.sizeBytes, e.sha256, e.estimatedBytes, e.backends, e.task, e.baseline))
        assertNull(e.measuredPeakBytes)
        assertNull(e.quality)
    }

    @Test fun `somente transicoes declaradas sao aceitas`() {
        for (from in ModelState.entries) for (to in ModelState.entries) {
            val registry = ModelRegistry(listOf(entry("a")))
            pathTo(from).forEach { registry.move("a", it) }
            assertEquals(from, registry.states()["a"])
            if (to in ModelRegistry.ALLOWED.getValue(from)) registry.move("a", to)
            else assertThrows("$from -> $to", IllegalStateException::class.java) { registry.move("a", to) }
        }
    }

    private fun pathTo(s: ModelState): List<ModelState> = when (s) {
        ModelState.UNLOADED -> emptyList()
        ModelState.QUEUED -> listOf(ModelState.QUEUED)
        ModelState.LOADING, ModelState.FAILED, ModelState.CANCELLED -> pathTo(ModelState.QUEUED) + s
        ModelState.READY -> pathTo(ModelState.LOADING) + s
        ModelState.IN_USE, ModelState.EVICTING -> pathTo(ModelState.READY) + s
    }
}
