package com.elonext.poco.voice.model

import com.elonext.poco.voice.contracts.ContextPhrase
import com.elonext.poco.voice.contracts.ModelGap
import com.elonext.poco.voice.contracts.RecognitionStream
import com.elonext.poco.voice.contracts.SpeechRecognizer
import com.elonext.poco.voice.contracts.Transcript
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class TwoPassRecognitionTest {
    private val speech = FloatArray(16_000)
    private val unsure = Transcript("abra o za", 0.5f)
    private val on = TwoPassPolicy(enabled = true, timeoutMillis = 2_000)
    private val events = java.util.Collections.synchronizedList(ArrayList<String>())
    private val scope = CoroutineScope(SupervisorJob())

    private inner class Careful(val say: String? = "Abra o Zap", val hang: Boolean = false) : SpeechRecognizer {
        private val stop = CountDownLatch(1)
        override val modelId = "cuidadoso"
        override val supportsContext = false
        override fun open(context: List<ContextPhrase>) = object : RecognitionStream {
            override fun accept(samples: FloatArray) = Unit
            override fun partial() = Transcript("")
            override fun finish(): Transcript {
                if (hang) { stop.await(); Thread.sleep(150); events += "parou"; error("interrompido") }
                return Transcript(checkNotNull(say), 0.9f)
            }
            override fun close() = Unit
        }
        override fun close() { stop.countDown(); events += "fechou" }
    }

    private fun make(policy: TwoPassPolicy = on, room: SecondPassRoom = SecondPassRoom.AfterRelease, load: () -> SpeechRecognizer = { events += "carregou"; Careful() }) =
        TwoPassRecognition(policy, scope, Dispatchers.IO, { room }, { events += "soltou" }, load)

    @Test fun `politica so aciona com duvida`() {
        assertEquals(SecondPass.DISABLED, TwoPassPolicy().refuse(unsure, true, 1_000))
        assertEquals(SecondPass.NOT_NEEDED, on.refuse(Transcript("abrir", 0.95f), false, 1_000))
        assertEquals(SecondPass.NOT_NEEDED, on.refuse(Transcript("abrir", null), false, 1_000))
        assertEquals(null, on.refuse(Transcript("abrir", 0.95f), true, 1_000))
        assertEquals(null, on.refuse(unsure, false, 1_000))
        assertEquals(SecondPass.NOTHING_HEARD, on.refuse(Transcript(""), false, 1_000))
        assertEquals(SecondPass.TOO_LONG, on.refuse(unsure, false, 60_000))
    }

    @Test fun `solta o rapido antes de carregar e fecha o cuidadoso depois`() = runBlocking {
        val r = make().refine(unsure, speech)
        assertEquals(SecondPass.USED, r.outcome)
        assertEquals("Abra o Zap", r.transcript.text)
        assertEquals(listOf("abra o za"), r.transcript.alternatives)
        assertEquals(listOf("soltou", "carregou", "fechou"), events)
    }

    @Test fun `sem memoria nem carrega`() = runBlocking {
        val r = make(room = SecondPassRoom.Denied(ModelGap.NOT_ENOUGH_RAM)).refine(unsure, speech)
        assertEquals(SecondPass.UNAVAILABLE to ModelGap.NOT_ENOUGH_RAM, r.outcome to r.gap)
        assertTrue(r.transcript === unsure && events.isEmpty())
    }

    @Test fun `falha e texto vazio mantem o primeiro`() = runBlocking {
        assertEquals(SecondPass.FAILED, make(load = { error("arquivo") }).refine(unsure, speech).outcome)
        assertEquals(SecondPass.NOTHING_BETTER, make(load = { Careful("") }).refine(unsure, speech).outcome)
        val r = make(load = { throw OutOfMemoryError() }).refine(unsure, speech)
        assertEquals(SecondPass.UNAVAILABLE, r.outcome)
        assertTrue(r.transcript === unsure)
    }

    @Test fun `demora devolve o primeiro e o rapido so volta quando o cuidadoso parou`() = runBlocking {
        val two = make(on.copy(timeoutMillis = 100), load = { Careful(hang = true) })
        val started = System.nanoTime()
        val r = two.refine(unsure, speech)
        val waited = (System.nanoTime() - started) / 1_000_000
        assertEquals(SecondPass.TIMEOUT, r.outcome)
        assertTrue(r.transcript === unsure)
        assertTrue("esperou $waited ms", waited < 1_500)
        two.exclusive { events += "rápido" }
        assertTrue(events.indexOf("rápido") > events.indexOf("parou"))
    }

    @Test fun `os dois nunca trabalham juntos`() = runBlocking {
        val busy = AtomicInteger()
        var clash = false
        fun enter() { if (busy.incrementAndGet() > 1) clash = true; Thread.sleep(5); busy.decrementAndGet() }
        val two = make(room = SecondPassRoom.Both, load = { enter(); Careful() })
        val jobs = List(40) { i -> java.util.concurrent.CompletableFuture.runAsync { runBlocking { if (i % 2 == 0) two.exclusive { enter() } else two.refine(unsure, speech) } } }
        jobs.forEach { it.join() }
        assertTrue(!clash)
    }
}
