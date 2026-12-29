package tech.elonext.ai.app

import android.app.Application
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAudioRecord
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** O caminho do microfone dentro do aplicativo, com um AudioRecord de teste: o que se lê não depende de quem reconhece.
 *  Só na API 28: da 29 em diante o Robolectric devolve nulo na lista de gravações ativas, que o Android sempre preenche. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AudioCaptureTest {
    private val read = AtomicInteger()
    private val capture = AudioCapture(false, false, true)

    /** Um bloco de 100 ms a cada 2 ms, numerado pelo valor das amostras. */
    private fun microphone() = ShadowAudioRecord.setSourceProvider {
        object : ShadowAudioRecord.AudioRecordSource {
            override fun readInShortArray(audioData: ShortArray, offsetInShorts: Int, sizeInShorts: Int, isBlocking: Boolean): Int {
                Thread.sleep(2)
                audioData.fill((read.incrementAndGet() * 100 % 30_000).toShort(), offsetInShorts, offsetInShorts + sizeInShorts)
                return sizeInShorts
            }
        }
    }

    @After fun close() { capture.stop(); ShadowAudioRecord.clearSource() }

    private fun until(ok: () -> Boolean): Boolean { repeat(400) { if (ok()) return true; Thread.sleep(10) }; return ok() }

    @Test fun readingGoesOnWhileTheRecognizerIsBusyAndNothingIsLost() {
        microphone()
        val busy = CountDownLatch(1); val got = java.util.Collections.synchronizedList(ArrayList<Int>()); val dropped = AtomicInteger()
        capture.start(object : AudioCapture.Sink {
            override fun onAudio(samples: FloatArray, n: Int) { got += Math.round(samples[0] * 32768 / 100); if (got.size == 1) busy.await(10, TimeUnit.SECONDS) }
            override fun onDropped(samples: Int) { dropped.addAndGet(samples) }
        })
        assertTrue("a leitura parou com o reconhecedor", until { read.get() >= 80 })
        assertEquals(1, got.size)
        busy.countDown()
        assertTrue(until { got.size >= 80 })
        assertEquals((1..80).toList(), got.take(80))
        assertEquals(0, dropped.get())
    }

    @Test fun whatTheAssistantSaysIsNotKeptToBeHeardLater() {
        microphone()
        val got = AtomicInteger()
        val speaking = java.util.concurrent.atomic.AtomicBoolean(true)
        capture.start(object : AudioCapture.Sink {
            override fun onAudio(samples: FloatArray, n: Int) { got.incrementAndGet() }
            override fun deaf() = speaking.get()
        })
        assertTrue(until { read.get() >= 30 })
        assertEquals(0, got.get())
        speaking.set(false)
        assertTrue(until { got.get() > 0 })
    }

    @Test fun aRecognizerThatFailsEndsTheCaptureAndSaysSo() {
        microphone()
        val why = java.util.concurrent.atomic.AtomicReference<String>()
        capture.start(object : AudioCapture.Sink {
            override fun onAudio(samples: FloatArray, n: Int) = throw IllegalStateException("modelo quebrado")
            override fun onLost(reason: String) { why.set(reason) }
        })
        assertTrue(until { why.get() != null })
        assertTrue(why.get(), why.get().contains("modelo quebrado"))
        val then = read.get(); Thread.sleep(100)
        assertTrue("o microfone ficou aberto", read.get() - then <= 1)
    }
}
