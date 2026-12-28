package com.elonext.poco.voice

import com.elonext.poco.battery.contracts.EnergyLevel
import com.elonext.poco.core.policy.PerformanceProfile
import com.elonext.poco.core.policy.ResourcePolicy
import com.elonext.poco.memory.contracts.MemoryGrant
import com.elonext.poco.memory.contracts.MemoryBroker
import com.elonext.poco.memory.policy.VoiceMemoryPolicy
import com.elonext.poco.voice.command.ConfidenceScale
import com.elonext.poco.voice.command.VoiceCommandRouter
import com.elonext.poco.voice.command.VoiceOutcome
import com.elonext.poco.voice.command.VoiceReason
import com.elonext.poco.voice.contracts.AudioFrame
import com.elonext.poco.voice.contracts.Captured
import com.elonext.poco.voice.contracts.CaptureEffects
import com.elonext.poco.voice.contracts.CaptureProblem
import com.elonext.poco.voice.contracts.CaptureSession
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.ContextPhrase
import com.elonext.poco.voice.contracts.EffectState
import com.elonext.poco.voice.contracts.Microphone
import com.elonext.poco.voice.contracts.RecognitionStream
import com.elonext.poco.voice.contracts.SpeechControl
import com.elonext.poco.voice.contracts.SpeechEnd
import com.elonext.poco.voice.contracts.SpeechProblem
import com.elonext.poco.voice.contracts.SpeechRecognizer
import com.elonext.poco.voice.contracts.SpeechStyle
import com.elonext.poco.voice.contracts.SpeechVoice
import com.elonext.poco.voice.contracts.Transcript
import com.elonext.poco.voice.contracts.VoiceAudio
import com.elonext.poco.voice.contracts.VoiceDetector
import com.elonext.poco.voice.contracts.VoiceModel
import com.elonext.poco.voice.contracts.VoiceModelRole
import com.elonext.poco.voice.governor.VoiceModels
import com.elonext.poco.voice.governor.VoicePlanner
import com.elonext.poco.voice.language.SpokenLanguage
import com.elonext.poco.voice.model.SecondPass
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal val ROOMY = ResourcePolicy.CONSERVATIVE.copy(profile = PerformanceProfile.BALANCED, memoryBudgetMb = 512, maxConcurrency = 3, maxHeavyOperations = 1)
internal val RECOGNIZER = VoiceModel("rapido", "1", VoiceModelRole.FAST_RECOGNIZER, emptyList(), "MIT", "", "", 100L * 1024 * 1024, 2048)

/** Contabilidade simples; a política de voz e o orçamento são os reais. */
internal class CountingBroker(private val capacity: Long = 2_000L * 1024 * 1024) : MemoryBroker {
    val held = AtomicLong()
    override fun tryReserve(request: com.elonext.poco.memory.contracts.MemoryRequest): MemoryGrant {
        if (held.addAndGet(request.bytes) > capacity) { held.addAndGet(-request.bytes); return MemoryGrant.Refused(com.elonext.poco.memory.contracts.RefusalReason.OVER_BUDGET, "sem memória") }
        return lease(request)
    }
    override suspend fun reserve(request: com.elonext.poco.memory.contracts.MemoryRequest, timeoutMs: Long): MemoryGrant = tryReserve(request)
    private fun lease(asked: com.elonext.poco.memory.contracts.MemoryRequest) = object : MemoryGrant.Lease {
        private var open = true
        override val request = asked
        override val bytes get() = asked.bytes
        override fun shrink(toBytes: Long) {}
        override fun commit() {}
        override fun close() { if (open) { open = false; held.addAndGet(-asked.bytes) } }
    }
}

/** Roteiro de áudio: o valor de cada quadro é a própria probabilidade de voz. */
internal class Script(vararg val frames: Float)

