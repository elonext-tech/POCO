package tech.elonext.ai.voice;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Reading the microphone never waits for whoever recognizes; what does not fit is counted, never lost in silence. */
class AudioPipeTest {
    private static float[] block(int n, float v) { float[] f = new float[n]; java.util.Arrays.fill(f, v); return f; }

    private static final class Ear implements AudioPipe.Out {
        final List<String> got = new ArrayList<>(); long lost; final CountDownLatch hold; final CountDownLatch first = new CountDownLatch(1), end = new CountDownLatch(1);
        Ear(CountDownLatch hold) { this.hold = hold; }
        @Override public void onAudio(float[] f, int n) { got.add((int) f[0] + "x" + n); first.countDown(); if (hold != null) try { hold.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } }
        @Override public void onLost(int samples) { lost += samples; got.add("perdeu " + samples); }
    }

    @Test void soundArrivesInOrderWhileTheEarIsBusy() throws Exception {
        CountDownLatch hold = new CountDownLatch(1);
        Ear ear = new Ear(hold);
        AudioPipe p = new AudioPipe(16000, ear);
        p.write(block(100, 1), 100);
        assertTrue(ear.first.await(5, TimeUnit.SECONDS));
        long began = System.nanoTime();
        for (int i = 2; i <= 5; i++) p.write(block(100, i), 100);
        assertTrue(System.nanoTime() - began < 1_000_000_000L, "quem lê o microfone não espera");
        assertEquals(400, p.waiting());
        p.run(() -> ear.got.add("fone"));     // a change of microphone takes its place between the sounds
        p.write(block(50, 6), 50);
        hold.countDown();
        p.end(ear.end::countDown);
        assertTrue(ear.end.await(5, TimeUnit.SECONDS));
        assertEquals("[1x100, 2x100, 3x100, 4x100, 5x100, fone, 6x50]", ear.got.toString());
        assertEquals(0, ear.lost);
    }

    @Test void theOldestGoesWhenItDoesNotFitAndItIsSaid() throws Exception {
        CountDownLatch hold = new CountDownLatch(1);
        Ear ear = new Ear(hold);
        AudioPipe p = new AudioPipe(300, ear);
        p.write(block(100, 1), 100);
        assertTrue(ear.first.await(5, TimeUnit.SECONDS));
        for (int i = 2; i <= 6; i++) p.write(block(100, i), 100);
        hold.countDown();
        p.end(ear.end::countDown);
        assertTrue(ear.end.await(5, TimeUnit.SECONDS));
        assertEquals("[1x100, perdeu 200, 4x100, 5x100, 6x100]", ear.got.toString());
    }

    @Test void closedItDeliversNothingMore() throws Exception {
        CountDownLatch hold = new CountDownLatch(1);
        Ear ear = new Ear(hold);
        AudioPipe p = new AudioPipe(16000, ear);
        p.write(block(100, 1), 100);
        assertTrue(ear.first.await(5, TimeUnit.SECONDS));
        p.write(block(100, 2), 100);
        p.close();
        p.write(block(100, 3), 100);
        hold.countDown();
        p.join(5000);
        assertEquals("[1x100]", ear.got.toString());
    }

    @Test void aFailureOfTheEarIsReportedOnce() throws Exception {
        List<String> why = new java.util.concurrent.CopyOnWriteArrayList<>();
        CountDownLatch end = new CountDownLatch(1);
        AudioPipe p = new AudioPipe(16000, new AudioPipe.Out() {
            @Override public void onAudio(float[] f, int n) { throw new IllegalStateException("modelo"); }
            @Override public void onFailed(Throwable e) { why.add(e.getMessage()); end.countDown(); }
        });
        p.write(block(10, 1), 10);
        assertTrue(end.await(5, TimeUnit.SECONDS));
        p.write(block(10, 1), 10);
        p.join(5000);
        assertEquals("[modelo]", why.toString());
    }

    @Test void whatWaitsCanBeThrownAwayWithoutLosingWhatHadToBeDone() throws Exception {
        CountDownLatch hold = new CountDownLatch(1), ran = new CountDownLatch(1);
        Ear ear = new Ear(hold);
        AudioPipe p = new AudioPipe(16000, ear);
        p.write(block(100, 1), 100); assertTrue(ear.first.await(5, TimeUnit.SECONDS));
        p.write(block(100, 2), 100); p.run(ran::countDown); p.clear(); p.write(block(100, 3), 100);
        assertEquals(100, p.waiting());
        hold.countDown(); assertTrue(ran.await(5, TimeUnit.SECONDS));
        p.end(ear.end::countDown); assertTrue(ear.end.await(5, TimeUnit.SECONDS));
        assertEquals(List.of("1x100", "3x100"), ear.got);
    }
}
