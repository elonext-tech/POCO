package com.elonext.poco.neural.audit

import com.elonext.poco.core.benchmark.MeasurementContext
import com.elonext.poco.core.benchmark.MeasurementEnvironment
import com.elonext.poco.core.contracts.SystemState
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.FakeHost
import com.elonext.poco.neural.NeuralConfig
import com.elonext.poco.neural.NeuralEngine
import com.elonext.poco.neural.NeuralPlatform
import com.elonext.poco.neural.STRONG
import com.elonext.poco.neural.await
import com.elonext.poco.neural.benchmark.NeuralBenchmark
import com.elonext.poco.neural.budget.BudgetControls
import com.elonext.poco.neural.budget.ResourceBudget
import com.elonext.poco.neural.budget.accelerator
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.InferenceRequest
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralException
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.policy
import com.elonext.poco.neural.routing.EngineFacts
import com.elonext.poco.neural.routing.Router
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Segunda rodada: vagas, trabalho preso, medição, roteamento e diagnóstico depois das correções. */
class AuditEngineRound2Test {
    private val host = FakeHost()
    private val engines = mutableListOf<NeuralEngine>()
    private val gates = mutableListOf<CountDownLatch>()
    private val model = loaded("digits-mlp-fp32")
    private val other = loaded("digits-mlp-int8")
    private var mwh = 0.0

    @After fun close() { gates.forEach { it.countDown() }; engines.forEach { it.close() } }

    private fun gate() = CountDownLatch(1).also { gates += it }
    private fun engine(vararg b: InferenceBackend) =
        NeuralEngine(NeuralPlatform(host, { STRONG }), bundled(), b.toList(), NeuralConfig(cancelGraceMs = 50, queueCapacity = 200), "auditoria").also { engines += it }
    private fun benchmark(step: Double) = NeuralBenchmark(MeasurementContext(MeasurementEnvironment.HOST_JVM, "auditoria", "", "1"), energy = { mwh.also { mwh += step } }, warmup = 2, iterations = 5)
    private fun seatsFree(n: Int) = (1..n).map { host.admit(WorkRequest("x", WorkPriority.CRITICAL, 0)) }.let { all -> all.filterIsInstance<Admission.Granted>().also { g -> g.forEach { it.close() } }.size }

