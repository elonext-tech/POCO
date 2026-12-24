package com.elonext.poco.voice.android.capture

import com.elonext.poco.voice.contracts.CaptureEffects
import com.elonext.poco.voice.contracts.CaptureProblem
import com.elonext.poco.voice.contracts.CaptureRequest
import com.elonext.poco.voice.contracts.CaptureSession
import com.elonext.poco.voice.contracts.CaptureStart
import com.elonext.poco.voice.contracts.Captured
import com.elonext.poco.voice.contracts.EffectState
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Corrida, erro e liberação com um gravador falso. O AudioRecord real é exercitado no teste instrumentado. */
class AndroidMicrophoneCaptureTest {
    /** Leitura bloqueada até chegar áudio, um código de erro ou [stop]. */
    private class FakeRecorder(override val format: CaptureFormat, val starts: () -> Boolean = { true }) : Recorder {
        val feed = LinkedBlockingQueue<Any>()
        val released = AtomicInteger()
        @Volatile var silent: Boolean? = false
        @Volatile var routed: Int? = null
        @Volatile var stuck = false
        private var at = 0L
        private val hang = CountDownLatch(1)

        override fun start() = starts()
        override fun read(into: FloatArray): Int {
            if (stuck) hang.await()
            return when (val next = feed.take()) {
                is Int -> next
                is Throwable -> throw next
                is FloatArray -> { next.copyInto(into); next.size }
                else -> { for (i in into.indices) into[i] = sin(2 * PI * 440 * at++ / format.sampleRate).toFloat() / 2; into.size }
            }
        }
        override fun silenced() = silent
        override fun routedDevice() = routed
        override fun stop() { feed.offer(0) }
        override fun release() { released.incrementAndGet(); hang.countDown() }
        fun sound(count: Int) = repeat(count) { feed.offer(Unit) }
    }

    private class FakeEffect(val works: Boolean = true, @Volatile var on: Boolean = true) : EffectControl {
        val released = AtomicInteger()
        override fun state() = if (on) EffectState.ON else EffectState.OFF
        override fun set(on: Boolean): EffectState { if (works) this.on = on; return if (on && !this.on) EffectState.FAILED else state() }
        override fun release() { released.incrementAndGet() }
    }

    private class FakeFactory(
        val formats: List<CaptureFormat> = listOf(CaptureFormat(16_000, true, 4_096)),
        val effects: Map<Effect, FakeEffect> = emptyMap(),
        val build: (CaptureFormat) -> FakeRecorder? = { FakeRecorder(it) },
    ) : RecorderFactory {
        val created = ArrayList<FakeRecorder>()
        var conversation: Boolean? = null
        var devices = setOf<Int>()
        val last get() = created.last()
        override fun formats() = formats
        override fun echoCancellerAvailable() = Effect.ECHO in effects
        override fun hasDevice(id: Int) = id in devices
        override fun create(format: CaptureFormat, forConversation: Boolean, deviceId: Int?): Recorder? { conversation = forConversation; return build(format)?.also { created += it } }
        override fun effect(kind: Effect, recorder: Recorder): EffectControl? = effects[kind]
    }

    private var open: CaptureSession? = null
    @After fun release() { open?.close() }

    private fun mic(factory: RecorderFactory, timing: CaptureTiming = CaptureTiming(), permitted: () -> Boolean = { true }) = AndroidMicrophone(factory, timing, permitted)
    private fun AndroidMicrophone.session(request: CaptureRequest = CaptureRequest()) = (open(request) as CaptureStart.Open).session.also { open = it }
    private fun AndroidMicrophone.problem(request: CaptureRequest = CaptureRequest()) = (open(request) as CaptureStart.Refused).problem
    private fun CaptureSession.read() = runBlocking { withTimeout(5_000) { next() } }
    private fun CaptureSession.frame() = (read() as Captured.Frame).frame
    private fun CaptureSession.ended(): CaptureProblem { while (true) (read() as? Captured.Ended)?.let { return it.problem } }
    private fun waitUntil(what: String, condition: () -> Boolean) { val limit = System.nanoTime() + 5_000_000_000; while (!condition()) { assertTrue(what, System.nanoTime() < limit); Thread.sleep(2) } }

    @Test fun `quadros saem continuos e a perda do consumidor atrasado e contada`() {
        val f = FakeFactory()
        val s = mic(f, CaptureTiming(queueFrames = 4)).session()
        f.last.sound(10)
        waitUntil("leu tudo") { f.last.feed.isEmpty() }
        Thread.sleep(30)
        repeat(4) { val x = s.frame(); assertEquals(it * 512L, x.position); assertEquals(0, x.lostBefore) }
        f.last.sound(1)
        val after = s.frame()
        assertEquals(10 * 512L, after.position); assertEquals(6 * 512, after.lostBefore)
        f.last.sound(1); assertEquals(0, s.frame().lostBefore)
    }

