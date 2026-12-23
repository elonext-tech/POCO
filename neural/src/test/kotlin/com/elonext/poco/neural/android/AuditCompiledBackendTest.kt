package com.elonext.poco.neural.android

import com.elonext.poco.core.contracts.CrashSentinel
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.contracts.Availability
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.GraphOperator
import com.elonext.poco.neural.contracts.GraphTensor
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.contracts.Tolerance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** Auditoria do motor comum a GPU e NPU, sem driver. */
class AuditCompiledBackendTest {
    private val spec = TensorSpec("x", ElementType.INT8, listOf(4))
    private val model = LoadedModel(
        ModelManifest("m", "1", "t", Precision.INT8, "tflite", "m.tflite", 4, "", "", "", "", "", memoryMb = 1, tolerance = Tolerance(0f, 0f, 1f)),
        ByteBuffer.allocateDirect(4),
        ModelGraph(3, listOf(GraphTensor(spec, null), GraphTensor(spec, null)), listOf(GraphOperator("ADD", 1, listOf(0), listOf(1))), listOf(0), listOf(1)), emptyList(),
    )
    private fun tensor() = listOf(Tensor(spec, ByteBuffer.allocateDirect(4)))

    private class Counting : CrashSentinel {
        var guards = 0
        override fun crashedBefore(key: String) = false
        override fun <T> guard(key: String, block: () -> T): T { guards++; return block() }
    }

    private class Handle(override val nonCpuFullyAccelerated: Boolean) : CompiledHandle {
        override fun run(input: ByteBuffer, output: ByteBuffer) { output.put(input) }
        override fun close() = Unit
    }

    /** Cada proteção grava e sincroniza um arquivo; repetir isso a cada inferência custa disco e bateria. */
    @Test fun partialAccelerationDoesNotWriteTheMarkerOnEveryInference() {
        val sentinel = Counting()
        val session = CompiledBackend(Backend.GPU, "gpu", sentinel, { Availability(true, "") }) { Handle(false) }.open(model, SessionOptions())
        repeat(20) { session.run(tensor(), tensor()) }
        assertEquals("abertura e primeira execucao", 2, sentinel.guards)
    }

    @Test fun manifestDeclaresNoPermissionNorComponent() {
        val text = java.io.File("src/main/AndroidManifest.xml").readText()
        for (word in listOf("uses-permission", "<service", "<receiver", "<provider", "<activity", "<application")) assertTrue(word, word !in text)
    }

    /** Sem runtime no computador, a abertura sempre falha; o que se confere é quantas vezes o log foi procurado. */
    @Test fun silentLogIsAbandonedOnlyAfterEightOpeningsInARow() {
        val calls = java.util.concurrent.atomic.AtomicInteger(); var answer: XnnpackDelegation? = null
        val backend = LiteRtCpuBackend(true, NativeLibraries { "/lib/$it" }, DelegateObserver { calls.incrementAndGet(); answer })
        fun open() = calls.get().let { before -> runCatching { backend.open(model, SessionOptions()) }; calls.get() - before }
        repeat(7) { assertEquals(2, open()) }
        answer = XnnpackDelegation(9, 9); assertEquals(1, open())
        answer = null; repeat(8) { assertEquals("abertura $it depois de uma prova", 2, open()) }
        repeat(3) { assertEquals(0, open()) }
    }

    @Test fun concurrentSilentOpeningsNeverSearchWithoutLimit() {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val backend = LiteRtCpuBackend(true, NativeLibraries { "/lib/$it" }, DelegateObserver { calls.incrementAndGet(); Thread.sleep(1); null })
        (1..4).map { kotlin.concurrent.thread { repeat(20) { runCatching { backend.open(model, SessionOptions()) } } } }.forEach { it.join() }
        // Oito aberturas mais as que já estavam em curso nas outras três threads.
        assertTrue("${calls.get()} leituras", calls.get() in 16..22)
    }
}