internal class FakeMicrophone(private val effects: CaptureEffects = CaptureEffects(), private val scripts: ArrayDeque<List<Any>>, private val clock: FakeClock? = null) : Microphone {
    val opened = AtomicInteger(); val closed = AtomicInteger()
    override fun open(request: com.elonext.poco.voice.contracts.CaptureRequest): CaptureStart {
        val script = scripts.removeFirstOrNull() ?: emptyList()
        (script.firstOrNull() as? CaptureStart.Refused)?.let { return it }
        opened.incrementAndGet()
        return CaptureStart.Open(object : CaptureSession {
            private val items = ArrayDeque(script); private var position = 0L; private var done = false
            override val effects = this@FakeMicrophone.effects
            override suspend fun next(): Captured {
                val item = items.removeFirstOrNull()
                if (item is suspend () -> Any?) { @Suppress("UNCHECKED_CAST") (item as suspend () -> Unit)(); return next() }
                if (item is CaptureProblem) return Captured.Ended(item)
                clock?.advance(VoiceAudio.FRAME_MS.toLong())
                val level = item as? Float ?: run { if (scripts.isEmpty() && items.isEmpty()) delay(1); 0f }
                return Captured.Frame(AudioFrame(FloatArray(VoiceAudio.FRAME_SAMPLES) { if (it % 2 == 0) level else -level }, position)).also { position += VoiceAudio.FRAME_SAMPLES }
            }
            override fun noiseSuppressor(on: Boolean) = EffectState.OFF
            override fun close() { if (!done) { done = true; closed.incrementAndGet() } }
        })
    }
}

internal class FakeDetector : VoiceDetector {
    override val id = "falso"; var closed = false
    override fun probability(samples: FloatArray) = if (samples[0] >= 0.2f) 0.95f else 0.02f
    override fun reset() {}
    override fun close() { closed = true }
}

internal class FakeRecognizer(private val answers: ArrayDeque<String>, var failures: Int = 0, private val slowMs: Long = 0, private val partials: ((Int) -> String)? = null) : SpeechRecognizer {
    override val modelId = "rapido"; override val supportsContext = true
    val opened = AtomicInteger(); val closed = AtomicInteger(); val streamsClosed = AtomicInteger(); @Volatile var samples = 0; @Volatile var context: List<ContextPhrase> = emptyList()
    override fun open(context: List<ContextPhrase>): RecognitionStream {
        opened.incrementAndGet(); this.context = context
        val answer = answers.first()
        return object : RecognitionStream {
            private var heard = 0
            override fun accept(samples: FloatArray) { if (slowMs > 0) Thread.sleep(slowMs); if (failures > 0) { failures--; error("modelo falhou") }; heard += samples.size }
            override fun partial() = (heard / VoiceAudio.FRAME_SAMPLES).let { Transcript(partials?.invoke(it) ?: answer.take(it), 0.9f, stableChars = 0) }
            override fun finish(): Transcript { samples = heard; if (answers.size > 1) answers.removeFirst(); return Transcript(answer, 0.95f) }
            override fun close() { streamsClosed.incrementAndGet() }
        }
    }
    override fun close() { closed.incrementAndGet() }
}

internal class FakeVoice(private val hold: Boolean = false, private val problem: SpeechProblem? = null) : SpeechVoice {
    override val id = "falsa"; override val controls = emptySet<SpeechControl>(); val said = ArrayList<String>(); val stops = AtomicInteger()
    @Volatile private var gate = CompletableDeferred<Unit>()
    override suspend fun speak(text: String, style: SpeechStyle, onStart: () -> Unit): SpeechEnd {
        problem?.let { return SpeechEnd.Failed(it) }
        said += text; gate = CompletableDeferred(); onStart()
        if (!hold) return SpeechEnd.Completed
        gate.await(); return SpeechEnd.Interrupted
    }
    override fun stop() { stops.incrementAndGet(); gate.complete(Unit) }
    override fun close() {}
}

internal const val QUIET = 0.001f
internal const val VOICE = 0.5f
internal fun quiet(n: Int): List<Any> = List(n) { QUIET }
internal fun voiced(n: Int): List<Any> = List(n) { VOICE }

internal class Room(
    answers: List<String>, vararg scripts: List<Any>, effects: CaptureEffects = CaptureEffects(), val voice: FakeVoice? = FakeVoice(), failures: Int = 0, slowMs: Long = 0,
    installed: List<VoiceModel> = listOf(RECOGNIZER), secondPass: SecondReader? = null, broker: CountingBroker = CountingBroker(), cpu: (() -> Long)? = null, partials: ((Int) -> String)? = null,
) {
    val phone = Phone(); val broker = broker; val detector = FakeDetector(); val turns = ArrayList<VoiceTurn>()
    val mic = FakeMicrophone(effects, ArrayDeque(scripts.toList()), phone.clock); val recognizer = FakeRecognizer(ArrayDeque(answers), failures, slowMs, partials)
    val host = FakeHost(ROOMY)
    val models = VoiceModels(host, VoiceMemoryPolicy(broker), phone.clock)
    val router = VoiceCommandRouter(phone.instant, SpokenLanguage(), ConfidenceScale(0.3f, 0.6f))
    val engine = VoiceEngine(
        VoiceParts(
            mic, { detector }, models, { installed }, { VoicePlanner.plan(host.policy.value, EnergyLevel.NORMAL, false, installed, 2) }, { _, _ -> recognizer }, router,
            context = { listOf(ContextPhrase("zap")) }, secondPass = secondPass, voice = { voice }, processCpuMs = cpu, onMetrics = { turns += it },
        ), VoiceEngineConfig(retryDelayMs = 1), phone.clock,
    )
    fun released() { assertEquals(mic.opened.get(), mic.closed.get()); assertEquals(recognizer.opened.get(), recognizer.streamsClosed.get()); assertTrue(detector.closed) }
}