    @Test fun `quadros entregues nunca sao reaproveitados`() {
        val f = FakeFactory(); val s = mic(f).session()
        f.last.sound(3)
        val a = s.frame(); val copy = a.samples.copyOf(); val b = s.frame(); s.frame()
        assertTrue(a.samples !== b.samples); assertTrue(copy.contentEquals(a.samples))
    }

    @Test fun `48 kHz e convertido para 16 kHz quando 16 kHz falha`() {
        val f = FakeFactory(listOf(CaptureFormat(16_000, true, 4_096), CaptureFormat(48_000, false, 4_096))) { if (it.sampleRate == 16_000) null else FakeRecorder(it) }
        val s = mic(f).session()
        f.last.sound(20)
        val frames = List(20) { s.frame() }
        assertEquals((0 until 20).map { it * 512L }, frames.map { it.position })
        val x = frames.drop(2).flatMap { it.samples.toList() }
        val crossings = x.zipWithNext().count { (a, b) -> a < 0 && b >= 0 }
        assertEquals("440 Hz continua 440 Hz", 440.0 * x.size / 16_000, crossings.toDouble(), 1.5)
    }

    @Test fun `cada falha vira um problema proprio e nada fica preso`() {
        val f = FakeFactory()
        assertEquals(CaptureProblem.NO_PERMISSION, mic(f) { false }.problem()); assertTrue(f.created.isEmpty())
        assertEquals(CaptureProblem.UNSUPPORTED, mic(FakeFactory(formats = emptyList())).problem())
        assertEquals(CaptureProblem.BUSY, mic(FakeFactory { null }).problem())
        assertEquals(CaptureProblem.DISCONNECTED, mic(f).problem(CaptureRequest(deviceId = 9)))
        val refused = FakeFactory { FakeRecorder(it, starts = { false }) }
        assertEquals(CaptureProblem.BUSY, mic(refused).problem()); assertEquals(1, refused.last.released.get())
        val throwing = FakeFactory(effects = mapOf(Effect.NOISE to FakeEffect())) { FakeRecorder(it, starts = { throw IllegalStateException() }) }
        assertEquals(CaptureProblem.BUSY, mic(throwing).problem()); assertEquals(1, throwing.last.released.get()); assertEquals(1, throwing.effects.getValue(Effect.NOISE).released.get())
        assertEquals(CaptureProblem.NO_PERMISSION, mic(FakeFactory { FakeRecorder(it, starts = { throw SecurityException() }) }).problem())
        assertEquals(CaptureProblem.SYSTEM_ERROR, mic(FakeFactory { error("construção") }).problem())
        mic(f).session().close()
    }

    @Test fun `silencio do sistema, erro de leitura e desconexao terminam com motivos distintos`() {
        fun endOf(after: (FakeRecorder) -> Unit, request: CaptureRequest = CaptureRequest(), timing: CaptureTiming = CaptureTiming()): CaptureProblem {
            val f = FakeFactory { FakeRecorder(it).apply { routed = 7 } }.apply { devices = setOf(7) }
            val s = mic(f, timing).session(request)
            after(f.last)
            val end = s.ended()
            assertEquals(end, s.ended())
            waitUntil("liberou") { f.last.released.get() == 1 }
            s.close(); assertEquals(end, s.ended()); assertEquals(1, f.last.released.get())
            return end
        }
        assertEquals(CaptureProblem.SILENCED, endOf({ it.silent = true; it.sound(20) }))
        assertEquals(CaptureProblem.SILENCED, endOf({ r -> r.silent = null; repeat(80) { r.feed.offer(FloatArray(512)) } }))
        assertEquals(CaptureProblem.READ_ERROR, endOf({ it.sound(2); it.feed.offer(-3) }))
        assertEquals(CaptureProblem.READ_ERROR, endOf({ it.feed.offer(IllegalStateException()) }))
        assertEquals(CaptureProblem.DISCONNECTED, endOf({ it.feed.offer(-6) }))
        assertEquals(CaptureProblem.DISCONNECTED, endOf({ it.sound(4); Thread.sleep(50); it.routed = 1; it.sound(20) }, CaptureRequest(deviceId = 7)))
        assertEquals("leitura que só devolve vazio", CaptureProblem.READ_ERROR, endOf({ r -> repeat(200) { r.feed.offer(0) } }))
    }

