package tech.elonext.ai.app;

import android.annotation.SuppressLint;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.AudioRecordingConfiguration;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;

import tech.elonext.ai.voice.AudioPipe;
import tech.elonext.ai.voice.CapturePlan;
import tech.elonext.ai.voice.Resampler;

import java.util.ArrayList;
import java.util.List;

/**
 * Microphone capture delivered at 16 kHz mono through AudioRecord, read on its own thread in 100 ms blocks. A phone that
 * refuses that rate or that source is opened in the next way of {@link CapturePlan} and converted here.
 * With echo cancellation requested (the assistant may talk over the owner: barge-in) the source is
 * VOICE_COMMUNICATION, which routes through the device's echo canceller; otherwise VOICE_RECOGNITION,
 * the source meant for recognizers. Platform noise suppression is attached when the device has it;
 * the platform AGC is left off by default because the own front end controls gain (both together pump).
 * Reading only reads: detection and recognition happen on the thread of {@link AudioPipe}, so a recognizer still loading
 * or a slow phone delays the answer and never cuts the next words.
 *
 * <p>One owner at a time: starting a capture stops the one that was open. Stopping silences the microphone at once and
 * does not wait; the reading thread releases the recorder when it ends,
 * so it is released once and never under a read in progress.
 */
final class AudioCapture {
    interface Sink {
        void onAudio(float[] samples, int n);
        /** The microphone stopped by itself (taken by a call or another app, or an error while listening). */
        default void onLost(String why) {}
        /** The microphone was fine and whoever hears it failed; this capture ended too. */
        default void onBroken(String why) { onLost(why); }
        /** True while what arrives must not be heard (the assistant is speaking and this phone cannot remove its voice). Reading thread. */
        default boolean deaf() { return false; }
        /** Sound that waited too long to be heard was dropped; {@code samples} at 16 kHz. */
        default void onDropped(int samples) {}
        /** The microphone in use, at the start and whenever Android moves to another one. In order with the sound. */
        default void onRoute(String microphone) {}
        /** Real sound is arriving: only now may a screen say that the microphone hears. Once, in order with the sound and before it. */
        default void onAlive() {}
        /** Android started or stopped delivering silence instead of the sound (another app, or the access is off). In order with the sound. */
        default void onMuted(boolean muted) {}
    }

    /** The capture that holds the microphone. */
    private static final java.util.concurrent.atomic.AtomicReference<AudioCapture> OWNER = new java.util.concurrent.atomic.AtomicReference<>();

    final boolean echoCancel;
    private final boolean platformAgc, suppressNoise;
    private CapturePlan.Source source;
    private int rate;
    private AudioRecord rec;
    private volatile boolean running;
    /** By whoever opened it, not by a failure. */
    private volatile boolean stopped;
    /** Real sound came in at least once. */
    private volatile boolean alive;
    private volatile int since;
    private AudioPipe pipe;
    private final List<String> effects = new ArrayList<>();
    private AcousticEchoCanceler aec;
    private NoiseSuppressor ns;
    private AutomaticGainControl agc;

    AudioCapture(boolean echoCancel, boolean platformAgc, boolean suppressNoise) { this.echoCancel = echoCancel; this.platformAgc = platformAgc; this.suppressNoise = suppressNoise; }

    /** Null when this phone does not record that way. */
    @SuppressLint("MissingPermission")
    private static AudioRecord open(CapturePlan.Attempt t) {
        int min = AudioRecord.getMinBufferSize(t.rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (min <= 0) return null;
        int source = t.source == CapturePlan.Source.CALL ? MediaRecorder.AudioSource.VOICE_COMMUNICATION : t.source == CapturePlan.Source.PLAIN ? MediaRecorder.AudioSource.MIC : MediaRecorder.AudioSource.VOICE_RECOGNITION;
        AudioRecord r = new AudioRecord(source, t.rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, t.rate * 2 * 4));
        if (r.getState() == AudioRecord.STATE_INITIALIZED) return r;
        r.release();
        return null;
    }

    /** The input Android chose, in words; "" while it does not say. */
    private static String microphone(AudioRecord r) {
        AudioDeviceInfo d = r.getRoutedDevice();
        if (d == null) return "";
        switch (d.getType()) {
            case AudioDeviceInfo.TYPE_BUILTIN_MIC: case AudioDeviceInfo.TYPE_TELEPHONY: return "celular";
            case AudioDeviceInfo.TYPE_WIRED_HEADSET: case AudioDeviceInfo.TYPE_LINE_ANALOG: return "fone com fio";
            case AudioDeviceInfo.TYPE_BLUETOOTH_SCO: case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP: case AudioDeviceInfo.TYPE_BLE_HEADSET: return "Bluetooth";
            case AudioDeviceInfo.TYPE_USB_DEVICE: case AudioDeviceInfo.TYPE_USB_HEADSET: case AudioDeviceInfo.TYPE_USB_ACCESSORY: return "USB";
            default: return "outro";
        }
    }

    /**
     * Android's own word where there is one (10+); before that, a microphone that never gave a single sample other than
     * zero since it opened. A quiet room is not that: every working microphone has some noise of its own.
     */
    private static boolean silenced(AudioRecord r, boolean anySound, long samples) {
        if (Build.VERSION.SDK_INT >= 29) {
            AudioRecordingConfiguration c = r.getActiveRecordingConfiguration();
            if (c != null && c.isClientSilenced()) return true;
        }
        return !anySound && samples > r.getSampleRate() * 3L;
    }

