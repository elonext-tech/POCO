package com.elonext.poco.memory.scenario

import com.elonext.poco.core.contracts.EngineClock
import com.elonext.poco.core.runtime.Backend
import com.elonext.poco.memory.contracts.*
import com.elonext.poco.memory.governor.*
import com.elonext.poco.memory.model.*
import com.elonext.poco.memory.resource.*
import com.elonext.poco.neural.contracts.MeasuredQuality
import com.elonext.poco.neural.contracts.Precision
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections

/** Cenários 6 a 9, 11, 12 e 22: modelos falsos, coordenador e carregador reais. */
class ModelScenariosTest {
    private class Models(vararg entries: ModelEntry, timeoutMs: Long = 10_000, open: suspend (ModelEntry) -> Unit = {}) : AutoCloseable {
        @Volatile var limits = limitsOf()
        val broker = AllocationCoordinator({ limits }, EngineClock.System)
        val registry = ModelRegistry(entries.toList())
        val opened: MutableList<FakeModel> = Collections.synchronizedList(ArrayList())
        val loader = SmartModelLoader(registry, broker, EngineClock.System, timeoutMs) { e -> open(e); FakeModel(e.id).also { opened += it } }
        suspend fun ready(id: String): ModelLease<FakeModel> = when (val r = loader.acquire(id, TaskClass.CONVERSATION)) {
            is LoadResult.Ready -> r.lease
            else -> throw AssertionError("esperava modelo pronto, veio $r")
        }
        fun drop(): Long = loader.release(MemoryLevel.CRITICAL, Long.MAX_VALUE)
        fun state(id: String) = registry.states().getValue(id)
        fun assertClean(label: String) {
            assertEquals("$label: reserva esquecida ${broker.held()}", 0L, broker.heldBytes)
            assertTrue("$label: cada modelo fecha exatamente uma vez", opened.all { it.closes.get() == 1 })
        }
        override fun close() { loader.close(); broker.close() }
    }

    @Test fun `cenario 06 - cargas simultaneas de modelos diferentes nunca passam do orcamento`() = realTime {
        Models(entry("a", 60 * MB), entry("b", 60 * MB), entry("c", 60 * MB), timeoutMs = 500, open = { delay(20) }).use { m ->
            val results = listOf("a", "b", "c").map { async { m.loader.acquire(it, TaskClass.CONVERSATION) } }.awaitAll()
            val ready = results.filterIsInstance<LoadResult.Ready<FakeModel>>()
            assertEquals("$results", 1, ready.size)
            assertEquals("$results", 2, results.count { it is LoadResult.Refused })
            assertEquals("modelo recusado não é aberto", 1, m.opened.size)
            assertTrue(m.broker.heldBytes in 1..100 * MB)
            ready.forEach { it.lease.close() }
            m.drop()
            m.assertClean("cenário 6")
        }
    }

    @Test fun `cenario 07 - o mesmo modelo pedido por muitos e carregado e reservado uma vez`() = realTime {
        val gate = CompletableDeferred<Unit>()
        Models(entry("a", 40 * MB, peak = 60 * MB), open = { gate.await() }).use { m ->
            val waiting = List(20) { async(start = CoroutineStart.UNDISPATCHED) { m.ready("a") } }
            eventually("reserva do pico antes de abrir") { m.broker.heldBytes == 60 * MB }
            assertEquals(ModelState.LOADING, m.state("a"))
            gate.complete(Unit)
            val leases = waiting.awaitAll()
            assertEquals(1, m.opened.size)
            leases.forEach { assertSame(m.opened.single(), it.value) }
            assertEquals("uma só reserva", 1, m.broker.held().size)
            assertTrue("reduzida ao estável", m.broker.heldBytes in 1 until 60 * MB)
            assertEquals(ModelState.IN_USE, m.state("a"))
            leases.dropLast(1).forEach { it.close(); it.close() }
            assertEquals("fechar duas vezes não solta a referência de outro", 0L, m.drop())
            assertEquals(0, m.opened.single().closes.get())
            leases.last().close()
            assertEquals(ModelState.READY, m.state("a"))
            m.drop()
            m.assertClean("cenário 7")
        }
    }

