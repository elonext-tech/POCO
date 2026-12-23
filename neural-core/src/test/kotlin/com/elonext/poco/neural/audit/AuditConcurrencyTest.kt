package com.elonext.poco.neural.audit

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
import com.elonext.poco.neural.backend.Calibration
import com.elonext.poco.neural.backend.CalibrationStore
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.ModelManifest
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.policy
import com.elonext.poco.neural.scheduling.InferenceScheduler
import com.elonext.poco.neural.store.ModelRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

/** Corridas entre fila, sessão, cancelamento, fechamento e política. */
class AuditConcurrencyTest {
    private val host = FakeHost()
    private val engines = mutableListOf<NeuralEngine>()
    private val gates = mutableListOf<CountDownLatch>()
    private val model = loaded("digits-mlp-fp32")
    private val other = loaded("digits-mlp-int8")

    @After fun close() { gates.forEach { it.countDown() }; engines.forEach { it.close() } }

    private fun gate() = CountDownLatch(1).also { gates += it }
    private fun CountDownLatch.pass() { await(8, TimeUnit.SECONDS) }
    private fun engine(vararg b: InferenceBackend, config: NeuralConfig = NeuralConfig(cancelGraceMs = 50), store: CalibrationStore = CalibrationStore.None, repository: ModelRepository = bundled()) =
        NeuralEngine(NeuralPlatform(host, { STRONG }), repository, b.toList(), config, "auditoria", store).also { engines += it }

    // --- agendador ---

    /**
     * Com uma thread ociosa, dois pedidos seguidos precisam rodar juntos: há vaga para três. O segundo pedido pode chegar
     * antes de a thread avisada acordar; nessa janela ele não pode ficar preso atrás do primeiro.
     */
    @Test(timeout = 20_000) fun `pedidos em rajada usam a concorrencia permitida mesmo com uma thread ociosa`() {
        var alone = 0; val rounds = 200
        repeat(rounds) {
            // Um agendador novo por rodada: a corrida só existe com exatamente uma thread criada.
            InferenceScheduler(maxThreads = 3).use { s ->
                runBlocking { s.submit(WorkPriority.USER_VISIBLE, 1_000) { } }
                await("uma thread ociosa") { s.stats.let { it.running == 0 && it.threads == 1 } }
                Thread.sleep(1)
                val meet = CyclicBarrier(2); val start = CyclicBarrier(2); val met = AtomicInteger()
                (1..2).map { thread { start.await(); runBlocking { s.submit(WorkPriority.USER_VISIBLE, 2_000) { if (runCatching { meet.await(60, TimeUnit.MILLISECONDS) }.isSuccess) met.incrementAndGet() } } } }.forEach { it.join() }
                if (met.get() != 2) alone++
            }
        }
        assertEquals("de $rounds rodadas, em quantas um pedido esperou o outro terminar", 0, alone)
    }

    @Test(timeout = 20_000) fun `estresse de envio, prazo, cancelamento e fechamento nao perde pedido nem thread`() = runBlocking(Dispatchers.Default) {
        repeat(8) { round ->
            val r = Random(round); val peak = AtomicInteger(); val running = AtomicInteger(); val answered = AtomicInteger()
            val s = InferenceScheduler(maxThreads = 3, queueCapacity = 16, graceMs = 500)
            val jobs = (1..120).map { i ->
                val wait = r.nextLong(1, 40); val cancelAt = if (r.nextInt(4) == 0) r.nextLong(0, 10) else null; val busy = r.nextLong(0, 4)
                launch {
                    val job = launch {
                        runCatching { s.submit(WorkPriority.entries[i % 4], wait) { t ->
                            peak.accumulateAndGet(running.incrementAndGet(), ::maxOf)
                            try { val end = System.nanoTime() + busy * 1_000_000; while (System.nanoTime() < end) { t.throwIfCancelled(); Thread.sleep(0, 200_000) } } finally { running.decrementAndGet() }
                        } }
                    }
                    if (cancelAt != null) { delay(cancelAt); job.cancelAndJoin() } else job.join()
                    answered.incrementAndGet()
                }
            }
            if (round % 2 == 0) { delay(15); s.close() }
            jobs.forEach { it.join() }; s.close()
            assertEquals(120, answered.get()); assertTrue("pico ${peak.get()}", peak.get() <= 3)
            await("tudo parado") { s.stats.let { it.running == 0 && it.queued == 0 && it.threads == 0 && it.unresponsive == 0 } }
        }
    }