    /** RECORD_AUDIO must be granted by the caller (checked in the UI before starting). */
    @SuppressLint("MissingPermission")
    synchronized void start(Sink sink) {
        if (running) return;
        if (rec != null) throw new IllegalStateException("esta captura já foi usada");
        AudioCapture before = OWNER.getAndSet(this);
        if (before != null && before != this) before.stop();
        String refused = null;
        for (CapturePlan.Attempt t : CapturePlan.attempts(echoCancel)) {
            try { rec = open(t); } catch (IllegalArgumentException | UnsupportedOperationException e) { refused = e.getMessage(); continue; }
            if (rec == null) continue;
            source = t.source; rate = t.rate;
            break;
        }
        if (rec == null) { release(); throw new IllegalStateException("microfone indisponível" + (refused == null ? "" : ": " + refused)); }
        effects.clear();
        effects.add(source == CapturePlan.Source.CALL ? "fonte VOICE_COMMUNICATION" : source == CapturePlan.Source.PLAIN ? "fonte MIC" : "fonte VOICE_RECOGNITION");
        effects.add(rate == 16000 ? "16 kHz" : rate / 1000.0 + " kHz convertidos para 16");
        int session = rec.getAudioSessionId();
        if (echoCancel && AcousticEchoCanceler.isAvailable()) { aec = AcousticEchoCanceler.create(session); if (aec != null) { aec.setEnabled(true); effects.add("cancelamento de eco do aparelho"); } }
        // Never two suppressors at once: the phone's is the only one, and it can be turned off to compare.
        if (NoiseSuppressor.isAvailable()) { ns = NoiseSuppressor.create(session); if (ns != null) { ns.setEnabled(suppressNoise); effects.add(suppressNoise ? "supressão de ruído do aparelho" : "supressão de ruído do aparelho desligada"); } }
        if (AutomaticGainControl.isAvailable()) {
            agc = AutomaticGainControl.create(session);
            if (agc != null) { agc.setEnabled(platformAgc); effects.add(platformAgc ? "AGC do aparelho" : "AGC do aparelho desligado (AGC próprio)"); }
        }
        try { rec.startRecording(); } catch (IllegalStateException e) { release(); throw new IllegalStateException("microfone indisponível", e); }
        if (rec.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) { release(); throw new IllegalStateException("outro app está usando o microfone"); }
        running = true;
        final AudioRecord r = rec;
        final AudioPipe line = pipe = new AudioPipe(AudioPipe.CAPACITY, new AudioPipe.Out() {
            @Override public void onAudio(float[] f, int n) { sink.onAudio(f, n); }
            @Override public void onLost(int samples) { sink.onDropped(samples); }
            @Override public void onFailed(Throwable e) {      // the recognizer failed: this capture ends and says so
                boolean asked = stopped;
                AudioCapture.this.stop();
                if (!asked) sink.onBroken(reason(e));
            }
        });
        Thread thread = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);     // only reads: short and never late
            final int block = rate / 10;
            final Resampler to16 = rate == 16000 ? null : new Resampler(rate, 16000);
            short[] s = new short[block];
            float[] f = new float[block];
            String mic = null;
            boolean muted = false, anySound = false;
            long samples = 0;
            int reads = 0;
            String lost = null;
            // An exception here used to end the whole app; now it ends this capture and is reported.
            try {
                while (running) {
                    final int mark = since;
                    int n = r.read(s, 0, s.length);
                    if (!running) break;
                    if (n < 0) { lost = "leitura do microfone falhou (" + n + ")"; break; }
                    if (n == 0) { Thread.sleep(20); continue; }
                    for (int i = 0; i < n; i++) { f[i] = s[i] / 32768f; anySound |= s[i] != 0; }
                    samples += n;
                    if (reads++ % 10 == 0) {      // once a second, on the thread that already reads
                        String now = microphone(r);
                        if (!now.isEmpty() && !now.equals(mic)) { mic = now; line.run(() -> sink.onRoute(now)); }
                        boolean quiet = silenced(r, anySound, samples);
                        if (quiet != muted) { muted = quiet; line.run(() -> sink.onMuted(quiet)); }
                    }
                    if (!alive && anySound && !muted) { alive = true; line.run(sink::onAlive); }
                    float[] y = to16 == null ? f : to16.process(f, n);
                    if (mark == since && !sink.deaf()) line.write(y, to16 == null ? n : y.length);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (RuntimeException | UnsatisfiedLinkError e) {
                lost = reason(e);
            }
            final String why = lost != null && running ? lost : null;
            release();
            if (why == null) line.close(); else line.end(() -> sink.onLost(why));
        }, "elx-mic");
        thread.start();
    }

    private static String reason(Throwable e) { return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()); }

    /** Nothing recorded until now is delivered: neither what waits nor the block being read. */
    void fromNow() { since++; AudioPipe p = pipe; if (p != null) p.clear(); }

    /** Silences the microphone now; safe from any thread, the reading one included, and more than once. */
    synchronized void stop() {
        running = false; stopped = true;
        if (pipe != null) pipe.close();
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
    boolean alive() { return running && alive; }

    /** Whether this phone is really removing its own voice from the microphone; without it nobody can talk over the answer. */
    synchronized boolean cancelsEcho() {
        try { return aec != null && aec.getEnabled(); } catch (IllegalStateException e) { return false; }
    }

    synchronized List<String> effects() { return new ArrayList<>(effects); }
}
