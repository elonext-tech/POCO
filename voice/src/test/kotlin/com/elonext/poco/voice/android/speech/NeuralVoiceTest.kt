package com.elonext.poco.voice.android.speech

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.elonext.poco.voice.contracts.SpeechControl
import com.elonext.poco.voice.contracts.SpeechEnd
import com.elonext.poco.voice.contracts.SpeechProblem
import com.elonext.poco.voice.contracts.SpeechStyle
import com.elonext.poco.voice.speech.SpeechSynthesizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch

@RunWith(AndroidJUnit4::class)
@Config(sdk = [30])
class NeuralVoiceTest {
    private class Maker(val pieces: Int = 3, val fail: Throwable? = null, val stuck: Boolean = false) : SpeechSynthesizer {
        override val id = "falsa"
        override val sampleRate = 16_000
        @Volatile var cancelled = false
        @Volatile var made = 0
        @Volatile var closed = false
        var heard = ""
        override fun synthesize(text: String, rate: Float, onAudio: (FloatArray) -> Boolean): Boolean {
            heard = text
            cancelled = false
            fail?.let { throw it }
            while (stuck && !cancelled) Thread.sleep(2)
            repeat(pieces) { if (cancelled) return false; made++; if (!onAudio(FloatArray(1_600))) return false }
            return true
        }
        override fun cancel() { cancelled = true }
        override fun close() { closed = true }
    }

    private class Out(val block: Boolean = false, val broken: Boolean = false) : PcmOutput {
        private val quiet = CountDownLatch(1)
        val began = CountDownLatch(1)
        @Volatile var total = 0L
        @Volatile var closed = false
        override fun write(samples: FloatArray): Boolean { began.countDown(); if (broken) return false; if (block) { quiet.await(); return false }; total += samples.size; return true }
        override fun silence() { check(!closed); quiet.countDown() }
        override fun drain() = Unit
        override fun played() = total
        override fun close() { closed = true }
    }

    private fun voice(maker: Maker, out: Out?, start: Long = 5_000) = NeuralVoice(maker, { it.replace("2", "dois") }, Dispatchers.IO, start) { _, _ -> out }

    @Test fun `gera, toca tudo e fecha a saida`() = runBlocking {
        val maker = Maker()
        val out = Out()
        var starts = 0
        assertEquals(SpeechEnd.Completed, voice(maker, out).speak("2 itens") { starts++ })
        assertEquals(listOf(4_800L, 1, "dois itens", true), listOf(out.total, starts, maker.heard, out.closed))
        assertFalse(SpeechControl.PITCH in voice(maker, out).controls)
    }

    @Test fun `parar destrava a saida e nao gera o resto`() = runBlocking {
        val maker = Maker(pieces = 100)
        val out = Out(block = true)
        val v = voice(maker, out)
        val said = CoroutineScope(Dispatchers.IO).async { v.speak("oi") }
        out.began.await()
        v.stop(); v.stop()
        assertEquals(SpeechEnd.Interrupted, said.await())
        assertTrue(maker.cancelled && maker.made < 5 && out.closed)
    }

    @Test fun `cancelar a corrotina espera tudo parar`() = runBlocking {
        val maker = Maker(pieces = 100)
        val out = Out(block = true)
        val v = voice(maker, out)
        val job = CoroutineScope(Dispatchers.IO).launch { v.speak("oi") }
        out.began.await()
        job.cancelAndJoin()
        assertTrue(out.closed && maker.cancelled)
        val again = Maker()
        assertEquals(SpeechEnd.Completed, voice(again, Out()).speak("oi"))
    }

    @Test fun `falhas sao informadas, nunca silencio`() = runBlocking {
        fun problem(e: SpeechEnd) = (e as SpeechEnd.Failed).problem
        assertEquals(SpeechProblem.AUDIO_OUTPUT, problem(voice(Maker(), null).speak("oi")))
        assertEquals(SpeechProblem.AUDIO_OUTPUT, problem(voice(Maker(), Out(broken = true)).speak("oi")))
        assertEquals(SpeechProblem.ENGINE_ERROR, problem(voice(Maker(fail = IllegalStateException()), Out()).speak("oi")))
        assertEquals(SpeechProblem.NO_MEMORY, problem(voice(Maker(fail = OutOfMemoryError()), Out()).speak("oi")))
        assertEquals(SpeechProblem.ENGINE_ERROR, problem(voice(Maker(pieces = 0), Out()).speak("oi")))
        assertEquals(SpeechProblem.TIMEOUT, problem(voice(Maker(stuck = true), Out(), start = 200).speak("oi")))
        val v = voice(Maker(), Out())
        v.close(); v.close()
        assertEquals(SpeechProblem.ENGINE_ERROR, problem(v.speak("oi", SpeechStyle())))
    }
}
