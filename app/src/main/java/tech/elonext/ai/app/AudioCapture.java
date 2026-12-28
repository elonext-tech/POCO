package tech.elonext.ai.app;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;

import java.util.ArrayList;
import java.util.List;

/**
 * Microphone capture at 16 kHz mono through AudioRecord, read on its own thread in 100 ms blocks.
 * With echo cancellation requested (the assistant may talk over the owner: barge-in) the source is
 * VOICE_COMMUNICATION, which routes through the device's echo canceller; otherwise VOICE_RECOGNITION,
 * the source meant for recognizers. Platform noise suppression is attached when the device has it;
 * the platform AGC is left off by default because the own front end controls gain (both together pump).
 * The 4 s internal buffer absorbs recognition time on the reading thread without losing audio.
 *
 * <p>One owner at a time: starting a capture stops the one that was open. Stopping silences the microphone at once and
 * does not wait; the reading thread, which may still be recognizing the last turn, releases the recorder when it ends,
 * so it is released once and never under a read in progress.
 */
final class AudioCapture {
    interface Sink {
        void onAudio(float[] samples, int n);
        /** The microphone stopped by itself (taken by a call or another app, or an error while listening). Capture thread. */
        default void onLost(String why) {}
    }

    /** The capture that holds the microphone. */
    private static final java.util.concurrent.atomic.AtomicReference<AudioCapture> OWNER = new java.util.concurrent.atomic.AtomicReference<>();

    final boolean echoCancel;
    private final boolean platformAgc;
    private AudioRecord rec;
    private volatile boolean running;
    private final List<String> effects = new ArrayList<>();
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private AutomaticGainControl agc;

    AudioCapture(boolean echoCancel, boolean platformAgc) { this.echoCancel = echoCancel; this.platformAgc = platformAgc; }

    /** RECORD_AUDIO must be granted by the caller (checked in the UI before starting). */
    @SuppressLint("MissingPermission")
    synchronized void start(Sink sink) {
        if (running) return;
        if (rec != null) throw new IllegalStateException("esta captura já foi usada");
        AudioCapture before = OWNER.getAndSet(this);
        if (before != null && before != this) before.stop();
        int rate = 16000;
        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int size = Math.max(min, rate * 2 * 4);
        int source = echoCancel ? MediaRecorder.AudioSource.VOICE_COMMUNICATION : MediaRecorder.AudioSource.VOICE_RECOGNITION;
        rec = new AudioRecord(source, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
        if (rec.getState() != AudioRecord.STATE_INITIALIZED) { release(); throw new IllegalStateException("microfone indisponível"); }
        effects.clear();
        effects.add(echoCancel ? "fonte VOICE_COMMUNICATION" : "fonte VOICE_RECOGNITION");
        int session = rec.getAudioSessionId();
        if (echoCancel && AcousticEchoCanceler.isAvailable()) { aec = AcousticEchoCanceler.create(session); if (aec != null) { aec.setEnabled(true); effects.add("cancelamento de eco do aparelho"); } }
        if (NoiseSuppressor.isAvailable()) { ns = NoiseSuppressor.create(session); if (ns != null) { ns.setEnabled(true); effects.add("supressão de ruído do aparelho"); } }
        if (AutomaticGainControl.isAvailable()) {
            agc = AutomaticGainControl.create(session);
            if (agc != null) { agc.setEnabled(platformAgc); effects.add(platformAgc ? "AGC do aparelho" : "AGC do aparelho desligado (AGC próprio)"); }
        }
        try { rec.startRecording(); } catch (IllegalStateException e) { release(); throw new IllegalStateException("microfone indisponível", e); }
        if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { release(); throw new IllegalStateException("outro app está usando o microfone"); }
        running = true;
        final AudioRecord r = rec;
        Thread thread = new Thread(() -> {
            short[] s = new short[1600];
            float[] f = new float[1600];
            String lost = null;
            // An exception here used to end the whole app; now it ends this capture and is reported.
            try {
                while (running) {
                    int n = r.read(s, 0, s.length);
                    if (!running) break;
                    if (n < 0) { lost = "leitura do microfone falhou (" + n + ")"; break; }
                    if (n == 0) { Thread.sleep(20); continue; }
                    for (int i = 0; i < n; i++) f[i] = s[i] / 32768f;
                    sink.onAudio(f, n);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException | UnsatisfiedLinkError e) {
                lost = e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage());
            }
            boolean gone = lost != null && running;
            release();
            if (gone) sink.onLost(lost);
        }, "elx-mic");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    /** Silences the microphone now; safe from any thread, the reading one included, and more than once. */
    synchronized void stop() {
        running = false;
        if (rec != null) try { rec.stop(); } catch (IllegalStateException ignored) { }
    }

    private synchronized void release() {
        running = false;
        if (rec != null) { try { rec.stop(); } catch (IllegalStateException ignored) { } rec.release(); rec = null; }
        if (aec != null) { aec.release(); aec = null; }
        if (ns != null) { ns.release(); ns = null; }
        if (agc != null) { agc.release(); agc = null; }
        OWNER.compareAndSet(this, null);
    }

    boolean running() { return running; }

    /** Whether this phone is really removing its own voice from the microphone; without it nobody can talk over the answer. */
    synchronized boolean cancelsEcho() {
        try { return aec != null && aec.getEnabled(); } catch (IllegalStateException e) { return false; }
    }

    synchronized List<String> effects() { return new ArrayList<>(effects); }
}
