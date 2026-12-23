package com.elonext.poco.neural

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.policy.Admission
import com.elonext.poco.core.policy.WorkPriority
import com.elonext.poco.core.policy.WorkRequest
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.neural.audit.Hooked
import com.elonext.poco.neural.audit.bundled
import com.elonext.poco.neural.audit.engine
import com.elonext.poco.neural.audit.loaded
import com.elonext.poco.neural.audit.request
import com.elonext.poco.neural.contracts.InferenceBackend
import com.elonext.poco.neural.contracts.InferenceSession
import com.elonext.poco.neural.contracts.LoadedModel
import com.elonext.poco.neural.contracts.NeuralErrorCode
import com.elonext.poco.neural.contracts.NeuralResult
import com.elonext.poco.neural.contracts.Placement
import com.elonext.poco.neural.contracts.PlacementEvidence
import com.elonext.poco.neural.contracts.SessionOptions
import com.elonext.poco.neural.scheduling.RuntimePreparer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** BUG-0001: aparelho com menos de 3 GB, uma única vaga, prazo de 2 s e biblioteca nativa lenta para abrir. */
class RuntimePreparationTest {
    private val host = FakeHost(policy(memoryMb = 64, concurrency = 1, heavy = 0, timeoutMs = 2_000))
    private val weak = STRONG.copy(physicalMemoryMb = 2_472, cores = 2)
    private val model = loaded("digits-mlp-fp32")
    private val engines = mutableListOf<NeuralEngine>()
    private val gates = mutableListOf<CountDownLatch>()

    @After fun close() { gates.forEach { it.countDown() }; engines.forEach { it.close() } }

    private class Native(private val real: Hooked, @Volatile var load: () -> Unit) : InferenceBackend by real {
        val loads = AtomicInteger(); val loading = AtomicInteger(); val peak = AtomicInteger()
        override fun prepare() {
            loads.incrementAndGet(); peak.accumulateAndGet(loading.incrementAndGet(), ::maxOf)
            try { load() } finally { loading.decrementAndGet() }
        }
    }

    private fun gate() = CountDownLatch(1).also { gates += it }
    private fun native(name: String = "nativa", load: () -> Unit) = Native(Hooked(Backend.CPU_OPTIMIZED, name), load)
    private fun engine(vararg b: InferenceBackend) =
        NeuralEngine(NeuralPlatform(host, { weak }), bundled(), b.toList() + Hooked(Backend.CPU_BASIC, "basica"), NeuralConfig(cancelGraceMs = 50), "teste").also { engines += it }
    private fun seatFree() = (host.admit(WorkRequest("x", WorkPriority.CRITICAL, 0)) as? Admission.Granted)?.also { it.close() } != null
    private inline fun ms(block: () -> Unit) = System.nanoTime().let { block(); (System.nanoTime() - it) / 1_000_000 }

    @Test(timeout = 20_000) fun `biblioteca lenta nao prende a unica vaga e a CPU de referencia atende`() = runBlocking<Unit>(Dispatchers.Default) {
        val free = gate(); val lib = native { free.await(15, TimeUnit.SECONDS) }; val e = engine(lib)
        val first = e.run(request(model)) as NeuralResult.Success
        assertEquals("basica", first.report.attempts.last().engine)
        assertEquals(NeuralErrorCode.TIMEOUT, first.report.attempts.first().error?.code)
        assertTrue("a vaga ficou presa", seatFree())
        // Os pedidos seguintes não repetem a espera.
        val again = ms { repeat(5) { assertEquals("basica", e.run(request(model)).engine()) } }
        assertTrue("$again ms para cinco pedidos", again < 1_000)
        assertEquals(1, lib.loads.get())
        free.countDown(); await("biblioteca pronta") { lib.loading.get() == 0 }
        // Carregar devagar não suspende o motor.
        await("motor nativo em uso") { runBlocking { e.run(request(model)).engine() } == "nativa" }
        assertEquals(1, lib.loads.get()); assertTrue(seatFree())
    }

