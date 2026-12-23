package com.elonext.poco.neural

import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.backend.Calibration
import com.elonext.poco.neural.backend.CalibrationStore
import com.elonext.poco.neural.contracts.ElementType
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.InferenceRequest
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.Precision
import com.elonext.poco.neural.contracts.ReferenceCase
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.contracts.Tensor
import com.elonext.poco.neural.hardware.NeuralHardware
import com.elonext.poco.neural.model.ModelValidator
import com.elonext.poco.neural.model.ReferenceSets
import com.elonext.poco.neural.reference.ReferenceCpuBackend
import com.elonext.poco.neural.store.BundledModelRepository
import com.elonext.poco.neural.tensor.toFloats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Integração com os modelos reais de models/, do arquivo ao resultado. */
class NeuralEngineTest {
    private val folder = File(System.getProperty("poco.models.dir"))
    private val repository = BundledModelRepository { File(folder, it).inputStream() }
    private val host = FakeHost()
    private val engines = mutableListOf<NeuralEngine>()
    private val id = "digits-cnn-int8"

    @After fun close() = engines.forEach { it.close() }

    private fun engine(vararg backends: InferenceBackend, hardware: NeuralHardware = STRONG, config: NeuralConfig = NeuralConfig(), store: CalibrationStore = CalibrationStore.None, environment: String = "teste") =
        NeuralEngine(NeuralPlatform(host, { hardware }), repository, backends.toList(), config, environment, store).also { engines += it }

    private fun loaded(model: String) = repository.manifests().first { it.id == model }.let { m ->
        val bytes = repository.model(m); val graph = ModelValidator.validate(m, bytes)
        LoadedModel(m, bytes, graph, ReferenceSets.parse(repository.references(m), graph))
    }
    private val model = loaded(id)
    private fun inputs(case: ReferenceCase = model.references.first(), m: LoadedModel = model) = m.graph.inputSpecs.mapIndexed { i, s -> Tensor(s, case.inputs[i]) }
    private fun request(m: String? = id, task: String? = null, timeoutMs: Long? = null, case: ReferenceCase = model.references.first(), priority: WorkPriority = WorkPriority.USER_VISIBLE) =
        InferenceRequest(inputs(case), m, task, priority, timeoutMs)
    private fun ok(r: NeuralResult) = r as? NeuralResult.Success ?: throw AssertionError((r as NeuralResult.Failure).error.toString())
    private fun failed(r: NeuralResult) = (r as NeuralResult.Failure).error.code
    private fun argmax(t: Tensor) = t.toFloats().let { f -> f.indices.maxBy { f[it] } }