class VoiceEngineTest {
    private fun run(block: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) = runBlocking { withTimeout(20_000, block) }
    private val phrase = quiet(5) + voiced(30) + quiet(80)

    @Test fun `cpu e medida pela diferenca do processo inclusive se faltar modelo`() = run {
        val clock = ArrayDeque(listOf(1_000L, 1_042L))
        val room = Room(emptyList(), installed = emptyList(), cpu = { clock.removeFirst() })
        val turn = room.engine.listen()
        assertEquals(VoiceReason.MODEL_MISSING, turn.reason)
        assertEquals(42L, turn.metrics.processCpuMs)
        assertEquals(0L, turn.metrics.reservedModelBytes)
    }

    @Test fun `turno completo ouve entende age e responde`() = run {
        val room = Room(listOf("Abre o zap"), phrase)
        val turn = room.engine.listen()
        assertTrue("$turn", (turn.outcome as VoiceOutcome.Understood).done)
        assertEquals(1, room.phone.executor.done.size)
        assertEquals(listOf(turn.outcome.response), room.voice!!.said.toList())
        assertTrue("começo da fala incluído", room.recognizer.samples >= 32 * VoiceAudio.FRAME_SAMPLES)
        assertEquals(listOf("zap"), room.recognizer.context.map { it.text })
        assertEquals(RECOGNIZER.memoryBytes, turn.metrics.reservedModelBytes)
        assertNull(turn.metrics.processCpuMs)
        assertNotNull(turn.metrics.finalMs); assertNotNull(turn.metrics.speechToActionMs); assertNotNull(turn.metrics.speechToVoiceMs)
        assertEquals(VoiceState.IDLE, room.engine.state.value)
        assertNull(room.engine.partial.value)
        room.released()
        assertEquals("modelo morno", 0, room.recognizer.closed.get())
        room.engine.close()
        assertEquals(1, room.recognizer.closed.get())
        assertEquals(0L, room.broker.held.get())
    }

    /** JARVIS: chamar o reconhecedor só com ruído. */
    @Test fun `silencio e ruido nao carregam o reconhecedor`() = run {
        val room = Room(listOf("fantasma"), List(400) { if (it % 40 == 0) VOICE else 0.02f })
        assertEquals(VoiceReason.NO_SPEECH, room.engine.listen().reason)
        assertEquals(0, room.recognizer.opened.get())
        assertEquals(emptySet<VoiceModelRole>(), room.models.active)
        assertTrue(room.phone.executor.done.isEmpty())
        room.released()
    }

    @Test fun `um turno por vez e o segundo e recusado com motivo`() = run {
        val started = CompletableDeferred<Unit>(); val go = CompletableDeferred<Unit>()
        val hold: suspend () -> Unit = { started.complete(Unit); go.await() }
        val room = Room(listOf("Abre o zap"), listOf<Any>(hold) + phrase)
        val first = async { room.engine.listen() }
        started.await()
        assertEquals(VoiceReason.NOT_ADMITTED, room.engine.listen().reason)
        go.complete(Unit)
        assertTrue(first.await().outcome is VoiceOutcome.Understood)
        assertEquals(1, room.mic.opened.get())
    }

    @Test fun `transicoes declaradas`() {
        assertEquals(emptySet<VoiceState>(), VoiceState.CLOSED.next)
        assertFalse(VoiceState.SPEAKING in VoiceState.LISTENING.next)
        assertFalse(VoiceState.RECOGNIZING in VoiceState.IDLE.next)
        assertTrue(VoiceState.entries.filter { it != VoiceState.CLOSED }.all { VoiceState.CLOSED in it.next })
    }