    @Test(timeout = 20_000) fun `muitos pedidos e motores carregam um de cada vez e uma so vez`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 4))
        val peak = AtomicInteger(); val now = AtomicInteger()
        val slow = { peak.accumulateAndGet(now.incrementAndGet(), ::maxOf); Thread.sleep(40); now.decrementAndGet(); Unit }
        val a = native("a", slow); val b = native("b", slow); val e = engine(a, b)
        (1..30).map { async { e.run(request(model)) } }.awaitAll()
        await("carregadas") { a.loading.get() == 0 && b.loading.get() == 0 && now.get() == 0 }
        assertEquals(1, peak.get()); assertEquals(1, a.loads.get()); assertTrue(b.loads.get() <= 1)
    }

    @Test(timeout = 20_000) fun `biblioteca que falha leva a referencia e pode ser tentada de novo`() = runBlocking<Unit> {
        val lib = native { throw UnsatisfiedLinkError("sem .so") }; val e = engine(lib)
        val r = e.run(request(model)) as NeuralResult.Success
        assertEquals("basica", r.report.attempts.last().engine); assertEquals(NeuralErrorCode.BACKEND_UNAVAILABLE, r.report.attempts.first().error?.code)
        lib.load = {}
        assertEquals("nativa", e.run(request(model)).engine()); assertEquals(2, lib.loads.get())
    }

    @Test(timeout = 20_000) fun `cancelar durante o carregamento devolve tudo`() = runBlocking<Unit>(Dispatchers.Default) {
        val free = gate(); val lib = native { free.await(15, TimeUnit.SECONDS) }; val e = engine(lib)
        val job = launch { e.run(request(model)) }
        await("carregando") { lib.loading.get() == 1 }
        job.cancelAndJoin()
        assertTrue(seatFree())
        e.diagnostics().let { assertEquals(0, it.scheduler.running); assertEquals(0, it.sessions.open); assertEquals(0, it.sessions.busy) }
        free.countDown(); await("nativa") { runBlocking { e.run(request(model)).engine() } == "nativa" }
    }

    @Test(timeout = 20_000) fun `encerrar durante o carregamento nao espera a biblioteca`() = runBlocking<Unit>(Dispatchers.Default) {
        val free = gate(); val lib = native { free.await(15, TimeUnit.SECONDS) }; val e = engine(lib)
        val waiting = async { e.run(request(model)) }
        await("carregando") { lib.loading.get() == 1 }; delay(20)
        assertTrue(ms { e.close() } < 1_000)
        assertTrue(waiting.await() is NeuralResult.Failure); assertTrue(seatFree())
    }

    @Test(timeout = 20_000) fun `validar e medir esperam a biblioteca sem ocupar a vaga`() = runBlocking<Unit>(Dispatchers.Default) {
        val free = gate(); val lib = native { free.await(15, TimeUnit.SECONDS) }; val e = engine(lib)
        val calibration = async { e.calibrate(model.manifest.id) }
        await("carregando") { lib.loading.get() == 1 }
        assertTrue(seatFree()); assertEquals("basica", e.run(request(model)).engine())
        free.countDown()
        assertEquals(setOf("nativa", "basica"), calibration.await().map { it.engine }.toSet())
    }

    /** A prova do XNNPACK lê o log do sistema, que no emulador levou mais tempo do que a inferência. */
    @Test(timeout = 20_000) fun `busca da prova nunca faz o pedido vencer e continua no seguinte`() = runBlocking<Unit>(Dispatchers.Default) {
        val hooked = Hooked(Backend.CPU_OPTIMIZED, "nativa"); val openMs = AtomicInteger(); var proofs = 0; var found = false
        val slowProof = object : InferenceBackend by hooked {
            override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
                openMs.set(ms { while (!options.stopProof()) Thread.sleep(2) }.toInt())
                val inner = hooked.open(model, options)
                return object : InferenceSession by inner {
                    override val placement get() = if (found) Placement(Backend.CPU_OPTIMIZED, setOf(Backend.CPU_OPTIMIZED), PlacementEvidence.RUNTIME_REPORT)
                    else Placement(Backend.CPU_OPTIMIZED, emptySet(), PlacementEvidence.NONE)
                    override fun prove(stop: () -> Boolean) { proofs++; if (proofs == 2) found = true else while (!stop()) Thread.sleep(2) }
                }
            }
        }
        val e = engine(slowProof)
        val first = e.run(request(model)) as NeuralResult.Success
        assertEquals("nativa", first.report.attempts.single().engine); assertFalse(first.report.placement!!.proven)
        assertTrue("abertura de ${openMs.get()} ms", openMs.get() < 500)
        val second = e.run(request(model)) as NeuralResult.Success
        assertTrue(second.report.placement!!.proven); assertTrue(second.report.sessionReused)
        e.run(request(model)); assertEquals("provada, não se procura mais", 2, proofs)
    }

    @Test(timeout = 20_000) fun `quem espera a biblioteca nao faz o vizinho ser recusado`() = runBlocking<Unit>(Dispatchers.Default) {
        val free = gate(); val lib = native { free.await(15, TimeUnit.SECONDS) }; val e = engine(lib)
        val first = async { e.run(request(model)) }
        await("carregando") { lib.loading.get() == 1 }
        // Bem antes da metade do prazo, quando o primeiro desistiria da biblioteca e soltaria a vaga de qualquer jeito.
        delay(300)
        assertTrue("vaga cedida", seatFree()); assertFalse(first.isCompleted)
        val second = e.run(request(model)); val answered = first.await()
        assertEquals("basica", second.engine()); assertEquals("basica", answered.engine())
        assertTrue(listOf(second, answered).all { r -> (r as NeuralResult.Success).report.attempts.none { it.error?.code == NeuralErrorCode.ADMISSION_REFUSED } })
        assertTrue(seatFree())
    }

    @Test(timeout = 30_000) fun `validar nao repete com a vaga uma carga que falhou`() = runBlocking<Unit>(Dispatchers.Default) {
        val free = gate(); var calls = 0
        val lib = native { if (++calls == 1) throw UnsatisfiedLinkError("sem .so") else free.await(15, TimeUnit.SECONDS) }; val e = engine(lib)
        assertEquals(listOf("basica"), e.calibrate(model.manifest.id).map { it.engine })
        assertEquals(1, lib.loads.get()); assertTrue(seatFree())
    }

    @Test(timeout = 20_000) fun `uma carga que falha conta uma vez por mais que esperem por ela`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 4))
        val free = gate(); val lib = native { free.await(15, TimeUnit.SECONDS); throw UnsatisfiedLinkError("sem .so") }; val e = engine(lib)
        val waiting = (1..4).map { async { e.run(request(model)) } }
        await("carregando") { lib.loading.get() == 1 }; delay(200); free.countDown()
        assertTrue(waiting.awaitAll().all { it is NeuralResult.Success })
        lib.load = {}
        assertEquals("nativa", e.run(request(model)).engine())
    }

    /** Política LITE: dois trabalhos admitidos, um executado por vez. O tempo na fila sai do prazo da prova. */
    @Test(timeout = 30_000) fun `fila nao estica a busca da prova`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 4))
        val hooked = Hooked(Backend.CPU_OPTIMIZED, "nativa")
        val neverProven = object : InferenceBackend by hooked {
            override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
                val inner = hooked.open(model, options)
                return object : InferenceSession by inner {
                    override val placement get() = Placement(Backend.CPU_OPTIMIZED, emptySet(), PlacementEvidence.NONE)
                    override fun prove(stop: () -> Boolean) { while (!stop()) Thread.sleep(1) }
                }
            }
        }
        val e = engine(neverProven)
        val results = (1..4).map { async { e.run(request(model)) } }.awaitAll()
        val codes = results.flatMap { (it as NeuralResult.Success).report.attempts }.map { it.error?.code }
        assertTrue("$codes", codes.none { it == NeuralErrorCode.TIMEOUT })
    }

    @Test(timeout = 20_000) fun `defeito na busca da prova nao descarta o resultado`() = runBlocking<Unit> {
        val hooked = Hooked(Backend.CPU_OPTIMIZED, "nativa")
        val broken = object : InferenceBackend by hooked {
            override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
                val inner = hooked.open(model, options)
                return object : InferenceSession by inner {
                    override val placement get() = Placement(Backend.CPU_OPTIMIZED, emptySet(), PlacementEvidence.NONE)
                    override fun prove(stop: () -> Boolean) = error("log ilegível")
                }
            }
        }
        val r = engine(broken).run(request(model)) as NeuralResult.Success
        assertEquals("nativa", r.report.attempts.single().engine); assertFalse(r.report.placement!!.proven)
    }

    @Test(timeout = 20_000) fun `acelerador que perde a vaga enquanto carrega deixa tempo para a referencia`() = runBlocking<Unit>(Dispatchers.Default) {
        host.change(policy(concurrency = 2, heavy = 1, timeoutMs = 2_000))
        fun strong(lib: Native) = NeuralEngine(NeuralPlatform(host, { STRONG }), bundled(), listOf(lib, Hooked(Backend.CPU_BASIC, "basica")), NeuralConfig(cancelGraceMs = 50), "teste").also { engines += it }
        val measured = strong(Native(Hooked(Backend.GPU, "gpu")) {}).calibrate(model.manifest.id)
        val free = gate(); val gpu = Native(Hooked(Backend.GPU, "gpu")) { free.await(15, TimeUnit.SECONDS) }; val e = strong(gpu)
        measured.forEach { e.registry.record(it.copy(medianNs = if (it.engine == "gpu") 1 else 1_000_000)) }
        val answer = async { e.run(request(model)) }
        await("carregando") { gpu.loading.get() == 1 }; delay(100)
        val taken = host.admit(WorkRequest("outro", WorkPriority.USER_VISIBLE, 0, heavy = true)) as Admission.Granted
        free.countDown()
        val r = answer.await(); taken.close()
        assertTrue("$r", r is NeuralResult.Success); assertEquals("basica", r.engine())
        assertEquals(NeuralErrorCode.ADMISSION_REFUSED, (r as NeuralResult.Success).report.attempts.first().error?.code)
    }

    @Test(timeout = 20_000) fun `sem memoria para a thread de carga a falha volta e a proxima tentativa carrega uma vez`() = runBlocking<Unit> {
        var starts = 0; val loads = AtomicInteger()
        val preparer = RuntimePreparer(EngineClock.System) { work -> if (++starts == 1) throw OutOfMemoryError("sem thread") else Thread(work).apply { start() } }
        assertTrue(preparer.prepare("nativa", 1_000) { loads.incrementAndGet() } is RuntimePreparer.Outcome.Failed)
        assertEquals(0, preparer.pending); assertFalse(preparer.isReady("nativa"))
        assertEquals(RuntimePreparer.Outcome.Ready, preparer.prepare("nativa", 5_000) { loads.incrementAndGet() })
        await("fila vazia") { preparer.pending == 0 }; delay(50)
        assertEquals(1, loads.get()); preparer.close()
    }

    @Test(timeout = 20_000) fun `falta de memoria na carga solta as sessoes ociosas antes da referencia`() = runBlocking<Unit> {
        host.change(policy())
        val other = loaded("digits-mlp-int8"); val lib = native { throw UnsatisfiedLinkError("sem .so") }; val e = engine(lib)
        assertEquals("basica", e.run(request(other)).engine()); assertEquals(1, e.diagnostics().sessions.open)
        lib.load = { throw OutOfMemoryError() }
        assertEquals("basica", e.run(request(model)).engine())
        assertEquals("a sessao ociosa ficou aberta", 1, e.diagnostics().sessions.open)
    }

    @Test(timeout = 20_000) fun `cancelado com trabalho nativo em curso a vaga so volta quando ele para e uma vez`() = runBlocking<Unit>(Dispatchers.Default) {
        val free = gate(); val hooked = Hooked(Backend.CPU_OPTIMIZED, "nativa"); val opening = AtomicInteger()
        val stuck = object : InferenceBackend by hooked {
            override fun open(model: LoadedModel, options: SessionOptions): InferenceSession {
                opening.incrementAndGet(); free.await(15, TimeUnit.SECONDS)
                return hooked.open(model, options)
            }
        }
        val e = engine(stuck); val job = launch { e.run(request(model)) }
        await("abrindo") { opening.get() == 1 }
        job.cancelAndJoin(); delay(200)
        assertFalse("vaga devolvida com o trabalho em curso", seatFree())
        free.countDown(); await("vaga devolvida") { seatFree() }
        // Uma devolução em dobro abriria uma segunda vaga.
        val only = host.admit(WorkRequest("a", WorkPriority.CRITICAL, 0)) as Admission.Granted
        assertFalse(seatFree()); only.close(); assertTrue(seatFree())
    }
}
