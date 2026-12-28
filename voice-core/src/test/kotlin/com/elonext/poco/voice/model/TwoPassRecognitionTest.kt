package com.elonext.poco.voice.model

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.memory.policy.VoiceMemoryPolicy
import com.elonext.poco.voice.CountingBroker
import com.elonext.poco.voice.FakeHost
import com.elonext.poco.voice.ROOMY
import com.elonext.poco.voice.contracts.ContextPhrase
import com.elonext.poco.voice.contracts.ModelGap
import com.elonext.poco.voice.contracts.RecognitionStream
import com.elonext.poco.voice.contracts.SpeechRecognizer
import com.elonext.poco.voice.contracts.Transcript
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelRole
import com.elonext.poco.voice.governor.ModelUse
import com.elonext.poco.voice.governor.VoiceModels
import com.elonext.poco.voice.governor.VoicePlanner
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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

    private val fast = VoiceModel("rapido", "1", VoiceModelRole.FAST_RECOGNIZER, emptyList(), "MIT", "", "", 100 * MB, 2048)
    private val heavy = VoiceModel("cuidadoso", "1", VoiceModelRole.CAREFUL_RECOGNIZER, emptyList(), "MIT", "", "", 700 * MB, 6144)
    private val broker = CountingBroker(capacity = 750 * MB)
    private val models = VoiceModels(FakeHost(ROOMY.copy(memoryBudgetMb = 1024)), VoiceMemoryPolicy(broker))
    private val plan = VoicePlanner.plan(ROOMY.copy(memoryBudgetMb = 1024), EnergyLevel.NORMAL, false, listOf(fast, heavy), 2)

    private fun make(policy: TwoPassPolicy = on, ambiguous: Boolean = false, load: () -> SpeechRecognizer = { events += "carregou"; Careful() }) =
        TwoPassRecognition(policy, models, heavy, scope, Dispatchers.IO, { ambiguous }, load)

    private class Light(val gone: () -> Unit) : AutoCloseable { override fun close() = gone() }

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
        models.use(fast, 1, 60_000, false, { Light { events += "soltou" } }) { }
        val r = make().refine(unsure, speech, plan)
        assertEquals(SecondPass.USED, r.outcome)
        assertEquals("Abra o Zap", r.transcript.text)
        assertEquals(listOf("abra o za"), r.transcript.alternatives)
        assertEquals(listOf("soltou", "carregou", "fechou"), events)
        assertEquals(0L, broker.held.get())
    }

    @Test fun `pedido ambiguo rele mesmo com certeza alta`() = runBlocking {
        val sure = Transcript("abre o free", 0.95f)
        assertEquals(SecondPass.NOT_NEEDED, make().refine(sure, speech, plan).outcome)
        assertEquals(SecondPass.USED, make(ambiguous = true).refine(sure, speech, plan).outcome)
        assertEquals(SecondPass.DISABLED, make(TwoPassPolicy(), ambiguous = true).refine(sure, speech, plan).outcome)
    }

    @Test fun `sem memoria ou sem permissao do plano nem carrega`() = runBlocking {
        val kept = models.use(fast, 1, 60_000, false, { Light { } }) { make().refine(unsure, speech, plan) } as ModelUse.Done
        assertEquals("o rápido em uso não é atropelado", ModelGap.NOT_ADMITTED, kept.value.gap)
        val small = TwoPassRecognition(on, VoiceModels(FakeHost(ROOMY), VoiceMemoryPolicy(CountingBroker(capacity = 10 * MB))), heavy, scope, Dispatchers.IO) { events += "carregou"; Careful() }
        val r = small.refine(unsure, speech, plan)
        assertEquals(SecondPass.UNAVAILABLE to ModelGap.NOT_ENOUGH_RAM, r.outcome to r.gap)
        assertEquals(SecondPass.UNAVAILABLE, make().refine(unsure, speech, plan.copy(careful = null)).outcome)
        assertTrue(r.transcript === unsure && events.isEmpty())
    }

    @Test fun `falha e texto vazio mantem o primeiro`() = runBlocking {
        assertEquals(SecondPass.UNAVAILABLE, make(load = { error("arquivo") }).refine(unsure, speech, plan).outcome)
        assertEquals(SecondPass.FAILED, make(load = { Careful(null) }).refine(unsure, speech, plan).outcome)
        assertEquals(SecondPass.NOTHING_BETTER, make(load = { Careful("") }).refine(unsure, speech, plan).outcome)
        val r = make(load = { throw OutOfMemoryError() }).refine(unsure, speech, plan)
        assertEquals(SecondPass.UNAVAILABLE, r.outcome)
        assertTrue(r.transcript === unsure)
        assertEquals(0L, broker.held.get())
    }

    @Test fun `demora devolve o primeiro e o modelo atrasado sai da memoria`() = runBlocking {
        val two = make(on.copy(timeoutMillis = 100), load = { Careful(hang = true) })
        val started = System.nanoTime()
        val r = two.refine(unsure, speech, plan)
        val waited = (System.nanoTime() - started) / 1_000_000
        assertEquals(SecondPass.TIMEOUT, r.outcome)
        assertTrue(r.transcript === unsure)
        assertTrue("esperou $waited ms", waited < 1_500)
        withTimeout(5_000) { while (broker.held.get() != 0L) delay(10) }
        assertTrue("parou" in events && models.active.isEmpty())
    }

    private companion object { const val MB = 1024L * 1024 }
}