    @Test fun `interrupcao por toque funciona ao entrar em SPEAKING`() = run {
        val room = Room(listOf("Abre o zap"), phrase, voice = FakeVoice(hold = true))
        val stopped = async(Dispatchers.Unconfined) {
            room.engine.state.first { it == VoiceState.SPEAKING }
            room.engine.stopSpeaking()
        }
        val turn = async { room.engine.listen() }
        assertTrue(stopped.await())
        turn.await()
        assertTrue(room.voice!!.stops.get() > 0)
        room.released()
    }

    @Test fun `cancelar ouvindo e falando solta tudo e o motor continua util`() = run {
        val started = CompletableDeferred<Unit>()
        val hold: suspend () -> Unit = { started.complete(Unit); awaitCancellation() }
        val room = Room(listOf("Abre o zap"), voiced(10) + listOf<Any>(hold), phrase, voice = FakeVoice(hold = true))
        val turn = async { room.engine.listen() }
        started.await()
        assertTrue(room.engine.cancel())
        assertEquals(VoiceReason.CANCELLED, turn.await().reason)
        room.released()
        assertFalse(room.engine.cancel())
        val second = async { room.engine.listen() }
        while (room.engine.state.value != VoiceState.SPEAKING) delay(2)
        room.engine.cancel(); room.engine.cancel()
        second.await()
        assertTrue(room.voice!!.stops.get() > 0)
        assertEquals(VoiceState.IDLE, room.engine.state.value)
        room.released()
    }

    @Test fun `encerrar no meio e repetidas vezes`() = run {
        val started = CompletableDeferred<Unit>()
        val hold: suspend () -> Unit = { started.complete(Unit); awaitCancellation() }
        val room = Room(listOf("Abre o zap"), voiced(10) + listOf<Any>(hold))
        val turn = async { room.engine.listen() }
        started.await()
        repeat(3) { room.engine.close() }
        assertEquals(VoiceReason.CANCELLED, turn.await().reason)
        assertEquals(VoiceState.CLOSED, room.engine.state.value)
        assertEquals(VoiceReason.CANCELLED, room.engine.listen().reason)
        delay(50)
        assertEquals(0L, room.broker.held.get())
        room.released()
    }

    /** JARVIS: reinício infinito da captura. */
    @Test fun `falha de captura para depois do limite`() = run {
        val broken = listOf<Any>(CaptureProblem.READ_ERROR)
        val room = Room(listOf("x"), broken, broken, broken, broken, broken)
        val turn = room.engine.listen()
        assertEquals(VoiceReason.MICROPHONE, turn.reason)
        assertEquals(3, turn.metrics.captureAttempts)
        assertEquals(3, room.mic.opened.get())
        room.released()
        val refused = Room(listOf("x"), listOf(CaptureStart.Refused(CaptureProblem.NO_PERMISSION)))
        assertEquals(1, refused.engine.listen().metrics.captureAttempts)
    }

    @Test fun `microfone perdido no meio da frase nao vira comando`() = run {
        val room = Room(listOf("abre o zap"), voiced(20) + listOf<Any>(CaptureProblem.READ_ERROR), phrase)
        assertEquals(VoiceReason.MICROPHONE, room.engine.listen().reason)
        assertTrue(room.phone.executor.done.isEmpty())
        room.released()
    }

    @Test fun `reconhecedor falha uma vez e recupera com o audio inteiro`() = run {
        val room = Room(listOf("abre o zap"), phrase, failures = 1)
        val turn = room.engine.listen()
        assertTrue("$turn", turn.outcome is VoiceOutcome.Understood)
        assertEquals(2, turn.metrics.recognitionAttempts)
        assertTrue(room.recognizer.samples >= 32 * VoiceAudio.FRAME_SAMPLES)
        val broken = Room(listOf("abre o zap"), phrase, failures = 1_000)
        val bad = broken.engine.listen()
        assertEquals(2, bad.metrics.recognitionAttempts)
        assertEquals("motor quebrado não fica", emptySet<VoiceModelRole>(), broken.models.active)
        assertEquals(VoiceReason.FAILED, bad.reason)
        assertTrue(bad.outcome.response.isNotBlank())
        assertEquals(2, broken.recognizer.opened.get())
        broken.released()
    }

