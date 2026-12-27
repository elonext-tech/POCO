package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class GuardedVadTest {
    /** Like the native detector: using it after close is a crash. */
    static final class Native implements SpeechEngines.Vad {
        volatile boolean released; int closes;
        final CountDownLatch entered = new CountDownLatch(1);
        @Override public int frameSize() { check(); return 512; }
        @Override public float speechProbability(float[] f) {
            check(); entered.countDown();
            try { Thread.sleep(20); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            check(); return 0.9f;
        }
        @Override public void reset() { check(); }
        @Override public void close() { closes++; released = true; }
        private void check() { if (released) throw new IllegalArgumentException("Vad_compute: VoiceActivityDetector pointer is null"); }
    }

    @Test void afterCloseItAnswersSilenceInsteadOfCrashing() {
        Native n = new Native(); GuardedVad v = new GuardedVad(n);
        assertEquals(0.9f, v.speechProbability(new float[512]));
        v.close(); v.close();
        assertEquals(0f, v.speechProbability(new float[512]));
        v.reset();
        assertEquals(512, v.frameSize());
        assertEquals(1, n.closes);
        assertTrue(v.closed());
    }

    /** The crash of 2026-12-21: the voice was released while the microphone thread was still feeding the listener. */
    @Test void closeDuringAFrameWaitsForIt() throws Exception {
        Native n = new Native(); GuardedVad v = new GuardedVad(n);
        AtomicReference<Throwable> failed = new AtomicReference<>(); AtomicBoolean stop = new AtomicBoolean();
        Listener l = new Listener(v, new SpeechEngines.Recognizer() {
            @Override public String id() { return "x"; }
            @Override public String transcribe(float[] p, int r) { return ""; }
            @Override public void close() { }
        }, new FrontEnd(0), new Endpointer(new Endpointer.Config(), 512, 16000), new WakeWord(java.util.Collections.singletonList("Elonext"), 0.25, 2),
            new VoiceDiagnostics(), new Listener.Sink() { @Override public void onTurn(String t, VoiceDiagnostics.Turn d) { } }, System::currentTimeMillis, new Endpointer.Config());
        l.setIdleMode(Listener.Mode.WAKE);
        Thread mic = new Thread(() -> { try { while (!stop.get()) l.feed(new float[1600], 0, 1600); } catch (Throwable t) { failed.set(t); } });
        mic.start();
        n.entered.await();
        v.close();
        Thread.sleep(80); stop.set(true); mic.join();
        assertNull(failed.get());
    }
}