    /** Limite 1: a vaga continua ocupada enquanto o trabalho não para, e volta uma única vez quando ele para. */
    @Test(timeout = 20_000) fun `vaga presa volta quando o trabalho para e o engine se recupera`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 1, heavy = 1))
        val free = gate(); val cpu = Hooked(Backend.CPU_OPTIMIZED, "presa"); val e = engine(cpu, Hooked(Backend.CPU_BASIC, "basica"))
        assertEquals("presa", e.run(request(model)).engine())
        cpu.onRun = { free.await(10, TimeUnit.SECONDS) }
        assertEquals(NeuralErrorCode.TIMEOUT, e.run(request(model, timeoutMs = 300)).code())
        assertEquals("a vaga foi devolvida com o trabalho em curso", 0, seatsFree(1))
        val start = System.nanoTime(); val second = e.run(request(model, timeoutMs = 300))
        assertTrue("codigo ${second.code()}", second.code() in setOf(NeuralErrorCode.TIMEOUT, NeuralErrorCode.ADMISSION_REFUSED)); assertTrue((System.nanoTime() - start) / 1_000_000 < 1_500)
        cpu.onRun = {}; free.countDown(); await("vaga devolvida") { seatsFree(1) == 1 }
        assertTrue(e.run(request(model)) is NeuralResult.Success); await("vaga livre") { seatsFree(1) == 1 }
    }

    @Test(timeout = 20_000) fun `com duas vagas o motor preso nao impede a CPU de referencia`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 2, heavy = 1))
        val free = gate(); val cpu = Hooked(Backend.CPU_OPTIMIZED, "presa"); val e = engine(cpu, Hooked(Backend.CPU_BASIC, "basica"))
        assertEquals("presa", e.run(request(model)).engine())
        cpu.onRun = { free.await(10, TimeUnit.SECONDS) }
        assertEquals("basica", e.run(request(model, timeoutMs = 600)).engine())
        assertEquals(1, seatsFree(2)); free.countDown(); await("vagas devolvidas") { seatsFree(2) == 2 }
    }

    /** Motores que ignoram o cancelamento por tempos aleatórios, com prazos curtos e chamadores que desistem. */
    @Test(timeout = 30_000) fun `estresse com trabalho preso nunca passa do limite nem perde vaga`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 2, heavy = 1))
        val active = AtomicInteger(); val peak = AtomicInteger(); val slow = Random(5)
        fun busy(max: Int): () -> Unit = { peak.accumulateAndGet(active.incrementAndGet(), ::maxOf); try { Thread.sleep(synchronized(slow) { slow.nextInt(max) }.toLong()) } finally { active.decrementAndGet() } }
        val e = engine(Hooked(Backend.CPU_OPTIMIZED, "cpu", onRun = busy(25)), Hooked(Backend.CPU_BASIC, "basica", onRun = busy(5)))
        val ok = AtomicInteger(); val odd = CopyOnWriteArrayList<String>()
        (1..6).map { w -> launch {
            val r = Random(w)
            repeat(60) {
                val m = if (r.nextBoolean()) model else other
                val timeout = r.nextLong(5, 60)
                if (r.nextInt(5) == 0) { val j = launch { e.run(request(m, timeoutMs = timeout)) }; delay(r.nextLong(0, 10)); j.cancelAndJoin() } else when (val x = e.run(request(m, timeoutMs = timeout))) {
                    is NeuralResult.Success -> ok.incrementAndGet()
                    is NeuralResult.Failure -> if (x.error.code !in setOf(NeuralErrorCode.TIMEOUT, NeuralErrorCode.ADMISSION_REFUSED)) odd += x.error.toString()
                }
            }
        } }.forEach { it.join() }
        assertTrue("pico de $peak com limite de 2", peak.get() <= 2); assertTrue(odd.toSet().take(4).toString(), odd.isEmpty()); assertTrue("nenhum sucesso", ok.get() > 0)
        await("tudo devolvido") { e.diagnostics().let { it.scheduler.running == 0 && it.sessions.busy == 0 } && seatsFree(2) == 2 }
        assertEquals(0, e.tensors.inUseBytes)
    }

    /** O contrato de measure é NeuralException; quem chama só trata Exception. */
    @Test(timeout = 10_000) fun `measure so lanca erro tipado`() = runBlocking<Unit> {
        val broken = object : InferenceBackend by Hooked(Backend.CPU_OPTIMIZED, "cpu") { override fun open(model: LoadedModel, options: SessionOptions): InferenceSession = throw NoSuchMethodError("defeito") }
        val e = engine(broken); val wrong = mutableListOf<String>()
        for (name in listOf("inexistente", "cpu")) try { e.measure(model.manifest.id, name, benchmark(0.0)); wrong += "$name nao falhou" } catch (_: NeuralException) { } catch (x: Throwable) { wrong += "$name: ${x.javaClass.simpleName}" }
        assertEquals(emptyList<String>(), wrong)
    }

    /** O consumo de um modelo pequeno não diz nada sobre o de um grande no mesmo motor. */
    @Test(timeout = 10_000) fun `consumo medido em um modelo nao decide a rota de outro`() = runBlocking<Unit> {
        val e = engine(Hooked(Backend.CPU_OPTIMIZED, "cpu")); e.measure(other.manifest.id, "cpu", benchmark(7.0))
        assertEquals("consumo de ${other.manifest.id} atribuido a ${model.manifest.id}", null, e.registry.facts(model.manifest, model.graph).first { it.engine == "cpu" }.energyMwhPer1000)
    }

    /** Um acelerador lento por aquecimento sai da rota e deixa de ser medido; recalibrar é a única volta. */
    @Test(timeout = 20_000) fun `calibracao nova substitui as latencias antigas`() = runBlocking<Unit> {
        val gpu = Hooked(Backend.GPU, "gpu"); val basic = Hooked(Backend.CPU_BASIC, "basica", onRun = { Thread.sleep(4) }); val e = engine(gpu, basic)
        e.calibrate(model.manifest.id); assertEquals("gpu", e.run(request(model)).engine())
        gpu.onRun = { Thread.sleep(12) }; repeat(15) { e.run(request(model)) }
        assertEquals("basica", e.run(request(model)).engine())
        gpu.onRun = {}; e.calibrate(model.manifest.id)
        assertEquals("gpu", e.run(request(model)).engine())
    }

    /** Sem vaga custosa a GPU fica para depois, mas a CPU pode ser validada. */
    @Test(timeout = 10_000) fun `calibrar sem vaga custosa ainda valida a CPU`() = runBlocking<Unit> {
        host.change(policy(concurrency = 4, heavy = 1)); val e = engine(Hooked(Backend.GPU, "gpu"), Hooked(Backend.CPU_OPTIMIZED, "cpu"))
        val held = host.admit(WorkRequest("outro pilar", WorkPriority.USER_VISIBLE, 1, heavy = true)) as Admission.Granted
        val done = e.calibrate(model.manifest.id).map { it.engine }; held.close()
        assertTrue("calibrados: $done", "cpu" in done && "gpu" !in done)
    }

    @Test(timeout = 10_000) fun `nome recebido do chamador nao passa por tipo de falha`() = runBlocking<Unit> {
        val e = engine(); e.run(InferenceRequest(emptyList(), modelId = "nome_da_pessoa_Error"))
        assertFalse("nome_da_pessoa" in e.diagnostics().toJson())
    }

    /** Fatos sorteados: em qualquer estado, a referência é a última e um acelerador só passa à frente da CPU se for mais rápido. */
    @Test fun `ordem dos motores respeita as regras em qualquer combinacao`() {
        val r = Random(11); val limits = budget()
        fun ns() = if (r.nextInt(4) == 0) null else r.nextLong(1, 8)
        fun wh() = if (r.nextInt(4) == 0) null else r.nextDouble(1.0, 9.0)
        repeat(50_000) {
            val facts = listOf(Backend.CPU_BASIC, Backend.CPU_OPTIMIZED, Backend.GPU, Backend.NPU_QUALCOMM).filter { it == Backend.CPU_BASIC || r.nextInt(5) > 0 }
                .map { EngineFacts(it.name, it, accepted = if (it.accelerator) true else null, medianNs = ns(), energyMwhPer1000 = wh()) }.shuffled(r)
            val route = Router.order(facts, limits, SystemState(powerSave = r.nextBoolean()))
            val order = route.order; val cpu = order.indexOfFirst { it.backend == Backend.CPU_OPTIMIZED }
            assertEquals("$facts", Backend.CPU_BASIC, order.last().backend)
            assertEquals("$facts", facts.size, order.size + route.rejected.size)
            if (cpu >= 0) order.take(cpu).forEach { a -> assertTrue("$facts -> $order", a.medianNs != null && order[cpu].medianNs != null && a.medianNs < order[cpu].medianNs!!) }
        }
    }

    private fun budget() = ResourceBudget.derive(policy(), STRONG, SystemState(), null, BudgetControls())
}