    @Test fun `sem modelo nao abre o microfone`() = run {
        val room = Room(listOf("x"), phrase, installed = emptyList())
        assertEquals(VoiceReason.MODEL_MISSING, room.engine.listen().reason)
        assertEquals(0, room.mic.opened.get())
    }

    @Test fun `parcial durante a fala nao dispara acao antes do fim`() = run {
        val resume = CompletableDeferred<Unit>()
        val hold: suspend () -> Unit = { resume.await() }
        val room = Room(listOf("abre o zap"), voiced(10) + listOf<Any>(hold) + voiced(20) + quiet(80), partials = { "abre" })
        val listening = async { room.engine.listen() }
        val partial = room.engine.partial.first { it != null }
        assertEquals("abre", partial!!.text)
        assertTrue(room.phone.executor.done.isEmpty())
        assertFalse(listening.isCompleted)
        resume.complete(Unit)
        val turn = listening.await()
        assertEquals("abre o zap", turn.heard)
        assertNotNull(turn.metrics.firstPartialMs)
        assertEquals(1, room.phone.executor.done.size)
        room.released()
    }

    @Test fun `parciais atrasados sao pulados e o final tem todo o audio`() = run {
        val room = Room(listOf("abre o zap agora por favor"), quiet(5) + voiced(150) + quiet(80), slowMs = 2)
        val turn = room.engine.listen()
        assertTrue("${turn.metrics}", turn.metrics.partialsSkipped > 0)
        assertTrue(room.recognizer.samples >= 150 * VoiceAudio.FRAME_SAMPLES)
    }

    @Test fun `interromper a resposta abre outro turno com o comeco da fala`() = run {
        val duplex = CaptureEffects(echoCanceller = EffectState.ON)
        // Depois da resposta começar: eco baixo por um tempo e então a pessoa fala por cima.
        val voice = FakeVoice(hold = true)
        val playing: suspend () -> Unit = { while (voice.said.isEmpty()) delay(2); delay(20) }
        val room = Room(listOf("abre o zap", "liga a lanterna"), quiet(5) + voiced(30) + quiet(60) + listOf<Any>(playing) + quiet(20) + voiced(40) + quiet(80), effects = duplex, voice = voice)
        val turns = ArrayList<VoiceTurn>()
        val job = async { room.engine.listen { turns += it } }
        while (turns.isEmpty()) delay(2)
        assertTrue(turns[0].interrupted)
        while (room.voice!!.said.size < 2) delay(2)
        room.engine.stopSpeaking()
        job.await()
        assertEquals(2, room.phone.executor.done.size)
        assertTrue("começo guardado", room.recognizer.samples >= 40 * VoiceAudio.FRAME_SAMPLES)
        assertEquals(1, room.mic.opened.get())
        room.released()
    }

    @Test fun `sem cancelador de eco o microfone fecha antes da resposta`() = run {
        val room = Room(listOf("abre o zap"), phrase + voiced(200), voice = FakeVoice(hold = true))
        val job = async { room.engine.listen() }
        while (room.engine.state.value != VoiceState.SPEAKING) delay(2)
        assertEquals(1, room.mic.closed.get())
        room.engine.stopSpeaking()
        assertFalse(job.await().interrupted)
    }

    @Test fun `falha da voz nao desfaz o resultado`() = run {
        val room = Room(listOf("abre o zap"), phrase, voice = FakeVoice(problem = SpeechProblem.NO_LOCAL_VOICE))
        val turn = room.engine.listen()
        assertTrue((turn.outcome as VoiceOutcome.Understood).done)
        assertEquals(SpeechProblem.NO_LOCAL_VOICE, turn.metrics.voiceProblem)
        assertTrue(turn.outcome.response.isNotBlank())
    }

    @Test fun `segunda etapa entra na conta e falha inesperada vira resultado`() = run {
        val room = Room(listOf("abre o sapo"), phrase, secondPass = { _, samples, _ -> assertTrue(samples.size > 16_000); Reread(Transcript("abre o zap", 0.95f), SecondPass.USED) })
        val turn = room.engine.listen()
        assertEquals(SecondPass.USED, turn.metrics.secondPass); assertTrue(turn.outcome is VoiceOutcome.Understood)
        val broken = Room(listOf("abre o zap"), phrase, secondPass = { _, _, _ -> error("quebrou") })
        assertEquals(VoiceReason.FAILED, broken.engine.listen().reason)
        assertEquals(VoiceState.IDLE, broken.engine.state.value)
        broken.released()
    }
}
