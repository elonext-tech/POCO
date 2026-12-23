package com.elonext.poco.neural.android

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elonext.poco.core.capabilities.Capability
import com.elonext.poco.core.capabilities.CapabilityCategory
import com.elonext.poco.core.capabilities.CapabilitySnapshot
import com.elonext.poco.core.contracts.Confidence
import com.elonext.poco.core.contracts.CrashSentinel
import com.elonext.poco.core.contracts.FactState
import com.elonext.poco.core.contracts.SocVendor
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.core.runtime.BasicCpuRuntime
import com.elonext.poco.core.runtime.Operation
import com.elonext.poco.core.runtime.RuntimeProvider
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.neural.contracts.Availability
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.GraphOperator
import com.elonext.poco.neural.contracts.GraphTensor
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.PlacementEvidence
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.contracts.Tolerance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.nio.ByteBuffer

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34])
class NeuralAndroidTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<android.app.Application>()

    private val spec = TensorSpec("x", ElementType.INT8, listOf(4))
    private fun model(inputs: Int = 1, operator: String = "ADD") = LoadedModel(
        ModelManifest("m", "1", "t", Precision.INT8, "tflite", "m.tflite", 4, "", "", "", "", "", memoryMb = 1, tolerance = Tolerance(0f, 0f, 1f)),
        ByteBuffer.allocateDirect(4),
        ModelGraph(3, List(inputs + 1) { GraphTensor(spec, null) }, listOf(GraphOperator(operator, 1, listOf(0), listOf(inputs))), List(inputs) { it }, listOf(inputs)),
        emptyList(),
    )
    private fun tensor() = Tensor(spec, ByteBuffer.allocateDirect(4))

    private class Handle(override val nonCpuFullyAccelerated: Boolean, val onRun: () -> Unit = {}) : CompiledHandle {
        var closed = false
        override fun run(input: ByteBuffer, output: ByteBuffer) { onRun(); output.put(input) }
        override fun close() { closed = true }
    }

    private fun compiled(backend: Backend, sentinel: CrashSentinel = CrashSentinel.None, available: Boolean = true, opener: (ByteBuffer) -> CompiledHandle) =
        CompiledBackend(backend, "teste", sentinel, { Availability(available, "motivo") }, opener)

    // --- disponibilidade sem as bibliotecas ---

    @Test fun withoutLibrariesEveryBackendIsUnavailableWithReasonAndNeverThrows() {
        val engine = PocoEngineFactory.create(context)
        val backends: List<InferenceBackend> = listOf(LiteRtCpuBackend(), LiteRtCpuBackend(false), LiteRtGpuBackend(context), QualcommBackend(context, engine), MediaTekBackend(context, engine))
        for (b in backends) {
            val a = b.availability()
            assertFalse(b.name, a.available)
            assertTrue(b.name, a.reason.isNotBlank())
            val e = assertThrows(NeuralException::class.java) { b.open(model(), SessionOptions()) }
            assertEquals(b.name, NeuralErrorCode.BACKEND_UNAVAILABLE, e.error.code)
        }
        assertEquals(backends.size - 1, backends.map { it.backend }.toSet().size)
    }

    @Test fun hardwarePictureComesFromTheRealPocoEngineSnapshot() {
        val engine = PocoEngineFactory.create(context)
        val platform = com.elonext.poco.neural.NeuralPlatform.of(engine)
        assertNull(platform.hardware().androidApi)
        val snapshot = kotlinx.coroutines.runBlocking { engine.initialize() }
        val hw = platform.hardware()
        assertEquals(snapshot.hardware.cpu.arch, hw.arch); assertEquals(android.os.Build.VERSION.SDK_INT, hw.androidApi)
        assertEquals(snapshot.hardware.cpu.coresOnline.value ?: snapshot.hardware.cpu.coresConfigured.value, hw.cores)
        assertEquals(snapshot.hardware.memory.physicalBytes.value?.div(1L shl 20), hw.physicalMemoryMb)
        assertEquals(snapshot.hardware.gpu.driver.value, hw.gpuDriver); assertEquals(snapshot.hardware.gpu.openGlEs.stage, hw.openGlEs); assertEquals(snapshot.hardware.gpu.vulkan.stage, hw.vulkan)
        assertEquals(snapshot.hardware.soc.vendor.value, hw.socVendor); assertEquals(snapshot.hardware.neural.status, hw.neuralStatus)
        assertEquals(snapshot.hardware.cpu.features.keys.filter(snapshot.hardware.cpu::has).toSet(), hw.cpuFeatures)
    }

    @Test fun gpuNamesTheMissingModule() {
        assertTrue("litert-gpu" in gpuAvailability { if ("ClGl" in it) null else "/lib/$it" }.reason)
        assertTrue(gpuAvailability { "/lib/$it" }.available)
    }

    @Test fun npuSeparatesHardwareFromRuntime() {
        val all = NativeLibraries { "/data/app/lib/lib$it.so" }
        for (vendor in NpuVendor.entries) {
            val good = NpuHardware(34, true, vendor.soc)
            assertTrue(npuAvailability(vendor, good, all).available)
            assertTrue(npuAvailability(vendor, NpuHardware(34, true, null), all).available)

            val onlyRuntime = npuAvailability(vendor, NpuHardware(34, false, null), all).reason
            assertTrue(onlyRuntime, "Hardware:" in onlyRuntime && "Runtime:" !in onlyRuntime)
            val onlyHardware = npuAvailability(vendor, good) { if (it in vendor.libraries) null else "/lib/$it" }.reason
            assertTrue(onlyHardware, "Runtime:" in onlyHardware && "Hardware:" !in onlyHardware && vendor.libraries.values.all { it in onlyHardware })
            val neither = npuAvailability(vendor, NpuHardware(34, false, SocVendor.OTHER)) { null }.reason
            assertTrue(neither, "Hardware:" in neither && "Runtime:" in neither)

            assertTrue("useLegacyPackaging" in npuAvailability(vendor, good) { "/data/app/base.apk!/lib/arm64-v8a/lib$it.so" }.reason)
            assertTrue("Android 12" in npuAvailability(vendor, NpuHardware(30, false, vendor.soc), all).reason)
            // As duas fontes discordam: prevalece a recusa.
            assertFalse(npuAvailability(vendor, NpuHardware(34, true, SocVendor.OTHER), all).available)
        }
    }

    @Test fun detectionFailureBecomesUnavailable() {
        val b = CompiledBackend(Backend.GPU, "g", CrashSentinel.None, { throw IllegalStateException("x") }) { Handle(true) }
        assertFalse(b.availability().available)
        val linkage = CompiledBackend(Backend.GPU, "g", CrashSentinel.None, { throw UnsatisfiedLinkError("x") }) { Handle(true) }
        assertFalse(linkage.availability().available)
    }

    // --- prova de execução ---

    @Test fun acceleratorIsClaimedOnlyWhenTheRuntimeConfirmsIt() {
        for (backend in listOf(Backend.GPU, Backend.NPU_QUALCOMM, Backend.NPU_MEDIATEK)) for (confirmed in listOf(true, false)) {
            val session = compiled(backend) { Handle(confirmed) }.open(model(), SessionOptions())
            assertFalse("antes de executar", session.placement.proven)
            session.run(listOf(tensor()), listOf(tensor()))
            assertEquals(if (confirmed) setOf(backend) else emptySet<Backend>(), session.placement.effective)
            assertEquals(if (confirmed) PlacementEvidence.RUNTIME_REPORT else PlacementEvidence.NONE, session.placement.evidence)
            assertEquals(backend, session.placement.requested)
            assertNull(session.placement.operators)
            assertFalse(session.cancel())
        }
    }

    @Test fun failedRunProvesNothing() {
        val session = compiled(Backend.GPU) { Handle(true) { throw IllegalStateException("driver") } }.open(model(), SessionOptions())
        assertThrows(IllegalStateException::class.java) { session.run(listOf(tensor()), listOf(tensor())) }
        assertFalse(session.placement.proven)
    }

    @Test fun linkageErrorIsTypedAndMultipleInputsAreRefused() {
        val broken = compiled(Backend.GPU) { throw UnsatisfiedLinkError("sem driver") }
        assertEquals(NeuralErrorCode.BACKEND_FAILED, assertThrows(NeuralException::class.java) { broken.open(model(), SessionOptions()) }.error.code)
        assertThrows(NeuralException::class.java) { compiled(Backend.GPU) { Handle(true) }.open(model(inputs = 2), SessionOptions()) }
        assertEquals(setOf("CUSTOM"), broken.unsupported(model(operator = "CUSTOM").graph))
        assertEquals(emptySet<String>(), broken.unsupported(model().graph))
    }

    @Test fun callerBufferPositionIsPreserved() {
        val session = compiled(Backend.GPU) { Handle(true) }.open(model(), SessionOptions())
        val (i, o) = tensor() to tensor()
        i.data.put(2, 7).position(3)
        session.run(listOf(i), listOf(o))
        assertEquals(3, i.data.position()); assertEquals(0, o.data.position()); assertEquals(7, o.data.get(2).toInt())
    }

    @Test fun xnnpackWithoutRuntimeReportIsNotClaimed() {
        assertEquals(PlacementEvidence.NONE, cpuPlacement(true, null).evidence)
        assertTrue(cpuPlacement(true, XnnpackDelegation(7, 9)).asRequested)
        assertTrue("7 de 9" in cpuPlacement(true, XnnpackDelegation(7, 9)).detail)
        assertTrue("sem delegado" in cpuPlacement(false, null).detail)
    }

    @Test fun delegationIsReadOnlyFromOwnProcessThreadAndInterval() {
        val report = "Replacing 8 out of 9 node(s) with delegate (TfLiteXNNPackDelegate) node, yielding 1 partitions for subgraph 0 (main)."
        fun parse(pid: Int = 100, tid: Int = 5, time: String = "1798021004.319", text: String = report) = XnnpackDelegation.parse(
            DelegateLog.messages(listOf("--------- beginning of main", "  $time   $pid   $tid I tflite  : $text"), 100, 5, 1798021004319..1798021004320),
        )
        assertEquals(XnnpackDelegation(8, 9), parse())
        assertNull(parse(pid = 101))
        assertNull(parse(tid = 6))
        assertNull(parse(time = "1798021004.318"))
        assertNull(parse(time = "1798021004.321"))
        assertNull(parse(text = report.replace("8 out", "0 out")))
        assertNull(parse(text = report.replace("TfLiteXNNPackDelegate", "OutroDelegate")))
        assertNull(parse(text = "Created TensorFlow Lite XNNPACK delegate for CPU."))
    }

    @Test fun interruptedLogReadKeepsWhatWasAlreadyWritten() {
        val started = System.nanoTime()
        val lines = DelegateLog.read(listOf("sh", "-c", "echo prova; exec sleep 20")) { System.nanoTime() - started > 1_000_000_000 }
        assertTrue("prova" in lines)
        assertTrue(System.nanoTime() - started < 10_000_000_000)
    }

    @Test fun logReadStartsAtTheOpening() {
        val command = DelegateLog.command(1798021004009)
        assertEquals("1798021004.009", command[command.indexOf("-T") + 1])
        assertFalse("-T" in DelegateLog.command(null))
    }

    @Test fun proofSearchResumesAfterLoadAndIsBounded() {
        var calls = 0; var found = 0
        val late = PendingProof({ if (++calls < 7) null else XnnpackDelegation(8, 9) }) { found++ }
        val results = (1..100).mapNotNull { late.find { false } }
        assertEquals(listOf(XnnpackDelegation(8, 9)), results)
        assertEquals(7, calls); assertEquals(1, found)
        calls = 0
        val never = PendingProof({ calls++; null }) { found++ }
        repeat(2_000) { assertNull(never.find { true }) }
        assertEquals(9, calls); assertEquals(1, found)
    }

    @Test fun onlyAShorterPlanProvesDelegation() {
        assertNull(ReducedPlan.of(9, 9)); assertNull(ReducedPlan.of(1, 1)); assertNull(ReducedPlan.of(9, 10)); assertNull(ReducedPlan.of(9, 0))
        val placement = cpuPlacement(true, null, ReducedPlan.of(9, 2))
        assertEquals(PlacementEvidence.RUNTIME_REPORT, placement.evidence); assertTrue("2 nós para 9" in placement.detail)
        assertEquals(PlacementEvidence.NONE, cpuPlacement(true, null, ReducedPlan.of(9, 9)).evidence)
    }

    @Test fun logSearchHasATotalCeilingPerSession() {
        var now = 0L; var calls = 0
        val slow = PendingProof({ stop -> calls++; while (!stop()) now += 5_000_000; null }, ProofBudget(500_000_000) { now }) {}
        repeat(300) { run -> val until = now + 200_000_000; assertNull("$run", slow.find { now >= until }) }
        assertEquals(500_000_000L, now); assertEquals(3, calls)
    }

    @Test fun lateProofReenablesTheSearchOnOpening() {
        val silence = LogSilence()
        repeat(LogSilence.MAX_SILENT) { assertTrue(silence.shouldSearch()); silence.missed() }
        assertFalse(silence.shouldSearch())
        PendingProof({ XnnpackDelegation(8, 9) }, silence::found).find { false }
        assertTrue(silence.shouldSearch())
    }

    // --- queda do driver ---

    @Test fun markerExistsDuringAccessAndIsRemovedAfterwards() {
        val sentinel = NeuralCrashSentinel(folder.root, "build-1")
        val during = mutableListOf<Int>()
        val backend = compiled(Backend.GPU, sentinel) { during += folder.root.list()!!.size; Handle(true) { during += folder.root.list()!!.size } }
        val session = backend.open(model(), SessionOptions())
        assertTrue(backend.availability().available)
        repeat(2) { session.run(listOf(tensor()), listOf(tensor())) }
        // Protegidos: abertura e primeira execução. A segunda já não grava em disco.
        assertEquals(listOf(1, 1, 0), during)
        assertEquals(0, folder.root.list()!!.size)
    }

    @Test fun crashDisablesOnlyThatBackendUntilTheSystemChanges() {
        val sentinel = NeuralCrashSentinel(folder.root, "build-1")
        var marker = ByteArray(0); var name = ""
        sentinel.guard("gpu") { folder.root.listFiles()!!.single().let { marker = it.readBytes(); name = it.name }; assertFalse(sentinel.crashedBefore("gpu")) }
        folder.newFile(name).writeBytes(marker) // o processo caiu: ninguém apagou o marcador

        val gpu = compiled(Backend.GPU, NeuralCrashSentinel(folder.root, "build-1")) { error("o driver não pode ser acionado") }
        assertFalse(gpu.availability().available)
        assertEquals(NeuralErrorCode.BACKEND_UNAVAILABLE, assertThrows(NeuralException::class.java) { gpu.open(model(), SessionOptions()) }.error.code)
        assertTrue(compiled(Backend.NPU_QUALCOMM, sentinel) { Handle(true) }.availability().available)
        assertFalse(NeuralCrashSentinel(folder.root, "build-2").crashedBefore("gpu"))
    }

    @Test fun ordinaryFailureIsNotACrashAndUnwritableMarkerBlocksTheDriver() {
        val sentinel = NeuralCrashSentinel(folder.root, "b")
        assertThrows(IllegalStateException::class.java) { sentinel.guard("gpu") { error("falha comum") } }
        assertFalse(sentinel.crashedBefore("gpu"))
        var ran = false
        assertThrows(java.io.IOException::class.java) { NeuralCrashSentinel(folder.root.resolve("inexistente"), "b").guard("gpu") { ran = true } }
        assertFalse(ran)
    }

    // --- rotina ARM ---

    @Test fun nativeKernelRequiresVerifiedCapability() {
        val native = object : RuntimeProvider {
            override val backend = Backend.CPU_OPTIMIZED
            override fun supports(operation: Operation) = true
            override fun dotI8(a: ByteArray, b: ByteArray) = BasicCpuRuntime.dotI8(a, b)
        }
        val runtimes = listOf(BasicCpuRuntime, native)
        val unverified = NativeDotKernel.select(runtimes, CapabilitySnapshot(), "neon")
        assertEquals("basic", unverified.name)
        assertTrue(unverified.reason, "não comprovada" in unverified.reason)
        assertEquals("basic", NativeDotKernel.select(listOf(BasicCpuRuntime), verified(), "neon").name)
        assertEquals("sem rotina ARM não há por que passar pelo JNI", "basic", NativeDotKernel.select(runtimes, verified(), "basic").name)
        val chosen = NativeDotKernel.select(runtimes, verified(), "dotprod")
        assertEquals("poco-native-dotprod", chosen.name)
        val a = ByteArray(40) { (it * 7 - 90).toByte() }; val b = ByteArray(50) { (it * 11 - 60).toByte() }
        for ((ao, bo, n) in listOf(Triple(0, 0, 40), Triple(3, 9, 31), Triple(5, 0, 0), Triple(39, 49, 1))) {
            assertEquals(BasicDotKernel.dot(a, ao, b, bo, n), chosen.kernel.dot(a, ao, b, bo, n))
        }
    }

    private fun verified() = CapabilitySnapshot(items = mapOf("runtime.cpu-optimized.dot-i8" to VERIFIED))

    // --- leituras ---

    @Test fun statusFieldsAreParsedOrAbsent() {
        val status = "Name:\tx\nVmHWM:\t  2048 kB\nVmRSS:\t 1024 kB".lines()
        assertEquals(2048L, parseStatus(status.asSequence(), "VmHWM"))
        assertNull(parseStatus(status.asSequence(), "VmSwap"))
        assertNull(parseStatus(sequenceOf("VmRSS:\t0 kB"), "VmRSS"))
    }

    private companion object {
        val VERIFIED = Capability(
            "runtime.cpu-optimized.dot-i8", "dot", CapabilityCategory.RUNTIME, FactState.VERIFIED, "teste", Confidence.HIGH, "comparada com a rotina básica",
        )
    }
}