    @Test fun `cenario 07 - cadastro recusa id repetido, hash malformado e dependencia ausente ou circular`() {
        val bad = mapOf(
            "repetido" to listOf(entry("a"), entry("a")), "hash" to listOf(entry("a", sha256 = "xyz")), "ausente" to listOf(entry("a", dependencies = listOf("b"))),
            "circular" to listOf(entry("a", dependencies = listOf("b")), entry("b", dependencies = listOf("a"))), "si mesmo" to listOf(entry("a", dependencies = listOf("a"))),
        )
        for ((label, entries) in bad) {
            val e = assertThrows(label, IllegalArgumentException::class.java) { ModelRegistry(entries) }
            assertTrue("$label sem motivo", !e.message.isNullOrBlank())
        }
    }

    @Test fun `cenario 08 - falha ao iniciar devolve a reserva, informa a causa e permite nova tentativa`() = realTime {
        var failures = 1
        Models(entry("a"), open = { if (failures-- > 0) throw IOException("arquivo ruim") }).use { m ->
            val failed = m.loader.acquire("a", TaskClass.CONVERSATION)
            assertTrue("$failed", failed is LoadResult.Failed && generateSequence(failed.cause as Throwable?) { it.cause }.any { it.message == "arquivo ruim" })
            assertEquals(ModelState.FAILED, m.state("a"))
            assertEquals(0L, m.broker.heldBytes)
            m.ready("a").close()
            m.drop()
            m.assertClean("cenário 8")
        }
    }

    @Test fun `cenario 08 - falta de memoria ao abrir tambem devolve a reserva`() = realTime {
        Models(entry("a"), open = { throw OutOfMemoryError("simulado") }).use { m ->
            val result = runCatching { m.loader.acquire("a", TaskClass.CONVERSATION) }
            assertTrue("$result", result.getOrNull() !is LoadResult.Ready)
            eventually("reserva devolvida") { m.broker.heldBytes == 0L }
        }
    }

    @Test fun `cenario 09 - cancelar o unico interessado cancela a carga e devolve tudo`() = realTime {
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        Models(entry("a"), open = { started.complete(Unit); try { CompletableDeferred<Unit>().await() } finally { stopped.complete(Unit) } }).use { m ->
            val job = async { m.ready("a") }
            started.await()
            assertTrue(m.broker.heldBytes > 0)
            job.cancelAndJoin()
            stopped.await()
            eventually("reserva devolvida") { m.broker.heldBytes == 0L }
            eventually("estado final") { m.state("a") in setOf(ModelState.CANCELLED, ModelState.UNLOADED) }
        }
    }

    @Test fun `cenario 09 - modelo que fica pronto depois do cancelamento e fechado`() = realTime {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        Models(entry("a"), open = { started.complete(Unit); withContext(NonCancellable) { gate.await() } }).use { m ->
            val job = async { m.ready("a") }
            started.await()
            job.cancel()
            gate.complete(Unit)
            job.join()
            eventually("reserva devolvida") { m.broker.heldBytes == 0L }
            m.assertClean("pronto tarde demais")
        }
    }

    @Test fun `cenario 09 - se quem iniciou desiste, a carga continua para quem ainda espera`() = realTime {
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        Models(entry("a"), open = { started.complete(Unit); gate.await() }).use { m ->
            val first = async { m.ready("a") }
            started.await()
            val second = async(start = CoroutineStart.UNDISPATCHED) { m.ready("a") }
            first.cancelAndJoin()
            gate.complete(Unit)
            val lease = second.await()
            assertEquals("uma única abertura", 1, m.opened.size)
            assertEquals(0, lease.value.closes.get())
            lease.close()
            m.drop()
            m.assertClean("cenário 9")
        }
    }

    @Test fun `cenario 11 - modelo em uso nunca e descarregado, nem em nivel critico`() = realTime {
        Models(entry("a"), entry("b")).use { m ->
            val used = m.ready("a")
            m.ready("b").close()
            assertTrue("o ocioso sai", m.drop() > 0)
            assertEquals(mapOf("a" to 0, "b" to 1), m.opened.associate { it.id to it.closes.get() })
            assertEquals(ModelState.IN_USE, m.state("a"))
            m.limits = limitsOf(budgetBytes = 0, level = MemoryLevel.CRITICAL, idleModelMs = 0)
            m.loader.limits(m.limits)
            assertEquals("mesmo com orçamento zero", 0, used.value.closes.get())
            used.close(); used.close()
            m.loader.releaseIdle()
            eventually("com prazo zero sai assim que fica livre") { m.broker.heldBytes == 0L }
            m.drop()
            m.assertClean("cenário 11")
            assertEquals(ModelState.UNLOADED, m.state("a"))
        }
    }

