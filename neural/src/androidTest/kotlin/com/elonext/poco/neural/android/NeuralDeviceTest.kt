package com.elonext.poco.neural.android

import android.os.Build
import android.os.Bundle
import android.system.Os
import android.system.OsConstants
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.engine.PocoEngineFactory
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.GraphOperator
import com.elonext.poco.neural.contracts.GraphTensor
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.ModelGraph
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.PlacementEvidence
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.ReferenceCase
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.contracts.TensorSpec
import com.elonext.poco.neural.contracts.Tolerance
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.tensorflow.lite.DataType
import org.tensorflow.lite.Interpreter
import org.tensorflow.lite.executionPlanLength
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

/** Executa os modelos reais de models/ no Android. Emulador não é aparelho POCO, e nenhum tempo é afirmado aqui. */
@RunWith(AndroidJUnit4::class)
class NeuralDeviceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Before fun cleanState() {
        context.noBackupFilesDir.listFiles()?.filter { it.name.startsWith("poco-") }?.forEach { it.delete() }
    }

    /** Vai para a saída bruta do instrumento, que é a evidência arquivada. */
    private fun report(text: String) = instrumentation.sendStatus(2, Bundle().apply { putString("neural", text) })

    private class Quant(val scale: Float, val zero: Int)
    private class Case(val model: LoadedModel, val quant: Quant)

    private fun asset(name: String): ByteBuffer = instrumentation.context.assets.open(name).use { it.readBytes() }
        .let { ByteBuffer.allocateDirect(it.size).order(ByteOrder.LITTLE_ENDIAN).put(it).apply { flip() } }

    private fun spec(t: org.tensorflow.lite.Tensor) = TensorSpec(
        t.name(), when (t.dataType()) { DataType.FLOAT32 -> ElementType.FLOAT32; DataType.INT8 -> ElementType.INT8; else -> error("tipo ${t.dataType()}") }, t.shape().toList(),
    )

    /** Todos os modelos do catálogo; a falta de qualquer arquivo reprova. */
    private fun models(): List<Case> {
        val list = JSONObject(Charsets.UTF_8.decode(asset("catalog.json")).toString()).getJSONArray("models")
        assertTrue("catálogo vazio", list.length() > 0)
        return List(list.length()) { index ->
            val m = list.getJSONObject(index)
            val bytes = asset(m.getString("file"))
            val (input, output, quant) = Interpreter(bytes.view()).use { i ->
                val q = i.getOutputTensor(0).quantizationParams()
                Triple(spec(i.getInputTensor(0)), spec(i.getOutputTensor(0)), Quant(q.scale, q.zeroPoint))
            }
            val ref = asset(m.getString("references"))
            assertEquals("NEREF1", String(ByteArray(8).also { ref.get(it) }, Charsets.US_ASCII).trimEnd('\u0000'))
            val (cases, ins, outs) = List(3) { ref.getInt() }
            val sizes = List(ins + outs) { ref.getInt() }
            assertEquals(listOf(1, 1, input.bytes, output.bytes), listOf(ins, outs) + sizes)
            fun take(n: Int) = ByteBuffer.allocateDirect(n).order(ByteOrder.LITTLE_ENDIAN).also { b -> repeat(n) { i -> b.put(i, ref.get()) } }
            val references = List(cases) { ReferenceCase(listOf(take(sizes[0])), listOf(take(sizes[1]))) }
            assertTrue(cases > 0 && !ref.hasRemaining())
            val t = m.getJSONObject("tolerance")
            Case(
                LoadedModel(
                    ModelManifest(
                        m.getString("id"), m.getString("version"), m.getString("task"), Precision.valueOf(m.getString("precision")), "tflite", m.getString("file"),
                        m.getLong("sizeBytes"), m.getString("sha256"), m.getString("references"), m.getString("referencesSha256"), m.getString("license"), m.getString("source"),
                        memoryMb = m.getInt("memoryMb"),
                        tolerance = Tolerance(t.getDouble("maxAbsoluteError").toFloat(), t.getDouble("maxMeanError").toFloat(), t.getDouble("minAgreement").toFloat()),
                    ),
                    bytes, ModelGraph(3, listOf(GraphTensor(input, null), GraphTensor(output, null)), listOf(GraphOperator("SUBGRAFO", 1, listOf(0), listOf(1))), listOf(0), listOf(1)), references,
                ),
                quant,
            )
        }
    }

    private fun real(case: Case, b: ByteBuffer): FloatArray {
        val spec = case.model.graph.outputSpecs.single()
        return FloatArray(spec.elements) { if (spec.type == ElementType.FLOAT32) b.getFloat(it * 4) else (b.get(it) - case.quant.zero) * case.quant.scale }
    }

    private class Comparison(val max: Float, val mean: Float, val agreement: Float) {
        fun within(t: Tolerance) = max <= t.maxAbsoluteError && mean <= t.maxMeanError && agreement >= t.minAgreement
        override fun toString() = "erro máx %.3g, médio %.3g, concordância %.3f".format(max, mean, agreement)
    }

    private fun output(case: Case) = Tensor(case.model.graph.outputSpecs.single(), ByteBuffer.allocateDirect(case.model.graph.outputSpecs.single().bytes))
    private fun input(case: Case, ref: ReferenceCase) = Tensor(case.model.graph.inputSpecs.single(), ref.inputs.single())

    private fun compare(case: Case, session: InferenceSession): Comparison {
        var max = 0f; var sum = 0.0; var count = 0; var same = 0
        for (ref in case.model.references) {
            val out = output(case)
            session.run(listOf(input(case, ref)), listOf(out))
            val got = real(case, out.data); val want = real(case, ref.outputs.single())
            for (i in want.indices) { val e = abs(got[i] - want[i]); assertFalse("NaN", e.isNaN()); max = maxOf(max, e); sum += e; count++ }
            if (got.indices.maxByOrNull { got[it] } == want.indices.maxByOrNull { want[it] }) same++
        }
        return Comparison(max, (sum / count).toFloat(), same.toFloat() / case.model.references.size)
    }

    private fun verifyCpu(useXnnpack: Boolean) = models().forEach { case ->
        val id = case.model.manifest.id
        var proven = false
        var openings = 0
        // O sistema pode descartar a linha do log. O contrato é: sem ela, sem prova; e ela precisa aparecer para cada modelo.
        while (!proven && openings < MAX_OPENINGS) {
            openings++
            val backend = LiteRtCpuBackend(useXnnpack)
            backend.open(case.model, SessionOptions(threads = 1)).use { session ->
                val result = compare(case, session)
                report("$id ${backend.name} abertura $openings: $result; ${session.placement.evidence} ${session.placement.effective}; ${session.placement.detail}")
                assertTrue("$id: $result", result.within(case.model.manifest.tolerance))
                assertProvenOrNotClaimed(session)
                proven = session.placement.proven
            }
        }
        assertTrue("$id sem prova em $openings aberturas", proven)
    }

    private fun assertProvenOrNotClaimed(session: InferenceSession) {
        val p = session.placement
        assertEquals(if (p.proven) PlacementEvidence.RUNTIME_REPORT else PlacementEvidence.NONE, p.evidence)
        assertEquals(if (p.proven) setOf(Backend.CPU_OPTIMIZED) else emptySet<Backend>(), p.effective)
        assertNull(p.operators)
    }

    @Test fun environmentIsIdentified() = report(
        "API ${Build.VERSION.SDK_INT}, página ${Os.sysconf(OsConstants._SC_PAGESIZE)}, ABI ${Build.SUPPORTED_ABIS.joinToString()}, ${Build.FINGERPRINT}",
    )

    @Test fun xnnpackRunsEveryRealModelWithProofOfDelegation() {
        assertTrue(LiteRtCpuBackend().availability().available)
        verifyCpu(useXnnpack = true)
    }

    /** Reabrir o mesmo modelo é o pior caso da deduplicação do logd. A taxa é medida e registrada como limitação, não exigida. */
    @Test fun reopeningNeverClaimsWithoutProofAndRateIsReported() {
        val case = models().first()
        val nodes = mutableSetOf<String>()
        val proven = (1..10).count {
            LiteRtCpuBackend().open(case.model, SessionOptions()).use { session ->
                assertProvenOrNotClaimed(session)
                if (session.placement.proven) nodes += session.placement.detail
                session.placement.proven
            }
        }
        report("prova obtida em $proven de 10 aberturas: $nodes")
        assertEquals("a mesma abertura tem de dar sempre a mesma delegação", 1, nodes.size)
    }

    /** Confere a premissa da prova pelo plano: sem delegado ele tem um nó por operador, e só o XNNPACK o encurta. */
    @Test fun executionPlanShrinksOnlyWithXnnpack() = models().forEach { case ->
        fun plan(xnnpack: Boolean) = Interpreter(case.model.bytes.view(), Interpreter.Options().setUseXNNPACK(xnnpack)).use { it.allocateTensors(); it.executionPlanLength() }
        val operators = case.model.graph.operators.size
        val without = plan(false); val with = plan(true)
        report("${case.model.manifest.id}: $operators operadores; plano sem XNNPACK $without, com XNNPACK $with")
        assertEquals(operators, without); assertTrue(with <= operators)
    }

    @Test fun builtinKernelsRunEveryRealModelWithoutDelegate() {
        verifyCpu(useXnnpack = false)
        val model = models().first().model.bytes
        fun observe(xnnpack: Boolean) = DelegateLog.observe { Interpreter(model.view(), Interpreter.Options().setUseXNNPACK(xnnpack)).use { it.allocateTensors() } }
        // O controle mostra que o canal funciona; sem ele, a ausência de delegação não significaria nada.
        repeat(5) {
            val without = observe(false); val control = observe(true)
            report("sem XNNPACK: $without; controle com XNNPACK: $control")
            assertNull(without)
            if (control != null) return
        }
        throw AssertionError("o log não pôde ser observado")
    }

    @Test fun cancelledRunThrowsCancellationAndSessionStaysUsable() {
        val case = models().first()
        LiteRtCpuBackend(useXnnpack = false).open(case.model, SessionOptions()).use { session ->
            val stop = AtomicBoolean()
            val canceller = thread { while (!stop.get()) session.cancel() }
            var cancelled = false
            val deadline = System.nanoTime() + 30_000_000_000
            try {
                while (!cancelled && System.nanoTime() < deadline) {
                    try { session.run(listOf(input(case, case.model.references.first())), listOf(output(case))) } catch (_: CancellationException) { cancelled = true }
                }
            } finally { stop.set(true); canceller.join() }
            assertTrue("nenhuma execução foi cancelada", cancelled)
            assertTrue(compare(case, session).within(case.model.manifest.tolerance))
        }
    }

    /** Aprova só a segurança: a GPU é comprovada pelo runtime ou não é declarada, e a CPU continua atendendo. */
    @Test fun gpuIsProvenOrNotClaimedAndCpuStillWorks() {
        val gpu = LiteRtGpuBackend(context)
        assertTrue(gpu.availability().reason, gpu.availability().available)
        for (case in models()) {
            val id = case.model.manifest.id
            val text = try {
                gpu.open(case.model, SessionOptions()).use { session ->
                    val result = compare(case, session)
                    assertEquals(session.placement.proven, session.placement.effective == setOf(Backend.GPU))
                    "GPU executou: $result, dentro da tolerância=${result.within(case.model.manifest.tolerance)}; ${session.placement}"
                }
            } catch (e: NeuralException) {
                "GPU recusou: ${e.message}"
            }
            report("$id $text")
        }
        assertTrue("marcador deixado para trás", gpu.availability().available)
        verifyCpu(useXnnpack = true)
        assertEquals("temporários apagados", 0, context.cacheDir.listFiles().orEmpty().count { it.name.startsWith("poco-neural-") })
    }

    @Test fun npuIsUnavailableHereWithSeparateReasons() {
        val engine = PocoEngineFactory.create(context)
        runBlocking { engine.initialize() }
        for (npu in listOf(QualcommBackend(context, engine), MediaTekBackend(context, engine))) {
            val a = npu.availability()
            report("${npu.name}: $a")
            assertFalse(a.available)
            assertTrue(a.reason, "Hardware:" in a.reason && "Runtime:" in a.reason)
        }
    }

    @Test fun kernelChoiceFollowsTheDiagnosis() {
        val engine = PocoEngineFactory.create(context)
        runBlocking { engine.initialize() }
        assertEquals("sem diagnóstico não há prova", "basic", NativeDotKernel.select(context, engine).name)
        runBlocking { engine.diagnose(userAuthorized = true) }
        val choice = NativeDotKernel.select(context, engine)
        report("rotina ${choice.name}: ${choice.reason}")
        val arm = engine.snapshot.value!!.hardware.cpu.activeKernel != "basic"
        assertEquals(arm && engine.capabilities.value.verified("runtime.cpu-optimized.dot-i8"), choice.name != "basic")
        val a = ByteArray(300) { (it * 7).toByte() }; val b = ByteArray(300) { (it * 13 - 128).toByte() }
        for (n in listOf(0, 1, 15, 16, 17, 64, 255)) assertEquals("n=$n", BasicDotKernel.dot(a, 3, b, 41, n), choice.kernel.dot(a, 3, b, 41, n))
    }

    @Test fun probesMeasureMemoryAndRefuseBatteryOnEmulator() {
        val engine = PocoEngineFactory.create(context)
        val snapshot = runBlocking { engine.initialize() }
        val probes = AndroidProbes(context)
        val peak = probes.peakResidentKb(); val now = probes.residentKb()
        report("RSS $now KB, pico $peak KB, PSS ${probes.pssKb()} KB, energia ${probes.batteryEnergyNwh(snapshot)}, ambiente ${probes.environment(snapshot).environment}")
        assertTrue(peak!! >= now!!)
        assertNotNull(probes.pssKb())
        if (probes.environment(snapshot).environment == MeasurementEnvironment.EMULATOR) {
            assertNull(probes.batteryEnergyNwh(snapshot)); assertNull(probes.batteryChargeUah(snapshot))
        }
    }

    @Test fun packageHasOneRuntimeAndNoDuplicateLibraries() {
        val abi = Build.SUPPORTED_ABIS.first()
        val libraries = java.util.zip.ZipFile(context.applicationInfo.sourceDir).use { zip ->
            zip.entries().asSequence().map { it.name }.filter { it.startsWith("lib/$abi/") }.map { it.substringAfterLast('/') }.sorted().toList()
        }
        report("bibliotecas $abi: $libraries")
        // O acelerador de GPU está aqui só porque o teste o declara; o XNNPACK vive dentro de libLiteRt.so.
        assertEquals(listOf("libLiteRt.so", "libLiteRtClGlAccelerator.so", "liblitert_jni.so", "libpoco_engine.so"), libraries)
    }

    private companion object { const val MAX_OPENINGS = 5 }
}