    /** Executa de verdade pela CPU de referência, fingindo ser outro hardware, com falhas programáveis. */
    private class Shadow(override val backend: Backend, override val name: String, private val bias: Float = 0f, @Volatile var before: (InferenceSession) -> Unit = {}) : InferenceBackend {
        private val real = ReferenceCpuBackend()
        var opened = 0
        override fun availability() = real.availability()
        override fun unsupported(graph: com.elonext.poco.neural.contracts.ModelGraph) = real.unsupported(graph)
        override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
            opened++
            val inner = real.open(model, options)
            return object : InferenceSession by inner {
                @Volatile var cancelled = false
                override fun cancel(): Boolean { cancelled = true; return inner.cancel() }
                override fun run(inputs: List<Tensor>, outputs: List<Tensor>) {
                    before(this)
                    inner.run(inputs, outputs)
                    if (bias != 0f) for (i in 0 until outputs[0].data.capacity()) outputs[0].data.put(i, (outputs[0].data.get(i) + bias).toInt().toByte())
                }
            }
        }
    }

    @Test fun `modelo real do arquivo ao resultado, so com CPU de referencia`() = runBlocking<Unit> {
        val e = engine()
        assertEquals(0, e.diagnostics().loadedModels.size)
        for (case in model.references) {
            val r = ok(e.run(request(case = case)))
            val expected = Tensor(model.graph.outputSpecs[0], case.outputs[0])
            assertEquals(argmax(expected), argmax(r.outputs[0]))
            assertEquals(setOf(Backend.CPU_BASIC), r.report.placement?.effective); assertEquals(true, r.report.placement?.asRequested)
        }
        val d = e.diagnostics()
        assertEquals(model.references.size.toLong(), d.executions); assertEquals(1, d.sessions.opened); assertEquals(setOf(id), d.loadedModels)
        assertEquals(model.references.size.toLong(), d.effective[Backend.CPU_BASIC])
    }

    @Test fun `toda variante real executa pela tarefa e o roteador usa a menor suficiente`() = runBlocking<Unit> {
        val e = engine()
        for (m in e.models()) { val l = loaded(m.id); assertEquals(m.precision, ok(e.run(InferenceRequest(inputs(l.references[0], l), m.id))).report.precision) }
        val small = com.elonext.poco.neural.routing.Router.chooseModel(e.models(), "digit-classification", e.budget()).manifest
        val l = loaded(small.id)
        val r = ok(e.run(InferenceRequest(inputs(l.references[0], l), task = "digit-classification")))
        assertEquals(small.id, r.report.modelId); assertTrue(r.report.routing.contains("menor"))
    }

    @Test fun `pedido por tarefa em ponto flutuante serve qualquer variante e volta em ponto flutuante`() = runBlocking<Unit> {
        val e = engine()
        val fp = loaded("digits-cnn-fp32")
        val chosen = com.elonext.poco.neural.routing.Router.chooseModel(e.models(), "digit-classification", e.budget()).manifest
        assertTrue(chosen.precision != Precision.FLOAT32)
        val official = loaded(chosen.id)
        val spec = official.graph.inputSpecs[0]
        var compared = 0
        for (case in fp.references) {
            val floats = inputs(case, fp)
            val r = ok(e.run(InferenceRequest(floats, task = "digit-classification")))
            assertEquals(chosen.id, r.report.modelId); assertEquals(ElementType.FLOAT32, r.outputs[0].spec.type)
            // Onde a mesma imagem está no gabarito da variante, vale o resultado do interpretador oficial.
            val same = official.references.firstOrNull { c -> Tensor(spec, c.inputs[0]).toFloats().zip(floats[0].toFloats()).all { (a, b) -> kotlin.math.abs(a - b) < 0.01f } } ?: continue
            assertArrayEquals(Tensor(official.graph.outputSpecs[0], same.outputs[0]).toFloats(), r.outputs[0].toFloats(), official.manifest.tolerance.maxAbsoluteError)
            compared++
        }
        assertTrue("$compared casos comparados", compared >= 10)
        // Por id, o chamador conhece o modelo: a conversão silenciosa esconderia um engano.
        assertEquals(NeuralErrorCode.INPUT_INVALID, failed(e.run(InferenceRequest(inputs(fp.references[0], fp), id))))
    }

    @Test fun `prazo curto do chamador nao suspende um motor saudavel`() = runBlocking<Unit> {
        val slow = Shadow(Backend.CPU_OPTIMIZED, "cpu") { Thread.sleep(20) }
        val e = engine(slow); repeat(12) { ok(e.run(request())) }
        repeat(5) { e.run(request(timeoutMs = 10)) }
        assertEquals("cpu", ok(e.run(request())).report.attempts.single().engine)
    }

    @Test fun `falha volta para o proximo motor, uma tentativa por pedido, e o repetido e suspenso`() = runBlocking<Unit> {
        val bad = Shadow(Backend.CPU_OPTIMIZED, "ruim") { error("driver") }
        val e = engine(bad)
        repeat(2) {
            val r = ok(e.run(request()))
            assertEquals(listOf("ruim", "referencia-kotlin"), r.report.attempts.map { it.engine }); assertTrue(r.report.recovered)
            assertEquals(NeuralErrorCode.BACKEND_FAILED, r.report.attempts[0].error!!.code)
        }
        val r = ok(e.run(request()))
        assertEquals(listOf("referencia-kotlin"), r.report.attempts.map { it.engine })
        assertEquals(NeuralErrorCode.BACKEND_SUSPENDED, r.report.skipped.first { it.engine == "ruim" }.error!!.code)
        assertEquals(2, bad.opened)
        val s = e.registry.status().first { it.engine == "ruim" }
        assertEquals(2, s.failures); assertEquals("OPEN", s.state); assertTrue(s.measuredEnergyMwhPer1000.isEmpty())
    }

    @Test fun `resultado fora da tolerancia recusa o motor para o modelo e registra`() = runBlocking<Unit> {
        val saved = mutableListOf<Calibration>()
        val store = object : CalibrationStore { override fun load() = saved.toList(); override fun save(calibrations: List<Calibration>) { saved.clear(); saved += calibrations } }
        val e = engine(Shadow(Backend.CPU_OPTIMIZED, "impreciso", bias = 60f), store = store)
        assertEquals(NeuralErrorCode.PRECISION_REJECTED, ok(e.run(request())).report.attempts[0].error!!.code)
        assertEquals(NeuralErrorCode.PRECISION_REJECTED, ok(e.run(request())).report.skipped.first { it.engine == "impreciso" }.error!!.code)
        // O registro vale para o mesmo ambiente e é ignorado em outro.
        val same = Shadow(Backend.CPU_OPTIMIZED, "impreciso", bias = 60f)
        ok(engine(same, store = store).run(request())); assertEquals(0, same.opened)
        val other = Shadow(Backend.CPU_OPTIMIZED, "impreciso", bias = 60f)
        ok(engine(other, store = store, environment = "outro").run(request())); assertEquals(1, other.opened)
    }

    @Test fun `acelerador so entra depois da calibracao e so quando e mais rapido`() = runBlocking<Unit> {
        val gpu = Shadow(Backend.GPU, "gpu")
        val cpu = Shadow(Backend.CPU_OPTIMIZED, "cpu") { Thread.sleep(8) }
        val e = engine(gpu, cpu)
        assertEquals("cpu", ok(e.run(request())).report.attempts.single().engine); assertEquals(0, gpu.opened)
        val done = e.calibrate(id)
        assertEquals(setOf("gpu", "cpu", "referencia-kotlin"), done.map { it.engine }.toSet()); assertTrue(done.all { it.precision.accepted && it.medianNs!! > 0 })
        val r = ok(e.run(request()))
        assertEquals("gpu", r.report.attempts.single().engine); assertTrue(host.requests.last().heavy)
        // Sem vaga para trabalho custoso a mesma inferência segue na CPU.
        host.change(policy(heavy = 0)); assertEquals("cpu", ok(e.run(request())).report.attempts.single().engine)
        val slow = engine(Shadow(Backend.GPU, "gpu") { Thread.sleep(8) }, Shadow(Backend.CPU_OPTIMIZED, "cpu")).also { host.change(policy()); it.calibrate(id) }
        assertEquals("cpu", ok(slow.run(request())).report.attempts.single().engine)
    }

    @Test fun `medicao passa pela admissao, devolve a vaga e registra o consumo medido`() = runBlocking<Unit> {
        val cpu = Shadow(Backend.CPU_OPTIMIZED, "cpu"); val e = engine(cpu); var mwh = 0.0
        val context = com.elonext.poco.core.benchmark.MeasurementContext(com.elonext.poco.core.benchmark.MeasurementEnvironment.HOST_JVM, "teste", "", "1")
        val bench = com.elonext.poco.neural.benchmark.NeuralBenchmark(context, energy = { mwh.also { mwh += 2.0 } }, warmup = 4, iterations = 5)
        host.requests.clear()
        val m = e.measure(id, "cpu", bench)
        assertEquals("neural:$id", host.requests.single().id); assertTrue(m.energyMwhPer1000!! > 0)
        assertEquals(mapOf(id to m.energyMwhPer1000), e.registry.status().first { it.engine == "cpu" }.measuredEnergyMwhPer1000)
        host.change(policy(concurrency = 1, heavy = 1)); val held = host.admit(com.elonext.poco.core.policy.WorkRequest("outro", WorkPriority.CRITICAL, 1)) as com.elonext.poco.core.policy.Admission.Granted
        val before = cpu.opened
        val refused = runCatching { e.measure(id, "cpu", bench) }.exceptionOrNull() as com.elonext.poco.neural.contracts.NeuralException
        assertEquals(NeuralErrorCode.ADMISSION_REFUSED, refused.error.code); assertEquals(before, cpu.opened)
        held.close(); e.measure(id, "cpu", bench)
    }

    @Test fun `buffers da conversao voltam para a reserva e a pressao de memoria os devolve`() = runBlocking<Unit> {
        val only = object : com.elonext.poco.neural.store.ModelRepository by repository { override fun manifests() = listOf(model.manifest.copy(baseline = null)) }
        val e = NeuralEngine(NeuralPlatform(host, { STRONG }), only, emptyList()).also { engines += it }; val spec = model.graph.inputSpecs[0]
        assertEquals(ElementType.INT8, spec.type)
        val real = Tensor(spec, model.references[0].inputs[0]).toFloats()
        val given = com.elonext.poco.neural.tensor.TensorManager(0).acquire(spec.copy(type = ElementType.FLOAT32, quantization = null)).also { t -> real.forEachIndexed { i, v -> t.data.order(java.nio.ByteOrder.LITTLE_ENDIAN).putFloat(i * 4, v) } }
        repeat(3) { ok(e.run(InferenceRequest(listOf(given), task = model.manifest.task))) }
        assertEquals(0, e.tensors.inUseBytes)
        assertEquals((spec.bytes + model.graph.outputSpecs[0].bytes).toLong(), e.tensors.pooledBytes)
        e.trim(); assertEquals(0, e.tensors.pooledBytes)
    }

    @Test fun `referencia reprovada na validacao continua atendendo e avisa`() = runBlocking<Unit> {
        val e = engine(Shadow(Backend.CPU_BASIC, "referencia", bias = 60f)); assertFalse("fora da tolerância" in ok(e.run(request())).report.routing)
        assertFalse(e.calibrate(id).single().precision.accepted)
        assertTrue("fora da tolerância" in ok(e.run(request())).report.routing)
    }

    @Test fun `execucao parcial aparece como hibrida e a volta para a CPU como recuperacao`() = runBlocking<Unit> {
        val parts = com.elonext.poco.neural.contracts.Placement(Backend.GPU, emptySet(), com.elonext.poco.neural.contracts.PlacementEvidence.NONE, cpuShare = true)
        assertTrue(parts.hybrid); assertFalse(parts.asRequested); assertFalse(parts.proven)
        val e = engine(Shadow(Backend.CPU_OPTIMIZED, "cpu") { error("falha") })
        assertTrue(ok(e.run(request())).report.recovered); assertEquals(1, e.diagnostics().recoveries); assertEquals(0, e.diagnostics().hybrid)
        val log = com.elonext.poco.neural.diagnostics.ExecutionLog()
        val report = e.diagnostics().recent.last().report!!
        log.add(com.elonext.poco.neural.diagnostics.ExecutionRecord(0, report.copy(placement = parts), null))
        log.read { _, counts, effective -> assertEquals(1, counts[4]); assertTrue(effective.isEmpty()) }
    }

    @Test fun `calibracao reprova o que falha sem derrubar as demais`() = runBlocking<Unit> {
        val e = engine(Shadow(Backend.GPU, "gpu") { error("shader") }, Shadow(Backend.CPU_OPTIMIZED, "cpu"))
        val done = e.calibrate(id).associateBy { it.engine }
        assertFalse(done.getValue("gpu").precision.accepted); assertTrue(done.getValue("cpu").precision.accepted)
        assertEquals(setOf(id), e.registry.status().first { it.engine == "gpu" }.rejectedModels)
        assertTrue(e.calibrate("inexistente").isEmpty())
    }

    @Test fun `motor travado nao consome o prazo inteiro e o proximo responde`() = runBlocking<Unit> {
        val stuck = Shadow(Backend.CPU_OPTIMIZED, "travado") { Thread.sleep(3_000) }
        val e = engine(stuck, config = NeuralConfig(cancelGraceMs = 50))
        val r = ok(e.run(request(timeoutMs = 600)))
        assertEquals(listOf(NeuralErrorCode.TIMEOUT, null), r.report.attempts.map { it.error?.code }); assertTrue(r.report.totalNs < 600_000_000)
        await("identificado") { e.diagnostics().scheduler.unresponsive == 1 }
    }

    @Test fun `tempo esgotado e cancelamento recuperam a sessao`() = runBlocking<Unit>(Dispatchers.Default) {
        val slow = Shadow(Backend.CPU_BASIC, "lento")
        val e = engine(slow)
        slow.before = { Thread.sleep(150) }
        assertEquals(NeuralErrorCode.TIMEOUT, failed(e.run(request(timeoutMs = 40))))
        val job = launch { e.run(request()) }
        await("em execucao") { e.diagnostics().scheduler.running > 0 }
        job.cancelAndJoin()
        slow.before = {}
        ok(e.run(request()))
        await("nada sobrou") { e.diagnostics().let { it.scheduler.running == 0 && it.scheduler.unresponsive == 0 && it.sessions.busy == 0 && it.sessions.open == 1 } }
    }

    @Test fun `pedidos simultaneos nao misturam resultados e carregam uma vez`() = runBlocking<Unit>(Dispatchers.Default) {
        val e = engine(config = NeuralConfig(queueCapacity = 1_000)); host.change(policy(concurrency = 8, memoryMb = 2_000))
        val cases = model.references
        val results = (0 until 200).map { i -> async {
            var r = e.run(request(case = cases[i % cases.size]))
            while (r is NeuralResult.Failure && r.error.code == NeuralErrorCode.ADMISSION_REFUSED) { delay(1); r = e.run(request(case = cases[i % cases.size])) }
            i to ok(r)
        } }.awaitAll()
        val expected = cases.map { c -> ok(e.run(request(case = c))).outputs[0].toFloats() }
        for ((i, r) in results) assertArrayEquals(expected[i % cases.size], r.outputs[0].toFloats(), 0f)
        assertEquals(1, e.diagnostics().sessions.opened); assertEquals(0, e.diagnostics().sessions.busy)
    }

    @Test fun `erros previstos voltam tipados`() = runBlocking<Unit> {
        val e = engine()
        assertEquals(NeuralErrorCode.MODEL_NOT_FOUND, failed(e.run(request("nao-existe"))))
        assertEquals(NeuralErrorCode.INPUT_INVALID, failed(e.run(InferenceRequest(input(), id))))
        assertEquals(NeuralErrorCode.INPUT_INVALID, failed(e.run(InferenceRequest(emptyList(), id))))
        host.change(policy(priorities = setOf(WorkPriority.CRITICAL)))
        assertEquals(NeuralErrorCode.ADMISSION_REFUSED, failed(e.run(request()))); ok(e.run(request(priority = WorkPriority.CRITICAL)))
        val huge = object : com.elonext.poco.neural.store.ModelRepository by repository { override fun manifests() = repository.manifests().map { it.copy(memoryMb = 4_000) } }
        val tight = NeuralEngine(NeuralPlatform(host, { STRONG }), huge, emptyList()).also { engines += it }
        assertEquals(NeuralErrorCode.MODEL_OVER_BUDGET, failed(tight.run(request())))
        assertEquals(NeuralErrorCode.MODEL_OVER_BUDGET, failed(tight.run(request(null, "digit-classification"))))
        host.change(policy()); e.close(); e.close()
        assertEquals(NeuralErrorCode.ENGINE_CLOSED, failed(e.run(request()))); assertEquals(NeuralState.CLOSED, e.state.value)
        assertTrue(e.calibrate(id).isEmpty())
    }

    @Test fun `admissao e sempre devolvida`() = runBlocking<Unit> {
        host.change(policy(concurrency = 1, heavy = 1))
        val bad = Shadow(Backend.CPU_OPTIMIZED, "ruim") { error("x") }
        val e = engine(bad)
        repeat(10) { ok(e.run(request())); e.run(InferenceRequest(input(), id)) }
        ok(e.run(request()))
    }

    @Test fun `diagnostico nao contem entradas nem saidas, tem teto e pode ser apagado`() = runBlocking<Unit> {
        val e = engine(config = NeuralConfig(historySize = 3))
        repeat(5) { ok(e.run(request())) }
        val d = e.diagnostics(); val json = d.toJson()
        assertEquals(5, d.executions); assertEquals(3, d.recent.size); assertEquals("1.0.0", d.models[id])
        for (word in listOf("inputs", "outputs", "\"data\"", "serial", "imei", "commercialName", "modelCode")) assertFalse(word, json.contains(word, ignoreCase = true))
        e.clearDiagnostics(); assertEquals(0, e.diagnostics().executions); assertTrue(e.diagnostics().recent.isEmpty())
    }

    @Test fun `descarregar libera o modelo e o uso seguinte recarrega`() = runBlocking<Unit> {
        val e = engine(); ok(e.run(request())); e.unload(id)
        assertTrue(e.diagnostics().loadedModels.isEmpty()); assertEquals(0, e.diagnostics().sessions.open)
        assertFalse(ok(e.run(request())).report.sessionReused); assertTrue(ok(e.run(request())).report.sessionReused)
        e.trim(); assertEquals(0, e.diagnostics().sessions.open)
    }

    @Test fun `aparelho desconhecido usa so a CPU de referencia ou otimizada`() = runBlocking<Unit> {
        val gpu = Shadow(Backend.GPU, "gpu")
        val e = engine(gpu, hardware = NeuralHardware.UNKNOWN)
        e.calibrate(id); ok(e.run(request())); assertEquals(0, gpu.opened)
        assertEquals(Precision.INT8, ok(e.run(request())).report.precision)
    }
}