    // --- cancelamento ---

    /** O cancelamento de um pedido que acabou de terminar não pode atingir o pedido seguinte na mesma sessão. */
    @Test(timeout = 15_000) fun `cancelamento atrasado nao interrompe o pedido de outro chamador`() = runBlocking<Unit>(Dispatchers.Default) {
        val cpu = Hooked(Backend.CPU_BASIC, "cpu"); val e = engine(cpu)
        assertNull(e.run(request(other)).code())
        val finishing = CountDownLatch(1); val requested = CountDownLatch(1); val secondRunning = gate(); val delivered = gate()
        cpu.onPlacement = { cpu.onPlacement = {}; finishing.countDown(); requested.pass() }
        // O cancelamento foi pedido, mas a thread dele só chega à sessão depois.
        cpu.onCancel = { requested.countDown(); secondRunning.pass() }
        val first = launch { e.run(request(other)) }
        finishing.pass()
        val cancelling = launch { first.cancelAndJoin(); delivered.countDown() }
        await("primeiro devolveu a sessao") { requested.count == 0L && e.diagnostics().sessions.busy == 0 }
        cpu.onDot = { cpu.onDot = {}; secondRunning.countDown(); delivered.pass() }
        val second = e.run(request(other))
        cancelling.join()
        assertNull("segundo pedido: ${(second as? NeuralResult.Failure)?.error}", second.code())
    }