    @Test fun `cenario 11 - fechar o carregador fecha os ociosos uma unica vez`() = realTime {
        val m = Models(entry("a"))
        m.ready("a").close()
        m.loader.close(); m.loader.close()
        m.assertClean("carregador fechado")
        assertTrue("depois de fechado não carrega", runCatching { m.loader.acquire("a", TaskClass.VOICE) }.getOrNull() !is LoadResult.Ready)
        m.broker.close()
    }

    @Test fun `cenario 12 - trocar de backend libera o recurso anterior e a reserva dele`() = realTime {
        val broker = AllocationCoordinator({ limitsOf() }, EngineClock.System)
        val resources = NativeResources(broker, 8)
        val slot = NativeSlot<FakeModel>(resources)
        val all = ArrayList<FakeModel>()
        for ((i, backend) in listOf("cpu", "gpu", "cpu").withIndex()) {
            slot.swap(backend, (10L + i) * MB, { FakeModel(backend).also { all += it } }, { it.close() })
            assertEquals("só a reserva atual", (10L + i) * MB, broker.heldBytes)
            assertEquals(List(i) { 1 } + 0, all.map { it.closes.get() })
        }
        assertThrows(IOException::class.java) { kotlinx.coroutines.runBlocking { slot.swap("ruim", MB, { throw IOException("sem driver") }, { it.close() }) } }
        assertTrue("falha não vaza a reserva nova", broker.heldBytes <= 12 * MB)
        assertTrue("ninguém fecha duas vezes", all.all { it.closes.get() <= 1 })
        broker.close()
    }

    @Test fun `cenario 12 - a variante segue o backend disponivel e a qualidade medida`() {
        val base = entry("base", 80 * MB, quality = MeasuredQuality("acurácia", 0.95f, 1_000, "teste"))
        fun small(id: String, quality: MeasuredQuality?) = entry(id, 20 * MB, backends = setOf(Backend.GPU), precision = Precision.INT8, quality = quality, baseline = "base")
        val good = small("boa", MeasuredQuality("acurácia", 0.945f, 1_000, "teste"))
        fun pick(budget: Long, backends: Set<Backend>, vararg variants: ModelEntry) = (VariantSelector.select(listOf(base) + variants, budget, backends, 0.01f) as? VariantChoice.Chosen)?.entry?.id
        assertEquals("boa", pick(50 * MB, setOf(Backend.GPU, Backend.CPU_BASIC), good))
        assertEquals("sem GPU e sem orçamento para a base", null, pick(50 * MB, setOf(Backend.CPU_BASIC), good))
        assertEquals("base", pick(100 * MB, setOf(Backend.CPU_BASIC), good))
        val bad = mapOf(
            "sem medição" to null, "perda grande" to MeasuredQuality("acurácia", 0.80f, 1_000, "teste"), "outra métrica" to MeasuredQuality("f1", 0.95f, 1_000, "teste"),
            "outro conjunto" to MeasuredQuality("acurácia", 0.95f, 1_000, "outro"), "outra amostra" to MeasuredQuality("acurácia", 0.95f, 10, "teste"),
        )
        for ((label, quality) in bad) assertEquals(label, null, pick(50 * MB, setOf(Backend.GPU, Backend.CPU_BASIC), small("ruim", quality)))
    }

    @Test fun `cenario 22 - duzentos ciclos de carga e descarga terminam com reserva zero`() = realTime {
        Models(entry("a"), entry("b", 50 * MB)).use { m ->
            repeat(200) { i ->
                val id = if (i % 3 == 0) "b" else "a"
                m.ready(id).use { assertEquals(0, it.value.closes.get()) }
                assertTrue("ciclo $i", m.drop() > 0)
                assertEquals("ciclo $i", 0L, m.broker.heldBytes)
                assertEquals("ciclo $i", ModelState.UNLOADED, m.state(id))
            }
            assertEquals("cada ciclo abriu de novo", 200, m.opened.size)
            m.assertClean("cenário 22")
        }
    }
}