    @Test fun `silencio verdadeiro da sala nao e confundido com microfone silenciado`() {
        val f = FakeFactory(); val s = mic(f, CaptureTiming(queueFrames = 200)).session()
        repeat(150) { f.last.feed.offer(FloatArray(512)) }
        repeat(150) { s.frame() }
    }

    @Test fun `segunda captura e recusada ate a primeira fechar`() {
        val f = FakeFactory(); val first = mic(f).session()
        assertEquals(CaptureProblem.ALREADY_CAPTURING, mic(FakeFactory()).problem())
        first.close(); first.close()
        assertEquals(1, f.last.released.get()); assertEquals(CaptureProblem.CLOSED, first.ended())
        mic(FakeFactory()).session()
    }

    @Test fun `fechar com leitura bloqueada nao trava, contra microfone travando`() {
        repeat(50) {
            val f = FakeFactory(); val s = mic(f).session()
            val waiting = thread { assertEquals(CaptureProblem.CLOSED, s.ended()) }
            val from = System.nanoTime()
            s.close()
            assertTrue((System.nanoTime() - from) / 1_000_000 < 400)
            waiting.join(2_000); assertFalse(waiting.isAlive)
            assertEquals(1, f.last.released.get())
        }
    }

    @Test fun `leitura presa dentro do Android encerra sozinha e libera, contra microfone travando`() {
        val f = FakeFactory { FakeRecorder(it).apply { stuck = true } }
        val s = mic(f, CaptureTiming(stallMs = 100, joinMs = 50)).session()
        assertEquals(CaptureProblem.READ_ERROR, s.ended())
        assertEquals(1, f.last.released.get())
        mic(FakeFactory()).session()
    }

    @Test fun `cancelar quem espera nao fecha a sessao nem esconde perda`() = runBlocking {
        val f = FakeFactory(); val s = mic(f).session()
        repeat(20) { val job = launch(Dispatchers.Default, CoroutineStart.UNDISPATCHED) { s.next() }; f.last.sound(1); job.cancel(); job.join() }
        f.last.sound(1)
        var end = -1L
        while (end < 21 * 512) { val x = s.frame(); if (end >= 0) assertEquals(end, x.position - x.lostBefore); end = x.position + 512 }
        assertEquals(0, f.last.released.get())
    }

    @Test fun `fechar de varias threads ao mesmo tempo libera uma vez`() = runBlocking {
        repeat(50) {
            val f = FakeFactory(effects = mapOf(Effect.ECHO to FakeEffect(), Effect.NOISE to FakeEffect())); val s = mic(f).session()
            f.last.sound(5)
            List(4) { i -> async(Dispatchers.IO) { if (i == 3) s.noiseSuppressor(true) else s.close() } }.forEach { it.await() }
            assertEquals(1, f.last.released.get()); f.effects.values.forEach { assertEquals(1, it.released.get()) }
            assertEquals(CaptureProblem.CLOSED, s.ended())
        }
    }

    @Test fun `efeitos informam o estado real, e supressor comeca desligado`() {
        val echo = FakeEffect(on = false); val noise = FakeEffect(on = true)
        val f = FakeFactory(effects = mapOf(Effect.ECHO to echo, Effect.NOISE to noise)); val s = mic(f).session()
        assertEquals(CaptureEffects(EffectState.ON, EffectState.OFF, EffectState.UNSUPPORTED), s.effects); assertEquals(true, f.conversation)
        assertEquals(EffectState.ON, s.noiseSuppressor(true)); assertEquals(EffectState.ON, s.effects.noiseSuppressor)
        echo.on = false; assertEquals("desligado por fora", EffectState.OFF, s.effects.echoCanceller)
        s.close(); assertEquals(EffectState.OFF, s.noiseSuppressor(true)); assertEquals(1, echo.released.get())
    }

    @Test fun `efeito que nao liga aparece como falha, e sem cancelador a fonte e a de reconhecimento`() {
        val stubborn = FakeFactory(effects = mapOf(Effect.NOISE to FakeEffect(works = false, on = false))); val s = mic(stubborn).session()
        assertEquals(EffectState.FAILED, s.noiseSuppressor(true)); assertEquals(EffectState.OFF, s.effects.noiseSuppressor)
        assertEquals(EffectState.UNSUPPORTED, s.effects.echoCanceller); assertEquals(false, stubborn.conversation)
        s.close()
        assertEquals(EffectState.UNSUPPORTED, mic(FakeFactory()).session().noiseSuppressor(true))
        open!!.close()
        val quiet = FakeFactory(effects = mapOf(Effect.ECHO to FakeEffect())); mic(quiet).session(CaptureRequest(echoCanceller = false))
        assertEquals(false, quiet.conversation); assertTrue(open!!.effects.echoCanceller == EffectState.OFF)
    }
}