    @Test(timeout = 20_000) fun `estresse do engine com cancelamento, descarga e pressao de memoria`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 8, memoryMb = 1_000))
        val e = engine(config = NeuralConfig(queueCapacity = 1_000)); val stop = AtomicBoolean()
        val expected = model.references.indices.map { c -> (e.run(request(model, c)) as NeuralResult.Success).bytes() }
        val noise = launch { val r = Random(3); while (!stop.get()) { when (r.nextInt(3)) { 0 -> e.trim(); 1 -> e.unload(model.manifest.id); else -> e.diagnostics() }; delay(1) } }
        val bad = CopyOnWriteArrayList<String>(); val good = AtomicInteger()
        (1..8).map { w -> launch {
            val r = Random(w)
            repeat(150) {
                val c = r.nextInt(model.references.size)
                if (r.nextInt(5) == 0) { val j = launch { e.run(request(model, c)) }; delay(r.nextLong(0, 2)); j.cancelAndJoin() } else when (val x = e.run(request(model, c))) {
                    is NeuralResult.Success -> { good.incrementAndGet(); if (!x.bytes().contentEquals(expected[c])) bad += "resultado trocado no caso $c" }
                    is NeuralResult.Failure -> if (x.error.code != NeuralErrorCode.ADMISSION_REFUSED) bad += x.error.toString()
                }
            }
        } }.forEach { it.join() }
        stop.set(true); noise.join()
        assertTrue("${bad.size} falhas: ${bad.toSet().take(5)}", bad.isEmpty()); assertTrue(good.get() > 100)
        await("nada em uso") { e.diagnostics().let { it.sessions.busy == 0 && it.scheduler.running == 0 } }
        // A admissão do pilar 01 tem de estar inteira.
        val tickets = (1..8).map { host.admit(WorkRequest("x", WorkPriority.CRITICAL, 0)) }
        assertTrue(tickets.all { it is Admission.Granted }); tickets.forEach { (it as Admission.Granted).close() }
    }

    private fun NeuralResult.Success.bytes() = ByteArray(outputs[0].spec.bytes).also { outputs[0].data.duplicate().get(it) }

    // --- limites do POCO Engine ---

    /** A política permite uma operação; a que travou continua usando o hardware e ainda conta. */
    @Test(timeout = 15_000) fun `trabalho que nao parou continua contando no limite da politica`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 1, heavy = 1))
        val free = gate(); val cpu = Hooked(Backend.CPU_OPTIMIZED, "presa"); val basic = Hooked(Backend.CPU_BASIC, "basica")
        val e = engine(cpu, basic); assertNull(e.run(request(model)).code())
        val peak = AtomicInteger()
        cpu.onRun = { free.pass() }
        basic.onRun = { peak.accumulateAndGet(cpu.active.get() + basic.active.get(), ::maxOf) }
        e.run(request(model, timeoutMs = 400))
        assertTrue("$peak execucoes simultaneas com limite de 1", peak.get() <= 1)
    }

    /** GPU depois da CPU na ordem: se a CPU falha, a GPU roda sem ter pedido vaga de operação custosa. */
    @Test(timeout = 15_000) fun `acelerador usado como alternativa tambem precisa de vaga custosa`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 4, heavy = 1))
        val gpu = Hooked(Backend.GPU, "gpu", onRun = { Thread.sleep(5) }); val cpu = Hooked(Backend.CPU_OPTIMIZED, "cpu")
        val e = engine(gpu, cpu); e.calibrate(model.manifest.id)
        assertEquals("cpu", e.run(request(model)).engine())
        val held = host.admit(WorkRequest("outro pilar", WorkPriority.USER_VISIBLE, 1, heavy = true)) as Admission.Granted
        cpu.onRun = { error("falha") }; val before = gpu.runs.get()
        val r = e.run(request(model)); held.close()
        assertEquals("GPU executou com a unica vaga custosa ocupada; motor=${r.engine()}", before, gpu.runs.get())
    }

    @Test(timeout = 15_000) fun `reducao do orcamento de memoria alcanca as sessoes ociosas`() = runBlocking<Unit>(Dispatchers.Default) {
        val e = engine(); assertNull(e.run(request(model)).code()); assertNull(e.run(request(other)).code())
        host.change(policy(memoryMb = 1)); e.refresh(); delay(500)
        val d = e.diagnostics()
        assertTrue("sessoes ocupam ${d.sessions.memoryMb} MB com orcamento de ${d.budget.memoryMb} MB", d.sessions.memoryMb <= d.budget.memoryMb)
    }

    // --- calibracao ---

    /** Sair da tela durante a calibração não é defeito do motor. */
    @Test(timeout = 15_000) fun `fechar durante a calibracao nao grava reprovacao permanente`() = runBlocking<Unit>(Dispatchers.Default) {
        val saved = CopyOnWriteArrayList<Calibration>()
        val store = object : CalibrationStore { override fun load() = saved.toList(); override fun save(calibrations: List<Calibration>) { saved.clear(); saved.addAll(calibrations) } }
        val cpu = Hooked(Backend.CPU_OPTIMIZED, "cpu", onRun = { Thread.sleep(3) }); val e = engine(cpu, store = store, config = NeuralConfig())
        val job = launch { e.calibrate(model.manifest.id) }
        await("calibrando") { cpu.runs.get() > 3 }
        e.close(); job.join()
        assertTrue("gravado: ${saved.map { it.engine to it.precision.reason }}", saved.none { !it.precision.accepted })
    }

    /** Um prazo esgotado por disputa ou lentidão não mede precisão; gravá-lo desativa a CPU otimizada até o sistema ser atualizado. */
    @Test(timeout = 15_000) fun `prazo esgotado na calibracao nao vira reprovacao de precisao`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(timeoutMs = 300))
        val cpu = Hooked(Backend.CPU_OPTIMIZED, "cpu", onRun = { Thread.sleep(30) }); val e = engine(cpu)
        e.calibrate(model.manifest.id); cpu.onRun = {}
        await("sessao livre") { e.diagnostics().sessions.busy == 0 }
        val r = e.run(request(model))
        assertEquals("ignorados: ${(r as? NeuralResult.Success)?.report?.skipped}", "cpu", r.engine())
    }

    @Test(timeout = 15_000) fun `acelerador mais lento que a CPU de referencia nao passa a frente dela`() = runBlocking<Unit>(Dispatchers.Default) {
        val gpu = Hooked(Backend.GPU, "gpu", onRun = { Thread.sleep(5) }); val basic = Hooked(Backend.CPU_BASIC, "basica")
        val e = engine(gpu, basic); val done = e.calibrate(model.manifest.id).associate { it.engine to it.medianNs!! }
        assertTrue(done.getValue("gpu") > 5 * done.getValue("basica"))
        assertEquals("medianas $done", "basica", e.run(request(model)).engine())
    }

    // --- modelo carregado ---

    @Test(timeout = 15_000) fun `modelo carregado sem sessao e solto por descarga e por pressao de memoria`() = runBlocking<Unit>(Dispatchers.Default) {
        val e = engine()
        assertEquals(NeuralErrorCode.INPUT_INVALID, e.run(com.elonext.poco.neural.contracts.InferenceRequest(emptyList(), model.manifest.id)).code())
        e.trim(); e.unload(model.manifest.id)
        assertEquals("modelos ainda em memoria", emptySet<String>(), e.diagnostics().loadedModels)
    }

    @Test(timeout = 15_000) fun `modelo nao e lido duas vezes enquanto a sessao dele esta aberta`() = runBlocking<Unit>(Dispatchers.Default) {
        val reads = AtomicInteger(); val real = bundled()
        val counting = object : ModelRepository by real { override fun model(manifest: ModelManifest): ByteBuffer { reads.incrementAndGet(); return real.model(manifest) } }
        val cpu = Hooked(Backend.CPU_BASIC, "cpu"); val e = engine(cpu, repository = counting)
        assertNull(e.run(request(model)).code())
        // Pressão de memória entre obter o modelo e abrir a sessão.
        cpu.onUnsupported = { if (reads.get() == 1 && e.diagnostics().loadedModels.isNotEmpty() && e.diagnostics().scheduler.running == 0) { cpu.onUnsupported = {}; e.trim() } }
        assertNull(e.run(request(model)).code()); assertEquals(1, e.diagnostics().sessions.open)
        assertNull(e.run(request(model)).code())
        assertEquals("leituras do arquivo", 1, reads.get())
    }

    @Test(timeout = 15_000) fun `saidas e resultados nao dependem de buffers de outro pedido`() = runBlocking<Unit>(Dispatchers.Default) {
        val e = engine(); val a = e.run(request(model, 0)) as NeuralResult.Success; val copy = a.bytes()
        repeat(20) { e.run(request(model, 1 + it % 20)) }
        assertArrayEquals(copy, a.bytes())
    }

    // --- erros e privacidade ---

    @Test(timeout = 15_000) fun `consulta de operadores com defeito nao impede a CPU de referencia`() = runBlocking<Unit>(Dispatchers.Default) {
        val broken = Hooked(Backend.CPU_OPTIMIZED, "quebrado", onUnsupported = { error("defeito") })
        assertEquals("referencia-kotlin", engine(broken).run(request(model)).engine())
    }

    @Test(timeout = 15_000) fun `erro de ligacao na consulta de operadores nao escapa de run`() = runBlocking<Unit>(Dispatchers.Default) {
        val broken = Hooked(Backend.CPU_OPTIMIZED, "quebrado", onUnsupported = { throw NoSuchMethodError("defeito") })
        val outcome = runCatching { engine(broken).run(request(model)) }
        assertNull("escapou: ${outcome.exceptionOrNull()}", outcome.exceptionOrNull())
    }

    @Test(timeout = 15_000) fun `diagnostico nao guarda texto livre recebido do chamador ou do motor`() = runBlocking<Unit>(Dispatchers.Default) {
        val secret = "joao-da-silva-11999990000"
        val e = engine(Hooked(Backend.CPU_OPTIMIZED, "cpu", onRun = { error("entrada invalida: $secret") }))
        e.run(request(model)); e.run(com.elonext.poco.neural.contracts.InferenceRequest(emptyList(), task = secret))
        assertTrue("texto livre presente no diagnostico", secret !in e.diagnostics().toJson())
    }
}
